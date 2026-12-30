package android.content.res

import com.canis.hejje.R
import org.w3c.dom.Element
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class Configuration(val screenWidthDp: Int = 1280, val screenHeightDp: Int = 860, val fontScale: Float = 1f) { val locales: List<Locale> = listOf(Locale.getDefault(Locale.Category.FORMAT)) }

/** The Android app's own words, read from its `strings.xml`. */
object Resources {
    private class Words(val plain: Map<String, String>, val plural: Map<String, Map<String, String>>, val lists: Map<String, Array<String>>)

    private val words: Words by lazy {
        val plain = HashMap<String, String>()
        val plural = HashMap<String, Map<String, String>>()
        val lists = HashMap<String, Array<String>>()
        for (file in listOf("strings.xml", "brand.xml")) {
            val doc = Resources::class.java.getResourceAsStream("/values/$file")!!.use { DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it) }
            val all = doc.documentElement.childNodes
            for (i in 0 until all.length) {
                val e = all.item(i) as? Element ?: continue
                when (e.tagName) {
                    "string-array" -> lists[e.getAttribute("name")] = e.getElementsByTagName("item").let { l -> Array(l.length) { text(l.item(it).textContent) } }
                    "string" -> plain[e.getAttribute("name")] = text(e.textContent)
                    "plurals" -> plural[e.getAttribute("name")] = e.getElementsByTagName("item").let { l -> (0 until l.length).associate { n -> (l.item(n) as Element).let { it.getAttribute("quantity") to text(it.textContent) } } }
                }
            }
        }
        Words(plain, plural, lists)
    }

    /** As Android reads it: spaces run together unless in quotes, and a backslash before what would mean something else. */
    internal fun text(raw: String): String {
        val out = StringBuilder()
        var quoted = false
        var i = 0
        val s = raw.trim()
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length -> {
                    i++
                    when (s[i]) { 'n' -> out.append('\n'); 't' -> out.append('\t'); 'u' -> { out.append(s.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }; else -> out.append(s[i]) }
                }
                c == '"' -> quoted = !quoted
                c.isWhitespace() && c != '\u00A0' && !quoted -> if (!out.endsWith(" ")) out.append(' ')
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    private val locale get() = Locale.getDefault(Locale.Category.FORMAT)
    class Metrics { /** The window's, for pictures drawn once and shown on a map. */ @Volatile var density = 1f }
    val displayMetrics = Metrics()
    fun getStringArray(id: Int): Array<String> = words.lists[name(id)] ?: emptyArray()
    fun name(id: Int): String = R.NAMES[id]
    fun getString(id: Int): String = words.plain[name(id)] ?: name(id)
    fun getString(id: Int, vararg args: Any): String = String.format(locale, getString(id), *args)
    fun getQuantityString(id: Int, count: Int, vararg args: Any): String =
        words.plural[name(id)].orEmpty().let { it[if (count == 1) "one" else "other"] ?: it["other"] ?: name(id) }.let { if (args.isEmpty()) it else String.format(locale, it, *args) }
}
