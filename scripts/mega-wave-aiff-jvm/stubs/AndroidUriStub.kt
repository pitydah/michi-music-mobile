package android.net

class Uri(val scheme: String?) {
    companion object {
        fun parse(value: String): Uri = Uri(value.substringBefore(':', "").takeIf { ':' in value })
    }
}
