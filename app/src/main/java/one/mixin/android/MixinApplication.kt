package one.mixin.android

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.MutableContextWrapper
import android.os.Build
import android.os.Build.VERSION.SDK_INT
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.annotation.RequiresApi
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraXConfig
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorkerFactory
import androidx.media3.common.util.UnstableApi
import androidx.work.Configuration
import androidx.work.WorkManager
import okhttp3.OkHttpClient
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.bugsnag.android.Bugsnag
import com.bugsnag.android.Configuration as BugsnagConfiguration
import com.appsflyer.AppsFlyerLib
import com.appsflyer.share.AppsFlyerConversionListener
import com.appsflyer.share.attribution.AppsFlyerRequestListener
import com.appsflyer.share.deeplink.DeepLinkListener
import com.appsflyer.share.deeplink.DeepLinkResult
import com.google.android.gms.net.CronetProviderInstaller
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.reactivex.plugins.RxJavaPlugins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import one.mixin.android.Constants.Account.PREF_APP_AUTH
import one.mixin.android.api.referral.PendingReferralStore
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.crypto.clearPendingImportMnemonic
import one.mixin.android.crypto.MixinSignalProtocolLogger
import one.mixin.android.crypto.PrivacyPreference.clearPrivacyPreferences
import one.mixin.android.crypto.RatchetSenderKeyCache
import one.mixin.android.crypto.db.SignalDatabase
import one.mixin.android.fts.FtsIndexer
import one.mixin.android.job.NotificationGenerator
import one.mixin.android.messenger.ReceiveMetadataCache
import one.mixin.android.crypto.removeValueFromEncryptedPreferences
import one.mixin.android.db.MixinDatabase
import one.mixin.android.di.NetworkDispatcherRegistry
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.enableWideColorGamutIfSupported
import one.mixin.android.extension.getStackTraceInfo
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.notificationManager
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.putInt
import one.mixin.android.extension.remove
import one.mixin.android.job.BlazeMessageService
import one.mixin.android.job.MixinJobManager
import one.mixin.android.session.resolveCurrentUserScopeManager
import one.mixin.android.session.Session
import androidx.fragment.app.FragmentActivity
import one.mixin.android.ui.PipVideoView
import one.mixin.android.ui.auth.AppAuthActivity
import one.mixin.android.ui.auth.AppAuthManager
import one.mixin.android.ui.call.CallActivity
import one.mixin.android.ui.conversation.location.useOpenStreetMap
import one.mixin.android.ui.landing.InitializeActivity
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.media.pager.MediaPagerActivity
import one.mixin.android.ui.media.pager.overlay.MediaViewerOverlay
import one.mixin.android.ui.player.FloatingPlayer
import one.mixin.android.ui.player.MusicActivity
import one.mixin.android.ui.player.MusicService
import one.mixin.android.ui.transfer.TransferActivity
import one.mixin.android.ui.web.FloatingWebClip
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.BiometricUtil
import one.mixin.android.ui.web.clips
import one.mixin.android.ui.web.refresh
import one.mixin.android.ui.web.releaseAll
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.CursorWindowFixer
import one.mixin.android.util.MemoryCallback
import one.mixin.android.util.analytics.ThirdPartyUserIdentity
import one.mixin.android.util.debug.FileLogTree
import one.mixin.android.util.initNativeLibs
import one.mixin.android.util.image.newMixinImageLoader
import one.mixin.android.util.mlkit.entityInitialize
import one.mixin.android.util.reportException
import one.mixin.android.vo.CallStateLiveData
import one.mixin.android.webrtc.GroupCallService
import one.mixin.android.webrtc.VoiceCallService
import one.mixin.android.webrtc.disconnect
import one.mixin.android.websocket.ChatWebSocket
import org.bitcoinj.crypto.MnemonicCode
import org.whispersystems.libsignal.logging.SignalProtocolLoggerProvider
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.system.exitProcess
import one.mixin.android.ui.conversation.ConversationEmbedding

open class MixinApplication :
    Application(),
    Application.ActivityLifecycleCallbacks,
    Configuration.Provider,
    CameraXConfig.Provider,
    SingletonImageLoader.Factory {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface MixinJobManagerEntryPoint {
        fun getMixinJobManager(): MixinJobManager
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CallStateLiveDataEntryPoint {
        fun getCallStateLiveData(): CallStateLiveData
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface NetworkRuntimeEntryPoint {
        fun getChatWebSocket(): ChatWebSocket
        fun getOkHttpClient(): OkHttpClient
        fun getNetworkDispatcherRegistry(): NetworkDispatcherRegistry
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface HiltWorkerFactoryEntryPoint {
        fun getHiltWorkerFactory(): HiltWorkerFactory
    }

    @InstallIn(SingletonComponent::class)
    @EntryPoint
    interface AppEntryPoint {
        fun inject(app: MixinApplication)
    }

    private fun getWorkerFactory() = EntryPointAccessors.fromApplication(this, HiltWorkerFactoryEntryPoint::class.java).getHiltWorkerFactory()

    private fun getJobManager() = EntryPointAccessors.fromApplication(this, MixinJobManagerEntryPoint::class.java).getMixinJobManager()

    private fun getCallState() = EntryPointAccessors.fromApplication(this, CallStateLiveDataEntryPoint::class.java).getCallStateLiveData()

    @InstallIn(SingletonComponent::class)
    @EntryPoint
    interface ReceiveRuntimeEntryPoint {
        fun getRatchetSenderKeyCache(): RatchetSenderKeyCache

        fun getReceiveMetadataCache(): ReceiveMetadataCache

        fun getFtsIndexer(): FtsIndexer

        fun getChatWebSocket(): ChatWebSocket
    }

    private fun getReceiveRuntime() = EntryPointAccessors.fromApplication(this, ReceiveRuntimeEntryPoint::class.java)

    private fun getNetworkRuntime() = EntryPointAccessors.fromApplication(this, NetworkRuntimeEntryPoint::class.java)

    companion object {
        lateinit var appContext: Context

        @JvmField
        @Volatile
        var conversationId: String? = null

        fun get(): MixinApplication = appContext as MixinApplication

        internal fun appAuthOrNull(): AppAuthManager? =
            if (::appContext.isInitialized) (appContext as? MixinApplication)?.appAuth else null

        internal fun ensureFirebaseInitialized(context: Context): Boolean {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                return true
            }
            return runCatching {
                FirebaseApp.initializeApp(context) != null || FirebaseApp.getApps(context).isNotEmpty()
            }.onFailure {
                Log.e(TAG, "Failed to initialize FirebaseApp", it)
            }.getOrDefault(false)
        }

        internal fun isFirebaseInitialized(): Boolean =
            ::appContext.isInitialized && FirebaseApp.getApps(appContext).isNotEmpty()

        private const val TAG = "MixinApplication"
        private const val CLOSE_SCOPE_TIMEOUT_MILLIS = 3_000L
    }

    internal val appAuth by lazy {
        AppAuthManager(defaultSharedPreferences, isOldVersionAlert = { isOldVersionAlert(it) && isOldVersion() })
    }

    @Volatile
    private var isUserUnlockedInitialized = false

    @Volatile
    private var isAppsFlyerInitialized = false

    private var isFileLogTreePlanted = false
    private var isOsmdroidInitialized = false
    private var isEntityInitLaunched = false
    private var isThirdPartyIdentityInitialized = false

    private var userUnlockedReceiver: BroadcastReceiver? = null
    private var userUnlockedReceiverRetryCount = 0
    private val userUnlockedInitPosted = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ApplicationScopeEntryPoint {
        @one.mixin.android.di.ApplicationScope
        fun getApplicationScope(): CoroutineScope
    }

    private fun getAppScope(): CoroutineScope {
        return try {
            EntryPointAccessors.fromApplication(this, ApplicationScopeEntryPoint::class.java).getApplicationScope()
        } catch (e: Exception) {
            CoroutineScope(Dispatchers.Main + SupervisorJob())
        }
    }

    lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        ensureFirebaseInitialized(this)
        ConversationEmbedding.initialize(this)
        initMnemonicCode()
        applicationScope = getAppScope()
        init()
        registerActivityLifecycleCallbacks(this)
        SignalProtocolLoggerProvider.setProvider(MixinSignalProtocolLogger())
        appContext = applicationContext
        RxJavaPlugins.setErrorHandler {}

        initNativeLibs(applicationContext)

        registerComponentCallbacks(MemoryCallback())
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Timber.e("${thread.name}-${throwable.getStackTraceInfo()}")
            exitProcess(2)
        }

        initBugsnag()
        ensureUserUnlockedInit()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && isUserUnlocked()) appAuth.onUiHidden()
    }

    private fun initMnemonicCode() {
        if (MnemonicCode.INSTANCE != null) return
        val wordList = Thread.currentThread().contextClassLoader
            ?.getResourceAsStream("en-mnemonic-word-list.txt")
            ?: error("Missing BIP39 English word list")
        MnemonicCode.INSTANCE = MnemonicCode(
            wordList,
            "ad90bf3beb7b0eb7e5acd74727dc0da96e0a280a258354e7293fb7e211ac03db",
        )
    }

    private fun initBugsnag() {
        val config = BugsnagConfiguration.load(this)
        config.enabledErrorTypes.anrs = true
        config.enabledErrorTypes.ndkCrashes = true
        config.enabledErrorTypes.unhandledExceptions = true
        if (BuildConfig.DEBUG) {
            config.releaseStage = "development"
        } else {
            config.releaseStage = "production"
        }
        Bugsnag.start(this, config)
    }

    private fun isUserUnlocked(): Boolean {
        val userManager = getSystemService(UserManager::class.java)
        return userManager?.isUserUnlocked != false
    }

    fun ensureUserUnlockedInitialized(): Boolean = ensureUserUnlockedInit()

    private fun ensureUserUnlockedInit(): Boolean {
        if (isUserUnlockedInitialized) {
            return true
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            if (userUnlockedInitPosted.compareAndSet(false, true)) {
                mainHandler.post {
                    userUnlockedInitPosted.set(false)
                    ensureUserUnlockedInitOnMain()
                }
            }
            return isUserUnlockedInitialized
        }
        return ensureUserUnlockedInitOnMain()
    }

    private fun ensureUserUnlockedInitOnMain(): Boolean {
        if (isUserUnlockedInitialized) {
            return true
        }
        if (!isUserUnlocked()) {
            registerUserUnlockedReceiverOnMain()
            if (!isUserUnlocked()) {
                return false
            }
        }
        unregisterUserUnlockedReceiverOnMain()
        val allInitialized = initCredentialProtectedComponentsOnMain()
        if (allInitialized) {
            isUserUnlockedInitialized = true
        }
        return allInitialized
    }

    private fun registerUserUnlockedReceiverOnMain() {
        if (userUnlockedReceiver != null) {
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_USER_UNLOCKED) {
                    ensureUserUnlockedInit()
                }
            }
        }
        try {
            ContextCompat.registerReceiver(
                this,
                receiver,
                IntentFilter(Intent.ACTION_USER_UNLOCKED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            userUnlockedReceiver = receiver
            userUnlockedReceiverRetryCount = 0
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register ACTION_USER_UNLOCKED receiver", e)
            val attempt = ++userUnlockedReceiverRetryCount
            if (attempt <= 3) {
                mainHandler.postDelayed({ ensureUserUnlockedInitOnMain() }, attempt * 2_000L)
            }
        }
    }

    private fun unregisterUserUnlockedReceiverOnMain() {
        val receiver = userUnlockedReceiver ?: return
        userUnlockedReceiver = null
        val _ = runCatching { unregisterReceiver(receiver) }
    }

    private fun initCredentialProtectedComponentsOnMain(): Boolean {
        syncOldVersionState()
        ensureFirebaseInitialized(this)
        if (!isFileLogTreePlanted) {
            runCatching {
                Timber.plant(FileLogTree())
                isFileLogTreePlanted = true
            }.onFailure {
                Log.e(TAG, "Failed to plant FileLogTree", it)
            }
        }
        if (!isOsmdroidInitialized) {
            if (useOpenStreetMap()) {
                runCatching {
                    org.osmdroid.config.Configuration.getInstance().load(
                        this,
                        this.getSharedPreferences("osm_prefs", MODE_PRIVATE),
                    )
                    isOsmdroidInitialized = true
                }.onFailure {
                    Log.e(TAG, "Failed to initialize osmdroid configuration", it)
                }
            } else {
                isOsmdroidInitialized = true
            }
        }
        if (!isEntityInitLaunched) {
            runCatching {
                applicationScope.launch {
                    entityInitialize()
                }
                isEntityInitLaunched = true
            }.onFailure {
                Log.e(TAG, "Failed to launch entityInitialize", it)
            }
        }
        if (!isAppsFlyerInitialized) {
            runCatching {
                initAppsFlyer()
            }.onFailure {
                Log.e(TAG, "Failed to initialize AppsFlyer", it)
            }
        }
        if (!isThirdPartyIdentityInitialized) {
            runCatching {
                Session.getAccount()?.let(ThirdPartyUserIdentity::setUser)
                isThirdPartyIdentityInitialized = true
            }.onFailure {
                Log.e(TAG, "Failed to set third-party user identity", it)
            }
        }
        val appsFlyerReady = BuildConfig.APPSFLYER_DEV_KEY.isBlank() || isAppsFlyerInitialized
        return isFileLogTreePlanted &&
            isOsmdroidInitialized &&
            isEntityInitLaunched &&
            appsFlyerReady &&
            isThirdPartyIdentityInitialized
    }

    private fun initAppsFlyer() {
        if (BuildConfig.APPSFLYER_DEV_KEY.isBlank() || isAppsFlyerInitialized) {
            return
        }
        AppsFlyerLib.getInstance().apply {
            setDeepLinkTimeout(10_000L)
            subscribeForDeepLink(
                DeepLinkListener { result ->
                    when (result.status) {
                        DeepLinkResult.Status.FOUND -> {
                            val deepLink = result.deepLink ?: return@DeepLinkListener
                            Timber.d(
                                "AppsFlyer UDL found: value=%s, sub1=%s, deferred=%s",
                                deepLink.deepLinkValue,
                                deepLink.getStringValue(PendingReferralStore.deepLinkSub1Key()),
                                deepLink.isDeferred,
                            )
                            val referralCode = PendingReferralStore.extractCodeFromDeepLink(
                                deepLinkValue = deepLink.deepLinkValue,
                                deepLinkSub1 = deepLink.getStringValue(PendingReferralStore.deepLinkSub1Key()),
                            )
                            if (referralCode != null) {
                                PendingReferralStore.save(this@MixinApplication, referralCode)
                            }
                        }
                        DeepLinkResult.Status.NOT_FOUND -> {
                            Timber.d("AppsFlyer UDL not found")
                        }
                        DeepLinkResult.Status.ERROR -> {
                            Timber.e("AppsFlyer UDL error: %s", result.error)
                        }
                    }
                },
            )
            init(BuildConfig.APPSFLYER_DEV_KEY, object : AppsFlyerConversionListener {
                override fun onConversionDataSuccess(conversionData: Map<String, Any>) {
                    Timber.d("AppsFlyer Conversion Data: $conversionData")
                    AnalyticsTracker.updateAppsFlyerConversionUserProperties(conversionData)
                }

                override fun onConversionDataFail(error: String) {
                    Timber.e("AppsFlyer Conversion Data Error: $error")
                }
            }, this@MixinApplication)
            isAppsFlyerInitialized = true
            registerSessionReadyListener {
                startAppsFlyer()
            }
        }
    }

    fun startAppsFlyer(userId: String? = null) {
        if (BuildConfig.APPSFLYER_DEV_KEY.isBlank() || !isUserUnlocked()) {
            return
        }
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post {
                startAppsFlyer(userId)
            }
            return
        }
        if (!isAppsFlyerInitialized) {
            ensureUserUnlockedInitOnMain()
            if (!isAppsFlyerInitialized) {
                return
            }
        }
        if (!AppsFlyerLib.getInstance().isSessionReady) {
            return
        }
        val resolvedUserId = userId ?: Session.getAccountId()
        if (!ensureFirebaseInitialized(this)) {
            startAppsFlyerWithData(resolvedUserId, emptyMap())
            return
        }
        val firebaseAnalytics = FirebaseAnalytics.getInstance(this)
        val appInstanceIdTask = firebaseAnalytics.appInstanceId
        val sessionIdTask = firebaseAnalytics.sessionId
        Tasks.whenAllComplete(appInstanceIdTask, sessionIdTask)
            .addOnCompleteListener {
                val additionalData = mutableMapOf<String, Any>()
                if (appInstanceIdTask.isSuccessful) {
                    additionalData["app_instance_id"] = appInstanceIdTask.result
                }
                if (sessionIdTask.isSuccessful && sessionIdTask.result != null) {
                    additionalData["ga_session_id"] = sessionIdTask.result
                }
                startAppsFlyerWithData(resolvedUserId, additionalData)
            }
    }

    private fun startAppsFlyerWithData(
        resolvedUserId: String?,
        additionalData: Map<String, Any>,
    ) {
        AppsFlyerLib.getInstance().apply {
            resolvedUserId?.let { setCustomerUserId(ThirdPartyUserIdentity.appsFlyerCustomerUserId(it)) }
            setAdditionalData(additionalData)
            start(object : AppsFlyerRequestListener {
                override fun onSuccess() = Unit

                override fun onError(code: Int, error: String) {
                    reportException(IllegalStateException("AppsFlyer start failed: code=$code, error=$error"))
                }
            })
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        PipVideoView.onDisplayChanged()
        val activity = topActivity
        if (activity != null) {
            refreshFloating(activity, true)
        }
    }

    @SuppressLint("DiscouragedPrivateApi")
    private fun init() {
        CronetProviderInstaller.installProvider(this)
        CursorWindowFixer.fix(this)
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
    }

    override val workManagerConfiguration: Configuration
        get() {
            ensureUserUnlockedInit()
            return Configuration.Builder()
                .setWorkerFactory(getWorkerFactory())
                .build()
        }

    override fun getCameraXConfig() = Camera2Config.defaultConfig()

    var isOnline = AtomicBoolean(false)
    private val oldVersionBlocked = AtomicBoolean(false)

    private fun syncOldVersionState() {
        val blockedCode = defaultSharedPreferences.getInt(Constants.Account.PREF_OLD_VERSION_CODE, 0)
        if (blockedCode >= BuildConfig.VERSION_CODE) {
            oldVersionBlocked.set(true)
        } else if (blockedCode > 0) {
            defaultSharedPreferences.remove(Constants.Account.PREF_OLD_VERSION_CODE)
        }
    }

    fun isOldVersion(): Boolean {
        if (oldVersionBlocked.get()) return true
        if (!isUserUnlockedInitialized && !isUserUnlocked()) return false
        val blockedCode = defaultSharedPreferences.getInt(Constants.Account.PREF_OLD_VERSION_CODE, 0)
        if (blockedCode >= BuildConfig.VERSION_CODE) {
            oldVersionBlocked.set(true)
            return true
        }
        return false
    }

    internal fun isMessagingBlocked(): Boolean =
        (!isUserUnlockedInitialized && !isUserUnlocked()) || isOldVersion()

    fun gotoTimeWrong(serverTime: Long) {
        if (isOnline.compareAndSet(true, false)) {
            val ise =
                IllegalStateException("Time error: Server-Time $serverTime - Local-Time ${System.currentTimeMillis()}")
            reportException(ise)
            BlazeMessageService.stopService(this)
            val callState = getCallState()
            if (callState.isGroupCall()) {
                disconnect<GroupCallService>(this)
            } else if (callState.isVoiceCall()) {
                disconnect<VoiceCallService>(this)
            }
            notificationManager.cancelAll()
            defaultSharedPreferences.putBoolean(Constants.Account.PREF_WRONG_TIME, true)
            InitializeActivity.showWongTimeTop(this)
        }
    }

    fun gotoOldVersionAlert() {
        val firstTrigger = oldVersionBlocked.compareAndSet(false, true)
        isOnline.set(false)
        defaultSharedPreferences.putInt(Constants.Account.PREF_OLD_VERSION_CODE, BuildConfig.VERSION_CODE)
        if (firstTrigger) {
            stopNetworkWorkForOldVersion()
            InitializeActivity.showOldVersionAlert(this)
        }
    }

    private fun stopNetworkWorkForOldVersion() {
        BlazeMessageService.stopService(this)
        val _ = runCatching {
            val networkRuntime = getNetworkRuntime()
            networkRuntime.getChatWebSocket().disconnect()
            networkRuntime.getOkHttpClient().dispatcher.cancelAll()
            networkRuntime.getNetworkDispatcherRegistry().cancelAll()
        }
        val _ = runCatching {
            getJobManager().stop()
        }
        val _ = runCatching {
            WorkManager.getInstance(this).apply {
                cancelUniqueWork("Reconnect")
                cancelUniqueWork("SessionWorker")
            }
        }
        val callState = getCallState()
        if (callState.isGroupCall()) {
            disconnect<GroupCallService>(this)
        } else if (callState.isVoiceCall()) {
            disconnect<VoiceCallService>(this)
        }
        notificationManager.cancelAll()
    }


    fun closeAndClear(force: Boolean = false) {
        val activity = currentActivity
        if (activity is TransferActivity) {
            activity.shouldLogout = true
            return
        }

        if (force || isOnline.compareAndSet(true, false)) {
            val sessionId = Session.getSessionId()
            val userId = Session.getAccountId()
            val identityNumber = Session.getAccount()?.identityNumber
            stopRealtimeServices()
            clearLocalAuthState()
            clearWebState()
            releaseRuntimeState()
            applicationScope.launch {
                clearData(sessionId, identityNumber)
                withContext(Dispatchers.Main) {
                    LandingActivity.show(this@MixinApplication)
                    // CLEAR_TASK misses backgrounded, singleInstance and intoExisting activities, so finish them explicitly.
                    createdActivities.filter { it !is LandingActivity }.forEach { it.finish() }
                    // Close databases only after every other activity is destroyed, so old view models stop querying first.
                    val destroyed = withTimeoutOrNull(CLOSE_SCOPE_TIMEOUT_MILLIS) {
                        while (createdActivities.any { it !is LandingActivity }) delay(50)
                        true
                    }
                    if (destroyed == null) Timber.w("closeAndClear: activities still alive after timeout")
                }
                // Closes only the scope of the account being logged out; a re-login that already entered its own scope is kept.
                resolveCurrentUserScopeManager(this@MixinApplication).exitIfCurrent(userId)
                withContext(Dispatchers.Main) {
                    val entryPoint =
                        EntryPointAccessors.fromApplication(
                            this@MixinApplication,
                            AppEntryPoint::class.java,
                        )
                    entryPoint.inject(this@MixinApplication)
                }
            }
        }
    }

    private fun stopRealtimeServices() {
        BlazeMessageService.stopService(this)
        val callState = getCallState()
        if (callState.isGroupCall()) {
            disconnect<GroupCallService>(this)
        } else if (callState.isVoiceCall()) {
            disconnect<VoiceCallService>(this)
        }
        notificationManager.cancelAll()
    }

    private fun clearLocalAuthState() {
        CryptoWalletHelper.clear(this)
        // Clear biometric key material and prefs so a later relogin cannot reuse the old fingerprint state.
        BiometricUtil.deleteKey(this)
        defaultSharedPreferences.remove(PREF_APP_AUTH)
        appAuth.reset()
        // Remove the in-memory and persisted account session, including session id and account profile.
        Session.clearAccount()
        // Remove locally cached mnemonic from encrypted storage during logout.
        removeValueFromEncryptedPreferences(this, Constants.Tip.MNEMONIC)
        clearPendingImportMnemonic(this)
    }

    private fun clearWebState() {
        // Clear all WebView cookies so embedded login/auth pages do not keep the old session.
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        // Clear WebView local storage/cache for web-based auth and app pages.
        WebStorage.getInstance().deleteAllData()
    }

    @UnstableApi
    private fun releaseRuntimeState() {
        releaseAll()
        PipVideoView.release()
    }

    fun reject() {
        resolveCurrentUserScopeManager(this).ensureScopeFromSession()
        val entryPoint =
            EntryPointAccessors.fromApplication(
                this@MixinApplication,
                AppEntryPoint::class.java,
            )
        entryPoint.inject(this@MixinApplication)
    }

    private fun clearData(
        sessionId: String?,
        identityNumber: String?,
    ) {
        val jobManager = getJobManager()
        jobManager.cancelAllJob()
        jobManager.clear()
        clearPrivacyPreferences(this)
        val receiveRuntime = getReceiveRuntime()
        receiveRuntime.getChatWebSocket().disconnect()
        receiveRuntime.getFtsIndexer().stop()
        receiveRuntime.getReceiveMetadataCache().clear()
        receiveRuntime.getRatchetSenderKeyCache().clear()
        NotificationGenerator.clearBurstState()
        identityNumber?.let { scopedIdentity ->
            MixinDatabase.getDatabase(this, scopedIdentity).participantSessionDao().clearKey(sessionId)
        }
        runBlocking {
            SignalDatabase.getDatabase(this@MixinApplication).clearAllTables()
        }
        receiveRuntime.getRatchetSenderKeyCache().clear()
        removeValueFromEncryptedPreferences(this, Constants.Tip.MNEMONIC)
        clearPendingImportMnemonic(this)
    }

    var activityInForeground = true
    var currentActivity: Activity? = null
    var topActivity: Activity? = null
    val contextWrapper by lazy {
        MutableContextWrapper(this@MixinApplication)
    }

    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        ensureUserUnlockedInit()
        activity.window.enableWideColorGamutIfSupported()
    }

    private val createdActivities = mutableSetOf<Activity>()

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        ensureUserUnlockedInit()
        createdActivities.add(activity)
        appAuth.onActivityCreated(activity)
    }

    private fun isOldVersionAlert(activity: Activity): Boolean =
        activity is InitializeActivity && activity.intent?.getBooleanExtra(InitializeActivity.OLD_VERSION, false) == true

    override fun onActivityStarted(activity: Activity) {
        if (isOldVersion() && !isOldVersionAlert(activity)) {
            InitializeActivity.showOldVersionAlert(activity)
            activity.finish()
            return
        }
        appAuth.onActivityStarted(activity)
    }

    private val resumedActivities = linkedSetOf<Activity>()

    override fun onActivityResumed(activity: Activity) {
        resumedActivities.add(activity)
        appAuth.onActivityResumed(activity)
        contextWrapper.baseContext = activity
        topActivity = activity
        activityInForeground = true
        refreshFloating(activity, false)
        resumePendingPip(activity)
    }

    private fun resumePendingPip(activity: Activity?) {
        if (activity !is FragmentActivity || activity is AppAuthActivity || activity is CallActivity) return
        activity.window.decorView.post {
            if (activity !in resumedActivities || appAuth.isLocked || activity.isFinishing || activity.isDestroyed) return@post
            PipVideoView.consumePendingExpandRequest()?.let { request ->
                MediaViewerOverlay.showFromPip(activity, request.source, request.thumbLocation)
            }
        }
    }

    override fun onActivityPaused(activity: Activity) {
        resumedActivities.remove(activity)
        appAuth.onActivityPaused(activity)
        activityInForeground = resumedActivities.isNotEmpty()
        resumedActivities.lastOrNull()?.let {
            topActivity = it
            contextWrapper.baseContext = it
        }
        applicationScope.launch {
            delay(200)
            if (!activityInForeground) {
                FloatingWebClip.getInstance(activity.isNightMode()).hide()
                FloatingPlayer.getInstance(activity.isNightMode()).hide()
            }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (contextWrapper.baseContext == activity) {
            contextWrapper.baseContext = this@MixinApplication
        }
        appAuth.onActivityStopped(activity)
        if (activity is AppAuthActivity) {
            resumePendingPip(topActivity)
        }
    }

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) {
    }

    override fun onActivityDestroyed(activity: Activity) {
        createdActivities.remove(activity)
        appAuth.onActivityDestroyed(activity)
        if (activity == currentActivity) currentActivity = null
        if (activity == topActivity) topActivity = null
    }

    private fun refreshFloating(
        activity: Activity,
        recreate: Boolean,
    ) {
        if (activity is MediaPagerActivity || MediaViewerOverlay.isShowing(activity) || activity is CallActivity || activity is MusicActivity || activity is WebActivity || activity is AppAuthActivity) {
            FloatingWebClip.getInstance(activity.isNightMode()).hide()
            FloatingPlayer.getInstance(activity.isNightMode()).hide()
        } else if (activity !is LandingActivity && activity !is InitializeActivity) {
            currentActivity = activity
            applicationScope.launch(Dispatchers.Main) {
                if (recreate && clips.isNotEmpty()) {
                    FloatingWebClip.recreate(activity.isNightMode()).show()
                } else {
                    refresh()
                }

                if (MusicService.isRunning(activity)) {
                    FloatingPlayer.getInstance(activity.isNightMode()).show()
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return newMixinImageLoader(context)
    }

}
