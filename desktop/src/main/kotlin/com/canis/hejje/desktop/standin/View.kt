package android.view

object HapticFeedbackConstants { const val CLOCK_TICK = 4; const val CONFIRM = 16; const val VIRTUAL_KEY = 1 }

/** A computer does not buzz. */
class View { fun performHapticFeedback(kind: Int) = kind < 0 }
