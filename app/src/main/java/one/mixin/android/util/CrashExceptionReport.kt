package one.mixin.android.util

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.bugsnag.android.Bugsnag
import com.google.firebase.crashlytics.FirebaseCrashlytics
import one.mixin.android.MixinApplication
import one.mixin.android.extension.getStackTraceString

private fun crashlyticsOrNull(): FirebaseCrashlytics? =
    if (MixinApplication.isFirebaseInitialized()) {
        FirebaseCrashlytics.getInstance()
    } else {
        null
    }

fun reportException(e: Throwable) {
    crashlyticsOrNull()?.recordException(e)
}

fun reportException(
    msg: String,
    e: Throwable,
) {
    crashlyticsOrNull()?.log(msg + e.getStackTraceString())
}

fun reportFcmException(
    msg: String,
    e: Throwable,
) {
    crashlyticsOrNull()?.let { crashlytics ->
        crashlytics.log(msg + e.getStackTraceString())
        crashlytics.recordException(e)
    }
    Bugsnag.notify(e) { report ->
        report.addError(e.javaClass.name, msg)
        true
    }
}

fun reportEvent(msg: String) {
    crashlyticsOrNull()?.log(msg)
}

fun reportExoPlayerException(
    prefix: String,
    error: PlaybackException,
) {
    val cause = error.cause
    if (cause is HttpDataSource.InvalidResponseCodeException && cause.responseCode == 404) {
        return
    }
    val msg = "$prefix onPlayerError errorCode: ${error.errorCode}, errorCodeName: ${error.errorCodeName} cause: $cause"
    reportException(msg, error)
}

fun Throwable.msg(): String {
    if (message.isNullOrBlank()) {
        reportEvent("Unknown exception: ${this.javaClass.name}")
        return this.javaClass.name
    }
    return message ?: "Unknown"
}
