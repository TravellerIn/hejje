package androidx.lifecycle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

open class ViewModel { internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default) }

val ViewModel.viewModelScope: CoroutineScope get() = scope
