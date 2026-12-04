package android.net
class Uri private constructor(private val raw: String) {
    override fun toString(): String = raw
    companion object { fun parse(text: String): Uri = Uri(text) }
}
