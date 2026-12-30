package one.mixin.android.ui.nsh

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import dagger.hilt.android.AndroidEntryPoint
import java.net.URI
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.db.WalletDatabase
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.isMixinUrl
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.openAsUrlOrWeb
import one.mixin.android.extension.putString
import one.mixin.android.extension.toast
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.wallet.WalletSecurityActivity
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.web3.js.Web3Signer
import timber.log.Timber

@Serializable
private class OpenURL(val url: String)

internal enum class NshModule(val bundle: String) {
    Perps("nsh-perps"),
}

internal suspend fun Web3ViewModel.perpsAction(context: Context, wallet: WalletItem?): (() -> Unit)? {
    wallet?.signableEvmAddress { id, chain -> getAddressesByChainId(id, chain)?.destination } ?: return null
    return { NshActivity.show(context, NshModule.Perps, wallet.id) }
}

@AndroidEntryPoint
class NshActivity : AppCompatActivity() {
    companion object {
        private const val MODULE = "module"
        private const val WALLET_ID = "wallet_id"
        private const val MARKET_ID = "market_id"
        private const val LAUNCH_TIMEOUT_MS = 5_000L
        private val opened = mutableSetOf<NshActivity>()
        private val openMutex = Mutex()
        private var launchedAt: Long? = null

        // A started page may never be created, so a pending launch only counts for a short time.
        private fun isOpen(): Boolean =
            opened.any { !it.isFinishing } || launchedAt?.let { SystemClock.elapsedRealtime() - it < LAUNCH_TIMEOUT_MS } == true

        internal fun onPageCreated() {
            launchedAt = null
        }

        private fun hasBundle(context: Context, module: NshModule): Boolean {
            if (BuildConfig.DEBUG) return true
            val assets = context.assets.list(module.bundle).orEmpty().toList()
            return assets.containsAll(listOf("bundle.nshc", "app.json", "capabilities.json"))
        }

        // Later calls wait for the first one, because a caller may finish its page as soon as this returns.
        internal suspend fun openPerpsPro(context: Context, marketId: String? = null): Boolean =
            openMutex.withLock { isOpen() || startPerpsPro(context, marketId) }

        private suspend fun startPerpsPro(context: Context, marketId: String?): Boolean {
            val identityNumber = Session.getAccount()?.identityNumber?.takeIf { it.isNotBlank() } ?: return false
            val walletId = withContext(Dispatchers.IO) {
                WalletDatabase.getDatabase(context, identityNumber).web3WalletDao().getClassicWalletId()
            }
            if (walletId == null) {
                val activity = context as? Activity ?: return false
                WalletSecurityActivity.show(activity, WalletSecurityActivity.Mode.CREATE_WALLET)
                launchedAt = SystemClock.elapsedRealtime()
                return true
            }
            val selection = withContext(Dispatchers.IO) {
                val db = WalletDatabase.getDatabase(context, identityNumber)
                val wallet = db.web3WalletDao().getWalletById(walletId) ?: return@withContext null
                val addresses = db.web3AddressDao().getAddressesByWalletId(walletId)
                wallet.signableEvmAddress { _, chain ->
                    addresses.firstOrNull { it.chainId == chain }?.destination
                } ?: return@withContext null
                wallet to addresses
            } ?: return false

            if (!hasBundle(context, NshModule.Perps)) {
                toast(R.string.Alert_Not_Support)
                return true
            }

            val (wallet, addresses) = selection
            withContext(Dispatchers.IO + NonCancellable) {
                Web3Signer.setWallet(wallet.id, wallet.category) { queryWalletId ->
                    if (queryWalletId == wallet.id) addresses else emptyList()
                }
                context.defaultSharedPreferences.putString(
                    Constants.Account.PREF_USED_WALLET,
                    walletDestinationToJson(WalletDestination.Classic(wallet.id)),
                )
            }
            show(context, NshModule.Perps, wallet.id, marketId)
            return true
        }

        internal fun show(context: Context, module: NshModule, walletId: String, marketId: String? = null) {
            if (!hasBundle(context, module)) {
                toast(R.string.Alert_Not_Support)
                return
            }
            context.startActivity(
                Intent(context, NshActivity::class.java)
                    .apply {
                        if (context !is Activity) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    .putExtra(MODULE, module.name)
                    .putExtra(WALLET_ID, walletId)
                    .putExtra(MARKET_ID, marketId),
            )
            launchedAt = SystemClock.elapsedRealtime()
        }
    }

    @Inject lateinit var wallets: Web3Repository
    private lateinit var page: NshView
    private lateinit var network: NetworkHost
    private var foreground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        opened.add(this)
        onPageCreated()
        val module = NshModule.valueOf(requireNotNull(intent.getStringExtra(MODULE)))
        configureSystemBars()
        page = NshView(this)
        page.setErrorListener { Timber.e("NSH %s: %s", module, it) }
        installMixinHost(module)
        network = NetworkHost(page, lifecycleScope)
        val walletHost = WalletHost(this, page, wallets, requireNotNull(intent.getStringExtra(WALLET_ID)))
        walletHost.installSecureStorage(this, module)
        walletHost.installSigning(this)
        if (BuildConfig.DEBUG && BuildConfig.NSH_DEV_SERVER.isNotEmpty()) {
            page.connectDevServer(BuildConfig.NSH_DEV_SERVER)
        } else {
            page.loadAssetBundle(module.bundle)
        }
        setContentView(page)
    }

    private fun installMixinHost(module: NshModule) {
        page.registerComponent("MixinImage", ::NshImage)
        page.registerFont(resources.openRawResource(R.font.mixin_font).use { it.readBytes() })
        page.setParams(
            buildMap {
                put("locale", resources.configuration.locales[0].toLanguageTag())
                put("theme", themeName())
                put("nativeImage", true)
                put("hostNetwork", true)
                intent.getStringExtra(MARKET_ID)?.let { put("marketId", it) }
            },
        )
        onBackPressedDispatcher.addCallback(this) {
            if (!page.handleBack()) finish()
        }
        // Mixin links open the app's own pages, as they do in a web view; other pages open in the web view.
        page.handleRequest<OpenURL>("mixin.openURL", lifecycleScope) { request ->
            val uri = URI(request.url)
            require(uri.userInfo == null)
            require(request.url.isMixinUrl() || uri.scheme == "https" && !uri.host.isNullOrBlank())
            if (!foreground) fail("STALE_SESSION")
            request.url.openAsUrlOrWeb(this, null, supportFragmentManager, lifecycleScope)
            mapOf("opened" to true)
        }
        // NSH only writes console output to logcat; copy it into the logs users export.
        page.handle("mixin.log") { data, _ ->
            val log = data as? Map<*, *> ?: return@handle
            val message = log["message"] as? String ?: return@handle
            when (log["level"]) {
                // The exported log only keeps errors, and failed host calls are logged as warnings.
                "error", "warn" -> Timber.e("NSH %s: %s", module, message)
                else -> Timber.i("NSH %s: %s", module, message)
            }
        }
        page.handle("mixin.close") { _, _ -> runOnUiThread { finish() } }
        page.handle("mixin.ready") { _, _ ->
            sendConfiguration()
            sendLifecycle()
        }
    }

    private fun configureSystemBars() {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { isNightMode() },
        )
    }

    private fun themeName() = if (isNightMode()) "dark" else "light"

    private fun sendConfiguration() {
        val locale = resources.configuration.locales[0]
        page.setLocale(locale)
        page.send("mixin.theme", mapOf("scheme" to themeName()))
        page.send("mixin.locale", mapOf("locale" to locale.toLanguageTag()))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configureSystemBars()
        sendConfiguration()
    }

    private fun sendLifecycle() {
        page.send("mixin.lifecycle", mapOf("state" to if (foreground) "foreground" else "background"))
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        sendLifecycle()
    }

    override fun onStop() {
        foreground = false
        sendLifecycle()
        super.onStop()
    }

    override fun onDestroy() {
        opened.remove(this)
        network.close()
        page.destroy()
        super.onDestroy()
    }
}
