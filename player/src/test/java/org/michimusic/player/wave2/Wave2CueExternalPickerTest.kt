package org.michimusic.player.wave2

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.michimusic.player.wave2.Wave2CueImportPolicy.DocumentIdentity
import org.michimusic.player.wave2.Wave2CueImportPolicy.ExternalPick
import org.michimusic.player.wave2.Wave2CueImportPolicy.IndexedDocument
import org.michimusic.player.wave2.Wave2CueImportPolicy.AuthorizedDocument

class Wave2CueExternalPickerTest {
    private val text = """FILE "A.flac" WAVE
        TRACK 01 AUDIO
        INDEX 01 00:00:00
        FILE "B.flac" WAVE
        TRACK 02 AUDIO
        INDEX 01 00:00:00""".trimIndent()
    private fun id(s: String) = DocumentIdentity("provider", "root:$s")
    private val cue = ExternalPick("content://provider/document/root%3Aalbum.cue", id("album.cue"), "album.cue")
    private val a = ExternalPick("content://provider/document/root%3AA.flac", id("A.flac"), "A.flac")
    private val b = ExternalPick("content://provider/document/root%3AB.flac", id("B.flac"), "B.flac")
    private fun row(p: ExternalPick, source: String = "saf-1", track: String = p.displayName) =
        IndexedDocument(AuthorizedDocument(p.displayName, track, source,
            "content://provider/tree/root/document/root%3A${p.displayName}", 90_000L), p.identity)
    private val rows = listOf(row(a), row(b))
    private val picks = listOf(cue, a, b)
    private fun resolve(p: List<ExternalPick> = picks, r: List<IndexedDocument> = rows,
        s: String = "saf-1", t: String = text, allowed: (AuthorizedDocument) -> Boolean = { true }) =
        Wave2CueImportPolicy.resolvePickedExternal(t,p,s,r,allowed)
    @Test fun exactProviderIdentityBridgesTreeUri() {
        val result = resolve()!!
        assertEquals(2, result.preview.segments.size)
        assertEquals(rows.first().doc.contentUri, result.preview.documents.getValue("A.flac").contentUri)
        assertEquals(90_000L, result.preview.segments.first().durationMs)
    }
    @Test fun orderingDoesNotChangeProgram() { assertEquals(resolve(), resolve(listOf(b,cue,a))) }
    @Test fun duplicateDocumentAliasRejected() { assertTrue(resolve(picks+a.copy(uri="content://provider/tree/root/document/alias")) == null) }
    @Test fun twoCueFilesRejected() { assertTrue(resolve(picks+cue.copy(uri="content://provider/document/other",identity=id("other"),displayName="other.CUE")) == null) }
    @Test fun missingPhysicalDocumentRejected() { assertTrue(resolve(listOf(cue,a)) == null) }
    @Test fun extraPhysicalDocumentRejected() { val c=b.copy(identity=id("C.flac"),uri="content://provider/document/C",displayName="C.flac"); assertTrue(resolve(picks+c,rows+row(c)) == null) }
    @Test fun ambiguousIndexRowsRejected() { assertTrue(resolve(r=rows+row(a,track="other")) == null) }
    @Test fun foreignLibraryRejected() { assertTrue(resolve(r=listOf(row(a),row(b,"saf-2"))) == null) }
    @Test fun sameBasenameDifferentProviderRejected() { assertTrue(resolve(p=listOf(cue,a.copy(identity=DocumentIdentity("other","root:A.flac")),b)) == null) }
    @Test fun renamedCanonicalDocumentRejected() { assertTrue(resolve(r=listOf(rows[0].copy(doc=rows[0].doc.copy(displayName="renamed.flac")),rows[1])) == null) }
    @Test fun revokedAccessRejectsWholeProgram() { assertTrue(resolve(allowed={ it.trackId!="B.flac" }) == null) }
    @Test fun virtualTrackCannotBePhysicalOwner() { assertTrue(resolve(r=listOf(row(a,track="cue-v1-abc-1"),row(b))) == null) }
    @Test fun malformedFileLabelRejected() { assertTrue(resolve(t=text.replace("A.flac","../A.flac")) == null) }
    @Test fun durationChangeInvalidatesPreviewEquality() { val changed=rows[0].copy(doc=rows[0].doc.copy(durationMs=99_000L)); assertFalse(resolve()==resolve(r=listOf(changed,rows[1]))) }
    @Test fun capAndEmptyOwnerRejected() { assertTrue(resolve(s="") == null); assertTrue(resolve(p=List(66){a}) == null) }
    @Test fun blankOrControlIdentityRejected() { assertTrue(resolve(p=listOf(cue,a.copy(identity=id("\n")),b)) == null) }
}
