package android.view

object HapticFeedbackConstants { const val CLOCK_TICK = 4; const val CONFIRM = 16; const val VIRTUAL_KEY = 1 }
object Gravity { const val BOTTOM = 80; const val END = 8388613 }

class MotionEvent(val actionMasked: Int, val x: Float, val y: Float) {
    companion object { const val ACTION_DOWN = 0; const val ACTION_UP = 1; const val ACTION_MOVE = 2; const val ACTION_CANCEL = 3 }
}

/** A computer does not buzz. */
open class View {
    protected var touched: ((View, MotionEvent) -> Boolean)? = null
    fun setOnTouchListener(l: ((View, MotionEvent) -> Boolean)?) { touched = l }
    fun performHapticFeedback(kind: Int) = kind < 0
}
