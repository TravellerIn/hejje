package android.util

/** The little of Android that the shared pretend GitHub needs. */
object Base64 {
    const val DEFAULT = 0
    const val NO_WRAP = 2
    fun encodeToString(b: ByteArray, flags: Int): String = if (flags == NO_WRAP) java.util.Base64.getEncoder().encodeToString(b) else java.util.Base64.getMimeEncoder().encodeToString(b)
    fun decode(s: String, @Suppress("UNUSED_PARAMETER") flags: Int): ByteArray = java.util.Base64.getMimeDecoder().decode(s)
}
