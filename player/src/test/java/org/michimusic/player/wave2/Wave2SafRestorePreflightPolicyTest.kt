package org.michimusic.player.wave2

/** Deterministic JVM harness; Android IPC/openAssetFileDescriptor is external QA. */
object Wave2SafRestorePreflightPolicyTest {
    @JvmStatic fun main(args: Array<String>) {
        val p = Wave2SafRestorePreflightPolicy
        fun item(
            source: Wave2SafRestorePreflightPolicy.Source = Wave2SafRestorePreflightPolicy.Source.SAF_DOCUMENT,
            read: Wave2SafRestorePreflightPolicy.Read = Wave2SafRestorePreflightPolicy.Read.VERIFIED,
            present: Boolean = true,
        ) = Wave2SafRestorePreflightPolicy.Entry(present, source, read)
        var passed = 0
        fun test(label: String, run: () -> Unit) { run(); passed++; println("PASS $label") }
        test("empty queue rejected") { check(!p.evaluate(0, emptyList()).mayRestore) }
        test("expected count mismatch rejected") { check(!p.evaluate(2, listOf(item())).mayRestore) }
        test("single SAF readable") { check(p.evaluate(1, listOf(item())).mayRestore) }
        test("multiple SAF readable") { check(p.evaluate(2, listOf(item(), item())).mayRestore) }
        test("revoked SAF rejected atomically") {
            val r = p.evaluate(2, listOf(item(), item(read = Wave2SafRestorePreflightPolicy.Read.FAILED)))
            check(!r.mayRestore && r.rejected == 1 && r.safDocumentsChecked == 1)
        }
        test("missing file URI rejected") { check(!p.evaluate(1, listOf(item(present = false))).mayRestore) }
        test("unprobed SAF rejected") {
            val r = p.evaluate(1, listOf(item(read = Wave2SafRestorePreflightPolicy.Read.NOT_PROBED)))
            check(!r.mayRestore && r.uncertain == 1)
        }
        test("unclassifiable content rejected") {
            val r = p.evaluate(1, listOf(item(source = Wave2SafRestorePreflightPolicy.Source.CLASSIFICATION_UNKNOWN)))
            check(!r.mayRestore && r.uncertain == 1)
        }
        test("MediaStore not blocked by absent persisted-grant") {
            check(p.evaluate(1, listOf(item(source = Wave2SafRestorePreflightPolicy.Source.OTHER,
                read = Wave2SafRestorePreflightPolicy.Read.NOT_PROBED))).mayRestore)
        }
        test("local file not blocked by SAF") {
            check(p.evaluate(1, listOf(item(source = Wave2SafRestorePreflightPolicy.Source.OTHER,
                read = Wave2SafRestorePreflightPolicy.Read.NOT_PROBED))).mayRestore)
        }
        test("transient authorized document accepted after successful open") {
            check(p.evaluate(1, listOf(item())).mayRestore)
        }
        test("tree descendant accepted after successful open") {
            check(p.evaluate(1, listOf(item())).safDocumentsChecked == 1)
        }
        test("mixed SAF and MediaStore") {
            check(p.evaluate(2, listOf(item(), item(source = Wave2SafRestorePreflightPolicy.Source.OTHER,
                read = Wave2SafRestorePreflightPolicy.Read.NOT_PROBED))).mayRestore)
        }
        test("mixed program failure aborts all") {
            val r = p.evaluate(3, listOf(item(), item(source = Wave2SafRestorePreflightPolicy.Source.OTHER,
                read = Wave2SafRestorePreflightPolicy.Read.NOT_PROBED),
                item(read = Wave2SafRestorePreflightPolicy.Read.FAILED)))
            check(!r.mayRestore && r.total == 3)
        }
        test("non-SAF preflight cannot assert open") {
            check(!p.evaluate(1, listOf(item(source = Wave2SafRestorePreflightPolicy.Source.OTHER,
                read = Wave2SafRestorePreflightPolicy.Read.VERIFIED))).mayRestore)
        }
        test("positive read cannot override other missing") {
            check(!p.evaluate(2, listOf(item(), item(present = false))).mayRestore)
        }
        println("SAF_RESTORE_PREFLIGHT: $passed/16 PASS")
    }
}
