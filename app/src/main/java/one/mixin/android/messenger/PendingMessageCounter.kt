package one.mixin.android.messenger

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PendingMessageCounter
    @Inject
    constructor() {
        private val lock = Any()
        private var initializedScopeVersion: Long = Long.MIN_VALUE
        private val _countFlow = MutableStateFlow(0)
        val countFlow: StateFlow<Int> = _countFlow.asStateFlow()

        fun isInitializedForScope(scopeVersion: Long): Boolean =
            synchronized(lock) {
                initializedScopeVersion == scopeVersion
            }

        fun initialize(
            scopeVersion: Long,
            initialCount: Int,
        ) {
            val normalized = initialCount.coerceAtLeast(0)
            synchronized(lock) {
                if (initializedScopeVersion == scopeVersion) return
                initializedScopeVersion = scopeVersion
                _countFlow.value = normalized
            }
        }

        fun onEnqueued(delta: Int) {
            if (delta <= 0) return
            synchronized(lock) {
                _countFlow.value = _countFlow.value + delta
            }
        }

        fun onDequeued(delta: Int) {
            if (delta <= 0) return
            synchronized(lock) {
                _countFlow.value = (_countFlow.value - delta).coerceAtLeast(0)
            }
        }

        fun resetToZero() {
            synchronized(lock) {
                _countFlow.value = 0
            }
        }
    }
