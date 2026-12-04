package org.michimusic.player.wave2

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/** Explicitly saved CUE definition, never a queue, permission or autoplay token.
 * The stored paths are canonical indexed tree URIs, not picker grants. The CUE
 * text is a user-selected snapshot; reopening never needs the temporary CUE URI.
 */
object Wave2SavedCueProgram {
    const val MAX_BYTES = 1_500_000
    data class FileStamp(val document: Wave2CueImportPolicy.AuthorizedDocument,
        val identity: Wave2CueImportPolicy.DocumentIdentity, val treeId: String,
        val size: Long, val modifiedMs: Long)
    data class Definition(val cueText: String, val files: List<FileStamp>)

    fun validate(value: Definition): Wave2CueImportPolicy.ExternalPreview? {
        if (value.files.size !in 1..64 || value.files.any { f ->
                !f.identity.valid() || f.treeId.length !in 1..4096 || f.treeId.any(Char::isISOControl) ||
                    f.size <= 0 || f.modifiedMs <= 0 || f.document.trackId.length !in 1..4096 ||
                    f.document.trackId.startsWith("cue-v1-") || f.document.sourceId.length !in 1..4096 ||
                    f.document.contentUri.length !in 1..8192 || f.document.displayName.length !in 1..512 ||
                    runCatching { java.net.URI(f.document.contentUri).authority }.getOrNull() != f.identity.authority
            } || value.files.map { it.identity }.distinct().size != value.files.size ||
            value.files.map { it.identity.authority to it.treeId }.distinct().size != 1) return null
        return Wave2CueImportPolicy.previewExternal(value.cueText, value.files.map { it.document }) { true }
    }
    /** Every current stamp must equal its stored counterpart. No partial import. */
    fun revalidate(value: Definition, current: List<FileStamp>, expectedSource: String,
        expectedAuthority: String, expectedTree: String): Wave2CueImportPolicy.ExternalPreview? {
        if (expectedSource.isBlank() || current.size != value.files.size ||
            current.toSet() != value.files.toSet() || current.any {
                it.document.sourceId != expectedSource || it.identity.authority != expectedAuthority || it.treeId != expectedTree
            }) return null
        return validate(value)
    }
    private fun DataOutputStream.field(s: String, max: Int) {
        val bytes = s.toByteArray(Charsets.UTF_8); require(bytes.size in 1..max)
        writeInt(bytes.size); write(bytes)
    }
    private fun DataInputStream.field(max: Int): String {
        val n = readInt(); require(n in 1..max && n <= available())
        val b = ByteArray(n); readFully(b)
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
    }
    fun encode(value: Definition): ByteArray? = runCatching {
        require(validate(value) != null)
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(0x43554531); out.field(value.cueText, Wave2CueImportPolicy.MAX_CUE_BYTES)
            out.writeInt(value.files.size)
            for (f in value.files.sortedBy { it.document.displayName }) {
                val d = f.document
                out.field(d.displayName, 2048); out.field(d.trackId, 16384); out.field(d.sourceId, 16384)
                out.field(d.contentUri, 32768); out.writeLong(d.durationMs)
                out.field(f.identity.authority, 1024); out.field(f.identity.documentId, 16384)
                out.field(f.treeId, 16384); out.writeLong(f.size); out.writeLong(f.modifiedMs)
                require(buffer.size() <= MAX_BYTES - 32)
            }
        }
        val bytes = buffer.toByteArray(); bytes + MessageDigest.getInstance("SHA-256").digest(bytes)
    }.getOrNull()
    fun decode(bytes: ByteArray): Definition? = runCatching {
        require(bytes.size in 48..MAX_BYTES)
        val body = bytes.copyOf(bytes.size - 32)
        require(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(body), bytes.copyOfRange(body.size, bytes.size)))
        DataInputStream(ByteArrayInputStream(body)).use { input ->
            require(input.readInt() == 0x43554531)
            val text = input.field(Wave2CueImportPolicy.MAX_CUE_BYTES)
            val count = input.readInt(); require(count in 1..64)
            val files = List(count) {
                val doc = Wave2CueImportPolicy.AuthorizedDocument(input.field(2048), input.field(16384),
                    input.field(16384), input.field(32768), input.readLong())
                FileStamp(doc, Wave2CueImportPolicy.DocumentIdentity(input.field(1024), input.field(16384)),
                    input.field(16384), input.readLong(), input.readLong())
            }
            require(input.available() == 0)
            Definition(text, files).also { require(validate(it) != null) }
        }
    }.getOrNull()
}
