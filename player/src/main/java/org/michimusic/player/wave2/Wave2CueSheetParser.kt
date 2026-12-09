package org.michimusic.player.wave2

/**
 * Strict metadata-only CUE parser for single/multi-file PCM index definitions.
 * No file IO, URI resolving or library mutation. CUE frames are CD time units
 * (75 per second); they are not PCM audio frames and may not be rounded to samples.
 */
object Wave2CueSheetParser {
    data class CueTrack(
        val number: Int,
        val sourceFile: String,
        val title: String?,
        val performer: String?,
        val index01Frames: Long,
        val index00Frames: Long? = null,
    )
    data class Result(val tracks: List<CueTrack>, val albumTitle: String?, val albumPerformer: String?)
    class CueFormatException(message: String) : IllegalArgumentException(message)

    fun parse(source: String): Result {
        if (source.length > 256_000) error("CUE payload too large")
        val tracks = mutableListOf<CueTrack>()
        var currentFile: String? = null
        var albumTitle: String? = null
        var albumPerformer: String? = null
        var number: Int? = null
        var title: String? = null
        var performer: String? = null
        var index00: Long? = null
        var index01: Long? = null
        var previousNumber = 0
        fun commit() {
            val n = number ?: return
            val path = currentFile ?: error("TRACK before FILE")
            val start = index01 ?: error("Missing INDEX 01 for track $n")
            if (index00 != null && index00!! > start) error("INDEX 00 after INDEX 01")
            val previous = tracks.lastOrNull()
            if (previous != null && previous.sourceFile == path && start <= previous.index01Frames)
                error("Non-increasing INDEX 01 in same FILE")
            if (n <= previousNumber || n !in 1..99) error("Invalid track sequence")
            tracks += CueTrack(n, path, title, performer, start, index00)
            previousNumber = n
            title = null; performer = null; index00 = null; index01 = null; number = null
        }
        source.lineSequence().forEachIndexed { lineNo, raw ->
            if (lineNo > 20_000) error("Too many CUE lines")
            val line = raw.trim().trimStart('\uFEFF')
            if (line.isEmpty() || line.startsWith("REM ", true)) return@forEachIndexed
            val command = line.substringBefore(' ').uppercase()
            val argument = line.substringAfter(' ', "").trim()
            when (command) {
                "FILE" -> {
                    commit()
                    val file = quotedOrToken(argument)
                    if (file.isBlank() || file.length > 512 || file.contains('\\') || file.startsWith('/') ||
                        file.contains(':') || file.split('/').any { it == ".." || it == "." || it.isEmpty() })
                        error("Unsafe CUE FILE path")
                    // Parser accepts only basenames/relative paths. SAF resolver must still enforce grants.
                    currentFile = file
                }
                "TRACK" -> {
                    commit()
                    val parts = argument.split(Regex("\\s+"))
                    val n = parts.firstOrNull()?.toIntOrNull() ?: error("Invalid TRACK number")
                    if (parts.size != 2 || parts[1].uppercase() != "AUDIO") error("Only AUDIO tracks supported")
                    if (currentFile == null) error("TRACK before FILE")
                    number = n
                }
                "TITLE" -> if (number == null) albumTitle = quotedOrToken(argument) else title = quotedOrToken(argument)
                "PERFORMER" -> if (number == null) albumPerformer = quotedOrToken(argument) else performer = quotedOrToken(argument)
                "INDEX" -> {
                    if (number == null) error("INDEX without TRACK")
                    val fields = argument.split(Regex("\\s+"))
                    if (fields.size != 2) error("Malformed INDEX")
                    val position = parseTimestamp(fields[1])
                    when (fields[0]) {
                        "00" -> if (index00 != null || index01 != null) error("Duplicate/late INDEX 00") else index00 = position
                        "01" -> if (index01 != null) error("Duplicate INDEX 01") else index01 = position
                        else -> { /* INDEX 02+ ignored until advanced CUE support. */ }
                    }
                }
                "CATALOG", "ISRC", "FLAGS", "PREGAP", "POSTGAP", "CDTEXTFILE" -> Unit
                else -> Unit // Ignore harmless extensions; never execute them.
            }
        }
        commit()
        if (tracks.isEmpty()) error("No AUDIO tracks")
        return Result(tracks, albumTitle, albumPerformer)
    }

    private fun quotedOrToken(text: String): String {
        if (!text.startsWith('"')) return text.substringBefore(' ').take(512)
        val end = text.indexOf('"', startIndex = 1)
        if (end <= 0) error("Unterminated quoted token")
        return text.substring(1, end)
    }

    private fun parseTimestamp(text: String): Long {
        val parts = text.split(':')
        if (parts.size != 3 || parts.any { it.isEmpty() || it.any { c -> !c.isDigit() } }) error("Malformed INDEX time")
        val minutes = parts[0].toLongOrNull() ?: error("Invalid minutes")
        val seconds = parts[1].toLongOrNull() ?: error("Invalid seconds")
        val frames = parts[2].toLongOrNull() ?: error("Invalid frames")
        if (minutes > 9999 || seconds >= 60 || frames >= 75) error("INDEX outside CD time bounds")
        return ((minutes * 60) + seconds) * 75 + frames
    }

    private fun error(message: String): Nothing = throw CueFormatException(message)
}
