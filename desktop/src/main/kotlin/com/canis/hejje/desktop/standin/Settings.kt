package android.provider

import android.content.ContentResolver

object Settings {
    object Global {
        const val ANIMATOR_DURATION_SCALE = "animator_duration_scale"
        /** Off for the pictures in the tests, which stand still. */
        fun getFloat(from: ContentResolver, name: String, usual: Float) = if (System.getProperty("hejje.still") != null) 0f else usual
    }
}
