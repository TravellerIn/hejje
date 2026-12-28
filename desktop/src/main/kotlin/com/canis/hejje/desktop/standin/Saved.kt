package androidx.lifecycle

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Lasts as long as the window; nothing closes it behind one's back. */
@Suppress("UNCHECKED_CAST")
class SavedStateHandle {
    private val all = HashMap<String, MutableStateFlow<Any?>>()
    private fun of(k: String, first: Any? = null) = synchronized(all) { all.getOrPut(k) { MutableStateFlow(first) } }
    fun <T> getStateFlow(k: String, first: T): StateFlow<T> = of(k, first) as StateFlow<T>
    operator fun <T> get(k: String): T? = of(k).value as T?
    operator fun <T> set(k: String, v: T) { of(k).value = v }
}
