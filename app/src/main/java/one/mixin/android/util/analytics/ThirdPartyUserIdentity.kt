package one.mixin.android.util.analytics

import com.appsflyer.AppsFlyerLib
import com.bugsnag.android.Bugsnag
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics
import one.mixin.android.BuildConfig
import one.mixin.android.MixinApplication
import one.mixin.android.extension.sha256
import one.mixin.android.extension.toHex
import one.mixin.android.vo.Account

object ThirdPartyUserIdentity {
    fun hashedUserId(userId: String): String = userId.sha256().toHex()

    fun appsFlyerCustomerUserId(userId: String): String = hashedUserId(userId)

    fun setUser(account: Account) {
        val userId = hashedUserId(account.userId)
        Bugsnag.setUser(userId, account.identityNumber, account.fullName)
        val app = MixinApplication.get()
        if (MixinApplication.ensureFirebaseInitialized(app)) {
            FirebaseCrashlytics.getInstance().setUserId(userId)
            FirebaseAnalytics.getInstance(app).setUserId(userId)
        }
    }

    fun clearUser() {
        Bugsnag.setUser(null, null, null)
        val app = MixinApplication.get()
        if (MixinApplication.ensureFirebaseInitialized(app)) {
            FirebaseCrashlytics.getInstance().setUserId("")
            FirebaseAnalytics.getInstance(app).setUserId(null)
        }
        if (BuildConfig.APPSFLYER_DEV_KEY.isNotBlank()) {
            AppsFlyerLib.getInstance().setCustomerUserId("")
        }
    }
}
