"""Written acceptance scenarios, not executed in K31."""
import unittest
from unittest.mock import patch
from types import SimpleNamespace
import hashlib
import struct
import tempfile
from pathlib import Path
from maip_editor import (encode, sha, safe_url, canonical_id, require_envelope_budget,
                         PACKAGE_MAX, load_predecessor, mutf, pinned_public_key, load_json, predecessor_registry, pinned_registry, write_new)
from release_preflight import audit_keys, kotlin_config


class ReleasePreflightTest(unittest.TestCase):
    def test_output_is_complete_and_never_replaces_existing_entry(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "candidate.maip"
            write_new(target, b"complete")
            self.assertEqual(b"complete", target.read_bytes())
            with self.assertRaises(FileExistsError):
                write_new(target, b"replacement")
            self.assertEqual(b"complete", target.read_bytes())
            dangling = root / "dangling.maip"
            missing = root / "absent.maip"
            dangling.symlink_to(missing)
            with self.assertRaises(FileExistsError):
                write_new(dangling, b"replacement")
            self.assertTrue(dangling.is_symlink())
            self.assertFalse(missing.exists())
            self.assertEqual([], list(root.glob(".atlas-output-*")))

    def test_output_sync_failure_never_publishes_partial_candidate(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            target = root / "candidate.maip"
            with patch("maip_editor.os.fsync", side_effect=OSError("fixture sync failure")):
                with self.assertRaises(OSError):
                    write_new(target, b"candidate")
            self.assertFalse(target.exists())
            self.assertEqual([], list(root.glob(".atlas-output-*")))
            with patch("maip_editor.os.link", side_effect=OSError("fixture link failure")):
                with self.assertRaises(OSError):
                    write_new(target, b"candidate")
            self.assertFalse(target.exists())
            self.assertEqual([], list(root.glob(".atlas-output-*")))

    def test_empty_base_wire_vector(self):
        expected = bytes.fromhex("4d41453100000002000000000000000000000000e25b52b38fa13833991c44e007ae1f943d34ac2ad8cfa0d98a695a926a6a63ff")
        self.assertEqual(expected, encode({"revision": 0, "records": []}, {"fixture"}, {"fixture"}))

    def test_raw_predecessor_requires_exact_independent_pin(self):
        raw = encode({"revision": 1, "records": []}, {"fixture"}, {"fixture"})
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "base.mae"
            path.write_bytes(raw)
            self.assertEqual((1, raw), load_predecessor(None, path, sha(raw), set(), set()))
            for pin in (None, "a" * 64):
                with self.assertRaises(ValueError):
                    load_predecessor(None, path, pin, set(), set())
            with self.assertRaises(ValueError):
                load_predecessor(path, path, sha(raw), set(), set())
            damaged = raw[:-1] + bytes([raw[-1] ^ 1])
            path.write_bytes(damaged)
            with self.assertRaises(ValueError):
                load_predecessor(None, path, sha(damaged), set(), set())
            empty = encode({"revision": 0, "records": []}, {"fixture"}, {"fixture"})
            path.write_bytes(empty)
            with self.assertRaises(ValueError):
                load_predecessor(None, path, sha(empty), set(), set())

    def test_legacy_iri_is_raw_cas_only_and_not_a_new_payload(self):
        source = {"title": "Fixture", "url": "https://example.org/café"}
        record = {"genreId": "fixture", "revision": "r1", "overview": "Synthetic", "source": source,
                  "milestones": [], "scenes": [], "relations": [],
                  "reviews": [{"approvalId": "review-1", "licenseRef": "rights"}]}
        # Construct historical MAE bytes independently, not using current admission.
        body = struct.pack(">IIqI", 0x4D414531, 2, 1, 1) + b"".join(mutf(s) for s in
            ("fixture", "r1", "Synthetic", source["title"], source["url"], "review-1", "rights")) + struct.pack(">III", 0, 0, 0)
        raw = body + hashlib.sha256(body).digest()
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "historical.mae"
            path.write_bytes(raw)
            self.assertEqual((1, raw), load_predecessor(None, path, sha(raw), {"fixture"}, set()))
            with self.assertRaises(ValueError):
                encode({"revision": 2, "records": [record]}, {"fixture"}, set())

    def test_revision_zero_nonempty_rejected(self):
        with self.assertRaises(ValueError):
            encode({"revision": 0, "records": [{}]}, {"fixture"}, {"fixture"})

    def test_current_registry_pin_is_independent_and_validated_before_read(self):
        registry = ({"fixture", "current"}, {"fixture"}, "a" * 64)
        with patch("maip_editor.registry_from", return_value=registry) as read:
            for pin in (None, "0" * 64, "A" * 64):
                with self.assertRaises(ValueError):
                    pinned_registry("current.json", pin)
            read.assert_not_called()
            with self.assertRaises(ValueError):
                pinned_registry("current.json", "b" * 64)
            self.assertIs(registry, pinned_registry("current.json", "a" * 64))

    def test_historical_registry_requires_independent_pin(self):
        current = ({"fixture", "current"}, {"fixture"}, "a" * 64)
        historic = ({"fixture", "retired"}, {"fixture"}, "b" * 64)
        self.assertIs(current, predecessor_registry(None, None, current))
        with patch("maip_editor.registry_from", return_value=historic) as read:
            for path, pin in [("old.json", None), (None, "b" * 64),
                              ("old.json", "0" * 64)]:
                with self.assertRaises(ValueError):
                    predecessor_registry(path, pin, current)
            read.assert_not_called()
            with self.assertRaises(ValueError):
                predecessor_registry("old.json", "a" * 64, current)
            self.assertEqual(historic, predecessor_registry("old.json", "b" * 64, current))

    def test_pinned_exact_audit_subset(self):
        raw = b"clave_grupo_actual,clave_grupo_objetivo\ndarkwave,darkwave\n"
        self.assertEqual(["darkwave"], audit_keys(raw, sha(raw), {"darkwave", "ska"}))
        with self.assertRaises(ValueError):
            audit_keys(raw, "a" * 64, {"darkwave"})
        with self.assertRaises(ValueError):
            audit_keys(raw, sha(raw), {"dark wave"})

    def test_unreconciled_row_rejected(self):
        raw = b"clave_grupo_actual,clave_grupo_objetivo\ndark wave,darkwave\n"
        with self.assertRaises(ValueError):
            audit_keys(raw, sha(raw), {"darkwave"})

    def test_config_pins_registry_not_second_taxonomy(self):
        code = kotlin_config("a" * 64, 3, [("fixture", "00", "b" * 64, 1, 2)]).decode()
        self.assertIn('const val registrySha256 = "' + "a" * 64 + '"', code)
        self.assertIn("fromCanonicalRegistry(taxonomyRevision, canonicalIds)", code)
        self.assertIn("withContext(Dispatchers.Default)", code)

    def test_portable_source_grammar(self):
        accepted = ["https://Example.org/a%20b?x=1&y=2", "https://example.org", "https://example.org/" + "a" * 2028]
        rejected = ["https://-bad.example/a", "https://example..org/a", "https://example.org./a",
                    "https://example.org:443/a", "https://user@example.org/a", "https://127.0.0.1/a",
                    "https://example.org/a%2", "https://example.org/café", "https://example.org/a#x",
                    "https://example.org/a\\b", "https://example.org/a[b]", "https://example.org/" + "a" * 2029]
        for url in accepted:
            self.assertTrue(safe_url(url), url)
        for url in rejected:
            self.assertFalse(safe_url(url), url)

    def test_canonical_identity_shape(self):
        self.assertEqual("fixture-é🎵", canonical_id("fixture-é🎵"))
        for value in [" fixture", "fixture\u00a0", "bad\ud800", "bad\tkey"]:
            with self.assertRaises(ValueError):
                canonical_id(value)

    def test_envelope_limit_includes_header_and_max_signature(self):
        key = "fixture"
        overhead = 8 + 2 + len(key) + 96 + 4 + 4 + 512
        require_envelope_budget(bytes(PACKAGE_MAX - overhead), key)
        with self.assertRaises(ValueError):
            require_envelope_budget(bytes(PACKAGE_MAX - overhead + 1), key)

    def test_nonempty_unicode_wire_vector(self):
        source = {"title": "Fixture", "url": "https://Example.org/a%20b?x=1&y=2"}
        record = {"genreId": "fixture", "revision": "r1", "overview": "Café 🎵", "source": source,
                  "milestones": [{"period": "P", "title": "T", "description": "D", "source": source}],
                  "scenes": [{"place": "Place", "period": "P", "context": "Context", "source": source}],
                  "relations": [{"toGenreId": "pop", "kind": "ASSOCIATED_WITH", "targetDisplayName": "Pop",
                                 "explanation": "Context", "sources": [source]}],
                  "reviews": [{"approvalId": "review-" + str(i), "licenseRef": "rights"} for i in range(4)]}
        data = encode({"revision": 1, "records": [record]}, {"fixture", "pop"}, {"pop"})
        self.assertEqual(407, len(data))
        self.assertEqual("d3c220fc7dbcf2d9e8ccba1e63c6169d935992e0d54cf30967eebfbcb46969f9", sha(data))

    def test_pinned_public_key_consumes_one_snapshot(self):
        pem = b"-----BEGIN PUBLIC KEY-----\nfixture\n-----END PUBLIC KEY-----\n"
        der = b"fixture DER"
        with patch("maip_editor.read_bounded", return_value=pem) as read, \
             patch("maip_editor.subprocess.run", side_effect=[SimpleNamespace(stdout=der),
                 SimpleNamespace(stdout=b"Public-Key: (2048 bit)\n")]) as run:
            self.assertEqual((der, 2048), pinned_public_key("fixture.pem", sha(der)))
            read.assert_called_once_with("fixture.pem", 8192)
            self.assertEqual(pem, run.call_args_list[0].kwargs["input"])
            self.assertEqual(der, run.call_args_list[1].kwargs["input"])
            self.assertNotIn("fixture.pem", run.call_args_list[1].args[0])

    def test_public_pin_mismatch_stops_before_inspection(self):
        pem = b"-----BEGIN PUBLIC KEY-----\nfixture\n-----END PUBLIC KEY-----\n"
        with patch("maip_editor.read_bounded", return_value=pem), \
             patch("maip_editor.subprocess.run", return_value=SimpleNamespace(stdout=b"wrong")) as run:
            with self.assertRaises(ValueError):
                pinned_public_key("fixture.pem", "a" * 64)
            self.assertEqual(1, run.call_count)

    def test_non_finite_json_rejected_at_parser(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "input.json"
            for token in ("NaN", "Infinity", "-Infinity", "1e999", "-1e999"):
                path.write_text('{"value":' + token + '}', encoding="utf-8")
                with self.assertRaises(ValueError):
                    load_json(path)

    def test_csv_unterminated_quote_rejected(self):
        import csv
        raw = b'clave_grupo_actual,clave_grupo_objetivo\n"fixture,fixture\n'
        with self.assertRaises(csv.Error):
            audit_keys(raw, sha(raw), {"fixture"})

    def test_k32_candidate_manifest_is_unique_non_seed_and_tracked_locally(self):
        import json
        candidates = Path(__file__).with_name("candidates")
        manifest = json.loads((candidates / "k32_batch1_manifest.json").read_text(encoding="utf-8"))
        self.assertEqual("ATLAS-CANDIDATE-BATCH-v1", manifest["format"])
        self.assertEqual("CANDIDATES_UNREVIEWED_NOT_FOR_PUBLICATION", manifest["status"])
        seeds = manifest["baselineSeeds"]
        self.assertEqual(19, len(seeds))
        self.assertEqual(19, len(set(seeds)))
        keys = [row["genreId"] for row in manifest["candidates"]]
        self.assertEqual(12, len(keys))
        self.assertEqual(12, len(set(keys)))
        self.assertFalse(set(keys) & set(seeds))
        self.assertEqual(12, sum(row["status"] == "CANDIDATE_DOSSIER_PREPARED_REVIEW_PENDING"
                                 for row in manifest["candidates"]))
        self.assertEqual(0, sum(row["status"] == "CANDIDATE_INCOMPLETE_SOURCE_ACCESS"
                                for row in manifest["candidates"]))
        self.assertEqual(12, manifest["coverage"]["preparedStructurallyCompleteDossiers"])
        self.assertEqual(0, manifest["coverage"]["preparedIncompleteCandidates"])
        # Every prepared dossier is structurally encodable against a synthetic registry of
        # seed + candidate keys; this does not substitute an authentic MARG pin or approval.
        registry = set(seeds) | set(keys)
        approvals = set()
        for row in manifest["candidates"]:
            dossier = candidates / row["dossier"]
            self.assertTrue(dossier.is_file(), row["genreId"])
            self.assertEqual(row["dossierSha256"], sha(dossier.read_bytes()))
            corpus = load_json(dossier)
            self.assertEqual(row["genreId"], corpus["records"][0]["genreId"])
            self.assertEqual(1, corpus["revision"])
            self.assertEqual(len(corpus["records"][0]["reviews"]),
                             1 + len(corpus["records"][0]["milestones"])
                             + len(corpus["records"][0]["scenes"])
                             + len(corpus["records"][0]["relations"]))
            for review in corpus["records"][0]["reviews"]:
                self.assertNotIn(review["approvalId"], approvals)
                approvals.add(review["approvalId"])
            encoded = encode(corpus, registry, set(seeds))
            self.assertGreater(len(encoded), 52)
            self.assertEqual(sha(encoded), sha(bytes(encoded)))
