/*
 * The few names of Android that the app's own screens use, so that the same source files make the desktop's screens too.
 * Each does the least that is needed here.
 */
package android.content

import android.content.pm.PackageManager
import android.content.res.Resources
import android.net.Uri
import com.canis.hejje.desktop.Desk
import java.awt.Desktop
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.OutputStream
import java.net.URI
import java.net.URLEncoder

class ContentResolver { fun openOutputStream(to: Uri, mode: String = "w"): OutputStream? = to.file.outputStream() }

open class Context {
    val resources = Resources
    val applicationContext: Context get() = this
    val contentResolver = ContentResolver()
    val packageManager = PackageManager
    fun getString(id: Int): String = Resources.getString(id)
    fun getString(id: Int, vararg args: Any): String = Resources.getString(id, *args)
    /** Databases that are only copies, and may be thrown away. */
    fun getDatabasePath(name: String) = File(Desk.cache(), name)
    /** Text to send goes into a new mail. */
    fun startActivity(i: Intent) = Desktop.getDesktop().mail(URI("mailto:?body=" + URLEncoder.encode(i.text, "UTF-8").replace("+", "%20")))

    companion object { val it = Context() }
}

class Intent(action: String) {
    internal var text = ""
    fun setType(type: String) = this
    fun putExtra(name: String, value: String) = apply { text = value }
    companion object { const val ACTION_SEND = "send"; const val EXTRA_TEXT = "text"; fun createChooser(i: Intent, title: String?) = i }
}

object ClipData { fun newPlainText(label: String, text: String) = StringSelection(text) }

/** One row to be written. */
class ContentValues {
    private val all = LinkedHashMap<String, Any?>()
    fun put(k: String, v: Any?) { all[k] = v }
    fun get(k: String): Any? = all[k]
    fun keySet(): Set<String> = all.keys
}
