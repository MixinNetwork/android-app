package one.mixin.android.fcm

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import one.mixin.android.MixinApplication
import one.mixin.android.job.BlazeMessageService
import one.mixin.android.job.BlazeMessageService.Companion.ACTION_ACTIVITY_PAUSE
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshFcmJob
import one.mixin.android.session.Session
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class FcmService : FirebaseMessagingService() {
    @Inject
    lateinit var jobManager: MixinJobManager

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        val app = MixinApplication.get()
        app.ensureUserUnlockedInitialized()
        if (app.isMessagingBlocked()) {
            return
        }
        BlazeMessageService.startService(MixinApplication.appContext, ACTION_ACTIVITY_PAUSE)
        Timber.d("FcmService From: " + remoteMessage.from)
    }

    // Legacy token registration delivers this callback instead of onRegistered.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onNewToken(token: String) {
        val app = MixinApplication.get()
        app.ensureUserUnlockedInitialized()
        if (app.isMessagingBlocked()) {
            return
        }
        if (Session.checkToken() && app.isOnline.get()) {
            jobManager.addJobInBackground(RefreshFcmJob(notificationToken = token))
        }
    }
}
