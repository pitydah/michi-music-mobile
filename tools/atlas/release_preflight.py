#!/usr/bin/env python3
"""K31: offline release-input reconciliation; not a signature or release approval.
Consumes an authoritative MARG export and an independently pinned audit CSV.
Produces a Kotlin public-pin configuration only after structural checks. No private keys.
"""
import argparse
import csv
import io
import re
from pathlib import Path
from maip_editor import (MAX, KEY_ID, array, canonical_json, digest_text, encode,
                         fields, load_json, load_predecessor, read_bounded, pinned_registry, require, require_envelope_budget, sha,
                         pinned_public_key, predecessor_registry, text, write_new)


def audit_keys(raw, expected_sha, registry):
    require(sha(raw) == digest_text(expected_sha), "audit CSV digest mismatch")
    # The export must preserve exact resolved keys, not recalculate aliases.
    reader = csv.DictReader(io.StringIO(raw.decode("utf-8-sig"), newline=""), strict=True)
    columns = reader.fieldnames or []
    require(len(columns) == len(set(columns)) and "clave_grupo_objetivo" in columns
            and "clave_grupo_actual" in columns, "unexpected audit CSV schema")
    seen = set()
    count = 0
    for row in reader:
        count += 1
        require(count <= 4096 and None not in row and all(v is not None for v in row.values()), "malformed audit row")
        key = text(row["clave_grupo_objetivo"], 96)
        require(key == key.strip() and key == row["clave_grupo_actual"], "unreconciled audit identity")
        seen.add(key)
    require(seen and seen <= registry, "audit identities absent from current MARG")
    return sorted(seen)


def public_pins(config):
    fields(config, "policyVersion", "pins")
    version = config["policyVersion"]
    require(type(version) is int and 0 < version < 2**63, "invalid policy version")
    pins = array(config["pins"], 16)
    require(pins, "first production package requires an active signer")
    result, ids, hashes = [], set(), set()
    for pin in pins:
        fields(pin, "keyId", "publicPemPath", "spkiSha256", "firstRevision", "lastRevision")
        key_id = text(pin["keyId"], 96)
        digest = digest_text(pin["spkiSha256"])
        first, last = pin["firstRevision"], pin["lastRevision"]
        require(KEY_ID.fullmatch(key_id) and key_id not in ids and digest not in hashes, "duplicate or invalid pin")
        require(type(first) is int and type(last) is int and 0 < first <= last < 2**63, "invalid revision window")
        der, _ = pinned_public_key(pin["publicPemPath"], digest)
        ids.add(key_id); hashes.add(digest)
        result.append((key_id, der.hex(), digest, first, last))
    return version, sorted(result)


def kotlin_config(registry_sha, version, pins):
    # All interpolated strings are strictly ASCII identifiers/hex. No registry copy.
    rows = ",\n".join(f'        AtlasReleasePublicPin("{kid}", "{der}", "{digest}", {first}L, {last}L)'
                       for kid, der, digest, first, last in pins)
    return ("package org.michimusic.mobile.ui.screens\n\n"
            "import kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.withContext\n\n"
            "// Generated from operator-pinned public inputs. Never place private keys here.\n"
            "internal object AtlasGeneratedReleaseConfig {\n"
            f'    const val registrySha256 = "{registry_sha}"\n'
            f"    const val policyVersion = {version}L\n"
            "    private val pins = listOf(\n" + rows + "\n    )\n"
            "    suspend fun create(taxonomyRevision: String, canonicalIds: List<String>): AtlasEditorialReleaseAuthority? =\n"
            "        withContext(Dispatchers.Default) {\n"
            "            val registry = AtlasGenreRegistrySnapshot.fromCanonicalRegistry(taxonomyRevision, canonicalIds)\n"
            "                ?: return@withContext null\n"
            "            AtlasEditorialReleaseAuthority.create(registry, registrySha256, policyVersion, pins)\n"
            "        }\n}\n").encode("utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("registry", "expected-registry-sha256", "audit-csv", "expected-csv-sha256", "source-commit",
                 "next", "pins", "signer-id", "output-kotlin", "output-report"):
        parser.add_argument("--" + name, required=True)
    bases = parser.add_mutually_exclusive_group(required=True)
    bases.add_argument("--base")
    bases.add_argument("--base-mae")
    parser.add_argument("--expected-base-sha256")
    parser.add_argument("--previous-policy-version", type=int,
                        help="observed policy floor version; required for raw-MAE migration")
    parser.add_argument("--base-registry")
    parser.add_argument("--expected-base-registry-sha256", help="independent canonical MARG digest; required with --base-registry")
    args = parser.parse_args()
    require(re.fullmatch(r"[0-9a-f]{40}", args.source_commit), "exact source commit required")
    registry, seeds, registry_sha = pinned_registry(args.registry, args.expected_registry_sha256)
    audited = audit_keys(read_bounded(args.audit_csv, 8 * MAX), args.expected_csv_sha256, registry)
    nxt = load_json(args.next)
    require(args.base_mae is None or args.base_registry is not None, "raw MAE recovery requires explicit historical MARG")
    old_registry, old_seeds, old_sha = predecessor_registry(
        args.base_registry, args.expected_base_registry_sha256, (registry, seeds, registry_sha))
    base_revision, base_bytes = load_predecessor(args.base, args.base_mae, args.expected_base_sha256, old_registry, old_seeds)
    payload = encode(nxt, registry, seeds)
    require(nxt["revision"] == base_revision + 1, "not the immediate successor")
    require_envelope_budget(payload, args.signer_id)
    version, pins = public_pins(load_json(args.pins))
    require(args.base_mae is None or args.previous_policy_version is not None,
            "raw predecessor migration requires the observed policy version")
    require(args.previous_policy_version is None or 0 < args.previous_policy_version < version,
            "K37 validation policy must advance the observed policy floor")
    require(any(kid == args.signer_id and first <= nxt["revision"] <= last for kid, _, _, first, last in pins),
            "requested signer is not authorized for the successor revision")
    code = kotlin_config(registry_sha, version, pins)
    report = {"format": "ATLAS-RELEASE-PREFLIGHT-v1", "status": "INPUTS_RECONCILED_NOT_RELEASE_GO",
              "sourceCommitDeclaredByOperator": args.source_commit, "registrySha256": registry_sha,
              "auditCsvSha256": args.expected_csv_sha256, "auditedUniqueIdentities": len(audited),
              "registryIdentities": len(registry), "registryIdentitiesOutsideAudit": sorted(registry - set(audited)),
              "seedCount": len(seeds), "baseRegistrySha256": old_sha, "baseSha256": sha(base_bytes),
              "payloadSha256": sha(payload), "baseRevision": base_revision, "nextRevision": nxt["revision"],
              "baseInput": "raw-mae-cas-only" if args.base_mae else "json",
              "policyVersion": version, "previousPolicyVersionDeclaredByOperator": args.previous_policy_version,
              "signerId": args.signer_id, "publicPinHashes": [p[2] for p in pins],
              "generatedKotlinSha256": sha(code), "requires": ["verify source commit and complete registry independently",
              "editorial approval", "operator signature", "Android integration and certification"]}
    # Avoid accidental overwrite, even across the two output arguments. Report is written last.
    # Resolve only for alias comparison, never to choose the write target.
    # A dangling output symlink is an existing entry and must not be followed.
    paths = [Path(args.output_kotlin).absolute(), Path(args.output_report).absolute()]
    require(paths[0].resolve() != paths[1].resolve() and
            not any(p.exists() or p.is_symlink() for p in paths), "outputs must be distinct and new")
    write_new(paths[0], code)
    write_new(paths[1], canonical_json(report) + b"\n")


if __name__ == "__main__":
    main()
