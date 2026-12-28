package com.canis.hejje.ui.theme

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import com.canis.hejje.R

/** Width of [name] plus its footstep mark when drawn with [paint] (already set to the wordmark's font and size). */
fun wordmarkWidth(paint: Paint, name: String): Float = paint.measureText(name) + paint.textSize * (FEET_GAP_EM + FEET_EM * FOOTSTEPS_ASPECT)

/** Draws [name] with [paint] at ([x], [baseline]) and the footstep mark after it, standing on the same baseline. */
fun Canvas.drawWordmark(context: Context, name: String, x: Float, baseline: Float, paint: Paint, footColor: Int) {
    drawText(name, x, baseline, paint)
    val marks = ContextCompat.getDrawable(context, R.drawable.ic_footsteps)?.mutate() ?: return
    val h = paint.textSize * FEET_EM
    val left = x + paint.measureText(name) + paint.textSize * FEET_GAP_EM
    marks.setTint(footColor)
    marks.setBounds(left.toInt(), (baseline - h).toInt(), (left + h * FOOTSTEPS_ASPECT).toInt(), baseline.toInt())
    marks.draw(this)
}
