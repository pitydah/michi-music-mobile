#!/usr/bin/env python3
"""Semantic reconciliation of the historical SCI adaptations, file by file.

The structural manifest (``SCI_R3_ADAPTATION_MANIFEST.json``) proves *which*
files changed and whether their blob is still present.  It does not prove that
each adapted file still has a contract, a productive consumer and an executed
assertion.  This module resolves those three facts from the current sources:

* **contract** — the public/internal top-level declarations of the file, plus,
  for dependency-injection modules, the wired types they provide.
* **consumer** — a real file that references the contract, walking backwards to
  an application/service entry point.  The chain is recorded hop by hop, so a
  verdict never rests on a path-prefix guess or on a diff sample.
* **assertion** — a test file that references the contract (directly, or
  through a short producer chain) and whose test methods appear in the executed
  JUnit results of the module suite.  Instrumented assertions require a device
  and are only claimed as compiled, never as executed.

The result is intentionally fail-closed: a file with no reachable consumer or
no executed assertion is reported as unresolved, never inferred away.
"""

from __future__ import annotations

import json
import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

MODULES = ("app", "core", "data", "player", "michi-link-client", "aircat-transfer")

_MODIFIERS = (
    "public|internal|private|protected|expect|actual|abstract|open|sealed|data|enum|"
    "annotation|value|inline|suspend|operator|infix|tailrec|external|lateinit|const|"
    "override|final"
)

_DECL = re.compile(
    r"^(?P<ann>(?:@[\w.]+(?:\([^)]*\))?\s+)*)"
    r"(?P<mods>(?:(?:" + _MODIFIERS + r")\s+)*)"
    r"(?P<kind>class|interface|object|fun|val|var|typealias)\b(?P<rest>.*)$"
)

_TOKEN = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")

_ENTRY_SUPERTYPE = re.compile(
    r":\s*(?:[\w.]+\.)?(?:Application|ComponentActivity|Activity|Service|"
    r"MediaLibraryService|MediaSessionService|BroadcastReceiver|ContentProvider|"
    r"AppWidgetProvider|InputMethodService)\b"
)

_DI_MODULE = re.compile(r"\bmodule\s*\{")

_MAX_CHAIN = 8
_MAX_ASSERTION_DEPTH = 3
_AMBIGUOUS_DECLARATIONS = 3


def strip_comments(text: str) -> str:
    """Drop Kotlin block and line comments without touching string content."""
    out: list[str] = []
    index = 0
    length = len(text)
    block = 0
    while index < length:
        if block:
            if text.startswith("*/", index):
                block -= 1
                index += 2
                if not block:
                    out.append(" ")
            else:
                index += 1
            continue
        if text.startswith("/*", index):
            block += 1
            index += 2
            continue
        if text.startswith("//", index):
            while index < length and text[index] != "\n":
                index += 1
            continue
        out.append(text[index])
        index += 1
    return "".join(out)


def parse_declarations(text: str) -> list[tuple[str, str]]:
    """Top-level non-private declarations, in source order."""
    declarations: list[tuple[str, str]] = []
    for line in strip_comments(text).splitlines():
        if not line or line[0].isspace():
            continue
        match = _DECL.match(line.rstrip())
        if not match:
            continue
        if "private" in match.group("mods").split():
            continue
        kind = match.group("kind")
        rest = match.group("rest")
        name = None
        if kind == "fun":
            found = re.search(r"(?:<[^>]*>\s*)?(?:[A-Za-z_][\w.<>?, ]*\.)?([A-Za-z_]\w*)\s*\(", rest)
            name = found.group(1) if found else None
        elif kind == "typealias":
            found = re.match(r"\s*([A-Za-z_]\w*)", rest)
            name = found.group(1) if found else None
        else:
            found = re.search(r"(?:<[^>]*>\s*)?([A-Za-z_]\w*)", rest)
            name = found.group(1) if found else None
        if name and name != "constructor":
            declarations.append((kind, name))
    return declarations


def parse_test_methods(text: str) -> list[str]:
    """Every JUnit ``@Test`` function name, including inline annotations."""
    names: list[str] = []
    clean = strip_comments(text)
    pending = False
    for line in clean.splitlines():
        stripped = line.strip()
        if re.match(r"@Test\b", stripped):
            inline = stripped[stripped.index("@Test") + len("@Test"):]
            found = re.search(r"fun\s+`?([^`(]+?)`?\s*\(", inline)
            if found:
                names.append(found.group(1).strip())
                pending = False
            else:
                pending = True
            continue
        if not pending:
            continue
        found = re.search(r"fun\s+`?([^`(]+?)`?\s*\(", stripped)
        if found:
            names.append(found.group(1).strip())
            pending = False
        elif stripped and not stripped.startswith("@"):
            pending = False
    return names


def _module_of(rel: str) -> str:
    return rel.split("/", 1)[0]


@dataclass
class SourceIndex:
    """Token and declaration index over the module source sets."""

    root: Path
    modules: tuple[str, ...] = MODULES

    def __post_init__(self) -> None:
        self.main_files: list[str] = self._collect("main")
        self.unit_files: list[str] = self._collect("test")
        self.instrumented_files: list[str] = self._collect("androidTest")
        self.host_files: list[str] = sorted(
            str(path.relative_to(self.root))
            for path in (self.root / "scripts").rglob("*.kt")
        ) if (self.root / "scripts").exists() else []
        self._tokens: dict[str, set[str]] = {}
        self._declarations: dict[str, list[tuple[str, str]]] = {}
        for rel in self.main_files:
            text = self.read(rel)
            self._declarations[rel] = parse_declarations(text)
            self._tokens[rel] = set(_TOKEN.findall(strip_comments(text)))
        self._declarers: dict[str, set[str]] = {}
        for rel, declarations in self._declarations.items():
            for _, name in declarations:
                self._declarers.setdefault(name, set()).add(rel)
        self.entries = {rel for rel in self.main_files if self._is_entry(rel)}

    # -- file access ------------------------------------------------------

    def read(self, rel: str) -> str:
        return (self.root / rel).read_text(encoding="utf-8", errors="ignore")

    def _collect(self, source_set: str) -> list[str]:
        files: list[str] = []
        for module in self.modules:
            base = self.root / module / "src" / source_set
            if base.exists():
                files.extend(str(path.relative_to(self.root))
                             for path in sorted(base.rglob("*.kt")))
        return files

    # -- declarations -----------------------------------------------------

    def declarations(self, rel: str) -> list[tuple[str, str]]:
        if rel in self._declarations:
            return self._declarations[rel]
        return parse_declarations(self.read(rel))

    def ambiguous(self, name: str) -> bool:
        return len(self._declarers.get(name, ())) > _AMBIGUOUS_DECLARATIONS

    def contract_symbols(self, rel: str) -> list[str]:
        """Public surface of the file plus wired types for DI modules."""
        text = self.read(rel)
        symbols = [name for _, name in self.declarations(rel)]
        if _DI_MODULE.search(strip_comments(text)):
            wired = [name for name in self._token_set(rel)
                     if name in self._declarers and rel not in self._declarers[name]]
            symbols.extend(sorted(wired))
        ordered = sorted({symbol for symbol in symbols if not self.ambiguous(symbol)})
        return ordered

    def _token_set(self, rel: str) -> set[str]:
        cached = self._tokens.get(rel)
        if cached is not None:
            return cached
        tokens = set(_TOKEN.findall(strip_comments(self.read(rel))))
        self._tokens[rel] = tokens
        return tokens

    # -- references -------------------------------------------------------

    def references(self, symbols: list[str], files: list[str], exclude: str) -> dict[str, list[str]]:
        wanted = {symbol for symbol in symbols if not self.ambiguous(symbol)}
        hits: dict[str, list[str]] = {}
        for rel in files:
            if rel == exclude:
                continue
            found = self._token_set(rel) & wanted
            if found:
                hits[rel] = sorted(found)
        return hits

    def reference_lines(self, rel: str, symbols: list[str]) -> dict[str, list[int]]:
        wanted = set(symbols)
        clean = strip_comments(self.read(rel))
        lines: dict[str, list[int]] = {}
        for number, line in enumerate(clean.splitlines(), 1):
            for token in _TOKEN.findall(line):
                if token in wanted:
                    lines.setdefault(token, []).append(number)
        return lines

    def _is_entry(self, rel: str) -> bool:
        if _module_of(rel) not in {"app", "player"}:
            return False
        clean = strip_comments(self.read(rel))
        return bool(_ENTRY_SUPERTYPE.search(clean)) or bool(re.search(r"fun\s+main\s*\(", clean))

    def consumer_chain(self, rel: str) -> list[str] | None:
        """Backward walk from the adapted file to an entry point.

        ``A -> B`` means "A references a declaration of B".  The returned list
        is entry-first and ends with ``rel``.
        """
        if rel in self.entries:
            return [rel]
        parent: dict[str, str | None] = {rel: None}
        frontier = [rel]
        for _ in range(_MAX_CHAIN):
            following: list[str] = []
            for current in frontier:
                wanted = {name for _, name in self.declarations(current)
                          if not self.ambiguous(name)}
                if not wanted:
                    continue
                for candidate in self.main_files:
                    if candidate in parent:
                        continue
                    if self._token_set(candidate) & wanted:
                        parent[candidate] = current
                        if candidate in self.entries:
                            chain = [candidate]
                            node = parent[candidate]
                            while node is not None:
                                chain.append(node)
                                node = parent[node]
                            if chain[-1] != rel:
                                chain.append(rel)
                            return chain
                        following.append(candidate)
            frontier = following
            if not frontier:
                return None
        return None

    def assertion_chain(self, rel: str) -> dict | None:
        """Shortest unit/instrumented test that asserts the contract.

        Returns ``{"files": [...], "depth": n, "instrumented": bool}`` or
        ``None``.  Depth 1 is a direct reference to the adapted file; deeper
        levels walk producers until a test references one of them.
        """
        symbols = self.contract_symbols(rel)
        frontier = [rel]
        visited = {rel}
        for depth in range(1, _MAX_ASSERTION_DEPTH + 1):
            wanted: set[str] = set()
            for current in frontier:
                wanted.update(self.contract_symbols(current))
            if not wanted:
                return None
            for universe, instrumented in ((self.unit_files, False),
                                           (self.instrumented_files, True)):
                hits = self.references(list(wanted), universe, rel)
                if hits:
                    return {
                        "files": sorted(hits),
                        "symbols": {path: hits[path] for path in sorted(hits)},
                        "depth": depth,
                        "instrumented": instrumented,
                        "producers": list(frontier),
                    }
            following: list[str] = []
            for candidate in self.main_files:
                if candidate in visited:
                    continue
                if self._token_set(candidate) & wanted:
                    visited.add(candidate)
                    following.append(candidate)
            frontier = following
            if not frontier:
                return None
        return None


def parse_junit(root: Path, roots: list[str] | None = None) -> dict:
    """Index executed unit-test results from Gradle's JUnit XML."""
    results: dict[str, str] = {}
    tasks: dict[str, dict] = {}
    if roots is None:
        roots = [str(path.relative_to(root)) for module in MODULES
                 for path in (root / module / "build" / "test-results").glob("*UnitTest")
                 if path.is_dir()]
    for rel in roots:
        directory = root / rel
        if not directory.exists():
            continue
        for xml in sorted(directory.rglob("TEST-*.xml")):
            try:
                tree = ET.parse(xml)
            except ET.ParseError as exc:  # pragma: no cover - corrupt artifact
                raise ValueError(f"{xml}: {exc}") from exc
            suite = tree.getroot()
            classname = suite.get("name") or ""
            module = rel.split("/", 1)[0]
            task = f"{module}:{rel.rstrip('/').split('/')[-1]}"
            entry = tasks.setdefault(task, {"tests": 0, "failures": 0, "errors": 0})
            for case in suite.iter("testcase"):
                name = f"{case.get('classname') or classname}.{case.get('name')}"
                failed = any(child.tag in {"failure", "error"} for child in case)
                skipped = any(child.tag == "skipped" for child in case)
                if skipped:
                    continue
                results[name] = "FAIL" if failed else "PASS"
                entry["tests"] += 1
                if failed:
                    entry["failures"] += 1
    return {"tests": results, "tasks": tasks, "roots": sorted(roots)}


@dataclass
class Reconciliation:
    records: list[dict] = field(default_factory=list)
    unresolved: list[dict] = field(default_factory=list)


def document_integrity(root: Path, rel: str) -> dict:
    """Check every repository path a document names still exists."""
    text = (root / rel).read_text(encoding="utf-8", errors="ignore")
    prefixes = ("docs", "scripts", "tools", "app", "player", "data", "core",
                "michi-link-client", "aircat-transfer")
    suffixes = (".md", ".kt", ".kts", ".py", ".sh", ".json", ".jsonl", ".toml")
    candidates = set(re.findall(r"`([^`\s]+/[^`\s]*)`", text))
    candidates |= set(re.findall(
        r"(?:^|[\s(])(" + "|".join(prefixes) + r")/[\w./-]+", text))
    missing = []
    checked = []
    for candidate in sorted(candidates):
        cleaned = candidate.strip(".,;:)")
        if cleaned.endswith("/"):
            cleaned = cleaned[:-1]
        if "*" in cleaned or ".." in cleaned:
            continue
        if not cleaned.startswith(prefixes):
            continue
        if not cleaned.endswith(suffixes):
            continue
        checked.append(cleaned)
        if not (root / cleaned).exists():
            missing.append(cleaned)
    return {"checked": checked, "missing": missing}


def _unique_memberships(records: list[dict]) -> list[dict]:
    seen: set[tuple[str, str]] = set()
    ordered: list[dict] = []
    for record in records:
        key = (record["path"], record["membership"])
        if key in seen:
            continue
        seen.add(key)
        ordered.append(record)
    return ordered


def _resolve_path(root: Path, index: SourceIndex, path: str, record: dict,
                  results: dict, tasks: dict, replacements: dict) -> dict:
    """Resolve one adapted file. ``unresolved`` carries the failing reason."""
    entry: dict = {
        "path": path,
        "verdict": "UNVERIFIED",
        "consumer": "sin consumidor resuelto",
        "consumer_kind": "UNRESOLVED",
        "contract": "",
        "assertion": "",
        "change": record.get("change", ""),
        "evidence": record.get("evidence", ""),
        "limitation": "",
        "consumer_detail": {},
        "assertion_detail": {},
        "unresolved": "",
    }
    base = record.get("verdict") or "SEMANTICALLY_PRESERVED"
    if base in {"UNVERIFIED", "DISCONNECTED_IMPLEMENTATION", "FUNCTIONAL_REGRESSION"}:
        base = "SEMANTICALLY_PRESERVED"

    if not (root / path).exists():
        entry.update(verdict="FUNCTIONAL_REGRESSION", consumer="ruta ausente",
                     consumer_kind="MISSING", contract="—", assertion="—",
                     limitation="la ruta adaptada ya no existe en el árbol vigente",
                     unresolved="path missing")
        return entry

    if path.endswith(".md"):
        integrity = document_integrity(root, path)
        headings = [line.lstrip("# ").strip()
                    for line in index.read(path).splitlines() if line.startswith("#")]
        entry.update(
            contract=f"documento con {len(headings)} secciones: " + "; ".join(headings[:4]),
            consumer="OpenCode project instructions (harness) + rutas documentadas",
            consumer_kind="DOCUMENT",
            consumer_detail={"headings": headings, "paths_checked": integrity["checked"]},
            assertion=("document_integrity: %d rutas referenciadas existen"
                       % len(integrity["checked"])) if not integrity["missing"]
                      else "document_integrity: faltan " + ", ".join(integrity["missing"][:3]),
            assertion_detail={"kind": "DOCUMENT_INTEGRITY", **integrity},
        )
        if integrity["missing"]:
            entry["unresolved"] = "documented path missing"
        else:
            entry["verdict"] = base
        return entry

    if path.endswith(".kts"):
        module = _module_of(path)
        module_tasks = sorted(task for task in tasks if task.startswith(module + ":"))
        passed = sum(entry["tests"] - entry["failures"]
                     for task, entry in tasks.items() if task.startswith(module + ":"))
        entry.update(
            contract="configuración Gradle del módulo " + module,
            consumer=f"{module} build (clase de test resuelta por la suite del módulo)",
            consumer_kind="MODULE_SUITE",
            consumer_detail={"module": module, "executed_tasks": module_tasks,
                             "executed_tests": passed},
            assertion=f"{module} unit tests: {passed} PASS",
            assertion_detail={"kind": "MODULE_SUITE", "executed_tests": passed,
                              "tasks": module_tasks},
        )
        if passed and module_tasks:
            entry["verdict"] = base
        else:
            entry["unresolved"] = "module suite not executed"
        return entry

    # Kotlin sources ------------------------------------------------------
    is_unit_test = "/src/test/" in path
    is_instrumented = "/src/androidTest/" in path
    if is_unit_test or is_instrumented:
        text = index.read(path)
        methods = parse_test_methods(text)
        class_name = _test_class(path, text)
        qualified = [f"{class_name}.{method}" for method in methods]
        executed = [name for name in qualified if results.get(name) == "PASS"]
        entry.update(
            contract=f"{class_name}: {len(methods)} aserciones @Test",
            consumer="regression test suite " + _module_of(path),
            consumer_kind="TEST",
            consumer_detail={"class": class_name, "methods": methods,
                             "instrumented": is_instrumented},
            assertion=(", ".join(qualified[:3]) if qualified else "sin @Test"),
            assertion_detail={"kind": "TEST", "class": class_name, "methods": methods,
                              "instrumented": is_instrumented, "executed": executed},
        )
        if not methods:
            entry["unresolved"] = "test file without @Test"
        elif is_instrumented:
            # Device execution is never inferred from compilation.
            entry["verdict"] = base
            entry["limitation"] = ("aserción instrumentada: requiere dispositivo; "
                                   "solo se acredita su compilación, no su ejecución")
        elif len(executed) != len(qualified):
            missing = [name for name in qualified if results.get(name) != "PASS"]
            entry["unresolved"] = f"unexecuted test methods: {missing[:2]}"
        else:
            entry["verdict"] = base
        return entry

    symbols = index.contract_symbols(path)
    declarations = index.declarations(path)
    entry["contract"] = ("declaraciones: " + ", ".join(
        f"{kind} {name}" for kind, name in declarations)) if declarations else "sin declaraciones"
    chain = index.consumer_chain(path)
    production = index.references(
        [name for _, name in declarations] or symbols,
        [rel for rel in index.main_files if rel != path], path)
    instrumented_consumers = index.references(symbols, index.instrumented_files, path)
    host_consumers = index.references(symbols, index.host_files, path)
    assertion = index.assertion_chain(path)

    entry["consumer_detail"] = {
        "declarations": [{"kind": kind, "name": name} for kind, name in declarations],
        "symbols": symbols,
        "production_references": {rel: production[rel] for rel in sorted(production)},
        "instrumented_references": {rel: instrumented_consumers[rel]
                                    for rel in sorted(instrumented_consumers)},
        "host_references": {rel: host_consumers[rel] for rel in sorted(host_consumers)},
        "entry_chain": chain,
    }
    entry["assertion_detail"] = assertion or {}

    if chain and production:
        entry["consumer"] = (f"{chain[0].split('/')[-1]} → … → {path.split('/')[-1]} "
                             f"({len(chain)} saltos, {len(production)} referencias)")
        entry["consumer_kind"] = "PRODUCTION"
    elif instrumented_consumers:
        entry["consumer"] = ("instrumented lab consumer: "
                             + ", ".join(sorted(instrumented_consumers)[:2]))
        entry["consumer_kind"] = "INSTRUMENTED"
    elif host_consumers:
        entry["consumer"] = "host harness: " + ", ".join(sorted(host_consumers)[:2])
        entry["consumer_kind"] = "HOST_HARNESS"
    else:
        entry["consumer"] = "sin consumidor productivo"

    names: list[str] = []
    executed_ok = True
    if assertion:
        for file in assertion["files"]:
            class_name = _test_class(file, index.read(file))
            for method in parse_test_methods(index.read(file)):
                qualified = f"{class_name}.{method}"
                names.append(qualified)
                if not assertion["instrumented"] and results.get(qualified) != "PASS":
                    executed_ok = False
        entry["assertion"] = (f"depth {assertion['depth']}: " + ", ".join(names[:3])
                              + (f" (+{len(names) - 3})" if len(names) > 3 else ""))
        entry["assertion_detail"] = {**assertion, "methods": names,
                                     "executed_pass": executed_ok and not assertion["instrumented"]}
        if assertion["instrumented"]:
            entry["limitation"] = ("aserción instrumentada: requiere dispositivo; "
                                   "se acredita la referencia compilada, no la ejecución")
        elif not executed_ok:
            entry["assertion"] = entry["assertion"] + " (no ejecutadas)"
    else:
        entry["assertion"] = "sin aserción"

    replacement = replacements.get(path)
    if replacement:
        covered = _replacement_covers(root, index, replacement, results)
        entry["assertion_detail"] = {**entry["assertion_detail"], "replacement": covered}
        entry["consumer"] = (f"REEMPLAZADO por {covered.get('replacement_path', replacement['replacement'])} "
                             f"({covered.get('replacement_symbol', '')})")
        entry["consumer_kind"] = "REPLACEMENT"
        entry["assertion"] = covered["assertion"]
        entry["limitation"] = replacement["rationale"] + " " + covered["note"]
        if covered["ok"]:
            entry["verdict"] = "INTENTIONAL_REPLACEMENT"
        else:
            entry["unresolved"] = f"replacement unresolved: {covered['note']}"
        return entry

    if assertion and (assertion["instrumented"] or executed_ok):
        if entry["consumer_kind"] in {"PRODUCTION", "INSTRUMENTED", "HOST_HARNESS"}:
            entry["verdict"] = base
            if entry["consumer_kind"] == "HOST_HARNESS":
                entry["limitation"] = ("consumidor es un arnés de host; la aserción de unidad "
                                       "ejecutada es la que acredita el contrato")
            return entry
        entry["unresolved"] = "no reachable consumer"
        return entry

    entry["verdict"] = "DISCONNECTED_IMPLEMENTATION"
    entry["unresolved"] = "no reachable consumer/assertion"
    return entry


def reconcile(root: Path, records: list[dict], executed: dict | None = None,
              replacements: dict | None = None) -> Reconciliation:
    """Resolve consumer, assertion and verdict for every adapted membership.

    Memberships are preserved one record per (path, membership), so the frozen
    75 + 44 denominator is never reduced by deduplication.  Shared paths are
    resolved once and copied into both membership rows.
    """
    index = SourceIndex(root)
    executed = executed or {"tests": {}, "tasks": {}, "roots": []}
    results = executed.get("tests", {})
    tasks = executed.get("tasks", {})
    replacements = replacements or {}
    outcome = Reconciliation()
    facts: dict[str, dict] = {}

    for record in _unique_memberships(records):
        path = record["path"]
        if path not in facts:
            facts[path] = _resolve_path(root, index, path, record, results, tasks, replacements)
            failure = facts[path].pop("unresolved", "")
            if failure:
                outcome.unresolved.append({"path": path, "reason": failure})
        entry = dict(facts[path])
        entry["membership"] = record["membership"]
        entry["original_blob"] = record["original_blob"]
        entry["integrated_blob"] = record["integrated_blob"]
        entry["current_blob"] = record["current_blob"]
        entry["change"] = record.get("change", entry["change"])
        entry["evidence"] = record.get("evidence", entry["evidence"])
        outcome.records.append(entry)

    outcome.records.sort(key=lambda item: (item["path"], item["membership"]))
    return outcome


def _test_class(rel: str, text: str) -> str:
    match = re.search(r"^\s*(?:public |internal |abstract |open )*class\s+([A-Za-z_]\w*)",
                      text, re.M)
    if match:
        return match.group(1)
    return Path(rel).stem


def _replacement_covers(root: Path, index: SourceIndex, replacement: dict,
                        results: dict) -> dict:
    """Validate a declared replacement: file, symbols, consumer and assertion.

    A replacement is only accepted when the replacement file exists, declares
    the named symbol(s), is reachable from an application entry point and has
    at least one executed unit assertion.  Anything less stays unresolved.
    """
    path = replacement["replacement"]
    symbols = replacement.get("symbols") or [replacement["symbol"]]
    target = root / path
    if not target.exists():
        return {"ok": False, "assertion": "", "note": f"replacement file missing: {path}"}
    text = index.read(path)
    missing = [symbol for symbol in symbols if symbol not in text]
    if missing:
        return {"ok": False, "assertion": "",
                "note": f"replacement symbol missing: {missing}"}
    production = index.references(symbols, index.main_files, path)
    chain = index.consumer_chain(path)
    if not production or not chain:
        return {"ok": False, "assertion": "",
                "note": f"replacement has no reachable production consumer: {path}"}
    tests = index.references(symbols, index.unit_files, path)
    executed: list[str] = []
    for file in sorted(tests):
        class_name = _test_class(file, index.read(file))
        for method in parse_test_methods(index.read(file)):
            qualified = f"{class_name}.{method}"
            if results.get(qualified) == "PASS":
                executed.append(qualified)
    if not executed:
        return {"ok": False, "assertion": "",
                "note": f"replacement has no executed unit assertion: {path}"}
    return {
        "ok": True,
        "replacement_path": path,
        "replacement_symbol": ", ".join(symbols),
        "replacement_chain": chain,
        "assertion": ", ".join(sorted(executed)[:3])
                     + (f" (+{len(executed) - 3})" if len(executed) > 3 else ""),
        "note": f"{len(executed)} aserciones ejecutadas sobre el reemplazo",
    }
