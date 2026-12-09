package android.net
import java.io.File
class Uri private constructor(private val value: String) {
    val scheme: String? get() = value.substringBefore(":", "").ifEmpty { null }
    override fun toString(): String = value
    companion object {
        @JvmStatic fun parse(value: String): Uri = Uri(value)
        @JvmStatic fun fromFile(file: File): Uri = Uri(file.toURI().toString().replace("file:/", "file:///"))
    }
}
