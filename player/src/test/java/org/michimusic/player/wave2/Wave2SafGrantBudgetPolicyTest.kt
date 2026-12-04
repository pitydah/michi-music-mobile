package org.michimusic.player.wave2

/** Isolated JVM tests; test fixture intentionally avoids Android SDK or device claims. */
object Wave2SafGrantBudgetPolicyTest {
    @JvmStatic fun main(args: Array<String>) {
        var passed = 0
        fun case(name: String, test: () -> Unit) {
            test(); passed++
            println("PASS " + name)
        }
        fun grant(id: Int, kind: Wave2SafGrantBudgetPolicy.Kind = Wave2SafGrantBudgetPolicy.Kind.TREE,
                  read: Boolean = true, write: Boolean = false) =
            Wave2SafGrantBudgetPolicy.Grant("content://provider/$id", kind, read, write)
        val p = Wave2SafGrantBudgetPolicy
        case("empty") { check(p.audit(emptyList(), 512).availableSlots == 512) }
        case("api29-budget") { check(p.capacityForApi(29) == 128) }
        case("api30-budget") { check(p.capacityForApi(30) == 512) }
        case("legacy-80-percent") { check(p.audit((0 until 103).map(::grant), 128).approachingLimit) }
        case("legacy-below-warning") { check(!p.audit((0 until 102).map(::grant), 128).approachingLimit) }
        case("modern-80-percent") { check(p.audit((0 until 410).map(::grant), 512).approachingLimit) }
        case("modern-below-warning") { check(!p.audit((0 until 409).map(::grant), 512).approachingLimit) }
        case("capacity-full-not-over") {
            val a = p.audit((0 until 512).map(::grant), 512)
            check(a.availableSlots == 0 && !a.overLimit)
        }
        case("defensive-overlimit") {
            val a = p.audit((0 until 513).map(::grant), 512)
            check(a.overLimit && a.availableSlots == 0)
        }
        case("document-grant-legitimate") {
            val g = grant(1, Wave2SafGrantBudgetPolicy.Kind.DOCUMENT)
            check(p.hasExactPersistedRead(listOf(g), g.uri))
            check(p.audit(listOf(g), 512).documentGrants == 1)
        }
        case("write-only-is-not-read") {
            val g = grant(1, Wave2SafGrantBudgetPolicy.Kind.DOCUMENT, read = false, write = true)
            check(!p.hasExactPersistedRead(listOf(g), g.uri))
        }
        case("uri-prefix-not-authorization") {
            check(!p.hasExactPersistedRead(listOf(grant(1)), "content://provider/1/other"))
        }
        case("unknown-not-equivalent-to-denial") {
            check(!p.hasExactPersistedRead(emptyList(), "content://provider/document/2"))
        }
        case("duplicates-reported-not-hidden") {
            check(p.audit(listOf(grant(1), grant(1)), 512).duplicateUris == 1)
        }
        case("no-auto-pruning") {
            check(p.removalCandidates(listOf(grant(1), grant(2, Wave2SafGrantBudgetPolicy.Kind.DOCUMENT))).isEmpty())
        }
        case("invalid-capacity") {
            check(runCatching { p.audit(emptyList(), 0) }.isFailure)
        }
        println("SAF_GRANT_POLICY: $passed/16 PASS")
    }
}
