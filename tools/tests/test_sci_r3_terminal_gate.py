"""Tests proving the SCI-R3 terminal gate rejects invalid closures."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sci_r3_fixture as fixture  # noqa: E402
import sci_r3_terminal_gate as gate  # noqa: E402
from sci_r3_terminal_gate import evaluate  # noqa: E402


class GateTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = fixture.make_repo(Path(self._tmp.name))

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_fresh_state_continues(self) -> None:
        result = evaluate(self.root)
        self.assertEqual(result["code"], 10)
        self.assertEqual(result["verdict"], "CONTINUE")
        self.assertEqual(result["counts"]["criteria"], 170)
        self.assertEqual(result["counts"]["scenarios"], 120)

    def test_duplicate_task_ids_are_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        backlog["tasks"].append(dict(backlog["tasks"][0]))
        fixture.write_backlog(self.root, backlog)
        fixture.commit(self.root, "duplicate")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_missing_criterion_row_is_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        backlog["tasks"] = [entry for entry in backlog["tasks"] if entry["id"] != "VIS-05"]
        fixture.write_backlog(self.root, backlog)
        fixture.commit(self.root, "missing")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_open_p0_prevents_completion(self) -> None:
        result = evaluate(self.root)
        self.assertNotEqual(result["code"], 0)
        self.assertGreater(result["counts"]["open_p0"], 0)

    def test_verified_without_evidence_is_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        task = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-01")
        task["status"] = "VERIFIED"
        task["implementation"] = ["README.md"]
        fixture.write_backlog(self.root, backlog)
        fixture.commit(self.root, "false verified")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_pending_scenario_prevents_completion(self) -> None:
        backlog = fixture.read_backlog(self.root)
        for entry in backlog["tasks"]:
            entry["status"] = "VERIFIED"
            entry["implementation"] = ["README.md"]
        backlog["adaptations"].update(_adaptations())
        fixture.write_backlog(self.root, backlog)
        matrix = json.loads((self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json").read_text())
        for index, row in enumerate(matrix["scenarios"]):
            row.update(test="FixtureSymbols.fixtureScenario", result="PASS",
                       sha=fixture.run(self.root, "git", "rev-parse", "HEAD"))
            if index == 119:
                row.update(status="PENDING", result="NOT_RUN", sha=None)
            else:
                row["status"] = "PASS"
        (self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json").write_text(
            json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        fixture.commit(self.root, "scenarios")
        result = evaluate(self.root)
        self.assertNotEqual(result["code"], 0)
        self.assertGreater(result["counts"]["scenarios_open"], 0)

    def test_ci_evidence_for_another_sha_is_not_completion(self) -> None:
        self._make_complete()
        evidence_path = self.root / "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl"
        records = [json.loads(line) for line in evidence_path.read_text().splitlines() if line]
        for record in records:
            if record["kind"] == "ci":
                record["sha"] = "0" * 40
        evidence_path.write_text("\n".join(json.dumps(record) for record in records) + "\n")
        fixture.commit(self.root, "wrong ci")
        self.assertNotEqual(evaluate(self.root)["code"], 0)

    def test_all_blocked_reports_blocked_not_complete(self) -> None:
        backlog = fixture.read_backlog(self.root)
        for entry in backlog["tasks"]:
            entry["status"] = "BLOCKED_EXTERNAL"
            entry["blocker"] = "EXTERNAL: fixture"
        fixture.write_backlog(self.root, backlog)
        fixture.commit(self.root, "blocked")
        result = evaluate(self.root)
        self.assertEqual(result["code"], 20)
        self.assertEqual(result["verdict"], "BLOCKED")

    def test_false_completion_flags_are_rejected(self) -> None:
        state = fixture.read_state(self.root)
        for name in ("G1_TERMINAL_CONTRACT_VERIFIED", "G2_SEMANTIC_CERTIFICATION_VERIFIED",
                     "G3_TERMINAL_RELEASE_GATE_VERIFIED", "SCI_SOFTWARE_INTEGRATION_COMPLETE",
                     "SCI_INTEGRATION_COMPLETE", "RELEASE_GO", "SCI_R3_COMPLETE"):
            state["flags"][name] = True
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "false 100 percent")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_stale_traceability_is_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        criterion = next(entry for entry in backlog["tasks"] if entry["id"] == "TOUCH-01")
        criterion["status"] = "IN_PROGRESS"
        (self.root / "docs/development/super-cross-integration/SCI_R3_BACKLOG.json").write_text(
            json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        fixture.commit(self.root, "stale matrix")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_release_go_is_not_implied_by_software_completion(self) -> None:
        self._make_complete()
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertTrue(result["computed_flags"]["SCI_SOFTWARE_INTEGRATION_COMPLETE"])
        # Physical certification is pending in the fixture: the historical
        # integration contract is not satisfied and must not be aliased.
        self.assertFalse(result["computed_flags"]["SCI_INTEGRATION_COMPLETE"])
        self.assertFalse(result["computed_flags"]["RELEASE_GO"])

    def _add_physical(self) -> None:
        code_sha = fixture.run(self.root, "git", "rev-parse", "HEAD")
        evidence_path = self.root / "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl"
        records = [json.loads(line) for line in evidence_path.read_text().splitlines() if line]
        records.append({
            "id": "E-PHYS", "task_id": "INF-07", "kind": "physical_certification",
            "sha": code_sha, "command": "fixture device run", "result": "PASS",
            "device": "H20", "created_at": "2026-12-12T00:00:00+00:00",
        })
        fixture.write_evidence(self.root, records)
        fixture.commit(self.root, "physical evidence")

    def test_manual_physical_flag_is_not_certification(self) -> None:
        self._make_complete()
        state = fixture.read_state(self.root)
        state["flags"]["PHYSICAL_CERTIFICATION"] = "PASS"
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "flag only")
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertFalse(result["computed_flags"]["SCI_INTEGRATION_COMPLETE"])
        failed = [c["name"] for c in result["checks"] if not c["ok"]]
        self.assertIn("physical_certification_evidence", failed)

    def test_physical_certification_unlocks_integration_flag(self) -> None:
        self._make_complete()
        state = fixture.read_state(self.root)
        state["flags"]["PHYSICAL_CERTIFICATION"] = "PASS"
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "physical pass")
        self._add_physical()
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertTrue(result["computed_flags"]["SCI_SOFTWARE_INTEGRATION_COMPLETE"])
        self.assertTrue(result["computed_flags"]["SCI_INTEGRATION_COMPLETE"])
        self.assertFalse(result["computed_flags"]["RELEASE_GO"])

    def test_release_evidence_plus_physical_allows_release_go(self) -> None:
        self._make_complete()
        state = fixture.read_state(self.root)
        state["flags"]["PHYSICAL_CERTIFICATION"] = "PASS"
        fixture.write_state(self.root, state)
        self._add_physical()
        code_sha = fixture.run(self.root, "git", "rev-parse", "HEAD")
        evidence_path = self.root / "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl"
        records = [json.loads(line) for line in evidence_path.read_text().splitlines() if line]
        records.append({
            "id": "E-RELEASE", "task_id": "INF-07", "kind": "release_gate", "sha": code_sha,
            "command": "fixture release", "result": "PASS", "licenses": True, "sbom": True,
            "signing": True, "distribution": True,
            "created_at": "2026-12-12T00:00:00+00:00",
        })
        fixture.write_evidence(self.root, records)
        fixture.commit(self.root, "release evidence")
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertTrue(result["computed_flags"]["RELEASE_GO"], result["checks"])

    def test_audit_scenario_needs_independent_audit_evidence(self) -> None:
        self._make_complete()
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        row = matrix["scenarios"][0]
        row["test"] = "AUDIT: fixture review"
        # Bound evidence is a test record, not an independent audit.
        matrix_path.write_text(json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        fixture.commit(self.root, "audit label without audit evidence")
        result = evaluate(self.root)
        self.assertEqual(result["code"], 30, result["checks"])

    def test_unknown_criterion_identity_is_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        target = next(entry for entry in backlog["tasks"] if entry["id"] == "TOUCH-01")
        target["id"] = "TOUCH-99"
        (self.root / "docs/development/super-cross-integration/SCI_R3_BACKLOG.json").write_text(
            json.dumps(backlog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        fixture.commit(self.root, "unknown criterion")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_dependency_cycle_is_rejected(self) -> None:
        backlog = fixture.read_backlog(self.root)
        first = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-01")
        second = next(entry for entry in backlog["tasks"] if entry["id"] == "INF-02")
        first["dependencies"] = ["INF-02"]
        second["dependencies"] = ["INF-01"]
        fixture.write_backlog(self.root, backlog)
        fixture.commit(self.root, "cycle")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_unbound_scenario_pass_is_rejected(self) -> None:
        self._make_complete()
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        matrix["scenarios"][0]["evidence_id"] = "MISSING"
        matrix_path.write_text(json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        fixture.commit(self.root, "unbound scenario")
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertEqual(result["code"], 30)

    def test_shared_evidence_requires_explicit_coverage(self) -> None:
        task = {"id": "CRIT-A", "evidence": ["E-SHARED"]}
        record = {"id": "E-SHARED", "task_id": "CRIT-Z", "covers": ["CRIT-A", "CRIT-B"]}
        self.assertIn(record, gate.evidence_for_task(task, [record]))
        record["covers"] = ["CRIT-B"]
        self.assertNotIn(record, gate.evidence_for_task(task, [record]))

    def test_terminal_phases_do_not_require_circular_complete(self) -> None:
        self._make_complete()
        evidence_path = self.root / "docs/development/super-cross-integration/SCI_R3_EVIDENCE.jsonl"
        records = [json.loads(line) for line in evidence_path.read_text().splitlines() if line]
        without_ci = [record for record in records if record["kind"] != "ci"]
        fixture.write_evidence(self.root, without_ci)
        state = fixture.read_state(self.root)
        for name in ("G1_TERMINAL_CONTRACT_VERIFIED", "G2_SEMANTIC_CERTIFICATION_VERIFIED",
                     "G3_TERMINAL_RELEASE_GATE_VERIFIED", "SCI_SOFTWARE_INTEGRATION_COMPLETE",
                     "SCI_INTEGRATION_COMPLETE", "RELEASE_GO", "SCI_R3_COMPLETE"):
            state["flags"][name] = False
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "no ci evidence")
        ready = evaluate(self.root)
        self.assertEqual(ready["phase"], "READY_FOR_REMOTE_VERIFICATION")
        self.assertNotEqual(ready["code"], 0)

        fixture.write_evidence(self.root, records)
        fixture.commit(self.root, "ci evidence without remote verification")
        pending = evaluate(self.root)
        self.assertEqual(pending["phase"], "REMOTE_CI_PENDING")
        self.assertNotEqual(pending["code"], 0)

    def test_state_head_not_matching_git_is_rejected(self) -> None:
        state = fixture.read_state(self.root)
        state["head"] = "1" * 40
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "bad head")
        self.assertEqual(evaluate(self.root)["code"], 30)

    def test_complete_state_is_accepted(self) -> None:
        self._make_complete()
        original = gate.verify_remote_ci
        gate.verify_remote_ci = lambda root, record, tip: (True, "")
        try:
            result = evaluate(self.root, verify_ci=True)
        finally:
            gate.verify_remote_ci = original
        self.assertEqual(result["verdict"], "COMPLETE", json.dumps(result["checks"], indent=2))
        self.assertEqual(result["code"], 0)

    def _make_complete(self) -> None:
        backlog = fixture.read_backlog(self.root)
        for entry in backlog["tasks"]:
            entry["status"] = "VERIFIED"
            entry["implementation"] = ["README.md"]
        backlog["adaptations"].update(_adaptations())
        fixture.write_backlog(self.root, backlog)
        matrix_path = self.root / "docs/development/super-cross-integration/SCI_R3_ADVERSARIAL_MATRIX.json"
        matrix = json.loads(matrix_path.read_text())
        for row in matrix["scenarios"]:
            row.update(test="FixtureSymbols.fixtureScenario", result="PASS", status="PASS")
        matrix_path.write_text(json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        state = fixture.read_state(self.root)
        state["head"] = fixture.run(self.root, "git", "rev-parse", "HEAD")
        fixture.write_state(self.root, state)
        code_sha = fixture.commit(self.root, "candidate code state")
        matrix = json.loads(matrix_path.read_text())
        for row in matrix["scenarios"]:
            row.update(sha=code_sha, evidence_id="E-SCEN")
        matrix_path.write_text(json.dumps(matrix, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

        evidence = []
        for entry in backlog["tasks"]:
            evidence.append({
                "id": f"E-{entry['id']}", "task_id": entry["id"], "kind": "test",
                "sha": code_sha, "command": f"fixture {entry['id']}", "result": "PASS",
                "exit_code": 0, "paths": ["README.md"], "created_at": "2026-12-12T00:00:00+00:00",
            })
        evidence.append({
            "id": "E-SCEN", "task_id": "INF-05", "kind": "test", "sha": code_sha,
            "command": "fixture scenarios", "result": "PASS", "exit_code": 0,
            "tests": ["FixtureSymbols.fixtureScenario"],
            "created_at": "2026-12-12T00:00:00+00:00",
        })
        evidence.append({
            "id": "E-AUDIT", "task_id": "INF-07", "kind": "independent_audit", "sha": code_sha,
            "command": "independent review", "result": "PASS",
            "created_at": "2026-12-12T00:00:00+00:00",
        })
        evidence.append({
            "id": "E-CI", "task_id": "INF-03", "kind": "ci", "sha": code_sha,
            "run_id": 12345, "command": "gh run watch", "result": "PASS",
            "jobs_total": 9, "jobs_passed": 9,
            "created_at": "2026-12-12T00:00:00+00:00",
        })
        fixture.write_evidence(self.root, evidence)
        state = fixture.read_state(self.root)
        for name, value in {
            "G1_TERMINAL_CONTRACT_VERIFIED": True,
            "G2_SEMANTIC_CERTIFICATION_VERIFIED": True,
            "G3_TERMINAL_RELEASE_GATE_VERIFIED": True,
            "SCI_SOFTWARE_INTEGRATION_COMPLETE": True,
            "SCI_INTEGRATION_COMPLETE": False,
            "RELEASE_GO": False,
            "SCI_R3_COMPLETE": True,
        }.items():
            state["flags"][name] = value
        fixture.write_state(self.root, state)
        fixture.commit(self.root, "evidence")


def _adaptations() -> dict:
    records = []
    for index in range(119):
        records.append({
            "path": f"fixture/adapted/{index}.kt",
            "original_blob": "a" * 40,
            "integrated_blob": "b" * 40,
            "current_blob": "c" * 40,
            "consumer": "fixture",
            "contract": "fixture contract",
            "change": "fixture change",
            "evidence": "fixture evidence",
            "verdict": "SEMANTICALLY_PRESERVED",
        })
    return {"status": "COMPLETE", "ui9_total": 75, "mega_wave_total": 44,
            "shared_deduplicated": 0, "classified": 119, "records": records}


if __name__ == "__main__":
    unittest.main()
