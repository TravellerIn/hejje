/*
 * The few names of Android that the app's own screens use, so that the same source files make the desktop's screens too.
 * Each does the least that is needed here.
 */
package android.content

import android.content.res.Resources

class ContentResolver

open class Context {
    val resources = Resources
    val applicationContext: Context get() = this
    val contentResolver = ContentResolver()
    fun getString(id: Int): String = Resources.getString(id)
    fun getString(id: Int, vararg args: Any): String = Resources.getString(id, *args)

    companion object { val it = Context() }
}
