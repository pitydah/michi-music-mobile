package org.michimusic.core.diagnostics

/** For Signal Truth diagnostic lines only. Not a generic log anonymizer. */
object SignalTruthDiagnosticsRedactor {
    private val processSalt by lazy { SignalTruthDiagnosticsEphemeralSalt() }
    private val localUriPattern = Regex("""\b(?:content|file)://[^\r\n]*""", RegexOption.IGNORE_CASE)
    private val uriPattern = Regex("""\b(?:https?|ftp|smb|rtsp)://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val absPathPattern = Regex("""(?<![\w/])/(?:storage|sdcard|data|mnt|Users|home|media|proc|sys|tmp)(?:/[^\r\n]*)?""", RegexOption.IGNORE_CASE)
    private val macPattern = Regex("""\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b""")
    private val ipv4Pattern = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")
    // Conservative: redact IPv6-shaped tokens, including zone IDs and brackets.
    private val ipv6Pattern = Regex("""(?i)(?<![\w:])\[?(?:[0-9a-f]{0,4}:){2,}[0-9a-f:.]*(?:%[\w.-]+)?\]?(?::\d{1,5})?""")
    private val secretKey = Regex("""(?i)(?<![\w])(?:token|session[_-]?token|access[_-]?token|refresh[_-]?token|authorization|proxy-authorization|auth|secret|password|passwd|cookie|set-cookie|api[_-]?key|ssrc|serial(?:number)?|device[_-]?address)\s*["']?\s*[:=]""")
    private val credential = Regex("""(?i)\b(?:bearer|basic)\s+[A-Za-z0-9+/_.=~-]+""")

    fun redactLine(raw: String): String {
        // Suppress the whole record, including embedded newlines: a secret key
        // and its quoted value can be split over multiple lines.
        if (secretKey.containsMatchIn(raw) || credential.containsMatchIn(raw)) {
            return "<sensitive-record-redacted>"
        }
        return raw.lineSequence().joinToString("\n") { redactRecord(it) }
    }

    private fun redactRecord(raw: String): String {
        // Local URIs in malformed diagnostic text can contain unescaped spaces.
        var s = localUriPattern.replace(raw) {
            processSalt.saltedShortHash(SignalTruthDiagnosticsEphemeralSalt.Namespace.URI, it.value)
        }
        s = uriPattern.replace(s) {
            processSalt.saltedShortHash(SignalTruthDiagnosticsEphemeralSalt.Namespace.URI, it.value)
        }
        // A free-form local path may contain spaces; redact its entire remaining
        // suffix rather than leaking a track name after the first space.
        s = absPathPattern.replace(s) {
            processSalt.saltedShortHash(SignalTruthDiagnosticsEphemeralSalt.Namespace.PATH, it.value)
        }
        s = macPattern.replace(s, "<bt-mac-redacted>")
        s = ipv6Pattern.replace(s, "<ip-redacted>")
        s = ipv4Pattern.replace(s, "<ip-redacted>")
        return s
    }

    fun formatUsbVidPid(vendorId: Int?, productId: Int?): String {
        if (vendorId == null || productId == null || vendorId !in 1..65535 || productId !in 1..65535) return "usb:unknown"
        return "usb:%04x:%04x".format(java.util.Locale.ROOT, vendorId, productId)
    }
}
