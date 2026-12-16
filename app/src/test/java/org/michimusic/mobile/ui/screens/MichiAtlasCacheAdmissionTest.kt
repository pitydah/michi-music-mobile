package org.michimusic.mobile.ui.screens

import org.junit.Assert.*
import org.junit.Test

class MichiAtlasCacheAdmissionTest {
    @Test fun reservesTemporaryBytesAndEvictsOldestFirst() {
        val rows = listOf(AtlasCacheEntry("old", 5, 1, true),
            AtlasCacheEntry("new", 4, 2, true), AtlasCacheEntry("protected", 2, 0, false))
        assertEquals(listOf("old"), atlasCacheEvictionPlan(rows, 10, 4, 3, 1))
    }
    @Test fun refusesWhenProtectedBytesPreventAdmission() {
        assertNull(atlasCacheEvictionPlan(listOf(AtlasCacheEntry("unknown", 9, 0, false)), 10, 2, 2, 1))
    }
    @Test fun reservesCountAndRejectsDuplicateNames() {
        val rows = listOf(AtlasCacheEntry("a", 1, 0, true), AtlasCacheEntry("b", 1, 0, true))
        assertEquals(listOf("a"), atlasCacheEvictionPlan(rows, 10, 2, 1, 1))
        assertNull(atlasCacheEvictionPlan(listOf(rows[0], rows[0]), 10, 4, 0, 0))
    }
    @Test fun rejectsOverflowAndInvalidReservations() {
        assertNull(atlasCacheEvictionPlan(listOf(AtlasCacheEntry("a", Long.MAX_VALUE, 0, false),
            AtlasCacheEntry("b", 1, 0, false)), Long.MAX_VALUE, 2, 0, 0))
        assertNull(atlasCacheEvictionPlan(emptyList(), 10, 1, 11, 0))
    }
    @Test fun noEvictionNeededAtExactQuota() {
        val rows = listOf(AtlasCacheEntry("protected", 7, 0, false))
        assertEquals(emptyList<String>(), atlasCacheEvictionPlan(rows, 10, 2, 3, 1))
    }

    @Test fun symlinkBlocksAdmissionWithoutDeletingTarget() {
        val root = java.nio.file.Files.createTempDirectory("atlas-admission-fixture").toFile()
        try {
            val dir = java.io.File(root, "cache").apply { mkdir() }
            val outside = java.io.File(root, "outside").apply { writeText("fixture") }
            val link = java.io.File(dir, "owned.webp")
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
            assertFalse(atlasAdmitCacheWrite(dir, 100, 4, 1, 1, null) { true })
            assertTrue(java.nio.file.Files.isSymbolicLink(link.toPath()))
            assertEquals("fixture", outside.readText())
            java.nio.file.Files.delete(link.toPath())
        } finally { root.deleteRecursively() }
    }
    @Test fun symlinkDirectoryCannotAdmitOrEvictFiles() {
        val root = java.nio.file.Files.createTempDirectory("atlas-root-fixture").toFile()
        try {
            val real = java.io.File(root, "outside").apply { mkdir() }
            val owned = java.io.File(real, "owned.bin").apply { writeText("fixture") }
            val link = java.io.File(root, "atlas")
            java.nio.file.Files.createSymbolicLink(link.toPath(), real.toPath())
            try {
                assertFalse(atlasPrivateDirectoryIsSafe(link))
                assertFalse(atlasAdmitCacheWrite(link, 8, 2, 8, 1, null) { true })
                assertEquals("fixture", owned.readText())
            } finally { java.nio.file.Files.delete(link.toPath()) }
        } finally { root.deleteRecursively() }
    }


    @Test fun documentaryMembershipPruningIsBoundedAndCanonical() {
        val names = atlasKnowledgePruneNames("library", setOf("pop", " pop", "bad\n"))
        assertEquals(setOf(atlasKnowledgeFileName("library", "pop")), names)
        assertEquals(emptySet<String>(), atlasKnowledgePruneNames("library", emptySet()))
        assertNull(atlasKnowledgePruneNames("library", (0..1024).map { "fixture-$it" }.toSet()))
        assertTrue(runCatching { atlasKnowledgePruneNames("library", setOf("pop")) {
            throw kotlinx.coroutines.CancellationException("fixture")
        } }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun cacheMembershipDoesNotAuthorizeMalformedGenreIds() {
        assertTrue(atlasCacheGenreIsAdmitted("synth-pop", setOf("synth-pop")))
        assertFalse(atlasCacheGenreIsAdmitted("synth-pop", emptySet()))
        for (invalid in listOf("", " pop", "pop\n", "x".repeat(97), 0xD800.toChar().toString())) {
            assertFalse(atlasCacheGenreIsAdmitted(invalid, setOf(invalid)))
        }
    }

    @Test fun quotaAdmissionCancellationAfterSnapshotPreventsEviction() {
        val root = java.nio.file.Files.createTempDirectory("atlas-cancel-quota").toFile()
        try {
            val owned = java.io.File(root, "owned.bin").apply { writeText("fixture") }
            var observed = false
            val failure = runCatching {
                atlasAdmitCacheWrite(root, 7, 1, 7, 1, null,
                    { if (observed) throw kotlinx.coroutines.CancellationException("fixture") }) {
                    observed = true
                    true
                }
            }.exceptionOrNull()
            assertTrue(failure is kotlinx.coroutines.CancellationException)
            assertEquals("fixture", owned.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun directorySafetyScanHonorsCancellationWithoutDeletingChildren() {
        val dir = java.nio.file.Files.createTempDirectory("atlas-scan-cancel").toFile()
        try {
            repeat(8) { java.io.File(dir, "fixture-$it").writeText("test") }
            var checks = 0
            assertTrue(runCatching { atlasPrivateDirectoryIsSafe(dir) {
                if (++checks == 4) throw kotlinx.coroutines.CancellationException("fixture")
            } }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertEquals(8, dir.listFiles()?.size)
        } finally { dir.deleteRecursively() }
    }

}
