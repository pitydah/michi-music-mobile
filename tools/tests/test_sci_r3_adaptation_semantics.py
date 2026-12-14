"""Tests for the SCC-R3 per-file semantic reconciliation of adaptations.

INF-06 requires a contract, a reachable consumer and an executed assertion for
every adapted file, without terminal sampling.  These tests pin the parser, the
reachability walk, the fail-closed verdicts and the JUnit index.
"""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import sci_r3_adaptation_semantics as semantics  # noqa: E402


def write(root: Path, rel: str, text: str) -> None:
    target = root / rel
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text, encoding="utf-8")


def kotlin_tree(root: Path) -> None:
    write(root, "app/src/main/java/org/michimusic/mobile/MichiApp.kt", """
package org.michimusic.mobile

class MichiApp : android.app.Application() {
    fun boot() = PlaybackAuthority()
}
""")
    write(root, "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt", """
package org.michimusic.mobile

internal class PlaybackAuthority {
    fun admit(): Boolean = true
}
""")
    write(root, "app/src/test/java/org/michimusic/mobile/PlaybackAuthorityTest.kt", """
package org.michimusic.mobile

class PlaybackAuthorityTest {
    @Test fun admissionIsBounded() { assert(PlaybackAuthority().admit()) }
}
""")


class DeclarationParsingTest(unittest.TestCase):
    def test_top_level_public_and_internal_only(self) -> None:
        text = """
package x

import y.Z

private class Hidden
internal object Ledger {
    fun evaluate(): Int = 1
}
data class Sample(val id: String)
@Composable
fun Visible(foo: Int) = Unit
class Outer { class Nested }
fun <T> generic(value: T): T = value
val topLevel = 1
"""
        names = [name for _, name in semantics.parse_declarations(text)]
        self.assertEqual(names, ["Ledger", "Sample", "Visible", "Outer", "generic", "topLevel"])

    def test_test_methods_handle_inline_and_multiline_annotations(self) -> None:
        text = """
class T {
    @Test fun inlineCase() {}
    @Test
    fun multilineCase() {}
    @Test
    @Suppress("unused")
    fun annotatedCase() {}
    fun helper() {}
}
"""
        self.assertEqual(semantics.parse_test_methods(text),
                         ["inlineCase", "multilineCase", "annotatedCase"])

    def test_comments_are_not_declarations(self) -> None:
        text = """
// class Ghost
/* fun ghost() {} */
class Real
"""
        self.assertEqual([name for _, name in semantics.parse_declarations(text)], ["Real"])


class ReachabilityTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        kotlin_tree(self.root)
        self.index = semantics.SourceIndex(self.root)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_entry_point_detected(self) -> None:
        self.assertIn("app/src/main/java/org/michimusic/mobile/MichiApp.kt", self.index.entries)

    def test_consumer_chain_walks_to_entry(self) -> None:
        chain = self.index.consumer_chain(
            "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt")
        self.assertEqual(chain, [
            "app/src/main/java/org/michimusic/mobile/MichiApp.kt",
            "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt",
        ])

    def test_assertion_chain_finds_direct_test(self) -> None:
        assertion = self.index.assertion_chain(
            "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt")
        self.assertIsNotNone(assertion)
        self.assertEqual(assertion["depth"], 1)
        self.assertFalse(assertion["instrumented"])
        self.assertEqual(assertion["files"],
                         ["app/src/test/java/org/michimusic/mobile/PlaybackAuthorityTest.kt"])

    def test_orphan_file_has_no_chain_and_no_assertion(self) -> None:
        write(self.root, "app/src/main/java/org/michimusic/mobile/Orphan.kt", """
package org.michimusic.mobile

internal object OrphanLedger { fun evaluate(): Int = 0 }
""")
        index = semantics.SourceIndex(self.root)
        self.assertIsNone(index.consumer_chain(
            "app/src/main/java/org/michimusic/mobile/Orphan.kt"))
        self.assertIsNone(index.assertion_chain(
            "app/src/main/java/org/michimusic/mobile/Orphan.kt"))

    def test_membership_denominator_is_not_reduced(self) -> None:
        records = [
            {"path": "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt",
             "membership": "UI9", "original_blob": "a", "integrated_blob": "b",
             "current_blob": "c", "verdict": "SEMANTICALLY_PRESERVED", "change": "x"},
            {"path": "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt",
             "membership": "MEGA_WAVE", "original_blob": "a", "integrated_blob": "b",
             "current_blob": "c", "verdict": "SEMANTICALLY_PRESERVED", "change": "x"},
        ]
        outcome = semantics.reconcile(self.root, records, {"tests": {}, "tasks": {}, "roots": []})
        self.assertEqual([record["membership"] for record in outcome.records],
                         ["MEGA_WAVE", "UI9"])
        self.assertEqual(len(outcome.records), 2)


class VerdictTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        kotlin_tree(self.root)
        self.records = [{
            "path": "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt",
            "membership": "UI9",
            "original_blob": "a", "integrated_blob": "b", "current_blob": "c",
            "verdict": "SEMANTICALLY_PRESERVED", "change": "x",
        }]

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_unexecuted_assertion_stays_unresolved(self) -> None:
        outcome = semantics.reconcile(
            self.root, self.records, {"tests": {}, "tasks": {}, "roots": []})
        self.assertTrue(outcome.unresolved)
        self.assertEqual(outcome.records[0]["verdict"], "DISCONNECTED_IMPLEMENTATION")
        self.assertIn("no ejecutadas", outcome.records[0]["assertion"])

    def test_executed_assertion_verifies(self) -> None:
        executed = {"tests": {"PlaybackAuthorityTest.admissionIsBounded": "PASS"},
                    "tasks": {"app:testNormalDebugUnitTest": {"tests": 1, "failures": 0,
                                                              "errors": 0}},
                    "roots": ["app/build/test-results/testNormalDebugUnitTest"]}
        outcome = semantics.reconcile(self.root, self.records, executed)
        self.assertFalse(outcome.unresolved)
        self.assertEqual(outcome.records[0]["verdict"], "SEMANTICALLY_PRESERVED")
        self.assertEqual(outcome.records[0]["consumer_kind"], "PRODUCTION")

    def test_failed_assertion_is_not_verified(self) -> None:
        executed = {"tests": {"PlaybackAuthorityTest.admissionIsBounded": "FAIL"},
                    "tasks": {}, "roots": []}
        outcome = semantics.reconcile(self.root, self.records, executed)
        self.assertTrue(outcome.unresolved)
        self.assertEqual(outcome.records[0]["verdict"], "DISCONNECTED_IMPLEMENTATION")

    def test_declared_replacement_must_resolve(self) -> None:
        write(self.root, "app/src/main/java/org/michimusic/mobile/Orphan.kt", """
package org.michimusic.mobile

internal object OrphanLedger { fun evaluate(): Int = 0 }
""")
        records = [{
            "path": "app/src/main/java/org/michimusic/mobile/Orphan.kt",
            "membership": "MEGA_WAVE",
            "original_blob": "a", "integrated_blob": "b", "current_blob": "c",
            "verdict": "SEMANTICALLY_PRESERVED", "change": "x",
        }]
        executed = {"tests": {"PlaybackAuthorityTest.admissionIsBounded": "PASS"},
                    "tasks": {}, "roots": []}
        missing = {"app/src/main/java/org/michimusic/mobile/Orphan.kt": {
            "replacement": "app/src/main/java/org/michimusic/mobile/Absent.kt",
            "symbols": ["Nope"], "rationale": "test"}}
        outcome = semantics.reconcile(self.root, records, executed, missing)
        self.assertTrue(outcome.unresolved)
        self.assertEqual(outcome.records[0]["verdict"], "UNVERIFIED")

        real = {"app/src/main/java/org/michimusic/mobile/Orphan.kt": {
            "replacement": "app/src/main/java/org/michimusic/mobile/PlaybackAuthority.kt",
            "symbols": ["PlaybackAuthority"], "rationale": "superseded"}}
        outcome = semantics.reconcile(self.root, records, executed, real)
        self.assertFalse(outcome.unresolved)
        self.assertEqual(outcome.records[0]["verdict"], "INTENTIONAL_REPLACEMENT")


class JunitAndDocumentTest(unittest.TestCase):
    def test_parse_junit_reads_results_and_task_names(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            xml = root / "app/build/test-results/testNormalDebugUnitTest/TEST-a.B.xml"
            xml.parent.mkdir(parents=True)
            xml.write_text(
                '<testsuite name="a.B" tests="2" failures="1">'
                '<testcase classname="a.B" name="ok"/>'
                '<testcase classname="a.B" name="bad"><failure message="x"/></testcase>'
                "</testsuite>", encoding="utf-8")
            index = semantics.parse_junit(root)
            self.assertEqual(index["tests"], {"a.B.ok": "PASS", "a.B.bad": "FAIL"})
            self.assertEqual(index["tasks"]["app:testNormalDebugUnitTest"],
                             {"tests": 2, "failures": 1, "errors": 0})

    def test_document_integrity_flags_missing_and_present_paths(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, "docs/present.md", "# present\n")
            write(root, "POLICY.md",
                  "see `docs/present.md` and `docs/missing.md`; ignore `build/out.tsv`\n")
            integrity = semantics.document_integrity(root, "POLICY.md")
            self.assertIn("docs/present.md", integrity["checked"])
            self.assertEqual(integrity["missing"], ["docs/missing.md"])


if __name__ == "__main__":
    unittest.main()
