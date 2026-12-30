package com.canis.hejje.ui.share

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.canis.hejje.R

/** The app's own letters, for what is drawn by hand: PDFs and pictures. */
object PaperFonts {
    private val made = java.util.concurrent.ConcurrentHashMap<Int, Typeface>()
    private fun font(context: Context, id: Int, instead: Typeface) = made.getOrPut(id) { runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: instead }
    fun regular(context: Context) = font(context, R.font.inter_regular, Typeface.DEFAULT)
    fun medium(context: Context) = font(context, R.font.inter_medium, Typeface.DEFAULT)
    fun semibold(context: Context) = font(context, R.font.inter_semibold, Typeface.DEFAULT_BOLD)
    fun display(context: Context) = font(context, R.font.display_extrabold, Typeface.DEFAULT_BOLD)
    fun wordmark(context: Context) = font(context, R.font.mallige_bold, Typeface.DEFAULT_BOLD)
}
