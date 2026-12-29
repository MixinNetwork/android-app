package one.mixin.android.util

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.time.Duration

val SINGLE_SIGN_EXECUTOR: Executor =
    Executors.newSingleThreadExecutor { r -> Thread(r, "SINGLE_SIGN_EXECUTOR") }

val SINGLE_DB_EXECUTOR: Executor =
    Executors.newSingleThreadExecutor { r -> Thread(r, "SINGLE_DB_EXECUTOR") }

val SINGLE_DB_THREAD by lazy {
    SINGLE_DB_EXECUTOR.asCoroutineDispatcher()
}

val PENDING_DB_THREAD by lazy {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher()
}

val FLOOD_THREAD by lazy {
    Executors.newSingleThreadExecutor { r -> Thread(r, "FLOOD_THREAD") }.asCoroutineDispatcher()
}

val FLOOD_WRITE_THREAD by lazy {
    Executors.newSingleThreadExecutor { r -> Thread(r, "FLOOD_WRITE_THREAD") }.asCoroutineDispatcher()
}

val WS_PARSE_THREAD by lazy {
    Executors.newSingleThreadExecutor { r -> Thread(r, "WS_PARSE_THREAD") }.asCoroutineDispatcher()
}

val SINGLE_THREAD by lazy {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher()
}

val FTS_THREAD by lazy {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher()
}

val SINGLE_SOCKET_THREAD by lazy {
    Executors.newSingleThreadExecutor { r -> Thread(r, "SINGLE_SOCKET_THREAD") }.asCoroutineDispatcher()
}

val SINGLE_FETCHER_THREAD by lazy {
    Executors.newSingleThreadExecutor().asCoroutineDispatcher()
}

fun tickerFlow(
    period: Duration,
    initialDelay: Duration = Duration.ZERO,
) =
    flow {
        delay(initialDelay)
        while (true) {
            emit(Unit)
            delay(period)
        }
    }
