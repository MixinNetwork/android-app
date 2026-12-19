@file:Suppress("DEPRECATION")

package one.mixin.android.ui.home

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.Dialog
import android.app.NotificationManager
import android.content.Context
import android.animation.ValueAnimator
import android.content.Intent
import android.content.IntentSender
import android.content.res.Configuration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.os.PowerManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import androidx.core.view.isVisible
import androidx.core.view.marginBottom
import androidx.core.view.updatePadding
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.WindowSdkExtensions
import androidx.window.embedding.ActivityEmbeddingController
import androidx.window.embedding.ActivityStack
import androidx.window.embedding.SplitController
import one.mixin.android.db.readVersion
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.appsflyer.AppsFlyerLib
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.Maybe
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.schedulers.Schedulers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.Constants.APP_VERSION
import one.mixin.android.Constants.Account
import one.mixin.android.Constants.Account.PREF_BACKUP
import one.mixin.android.Constants.Account.PREF_BATTERY_OPTIMIZE
import one.mixin.android.Constants.Account.PREF_CHECK_STORAGE
import one.mixin.android.Constants.Account.PREF_DEVICE_SDK
import one.mixin.android.Constants.Account.PREF_LOGIN_OR_SIGN_UP
import one.mixin.android.Constants.Account.PREF_LOGIN_VERIFY
import one.mixin.android.Constants.Account.PREF_SYNC_CIRCLE
import one.mixin.android.Constants.DEVICE_ID
import one.mixin.android.Constants.DataBase.CURRENT_VERSION
import one.mixin.android.Constants.DataBase.MINI_VERSION
import one.mixin.android.Constants.INTERVAL_24_HOURS
import one.mixin.android.Constants.INTERVAL_7_DAYS
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.MixinResponse
import one.mixin.android.api.referral.PendingReferralStore
import one.mixin.android.api.request.SessionRequest
import one.mixin.android.api.service.ConversationService
import one.mixin.android.api.service.UserService
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.crypto.CryptoWalletHelper.MissingUtxoAddress
import one.mixin.android.crypto.PrivacyPreference.getIsLoaded
import one.mixin.android.crypto.PrivacyPreference.getIsSyncSession
import one.mixin.android.crypto.hasPendingImportMnemonic
import one.mixin.android.databinding.ActivityMainBinding
import one.mixin.android.db.ConversationDao
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.ParticipantDao
import one.mixin.android.db.UserDao
import one.mixin.android.db.property.PropertyHelper
import one.mixin.android.db.web3.vo.isWalletConnectSigningEligible
import one.mixin.android.event.BadgeEvent
import one.mixin.android.event.TipEvent
import one.mixin.android.extension.alertDialogBuilder
import one.mixin.android.extension.areBubblesAllowedCompat
import one.mixin.android.extension.checkStorageNotLow
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.getStringDeviceId
import one.mixin.android.extension.inTransaction
import one.mixin.android.extension.indeterminateProgressDialog
import one.mixin.android.extension.isExternalTransferUrl
import one.mixin.android.extension.isGlassBottomNavigationEnabled
import one.mixin.android.extension.isLightningUrl
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.isPlayStoreInstalled
import one.mixin.android.extension.isSharedDeviceId
import one.mixin.android.extension.openExternalUrl
import one.mixin.android.extension.openMarket
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.putInt
import one.mixin.android.extension.putLong
import one.mixin.android.extension.putString
import one.mixin.android.extension.remove
import one.mixin.android.extension.supportsS
import one.mixin.android.extension.toast
import one.mixin.android.job.AttachmentMigrationJob
import one.mixin.android.job.BackupJob
import one.mixin.android.job.CleanCacheJob
import one.mixin.android.job.CleanupMarketJob
import one.mixin.android.job.CleanupQuoteContentJob
import one.mixin.android.job.CleanupThumbJob
import one.mixin.android.job.InscriptionCollectionMigrationJob
import one.mixin.android.job.InscriptionMigrationJob
import one.mixin.android.job.MigratedFts4Job
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshAccountJob
import one.mixin.android.job.RefreshCircleJob
import one.mixin.android.job.RefreshContactJob
import one.mixin.android.job.RefreshDappJob
import one.mixin.android.job.RefreshExternalSchemeJob
import one.mixin.android.job.RefreshFiatsJob
import one.mixin.android.job.RefreshOneTimePreKeysJob
import one.mixin.android.job.RefreshSafeAccountsJob
import one.mixin.android.job.RefreshStickerAlbumJob
import one.mixin.android.job.RefreshUserJob
import one.mixin.android.job.RefreshWeb3Job
import one.mixin.android.job.RestoreTransactionJob
import one.mixin.android.job.SyncOutputJob
import one.mixin.android.job.TranscriptAttachmentMigrationJob
import one.mixin.android.repository.AccountRepository
import one.mixin.android.repository.ReferralRepository
import one.mixin.android.repository.UserRepository
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.tip.Tip
import one.mixin.android.tip.wc.WCErrorEvent
import one.mixin.android.tip.wc.WCEvent
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.WalletConnectV2
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.BatteryOptimizationDialogActivity
import one.mixin.android.ui.common.BlazeBaseActivity
import one.mixin.android.ui.common.LoginVerifyBottomSheetDialogFragment
import one.mixin.android.ui.common.NavigationController
import one.mixin.android.ui.common.PinCodeFragment.Companion.FROM_EMERGENCY
import one.mixin.android.ui.common.PinCodeFragment.Companion.FROM_LOGIN
import one.mixin.android.ui.common.PinCodeFragment.Companion.PREF_LOGIN_FROM
import one.mixin.android.ui.common.QrScanBottomSheetDialogFragment
import one.mixin.android.ui.common.VerifyFragment
import one.mixin.android.ui.common.biometric.buildTransferBiometricItem
import one.mixin.android.ui.common.profile.InputReferralBottomSheetDialogFragment
import one.mixin.android.ui.common.profile.ReferralBindPreviewBottomSheetDialogFragment
import one.mixin.android.ui.conversation.ConversationActivity
import one.mixin.android.ui.conversation.link.LinkBottomSheetDialogFragment
import one.mixin.android.ui.home.circle.CirclesFragment
import one.mixin.android.ui.home.circle.ConversationCircleEditFragment
import one.mixin.android.ui.home.reminder.RecoveryReminderBottomSheetDialogFragment
import one.mixin.android.ui.home.reminder.ReminderBottomSheetDialogFragment
import one.mixin.android.ui.home.web3.MarketFragment
import one.mixin.android.ui.landing.InitializeActivity
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.landing.PendingMnemonicStartupRoute
import one.mixin.android.ui.landing.RestoreActivity
import one.mixin.android.ui.landing.reuseOrCreateLoginPinGate
import one.mixin.android.ui.landing.routePendingMnemonicStartup
import one.mixin.android.ui.qr.CaptureActivity
import one.mixin.android.ui.qr.CaptureActivity.Companion.ARGS_SHOW_SCAN
import one.mixin.android.ui.search.SearchMessageFragment
import one.mixin.android.ui.search.SearchSingleFragment
import one.mixin.android.ui.tip.CheckRegisterBottomSheetDialogFragment
import one.mixin.android.ui.tip.TipActivity
import one.mixin.android.ui.tip.TipBundle
import one.mixin.android.ui.tip.TipType
import one.mixin.android.ui.tip.TryConnecting
import one.mixin.android.ui.tip.PendingMnemonicResolution
import one.mixin.android.ui.tip.resolvePendingMnemonicForWalletsOrNull
import one.mixin.android.ui.tip.wc.WalletConnectActivity
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment.Companion.ASSET_PREFERENCE
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment.Companion.TYPE_FROM_TRANSFER
import one.mixin.android.ui.wallet.WalletActivity
import one.mixin.android.ui.wallet.WalletActivity.Companion.BUY
import one.mixin.android.ui.wallet.WalletFragment
import one.mixin.android.ui.wallet.WalletMissingBtcAddressFragment
import one.mixin.android.ui.wallet.WalletSecurityActivity
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.walletDestinationFromJson
import one.mixin.android.ui.wallet.components.walletDestinationForWallet
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.ui.wallet.components.walletSelectionTarget
import one.mixin.android.util.BiometricUtil
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.ErrorHandler.Companion.SERVER
import one.mixin.android.util.RomUtil
import one.mixin.android.util.RootUtil
import one.mixin.android.ui.wallet.fiatmoney.CalculateFragment
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.analytics.ThirdPartyUserIdentity
import one.mixin.android.util.database.databaseFile
import one.mixin.android.util.reportException
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.Conversation
import one.mixin.android.vo.ConversationCategory
import one.mixin.android.vo.ConversationStatus
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.Participant
import one.mixin.android.vo.ParticipantRole
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.isGroupConversation
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.websocket.ReconnectWorker
import one.mixin.android.worker.SessionWorker
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import one.mixin.android.ui.conversation.ConversationEmbedding

@AndroidEntryPoint
class MainActivity : BlazeBaseActivity(), WalletMissingBtcAddressFragment.Callback {
    private lateinit var navigationController: NavigationController
    private val walletConnectInitMutex = Mutex()
    @Volatile
    private var isWalletConnectInitialized = false
    private var pendingOpenWalletSelector = false

    @Inject
    lateinit var jobManager: MixinJobManager

    @Inject
    lateinit var conversationService: ConversationService

    @Inject
    lateinit var userService: UserService

    @Inject
    lateinit var conversationDaoProvider: Provider<ConversationDao>

    @Inject
    lateinit var userDaoProvider: Provider<UserDao>

    @Inject
    lateinit var userRepoProvider: Provider<UserRepository>

    @Inject
    lateinit var accountRepoProvider: Provider<AccountRepository>

    @Inject
    lateinit var referralRepositoryProvider: Provider<ReferralRepository>

    @Inject
    lateinit var web3RepositoryProvider: Provider<Web3Repository>

    // Compose reads this, so the rail follows restores, reverts, and tab changes.
    private val currentSectionId = mutableIntStateOf(R.id.nav_chat)
    private val walletBadgeVisible = mutableStateOf(false)
    private val moreBadgeVisible = mutableStateOf(false)

    private var lastBottomNavItemId: Int
        get() = currentSectionId.intValue
        set(value) {
            currentSectionId.intValue = value
        }
    private var isRestoringBottomNavSelection: Boolean = false

    private val homeFilterViewModel: HomeFilterViewModel by viewModels()

    @Inject
    lateinit var participantDaoProvider: Provider<ParticipantDao>

    @Inject
    lateinit var tip: Tip

    private val conversationDao: ConversationDao
        get() = conversationDaoProvider.get()

    private val userDao: UserDao
        get() = userDaoProvider.get()

    private val userRepo: UserRepository
        get() = userRepoProvider.get()

    private val accountRepo: AccountRepository
        get() = accountRepoProvider.get()

    private val web3Repository: Web3Repository
        get() = web3RepositoryProvider.get()

    private val participantDao: ParticipantDao
        get() = participantDaoProvider.get()

    private val appUpdateManager by lazy { AppUpdateManagerFactory.create(this) }
    private val updatedListener =
        InstallStateUpdatedListener { state ->
            if (isFinishing) return@InstallStateUpdatedListener
            if (state.installStatus() == InstallStatus.DOWNLOADED) {
                popupSnackbarForCompleteUpdate()
            }
        }

    override fun getDefaultThemeId(): Int {
        return R.style.AppTheme_NoActionBar
    }

    override fun getNightThemeId(): Int {
        return R.style.AppTheme_Night_NoActionBar
    }

    private lateinit var binding: ActivityMainBinding

    private var pendingReferralCheckJob: Job? = null

    private var isBottomNavigationGlassEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (::binding.isInitialized) updateBottomNavigationStyle()
        }

    var homeContentInset by mutableIntStateOf(0)
        private set

    override fun onResume() {
        super.onResume()
        if (!::binding.isInitialized) return
        isBottomNavigationGlassEnabled = isGlassBottomNavigationEnabled()
        maybeShowPendingReferral()
    }

    private fun updateBottomNavigationStyle() {
        val nightMode = isNightMode()
        val glassBackground = if (nightMode) R.drawable.bg_bottom_navigation_glass_night else R.drawable.bg_bottom_navigation_glass
        binding.bottomNav.apply {
            itemIconTintList = null
            isItemActiveIndicatorEnabled = false
            itemBackgroundResource = if (nightMode) R.drawable.bg_bottom_navigation_item_night else R.drawable.bg_bottom_navigation_item
            setBackgroundResource(if (isBottomNavigationGlassEnabled) glassBackground else R.drawable.bg_bottom_navigation)
        }
        binding.bottomNavBackdrop.setBackgroundResource(glassBackground)
        binding.bottomNavBackdrop.source = binding.rootView
        updateBottomNavigationLayout()
        supportsS({
            binding.bottomNavBackdrop.blurEffect =
                if (isBottomNavigationGlassEnabled) {
                    val radius = resources.getDimension(R.dimen.home_navigation_glass_blur_radius)
                    val saturation = ColorMatrix().apply { setSaturation(1.15f) }
                    RenderEffect.createColorFilterEffect(
                        ColorMatrixColorFilter(saturation),
                        RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP),
                    )
                } else {
                    null
                }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val restoreState = if (Session.checkToken()) savedInstanceState else null
        super.onCreate(restoreState)
        if (MixinApplication.get().isOldVersion()) {
            InitializeActivity.showOldVersionAlert(this)
            finish()
            return
        }
        if (BuildConfig.APPSFLYER_DEV_KEY.isNotBlank()) {
            AppsFlyerLib.getInstance().collectDataFromLauncherActivity(this)
        }
        navigationController = NavigationController()

        var deviceId = defaultSharedPreferences.getString(DEVICE_ID, null)
        if (deviceId == null) {
            deviceId = this.getStringDeviceId()
            defaultSharedPreferences.putString(DEVICE_ID, deviceId)
        } else if (isSharedDeviceId(deviceId)) {
            // Replace the shared id without signing out
            deviceId = this.getStringDeviceId()
            defaultSharedPreferences.putString(DEVICE_ID, deviceId)
        } else if (deviceId != this.getStringDeviceId()) {
            defaultSharedPreferences.remove(DEVICE_ID)
            MixinApplication.get().closeAndClear(true)
            finish()
            return
        }

        if (!Session.checkToken()) {
            forwardOneLinkIfNeeded(intent)
            run {
                startActivity(Intent(this, LandingActivity::class.java))
                finish()
                return
            }
        }

        if (Session.getAccount()?.fullName.isNullOrBlank()) {
            forwardOneLinkIfNeeded(intent)
            InitializeActivity.showSetupName(this)
            finish()
            return
        }

        if (Session.getAccount()?.hasPin == false) {
            forwardOneLinkIfNeeded(intent)
            InitializeActivity.showSetupPin(this)
            finish()
            return
        }

        if (defaultSharedPreferences.getBoolean(Account.PREF_RESTORE, false)) {
            RestoreActivity.show(this)
            finish()
            return
        }

        if (defaultSharedPreferences.getBoolean(Account.PREF_WRONG_TIME, false)) {
            InitializeActivity.showWongTime(this)
            finish()
            return
        }

        Session.getAccount()?.let {
            MixinDatabase.migrateRelatedDatabaseFilesIfNeeded(this, it)
        }

        MixinApplication.get().isOnline.set(true)
        if (checkNeedGo2MigrationPage()) {
            InitializeActivity.showDBUpgrade(this)
            finish()
            return
        }

        if (!getIsLoaded(this, false) ||
            !getIsSyncSession(this, false)
        ) {
            InitializeActivity.showLoading(this, false)
            finish()
            return
        }

        if (Session.shouldUpdateKey()) {
            InitializeActivity.showLoading(this, false)
            finish()
            return
        }
        when (
            routePendingMnemonicStartup(
                hasPendingImport = hasPendingImportMnemonic(this),
                hasSafe = Session.hasSafe(),
            )
        ) {
            PendingMnemonicStartupRoute.Continue -> Unit
            PendingMnemonicStartupRoute.ResumeAccountSetup -> {
                Timber.e("LoginFlow main_pending_import_resume_account_setup")
                InitializeActivity.showLoading(this, false)
                finish()
                return
            }
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initFragmentsFromSavedState(restoreState)
        findLoginPinGate()?.let { dialog ->
            if (hasPendingImportMnemonic(this)) {
                bindPendingMnemonicPinGate(dialog)
            } else if (defaultSharedPreferences.getBoolean(PREF_LOGIN_VERIFY, false)) {
                bindLoginVerificationPinGate(dialog)
            }
        }

        val account = Session.getAccount()
        account?.let {
            ThirdPartyUserIdentity.setUser(it)
        }

        lifecycleScope.launch(Dispatchers.IO) {
            initWalletConnect()
        }

        RxBus.listen(WCEvent::class.java)
            .autoDispose(destroyScope)
            .subscribe { e ->
                lifecycleScope.launch {
                    WalletConnectActivity.show(this@MainActivity, e)
                }
            }
        RxBus.listen(WCErrorEvent::class.java)
            .autoDispose(destroyScope)
            .subscribe {
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    WalletConnectActivity.show(this, it.error)
                }
            }

        initBottomNav()
        handlerCode(intent)

        updateSessionWhenOpen()

        checkAsync()

        RxBus.listen(TipEvent::class.java)
            .autoDispose(destroyScope)
            .subscribe { e ->
                handleTipEvent(e, deviceId)
            }
        RxBus.listen(BadgeEvent::class.java)
            .autoDispose(destroyScope)
            .subscribe { e ->
                lifecycleScope.launch {
                    when (e.badge) {
                        Account.PREF_NAV_MORE_BADGE_DISMISSED -> updateNavMoreBadge()
                    }
                }
            }

        if (Session.getAccount()?.hasPin != true) {
            TipActivity.show(this, TipType.Create, shouldWatch = true)
        } else if (Session.getTipPub().isNullOrBlank()) {
            TipActivity.show(this, TipType.Upgrade, shouldWatch = true)
        } else {
            lifecycleScope.launch {
                if (Session.hasSafe()) {
                    jobManager.addJobInBackground(RefreshAccountJob(checkTip = true))
                    val isLoginVerified: Boolean = defaultSharedPreferences.getBoolean(PREF_LOGIN_VERIFY, false)
                    val shouldGoWallet: Boolean = defaultSharedPreferences.getBoolean(PREF_LOGIN_OR_SIGN_UP, false)
                    val shouldBlockNavigation: Boolean = findMissingUtxoAddress() != null
                    Timber.e("isLoginVerified: $isLoginVerified, shouldGoWallet: $shouldGoWallet, shouldBlockNavigation: $shouldBlockNavigation")
                    if (hasPendingImportMnemonic(this@MainActivity)) {
                        if (isLoginVerified) {
                            AnalyticsTracker.trackLoginPinVerify("pin_verify")
                            showPendingMnemonicPinGate()
                        } else {
                            openPendingMnemonicNext()
                        }
                        return@launch
                    }
                    if (isLoginVerified) {
                        AnalyticsTracker.trackLoginPinVerify("pin_verify")
                        showLoginVerificationPinGate()
                    }
                    if (shouldGoWallet && !shouldBlockNavigation) {
                        openWalletTabFromLogin()
                    }
                } else {
                    CheckRegisterBottomSheetDialogFragment.newInstance()
                        .showNow(supportFragmentManager, CheckRegisterBottomSheetDialogFragment.TAG)
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            delay(10_000)
            if (MixinApplication.get().appAuth.isLocked) {
                return@launch
            }
            checkUpdate()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                PendingReferralStore.pendingCodeFlow.collect { code ->
                    if (code != null) {
                        maybeShowPendingReferral()
                    }
                }
            }
        }

        jobManager.addJobInBackground(SyncOutputJob())
        jobManager.addJobInBackground(RefreshDappJob())
        jobManager.addJobInBackground(RestoreTransactionJob())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && Session.isHomeReminderDelayPassed()) {
            RxPermissions(this)
                .request(Manifest.permission.POST_NOTIFICATIONS)
                .autoDispose(stopScope)
                .subscribe(
                    { _ -> 
                        AnalyticsTracker.setNotificationAuthStatus(this)
                    },
                    {},
                )
        }
    }

    private fun showPendingMnemonicPinGate() {
        reuseOrCreateLoginPinGate(
            existing = findLoginPinGate(),
            create = LoginVerifyBottomSheetDialogFragment::newInstance,
            bind = ::bindPendingMnemonicPinGate,
            show = { dialog ->
                dialog.showNow(supportFragmentManager, LoginVerifyBottomSheetDialogFragment.TAG)
            },
        )
    }

    private fun findLoginPinGate(): LoginVerifyBottomSheetDialogFragment? =
        supportFragmentManager.findFragmentByTag(LoginVerifyBottomSheetDialogFragment.TAG) as? LoginVerifyBottomSheetDialogFragment

    private fun bindPendingMnemonicPinGate(dialog: LoginVerifyBottomSheetDialogFragment) {
        dialog.onDismissCallback = { success, pin ->
            if (success) {
                this@MainActivity.lifecycleScope.launch {
                    openPendingMnemonicNext(pin)
                }
            }
        }
    }

    private fun showLoginVerificationPinGate() {
        reuseOrCreateLoginPinGate(
            existing = findLoginPinGate(),
            create = LoginVerifyBottomSheetDialogFragment::newInstance,
            bind = ::bindLoginVerificationPinGate,
            show = { dialog ->
                dialog.showNow(supportFragmentManager, LoginVerifyBottomSheetDialogFragment.TAG)
            },
        )
    }

    private fun bindLoginVerificationPinGate(dialog: LoginVerifyBottomSheetDialogFragment) {
        dialog.onDismissCallback = { success, _ ->
            if (success) {
                defaultSharedPreferences.putBoolean(PREF_LOGIN_VERIFY, false)
                maybeShowPendingReferral()
            }
        }
    }

    private fun forwardOneLinkIfNeeded(intent: Intent?) {
        val oneLinkUrl = intent?.dataString?.takeIf(PendingReferralStore::isOneLinkUrl) ?: return
        forwardOneLinkUrl(oneLinkUrl)
    }

    private fun forwardOneLinkUrl(oneLinkUrl: String) {
        if (BuildConfig.APPSFLYER_DEV_KEY.isBlank()) return
        AppsFlyerLib.getInstance().performDeepLinking(oneLinkUrl, false)
    }

    private fun maybeShowPendingReferral() {
        if (!canShowPendingReferral() || pendingReferralCheckJob?.isActive == true) return

        PendingReferralStore.get(this) ?: return
        pendingReferralCheckJob = lifecycleScope.launch {
            try {
                val hasBeenInvited = withContext(Dispatchers.IO) {
                    referralRepositoryProvider.get().fetchHasBeenInvitedOrNull("post_sign_up_referral")
                }

                if (!canShowPendingReferral() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    return@launch
                }
                val latestCode = PendingReferralStore.getAfterInvitedCheck(this@MainActivity, hasBeenInvited) ?: return@launch
                AnalyticsTracker.trackReferralStart(AnalyticsTracker.ReferralSource.SIGNUP)
                InputReferralBottomSheetDialogFragment
                    .newInstance(defaultValue = latestCode, isPostSignUp = true)
                    .showNow(supportFragmentManager, InputReferralBottomSheetDialogFragment.TAG)
            } finally {
                pendingReferralCheckJob = null
            }
        }
    }

    private fun canShowPendingReferral(): Boolean {
        if (!::binding.isInitialized || isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return false
        if (!Session.checkToken() || !Session.hasSafe() || Session.getAccount()?.hasPin != true) return false
        if (MixinApplication.get().appAuth.isLocked) return false
        if (defaultSharedPreferences.getBoolean(PREF_LOGIN_VERIFY, false) || hasPendingImportMnemonic(this)) return false
        if (findLoginPinGate() != null) return false
        if (supportFragmentManager.findFragmentByTag(CheckRegisterBottomSheetDialogFragment.TAG) != null) return false
        if (supportFragmentManager.findFragmentByTag(InputReferralBottomSheetDialogFragment.TAG) != null) return false
        if (supportFragmentManager.findFragmentByTag(ReferralBindPreviewBottomSheetDialogFragment.TAG) != null) return false
        return true
    }

    private suspend fun openPendingMnemonicNext(pin: String? = null): Boolean {
        val wallets = web3Repository.syncWalletsFromRoute()
        val resolution = resolvePendingMnemonicForWalletsOrNull(
            context = this,
            tip = tip,
            web3Repository = web3Repository,
            wallets = wallets,
            pin = pin,
            source = "main",
        ) ?: return false
        return when (resolution) {
            is PendingMnemonicResolution.WalletHome -> {
                Timber.e(
                    "LoginFlow pending_import_wallet_open source=main wallet_id=${resolution.walletId} category=${resolution.walletCategory}"
                )
                defaultSharedPreferences.putBoolean(PREF_LOGIN_VERIFY, false)
                val walletDestination = walletDestinationForWallet(
                    resolution.walletId,
                    resolution.walletCategory,
                )
                openWalletTabFromLogin(walletDestination)
                true
            }
            PendingMnemonicResolution.ImportMnemonic -> {
                defaultSharedPreferences.putBoolean(PREF_LOGIN_VERIFY, false)
                WalletSecurityActivity.show(this, WalletSecurityActivity.Mode.LOGIN_IMPORT_MNEMONIC, pin = pin)
                true
            }
            PendingMnemonicResolution.NeedPin -> {
                showPendingMnemonicPinGate()
                false
            }
            PendingMnemonicResolution.LocalSaveFailed -> {
                if (pin == null) {
                    showPendingMnemonicPinGate()
                } else {
                    Snackbar.make(binding.container, R.string.Save_failure, Snackbar.LENGTH_INDEFINITE)
                        .setAction(R.string.Retry) {
                            lifecycleScope.launch {
                                openPendingMnemonicNext(pin)
                            }
                        }
                        .show()
                }
                false
            }
        }
    }

    private fun openWalletTabFromLogin(walletDestination: WalletDestination? = null) {
        walletDestination?.let { destination ->
            val json = walletDestinationToJson(destination)
            defaultSharedPreferences.putString(Account.PREF_USED_WALLET, json)
            intent.putExtra(WALLET_DESTINATION, json)
        }
        binding.bottomNav.selectedItemId = R.id.nav_wallet
        switchToDestination(NavigationController.Wallet)
        intent.removeExtra(WALLET_DESTINATION)
        lastBottomNavItemId = R.id.nav_wallet
        defaultSharedPreferences.putBoolean(PREF_LOGIN_OR_SIGN_UP, false)
    }

    override fun onStart() {
        super.onStart()
        val notificationManager = getSystemService<NotificationManager>() ?: return
        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && notificationManager.areBubblesAllowedCompat()).not()) {
            notificationManager.cancelAll()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::binding.isInitialized) {
            setBottomNavigationCollapsed(false, animate = false)
            updateRailVisibility()
            updateBottomNavigationStyle()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        appUpdateManager.unregisterListener(updatedListener)
    }

    private fun updateSessionWhenOpen() {
        lifecycleScope.launch(Dispatchers.IO) {
            updateSessionIfNeeded()
            val periodicWorkRequest = PeriodicWorkRequestBuilder<SessionWorker>(
                6, TimeUnit.HOURS
            ).setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            ).build()
            WorkManager.getInstance(this@MainActivity).enqueueUniquePeriodicWork(
                "SessionWorker",
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicWorkRequest
            )
            val request = PeriodicWorkRequestBuilder<ReconnectWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(this@MainActivity).enqueueUniquePeriodicWork(
                "Reconnect", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }

    private fun checkAsync() =
        lifecycleScope.launch(Dispatchers.IO) {
            checkRoot()
            checkStorage()
            checkVersion()
            refreshStickerAlbum()
            refreshExternalSchemes()
            cleanCache()
            checkBatteryOptimization()

            if (!defaultSharedPreferences.getBoolean(PREF_SYNC_CIRCLE, false)) {
                jobManager.addJobInBackground(RefreshCircleJob())
                defaultSharedPreferences.putBoolean(PREF_SYNC_CIRCLE, true)
            }

            jobManager.addJobInBackground(RefreshOneTimePreKeysJob())
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && PropertyHelper.findValueByKey(PREF_BACKUP, false)) {
                jobManager.addJobInBackground(BackupJob())
            }

            if (defaultSharedPreferences.getInt(PREF_LOGIN_FROM, FROM_LOGIN) == FROM_EMERGENCY) {
                defaultSharedPreferences.putInt(PREF_LOGIN_FROM, FROM_LOGIN)
                delayShowModifyMobile()
            }

            if (Fiats.isRateEmpty()) {
                jobManager.addJobInBackground(RefreshFiatsJob())
            }

            val sdk = PropertyHelper.findValueByKey(PREF_DEVICE_SDK, -1)
            if (sdk == -1) {
                PropertyHelper.updateKeyValue(PREF_DEVICE_SDK, Build.VERSION.SDK_INT)
            } else if (sdk < Build.VERSION_CODES.Q && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                PropertyHelper.migration()
            }

            PropertyHelper.checkAttachmentMigrated {
                jobManager.addJobInBackground(AttachmentMigrationJob())
            }

            PropertyHelper.checkTranscriptAttachmentMigrated {
                jobManager.addJobInBackground(TranscriptAttachmentMigrationJob())
            }

            PropertyHelper.checkTranscriptAttachmentMigrated {
                jobManager.addJobInBackground(TranscriptAttachmentMigrationJob())
            }

            PropertyHelper.checkBackupMigrated {
                jobManager.addJobInBackground(BackupJob(force = true, delete = true))
            }
            PropertyHelper.checkFtsMigrated {
                jobManager.addJobInBackground(MigratedFts4Job())
            }

            PropertyHelper.checkCleanupThumb {
                jobManager.addJobInBackground(CleanupThumbJob())
            }

            PropertyHelper.checkCleanupQuoteContent {
                jobManager.addJobInBackground(CleanupQuoteContentJob(-1L))
            }

            PropertyHelper.checkInscriptionMigrated {
                jobManager.addJobInBackground(InscriptionMigrationJob())
            }

            PropertyHelper.checkInscriptionCollectionMigrated {
                jobManager.addJobInBackground(InscriptionCollectionMigrationJob())
            }

            jobManager.addJobInBackground(RefreshContactJob())
            jobManager.addJobInBackground(RefreshSafeAccountsJob())
            jobManager.addJobInBackground(CleanupMarketJob())

            jobManager.addJobInBackground(RefreshWeb3Job())
        }

    private suspend fun updateSessionIfNeeded() {
        try {
            val account = Session.getAccount()
            if (account == null) {
                Timber.w("Session update failed: No active account")
                return
            }

            val response = accountRepo.updateSession(SessionRequest())
            if (response.isSuccess) {
                Timber.e("Session updated successfully")
            } else if (response.errorCode >= SERVER) {
                delay(1000)
                updateSessionIfNeeded()
            } else {
                Timber.e("Session update failed with error code: ${response.errorCode}")
            }
        } catch (e: Exception) {
            Timber.e(e, "Error updating session")
        }
    }

    private fun handleTipEvent(
        e: TipEvent,
        deviceId: String,
    ) {
        val nodeCounter = e.nodeCounter
        if (nodeCounter == 1) {
            val tipType = if (Session.getAccount()?.hasPin == true) TipType.Upgrade else TipType.Create
            TipActivity.show(this, TipBundle(tipType, deviceId, TryConnecting, tipEvent = e))
        } else if (nodeCounter > 1) {
            TipActivity.show(this, TipBundle(TipType.Change, deviceId, TryConnecting, tipEvent = e))
        } else {
            reportException(IllegalStateException("Receive TipEvent nodeCounter < 1"))
        }
    }

    @SuppressLint("RestrictedApi")
    private fun checkNeedGo2MigrationPage(): Boolean {
        val dbFile =
            Session.getAccount()?.identityNumber?.let { identityNumber ->
                val scopedDbFile = databaseFile(this, identityNumber)
                if (scopedDbFile.exists()) {
                    scopedDbFile
                } else {
                    null
                }
            } ?: return false
        val currentVersion =
            try {
                readVersion(dbFile)
            } catch (_: Exception) {
                0
            }
        return currentVersion > MINI_VERSION && CURRENT_VERSION != currentVersion
    }

    @SuppressLint("BatteryLife")
    private fun checkBatteryOptimization() {
        val batteryOptimize = defaultSharedPreferences.getLong(PREF_BATTERY_OPTIMIZE, 0)
        val cur = System.currentTimeMillis()
        if (cur - batteryOptimize > INTERVAL_24_HOURS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !RomUtil.isEmui) {
                getSystemService<ActivityManager>()?.let { am ->
                    if (am.isBackgroundRestricted) {
                        BatteryOptimizationDialogActivity.show(this)
                    }
                }
            } else {
                getSystemService<PowerManager>()?.let { pm ->
                    if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                        BatteryOptimizationDialogActivity.show(this)
                    }
                }
            }
            defaultSharedPreferences.putLong(PREF_BATTERY_OPTIMIZE, cur)
        }
    }

    private fun delayShowModifyMobile() =
        lifecycleScope.launch {
            delay(2000)
            MaterialAlertDialogBuilder(this@MainActivity, R.style.MixinAlertDialogTheme)
                .setTitle(getString(R.string.setting_emergency_change_mobile))
                .setPositiveButton(R.string.Change) { dialog, _ ->
                    supportFragmentManager.inTransaction {
                        setCustomAnimations(
                            R.anim.slide_in_bottom,
                            R.anim.slide_out_bottom,
                            R.anim.slide_in_bottom,
                            R.anim.slide_out_bottom,
                        )
                            .add(R.id.root_view, VerifyFragment.newInstance(VerifyFragment.FROM_PHONE))
                            .addToBackStack(null)
                        dialog.dismiss()
                    }
                }
                .setNegativeButton(R.string.Later) { dialog, _ ->
                    dialog.dismiss()
                }
                .show()
        }

    private fun checkRoot() {
        if (RootUtil.isDeviceRooted &&
            defaultSharedPreferences.getBoolean(
                Account.PREF_BIOMETRICS,
                false,
            )
        ) {
            BiometricUtil.deleteKey(this)
        }
    }

    private fun refreshStickerAlbum() =
        runIntervalTask(RefreshStickerAlbumJob.PREF_REFRESH_STICKER_ALBUM, INTERVAL_24_HOURS) {
            jobManager.addJobInBackground(RefreshStickerAlbumJob())
        }

    private fun refreshExternalSchemes() =
        runIntervalTask(RefreshExternalSchemeJob.PREF_REFRESH_EXTERNAL_SCHEMES, INTERVAL_24_HOURS) {
            jobManager.addJobInBackground(RefreshExternalSchemeJob())
        }

    private fun cleanCache() =
        runIntervalTask(CleanCacheJob.PREF_CLEAN_CACHE_SCHEMES, INTERVAL_7_DAYS) {
            jobManager.addJobInBackground(CleanCacheJob())
        }

    private fun checkUpdate() {
        appUpdateManager.registerListener(updatedListener)
        appUpdateManager.appUpdateInfo.addOnSuccessListener { appUpdateInfo ->
            if (appUpdateInfo.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                (appUpdateInfo.clientVersionStalenessDays() ?: -1) >= 1 &&
                appUpdateInfo.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)
            ) {
                try {
                    appUpdateManager.startUpdateFlowForResult(
                        appUpdateInfo,
                        this,
                        AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE),
                        0x01,
                    )
                } catch (_: IntentSender.SendIntentException) {
                }
            } else if (appUpdateInfo.installStatus() == InstallStatus.DOWNLOADED) {
                popupSnackbarForCompleteUpdate()
            } else if (appUpdateInfo.installStatus() == InstallStatus.INSTALLED) {
                appUpdateManager.unregisterListener(updatedListener)
            }
        }
    }

    private fun checkStorage() {
        val lastTime = defaultSharedPreferences.getLong(PREF_CHECK_STORAGE, 0)
        if (System.currentTimeMillis() - lastTime > INTERVAL_24_HOURS) {
            defaultSharedPreferences.putLong(PREF_CHECK_STORAGE, System.currentTimeMillis())
            checkStorageNotLow(
                {
                    lifecycleScope.launch {
                        alertDialogBuilder()
                            .setTitle(R.string.storage_low_title)
                            .setMessage(R.string.storage_low_message)
                            .setCancelable(false)
                            .setNegativeButton(getString(R.string.I_know)) { dialog, _ ->
                                dialog.dismiss()
                            }
                            .show()
                    }
                },
                {
                },
            )
        }
    }

    private fun checkVersion(){
        val saveVersion = defaultSharedPreferences.getInt(APP_VERSION, -1)
        if (saveVersion != BuildConfig.VERSION_CODE) {
            if (saveVersion != -1) {
                Timber.e("Old Version: $saveVersion")
            }
            Timber.e("Current Version: Mixin${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})")
            defaultSharedPreferences.putInt(APP_VERSION, BuildConfig.VERSION_CODE)
        }
    }

    private fun popupSnackbarForCompleteUpdate() {
        if (isFinishing) return
        Snackbar.make(
            binding.container,
            getString(R.string.update_downloaded),
            Snackbar.LENGTH_INDEFINITE,
        ).apply {
            setAction(getString(R.string.RESTART)) { appUpdateManager.completeUpdate() }
            setActionTextColor(getColor(R.color.colorAccent))
            show()
        }
    }

    private suspend fun initWalletConnect() {
        if (!WalletConnect.isEnabled()) return
        walletConnectInitMutex.withLock {
            if (isWalletConnectInitialized) return
            withContext(Dispatchers.IO) {
                try {
                    // Access initializes the WalletConnect singleton.
                    @Suppress("UNUSED_EXPRESSION")
                    WalletConnectV2
                    val classicWalletId = web3Repository.getClassicWalletId()
                    Web3Signer.init(
                        { classicWalletId },
                        { walletId ->
                            runBlocking(Dispatchers.IO) { web3Repository.getAddresses(walletId) }
                        },
                        { walletId ->
                            runBlocking(Dispatchers.IO) { web3Repository.findWalletById(walletId) }
                        },
                    )
                    val initialTarget = loadInitialWalletDestination().walletSelectionTarget()
                    if (initialTarget != null) {
                        val wallet = web3Repository.findWalletById(initialTarget.walletId)
                        val category = wallet?.category ?: initialTarget.category
                        val hasLocalKey = wallet?.hasLocalPrivateKey ?: (category == WalletCategory.CLASSIC.value)
                        if (initialTarget.walletId != Web3Signer.currentWalletId ||
                            category != Web3Signer.currentWalletCategory ||
                            hasLocalKey != Web3Signer.hasLocalPrivateKey
                        ) {
                            val addresses = if (isWalletConnectSigningEligible(category, hasLocalKey)) {
                                web3Repository.getAddresses(initialTarget.walletId)
                            } else {
                                emptyList()
                            }
                            Web3Signer.setWallet(initialTarget.walletId, category, hasLocalKey) { queryWalletId ->
                                if (queryWalletId == initialTarget.walletId) addresses else emptyList()
                            }
                        }
                    }
                    isWalletConnectInitialized = true
                } catch (e: Exception) {
                    Timber.e("Failed to initialize WalletConnect: ${e.message}")
                    reportException(e)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlerCode(intent)
    }

    override fun recreate() {
        super.recreate()
        intent.replaceExtras(Bundle())
    }

    fun showCapture(scan: Boolean) {
        getScanResult.launch(Pair(ARGS_SHOW_SCAN, scan))
    }

    private val getScanResult =
        registerForActivityResult(CaptureActivity.CaptureContract()) { data ->
            if (data != null) {
                handlerCode(data)
            }
        }

    private var bottomSheet: DialogFragment? = null
    private var alertDialog: Dialog? = null

    fun handlerCode(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_EMBEDDING_RELAYOUT, false)) return
        intent.getBundleExtra(ConversationEmbedding.EXTRA_CONVERSATION)?.let { extras ->
            clearCodeAfterConsume(intent, ConversationEmbedding.EXTRA_CONVERSATION)
            binding.bottomNav.selectedItemId = R.id.nav_chat
            ConversationEmbedding.conversationIntent(this, extras)?.let(::startActivity)
            return
        }
        if (
            consumeOneLinkIntentIfNeeded(
                action = intent.action,
                dataString = intent.dataString,
                onForwardOneLink = ::forwardOneLinkUrl,
                onClearData = { intent.data = null },
            )
        ) {
            binding.bottomNav.selectedItemId = R.id.nav_chat
            return
        }
        if (intent.hasExtra(SCAN)) {
            val scan = intent.getStringExtra(SCAN)!!
            bottomSheet?.dismiss()
            showScanBottom(scan)
            clearCodeAfterConsume(intent, SCAN)
        } else if (intent.hasExtra(URL) || (intent.action == Intent.ACTION_VIEW && intent.categories?.contains(Intent.CATEGORY_BROWSABLE) == true)) {
            val url = intent.getStringExtra(URL) ?: intent.data?.toString() ?: return
            bottomSheet?.dismiss()
            bottomSheet = LinkBottomSheetDialogFragment.newInstance(url, LinkBottomSheetDialogFragment.FROM_SCAN)
            bottomSheet?.showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
            clearCodeAfterConsume(intent, URL)
        } else if (intent.hasExtra(WALLET)) {
            intent.getStringExtra(WALLET_DESTINATION)?.let { json ->
                if (walletDestinationFromJson(json) != null) {
                    defaultSharedPreferences.putString(Account.PREF_USED_WALLET, json)
                }
            }
            val openSelector = intent.getBooleanExtra(OPEN_WALLET_SELECTOR, false)
            if (openSelector) {
                pendingOpenWalletSelector = true
                clearCodeAfterConsume(intent, OPEN_WALLET_SELECTOR)
            }
            if (binding.bottomNav.selectedItemId == R.id.nav_wallet && openSelector) {
                pendingOpenWalletSelector = false
                switchToDestination(NavigationController.Wallet)
                findFragmentByTagTyped<WalletFragment>(NavigationController.Wallet.tag)?.requestOpenWalletSelector()
            } else {
                binding.bottomNav.selectedItemId = R.id.nav_wallet
            }
            if (intent.getBooleanExtra(BUY, false)) {
                WalletActivity.showBuy(
                    this, false, null, null,
                    source = intent.getStringExtra(CalculateFragment.ARGS_BUY_SOURCE) ?: AnalyticsTracker.TradeSource.WALLET_HOME,
                )
                clearCodeAfterConsume(intent, CalculateFragment.ARGS_BUY_SOURCE)
                clearCodeAfterConsume(intent, BUY)
            }
            clearCodeAfterConsume(intent, WALLET_DESTINATION)
            clearCodeAfterConsume(intent, WALLET)
        } else if (intent.hasExtra(TRANSFER)) {
            val userId = intent.getStringExtra(TRANSFER) ?: return
            if (Session.getAccount()?.hasPin == true) {
                if (
                    RecoveryReminderBottomSheetDialogFragment.showForRiskAction(supportFragmentManager) {
                        lifecycleScope.launch {
                            val user = userRepo.refreshUser(userId) ?: return@launch
                            val bottom = TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_TRANSFER)
                                .apply {
                                    asyncOnAsset = { selectedAsset ->
                                        this@MainActivity.defaultSharedPreferences.putString(ASSET_PREFERENCE, selectedAsset.assetId)
                                        WalletActivity.navigateToWalletActivity(this@MainActivity, buildTransferBiometricItem(user, selectedAsset, "", null, null, null))
                                    }
                                }
                            bottom.show(supportFragmentManager, TokenListBottomSheetDialogFragment.TAG)
                        }
                    }
                ) {
                    clearCodeAfterConsume(intent, TRANSFER)
                    return
                }
                lifecycleScope.launch {
                    val user = userRepo.refreshUser(userId) ?: return@launch
                    val bottom = TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_TRANSFER)
                        .apply {
                            asyncOnAsset = { selectedAsset ->
                                this@MainActivity.defaultSharedPreferences.putString(ASSET_PREFERENCE, selectedAsset.assetId)
                                WalletActivity.navigateToWalletActivity(this@MainActivity, buildTransferBiometricItem(user, selectedAsset, "", null, null,null))
                            }
                        }
                    bottom.show(supportFragmentManager, TokenListBottomSheetDialogFragment.TAG)
                }
            } else {
                toast(R.string.transfer_without_pin)
            }
            clearCodeAfterConsume(intent, TRANSFER)
        } else if (intent.extras != null && intent.extras!!.getString("conversation_id", null) != null) {
            showDialog()
            val conversationId = intent.extras!!.getString("conversation_id")!!
            clearCodeAfterConsume(intent, "conversation_id")
            Maybe.just(conversationId).map {
                val innerIntent: Intent?
                var conversation = conversationDao.findConversationById(conversationId)
                if (conversation == null) {
                    val response =
                        conversationService.getConversation(conversationId).execute().body()
                    if (response != null && response.isSuccess) {
                        response.data?.let { data ->
                            var ownerId: String = data.creatorId
                            if (data.category == ConversationCategory.CONTACT.name) {
                                ownerId =
                                    data.participants.find { p -> p.userId != Session.getAccountId() }!!.userId
                            } else if (data.category == ConversationCategory.GROUP.name) {
                                ownerId = data.creatorId
                            }
                            var c = conversationDao.findConversationById(data.conversationId)
                            if (c == null) {
                                c =
                                    Conversation(
                                        data.conversationId,
                                        ownerId,
                                        data.category,
                                        data.name,
                                        data.iconUrl,
                                        data.announcement,
                                        data.codeUrl,
                                        "",
                                        data.createdAt,
                                        null,
                                        null,
                                        null,
                                        0,
                                        ConversationStatus.SUCCESS.ordinal,
                                        null,
                                    )
                                conversation = c
                                conversationDao.upsert(c)
                            } else {
                                conversationDao.updateConversation(
                                    data.conversationId,
                                    ownerId,
                                    data.category,
                                    data.name,
                                    data.iconUrl,
                                    data.announcement,
                                    data.muteUntil,
                                    data.createdAt,
                                    data.expireIn,
                                    ConversationStatus.SUCCESS.ordinal,
                                )
                            }

                            val participants = mutableListOf<Participant>()
                            val userIdList = mutableListOf<String>()
                            for (p in data.participants) {
                                val item =
                                    Participant(conversationId, p.userId, p.role, p.createdAt!!)
                                if (p.role == ParticipantRole.OWNER.name) {
                                    participants.add(0, item)
                                } else {
                                    participants.add(item)
                                }

                                val u = userDao.findUser(p.userId)
                                if (u == null) {
                                    userIdList.add(p.userId)
                                }
                            }
                            if (userIdList.isNotEmpty()) {
                                jobManager.addJobInBackground(RefreshUserJob(userIdList))
                            }
                            participantDao.insertList(participants)
                        }
                    }
                }
                if (conversation?.isGroupConversation() == true) {
                    innerIntent = ConversationActivity.putIntent(this, conversationId)
                } else {
                    var user = userDao.findOwnerByConversationId(conversationId)
                    if (user == null) {
                        val response =
                            userService.getUserById(conversation!!.ownerId!!).execute()
                                .body()
                        if (response != null && response.isSuccess) {
                            response.data?.let { u ->
                                runBlocking { userRepo.upsert(u) }
                                user = u
                            }
                        }
                    }
                    innerIntent = ConversationActivity.putIntent(this, conversationId, user?.userId)
                }
                runOnUiThread { dismissDialog() }
                innerIntent
            }.subscribeOn(Schedulers.io()).observeOn(AndroidSchedulers.mainThread())
                .autoDispose(stopScope).subscribe(
                    {
                        it?.let { intent ->
                            this.startActivity(intent)
                        }
                    },
                    {
                        dismissDialog()
                        ErrorHandler.handleError(it)
                    },
                )
        } else if (intent.hasExtra(WALLET_CONNECT)) {
            val wcUrl = requireNotNull(intent.getStringExtra(WALLET_CONNECT))
            clearCodeAfterConsume(intent, WALLET_CONNECT)
            lifecycleScope.launch {
                initWalletConnect()
                WalletConnect.connect(wcUrl)
            }
        }
    }

    private fun <T> requireMixinData(
        response: MixinResponse<T>,
        action: String,
    ): T {
        if (!response.isSuccess) {
            throw IllegalStateException("$action failed: ${response.errorDescription}")
        }
        return requireNotNull(response.data) { "$action returned empty data" }
    }

    private fun requireMixinSuccess(
        response: MixinResponse<*>,
        action: String,
    ) {
        if (!response.isSuccess) {
            throw IllegalStateException("$action failed: ${response.errorDescription}")
        }
    }

    private fun showDialog() {
        alertDialog?.dismiss()
        alertDialog =
            indeterminateProgressDialog(message = R.string.Please_wait_a_bit).apply {
                show()
            }
    }

    private fun dismissDialog() {
        alertDialog?.dismiss()
        alertDialog = null
    }

    private fun clearCodeAfterConsume(
        intent: Intent,
        code: String,
    ) {
        intent.removeExtra(code)
    }

    private fun showScanBottom(scan: String) {
        if (scan.isLightningUrl() || scan.isExternalTransferUrl()) {
            LinkBottomSheetDialogFragment.newInstance(scan).show(
                supportFragmentManager,
                LinkBottomSheetDialogFragment.TAG
            )
        } else {
            bottomSheet = QrScanBottomSheetDialogFragment.newInstance(scan)
            bottomSheet?.showNow(supportFragmentManager, QrScanBottomSheetDialogFragment.TAG)
        }
    }

    private fun initBottomNav() {
        updateBottomNavigationStyle()
        binding.apply {
            bottomNav.setOnApplyWindowInsetsListener(null)
            bottomNav.setPadding(0, 0, 0, 0)
            // The backdrop re-records the root view's children by reference, so their content updates
            // without invalidating it every frame. Only layout changes (fragment switches) need a re-record.
            rootView.viewTreeObserver.addOnGlobalLayoutListener {
                if (bottomNavBackdrop.isVisible) bottomNavBackdrop.invalidate()
            }
            supportFragmentManager.addOnBackStackChangedListener { updateBottomNavigationLayout() }
            bottomNav.menu.findItem(lastBottomNavItemId).isChecked = true

            bottomNav.setOnItemSelectedListener {
                if (isRestoringBottomNavSelection) {
                    isRestoringBottomNavSelection = false
                    return@setOnItemSelectedListener true
                }
                setBottomNavigationCollapsed(false)
                handleNavigationItemSelected(it.itemId)
                return@setOnItemSelectedListener it.itemId in listOf(R.id.nav_chat, R.id.nav_wallet, R.id.nav_more, R.id.nav_market)
            }
            ConversationEmbedding.updateHomeSection(homeSectionFor(lastBottomNavItemId))
            observeEmbeddedSplits()
        }

        updateRailVisibility()

        lifecycleScope.launch {
            binding.bottomNav.getOrCreateBadge(R.id.nav_wallet).apply {
                isVisible = false
                backgroundColor = this@MainActivity.colorFromAttribute(R.attr.badge_red)
            }
            updateNavMoreBadge()
        }
    }

    private fun setupHomeRail() {
        binding.homeRail.setContent {
            HomeRail(
                viewModel = homeFilterViewModel,
                compactLandscape = homeRailModeState.value == HomeRailMode.CompactLandscape,
                sectionId = currentSectionId.intValue,
                showWalletBadge = walletBadgeVisible.value,
                showMoreBadge = moreBadgeVisible.value,
                onFilterSelected = { filter ->
                    homeFilterViewModel.select(filter)
                    binding.bottomNav.selectedItemId = R.id.nav_chat
                },
                onSectionSelected = { itemId ->
                    binding.bottomNav.selectedItemId = itemId
                },
            )
        }
    }

    private fun updateNavMoreBadge() {
        val dismissed = defaultSharedPreferences.getBoolean(Account.PREF_NAV_MORE_BADGE_DISMISSED, false)
        binding.bottomNav.getOrCreateBadge(R.id.nav_more).apply {
            isVisible = !dismissed
            backgroundColor = this@MainActivity.colorFromAttribute(R.attr.badge_red)
        }
        syncRailBadges()
    }

    private fun syncRailBadges() {
        walletBadgeVisible.value = binding.bottomNav.getBadge(R.id.nav_wallet)?.isVisible == true
        moreBadgeVisible.value = binding.bottomNav.getBadge(R.id.nav_more)?.isVisible == true
    }

    private fun switchToDestination(destination: NavigationController.Destination) {
        val fm = supportFragmentManager
        var fragment = fm.findFragmentByTag(destination.tag)
        val openSelector = if (destination == NavigationController.Wallet) {
            pendingOpenWalletSelector.also { pendingOpenWalletSelector = false }
        } else {
            false
        }
        if (fragment == null) {
            fragment = when (destination) {
                is NavigationController.ConversationList -> ConversationListFragment.newInstance()
                is NavigationController.Wallet -> {
                    val initialWalletDestination = loadInitialWalletDestination()
                    WalletFragment.newInstance(initialWalletDestination, openSelector)
                }
                is NavigationController.Explore -> ExploreFragment()
                is NavigationController.Market -> MarketFragment()
            }
        } else if (fragment is WalletFragment) {
            fragment.selectWalletDestination(loadInitialWalletDestination())
            if (openSelector) {
                fragment.requestOpenWalletSelector()
            }
        }

        navigationController.navigate(fm, destination, fragment)
    }

    private fun loadInitialWalletDestination(): WalletDestination {
        intent.getStringExtra(WALLET_DESTINATION)?.let { json ->
            walletDestinationFromJson(json)?.let { return it }
        }

        val walletPref = defaultSharedPreferences.getString(
            Account.PREF_USED_WALLET, null
        )

        return walletPref?.let(::walletDestinationFromJson) ?: WalletDestination.Privacy
    }

    private fun handleNavigationItemSelected(itemId: Int) {
        when (itemId) {
            R.id.nav_chat -> {
                AnalyticsTracker.trackHomeTabSwitch(AnalyticsTracker.HomeTabMethod.CHATS)
                switchToDestination(NavigationController.ConversationList)
                lastBottomNavItemId = itemId
                syncHomeSection(itemId)
            }

            R.id.nav_wallet -> {
                AnalyticsTracker.trackHomeTabSwitch(AnalyticsTracker.HomeTabMethod.WALLETS)
                Timber.e("nav_wallet: ${Session.getAccount()?.hasPin}")
                if (Session.getAccount()?.hasPin == true) {
                    lifecycleScope.launch {
                        val missingUtxoAddress = findMissingUtxoAddress()
                        if (missingUtxoAddress != null) {
                            showWalletMissingBtcAddressFragment(missingUtxoAddress)
                            isRestoringBottomNavSelection = true
                            binding.bottomNav.selectedItemId = lastBottomNavItemId
                            return@launch
                        }
                        switchToDestination(NavigationController.Wallet)
                        lastBottomNavItemId = itemId
                        syncHomeSection(itemId)
                    }
                } else {
                    val id = requireNotNull(defaultSharedPreferences.getString(DEVICE_ID, null)) { "required deviceId can not be null" }
                    TipActivity.show(this, TipBundle(TipType.Create, id, TryConnecting))
                }
                findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideCircles()
            }

            R.id.nav_market -> {
                AnalyticsTracker.trackMoreTabSwitch(AnalyticsTracker.MoreTabMethod.MARKETS)
                switchToDestination(NavigationController.Market)
                lastBottomNavItemId = itemId
                syncHomeSection(itemId)
                findFragmentByTagTyped<MarketFragment>(NavigationController.Market.tag)?.updateUI()

                findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideCircles()
            }

            R.id.nav_more -> {
                AnalyticsTracker.trackHomeTabSwitch(AnalyticsTracker.HomeTabMethod.MORE)
                AnalyticsTracker.trackMoreTabSwitch(AnalyticsTracker.MoreTabMethod.BOTS)
                if (!defaultSharedPreferences.getBoolean(Account.PREF_NAV_MORE_BADGE_DISMISSED, false)) {
                    defaultSharedPreferences.putBoolean(Account.PREF_NAV_MORE_BADGE_DISMISSED, true)
                    RxBus.publish(BadgeEvent(Account.PREF_NAV_MORE_BADGE_DISMISSED))
                }
                switchToDestination(NavigationController.Explore)
                lastBottomNavItemId = itemId
                syncHomeSection(itemId)
                findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideCircles()
            }

            else -> {
                findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideCircles()
            }
        }
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideContainer()
    }

    private suspend fun findMissingUtxoAddress(): MissingUtxoAddress? {
        return withContext(Dispatchers.IO) {
            if (!defaultSharedPreferences.getBoolean(Account.PREF_WEB3_ADDRESSES_SYNCED, false)) return@withContext null
            val wallets = web3Repository.getAllWallets().filter { walletItem ->
                walletItem.category == WalletCategory.CLASSIC.value || (walletItem.category == WalletCategory.IMPORTED_MNEMONIC.value && walletItem.hasLocalPrivateKey)
            }
            if (wallets.isEmpty()) return@withContext null
            val missingUtxoAddresses = wallets.mapNotNull { walletItem ->
                val addresses = web3Repository.getAddresses(walletItem.id)
                CryptoWalletHelper.missingUtxoAddress(
                    chainIds = addresses.map { it.chainId },
                )
            }
            return@withContext when {
                MissingUtxoAddress.PEARL in missingUtxoAddresses -> MissingUtxoAddress.PEARL
                MissingUtxoAddress.BITCOIN in missingUtxoAddresses -> MissingUtxoAddress.BITCOIN
                MissingUtxoAddress.LITECOIN in missingUtxoAddresses -> MissingUtxoAddress.LITECOIN
                else -> null
            }
        }
    }

    private fun showWalletMissingBtcAddressFragment(missingUtxoAddress: MissingUtxoAddress) {
        val fragment = supportFragmentManager.findFragmentByTag(WalletMissingBtcAddressFragment.TAG)
        if (fragment != null) return
        val newFragment = WalletMissingBtcAddressFragment
            .newInstance(
                showPearlTitle = missingUtxoAddress == MissingUtxoAddress.PEARL,
                showLitecoinTitle = missingUtxoAddress == MissingUtxoAddress.LITECOIN,
            )
        supportFragmentManager
            .beginTransaction()
            .setReorderingAllowed(true)
            .add(R.id.internal_container, newFragment, WalletMissingBtcAddressFragment.TAG)
            .addToBackStack(WalletMissingBtcAddressFragment.TAG)
            .commitAllowingStateLoss()
    }

    override fun onWalletMissingBtcAddressPinSuccess() {
        Timber.e("onWalletMissingBtcAddressPinSuccess")
        supportFragmentManager.popBackStack(WalletMissingBtcAddressFragment.TAG, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        val fragment = supportFragmentManager.findFragmentByTag(WalletMissingBtcAddressFragment.TAG)
        if (fragment != null) {
            supportFragmentManager
                .beginTransaction()
                .remove(fragment)
                .commitAllowingStateLoss()
        }
        binding.bottomNav.selectedItemId = R.id.nav_wallet
        switchToDestination(NavigationController.Wallet)
        lastBottomNavItemId = R.id.nav_wallet
        syncHomeSection(R.id.nav_wallet)
    }

    private inline fun <reified T : Fragment> findFragmentByTagTyped(tag: String): T? =
        supportFragmentManager.findFragmentByTag(tag) as? T

    private var embeddedSecondaries: List<ActivityStack> = emptyList()
    private var homeRailComposed = false
    private val homeRailModeState = mutableStateOf(HomeRailMode.None)

    override fun onWindowLayoutModeChanged() {
        updateRailVisibility()
    }
    private var homeSearchOpen = false

    // Search covers the whole window on large screens, so the rail steps aside while it is open.
    fun setHomeSearchOpen(open: Boolean) {
        homeSearchOpen = open
        updateRailVisibility()
    }

    private fun updateRailVisibility() {
        if (!::binding.isInitialized) return
        homeRailModeState.value = homeRailMode()
        val showRail = homeRailModeState.value != HomeRailMode.None
        binding.homeRail.isVisible = showRail && !homeSearchOpen
        binding.bottomNav.isVisible = !showRail
        updateBottomNavigationLayout()
        if (showRail) {
            if (!homeRailComposed) {
                homeRailComposed = true
                setupHomeRail()
            }
        } else if (homeRailComposed) {
            binding.homeRail.disposeComposition()
            homeRailComposed = false
        }
    }

    private fun updateBottomNavigationLayout() {
        // Pages pushed onto the tabs are not inset-aware, so they keep the content above the navigation.
        val overlayContent = supportFragmentManager.backStackEntryCount == 0
        binding.bottomNavBackdrop.isVisible = isBottomNavigationGlassEnabled && overlayContent && binding.bottomNav.isVisible
        bottomNavExpandedHeight = binding.bottomNav.homeNavigationExpandedHeight()
        applyBottomNavigationCollapse(bottomNavCollapseProgress)
        if (!overlayContent || !binding.bottomNav.isVisible) setBottomNavigationCollapsed(false, animate = false)
        val bottomInset = if (binding.bottomNav.isVisible) {
            bottomNavExpandedHeight + binding.bottomNav.marginBottom + resources.getDimensionPixelSize(R.dimen.padding8)
        } else {
            0
        }
        homeContentInset = if (overlayContent) bottomInset else 0
        binding.rootView.updatePadding(bottom = if (overlayContent) 0 else bottomInset)
    }

    private var bottomNavCollapsed = false
    private var bottomNavCollapseProgress = 0f
    private var bottomNavExpandedHeight = 0
    private var bottomNavCollapseAnimator: ValueAnimator? = null
    private var homeScrollDistance = 0

    fun onHomeContentScrolled(dy: Int) {
        if (dy == 0) return
        if ((dy > 0) != (homeScrollDistance > 0)) homeScrollDistance = 0
        homeScrollDistance += dy
        if (abs(homeScrollDistance) >= ViewConfiguration.get(this).scaledTouchSlop) {
            setBottomNavigationCollapsed(homeScrollDistance > 0)
        }
    }

    fun setBottomNavigationCollapsed(collapsed: Boolean, animate: Boolean = true) {
        if (!::binding.isInitialized) return
        val target = collapsed && binding.bottomNav.isVisible && supportFragmentManager.backStackEntryCount == 0
        if (target == bottomNavCollapsed) return
        bottomNavCollapsed = target
        homeScrollDistance = 0
        bottomNavCollapseAnimator?.cancel()
        val end = if (target) 1f else 0f
        if (!animate) {
            applyBottomNavigationCollapse(end)
            return
        }
        bottomNavCollapseAnimator = ValueAnimator.ofFloat(bottomNavCollapseProgress, end).apply {
            duration = 250
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { applyBottomNavigationCollapse(it.animatedValue as Float) }
            start()
        }
    }

    private fun applyBottomNavigationCollapse(progress: Float) {
        bottomNavCollapseProgress = progress
        binding.bottomNav.applyHomeNavigationCollapse(progress, bottomNavExpandedHeight)
    }

    private fun observeEmbeddedSplits() {
        if (SplitController.getInstance(this).splitSupportStatus != SplitController.SplitSupportStatus.SPLIT_AVAILABLE) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SplitController.getInstance(this@MainActivity).splitInfoList(this@MainActivity).collect { infos ->
                    embeddedSecondaries = infos.map { it.secondaryActivityStack }
                    updateRailVisibility()
                }
            }
        }
    }

    private fun homeSectionFor(itemId: Int): ConversationEmbedding.HomeSection = when (itemId) {
        R.id.nav_wallet -> ConversationEmbedding.HomeSection.WALLET
        R.id.nav_market -> ConversationEmbedding.HomeSection.MARKET
        R.id.nav_more -> ConversationEmbedding.HomeSection.MORE
        else -> ConversationEmbedding.HomeSection.CHAT
    }

    private fun syncHomeSection(itemId: Int) {
        val section = homeSectionFor(itemId)
        val changed = ConversationEmbedding.homeSection != section
        ConversationEmbedding.updateHomeSection(section)
        if (changed) closeEmbeddedSecondaries()
    }

    private fun closeEmbeddedSecondaries() {
        val embedding = ActivityEmbeddingController.getInstance(this)
        if (!embedding.isActivityEmbedded(this)) return
        if (WindowSdkExtensions.getInstance().extensionVersion >= 5) {
            val stacks = embeddedSecondaries.toSet()
            if (stacks.isNotEmpty()) embedding.finishActivityStacks(stacks)
        } else {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(EXTRA_EMBEDDING_RELAYOUT, true),
            )
        }
    }

    fun showUpdate(releaseUrl: String?) {
        if (isPlayStoreInstalled()) {
            appUpdateManager
                .appUpdateInfo
                .addOnSuccessListener { appUpdateInfo ->
                    if (appUpdateInfo.updateAvailability()
                        == UpdateAvailability.UPDATE_AVAILABLE
                    ) {
                        appUpdateManager.startUpdateFlowForResult(
                            appUpdateInfo,
                            activityResultLauncher,
                            AppUpdateOptions.newBuilder(AppUpdateType.IMMEDIATE).build()
                        )
                    } else {
                        openMarket()
                        Timber.e("No availability Update")
                    }
                }
                .addOnFailureListener { e ->
                    openMarket()
                    Timber.e(e)
                }
                .addOnCanceledListener {
                    Timber.e("Update cancel")
                }
        } else {
            releaseUrl?.let { url ->
                openExternalUrl(url)
            }
        }
    }

    private val activityResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            // Handle the case where the update was not successful
            openMarket()
        } else {
            defaultSharedPreferences.putLong(
                ReminderBottomSheetDialogFragment.PREF_NEW_VERSION,
                System.currentTimeMillis(),
            )
        }
    }

    fun hideSearchLoading() {
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.hideSearchLoading()
    }

    fun closeSearch() {
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.closeSearch()
    }

    fun showSearchLoading() {
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.showSearchLoading()
    }

    fun selectCircle(
        name: String?,
        circleId: String?,
    ) {
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.selectCircle(name, circleId)
    }

    fun sortAction() {
        findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)?.sortAction()
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_F && event?.isCtrlPressed == true) {
            val hasOverlay =
                supportFragmentManager.findFragmentByTag(SearchMessageFragment.TAG) != null ||
                    supportFragmentManager.findFragmentByTag(SearchSingleFragment.TAG) != null ||
                    supportFragmentManager.findFragmentByTag(ConversationCircleEditFragment.TAG) != null
            val conversationListFragment = findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)
            if (!hasOverlay && conversationListFragment != null && conversationListFragment.isAdded && conversationListFragment.isVisible) {
                conversationListFragment.openSearch()
                return true
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ESCAPE && event != null && !event.isCanceled && event.hasNoModifiers()) {
            val conversationListFragment = findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)
            val hasOverlay =
                supportFragmentManager.findFragmentByTag(SearchMessageFragment.TAG) != null ||
                    supportFragmentManager.findFragmentByTag(SearchSingleFragment.TAG) != null ||
                    supportFragmentManager.findFragmentByTag(ConversationCircleEditFragment.TAG) != null ||
                    (conversationListFragment != null && conversationListFragment.isAdded && (conversationListFragment.isOpen() || conversationListFragment.containerDisplay()))
            if (hasOverlay) {
                @Suppress("DEPRECATION")
                onBackPressed()
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val searchMessageFragment =
            supportFragmentManager.findFragmentByTag(SearchMessageFragment.TAG)
        val searchSingleFragment =
            supportFragmentManager.findFragmentByTag(SearchSingleFragment.TAG)
        val circlesFragment =
            supportFragmentManager.findFragmentByTag(CirclesFragment.TAG) as BaseFragment?
        val conversationCircleEditFragment =
            supportFragmentManager.findFragmentByTag(ConversationCircleEditFragment.TAG)
        val walletFragment = findFragmentByTagTyped<WalletFragment>(NavigationController.Wallet.tag)
        val conversationListFragment = findFragmentByTagTyped<ConversationListFragment>(NavigationController.ConversationList.tag)

        when {
            searchMessageFragment != null -> onBackPressedDispatcher.onBackPressed()
            searchSingleFragment != null -> onBackPressedDispatcher.onBackPressed()
            conversationCircleEditFragment != null -> onBackPressedDispatcher.onBackPressed()
            walletFragment != null && walletFragment.isVisible && walletFragment.onBackPressed() -> {
                // do nothing
            }
            conversationListFragment != null && conversationListFragment.isAdded && conversationListFragment.isOpen() -> {
                conversationListFragment.closeSearch()
            }
            conversationListFragment != null && conversationListFragment.isAdded && conversationListFragment.containerDisplay() -> {
                if (circlesFragment == null) {
                    super.onBackPressed()
                } else if (!circlesFragment.onBackPressed()) {
                    conversationListFragment.hideContainer()
                } else {
                    conversationListFragment.showPrevious()
                }
            }
            else -> {
                // https://issuetracker.google.com/issues/139738913
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && isTaskRoot) {
                    finishAfterTransition()
                } else {
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_LAST_BOTTOM_NAV, lastBottomNavItemId)
    }

    private fun initFragmentsFromSavedState(savedInstanceState: Bundle?) {
        if (savedInstanceState != null) {
            lastBottomNavItemId = savedInstanceState.getInt(KEY_LAST_BOTTOM_NAV, R.id.nav_chat)
            return
        }
        navigationController.navigate(supportFragmentManager, NavigationController.ConversationList, ConversationListFragment.newInstance())
    }

    companion object {
        const val URL = "url"
        const val SCAN = "scan"
        const val TRANSFER = "transfer"
        private const val WALLET = "wallet"
        private const val WALLET_DESTINATION = "wallet_destination"
        private const val OPEN_WALLET_SELECTOR = "open_wallet_selector"
        const val WALLET_CONNECT = "wallet_connect"
        private const val KEY_LAST_BOTTOM_NAV = "last_bottom_nav_item_id"
        private const val EXTRA_EMBEDDING_RELAYOUT = "embedding_relayout"

        fun showWallet(
            context: Context,
            buy: Boolean = false,
            walletDestination: WalletDestination? = null,
            buySource: String = AnalyticsTracker.TradeSource.WALLET_HOME,
            openWalletSelector: Boolean = false,
        ) {
            Intent(context, MainActivity::class.java).apply {
                putExtra(WALLET, true)
                putExtra(BUY, buy)
                if (buy) putExtra(CalculateFragment.ARGS_BUY_SOURCE, buySource)
                if (openWalletSelector) putExtra(OPEN_WALLET_SELECTOR, true)
                walletDestination?.let {
                    val json = walletDestinationToJson(it)
                    context.defaultSharedPreferences.putString(Account.PREF_USED_WALLET, json)
                    putExtra(WALLET_DESTINATION, json)
                }
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }.run {
                context.startActivity(this)
            }
        }

        fun showFromShortcut(
            activity: Activity,
            intent: Intent,
        ) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            activity.startActivity(intent)
        }

        fun show(context: Context) {
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }.run {
                context.startActivity(this)
            }
        }

        fun getSingleIntent(context: Context): Intent {
            return Intent(context, MainActivity::class.java).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
        }

        fun getWakeUpIntent(context: Context): Intent {
            return Intent(context, MainActivity::class.java).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                action = Intent.ACTION_MAIN
            }
        }

        fun reopen(context: Context) {
            Intent(context, MainActivity::class.java).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }.run {
                context.startActivity(this)
            }
        }
    }
}

internal fun consumeOneLinkIntentIfNeeded(
    action: String?,
    dataString: String?,
    onForwardOneLink: (String) -> Unit,
    onClearData: () -> Unit,
): Boolean {
    if (action != Intent.ACTION_VIEW) return false
    val oneLinkUrl = dataString?.takeIf(PendingReferralStore::isOneLinkUrl) ?: return false
    // Forward to AppsFlyer before clearing intent.data so warm-start onNewIntent() does not drop the URL before resume.
    onForwardOneLink(oneLinkUrl)
    onClearData()
    return true
}

@Suppress("SameParameterValue")
fun runIntervalTask(
    spKey: String,
    interval: Long,
    task: () -> Unit,
) {
    val defaultSharedPreferences = MixinApplication.appContext.defaultSharedPreferences
    val cur = System.currentTimeMillis()
    val last = defaultSharedPreferences.getLong(spKey, 0)
    if (cur - last > interval) {
        task.invoke()
        defaultSharedPreferences.putLong(spKey, cur)
    }
}
