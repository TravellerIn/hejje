package android.os

class OperationCanceledException : RuntimeException()

class CancellationSignal {
    private var stop: (() -> Unit)? = null
    private var over = false
    internal fun onCancel(what: () -> Unit) { synchronized(this) { stop = what; if (over) what() } }
    fun cancel() { synchronized(this) { over = true; stop?.invoke() } }
}
