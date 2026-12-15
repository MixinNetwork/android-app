package one.mixin.android.ui.home.web3.perps

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import javax.inject.Provider
import kotlinx.coroutines.launch
import one.mixin.android.BuildConfig
import one.mixin.android.R
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.toast
import one.mixin.android.repository.Web3Repository
import one.mixin.android.ui.common.BottomSheetViewModel
import timber.log.Timber

@AndroidEntryPoint
class NshPerpsActivity : AppCompatActivity() {
    companion object {
        private const val BUNDLE = "nsh-perps"

        fun action(context: Context, wallet: WalletItem?): (() -> Unit)? {
            if (BuildConfig.BUILD_TYPE != "debug" || wallet?.isClassic() != true) return null
            return {
                val assets = context.assets.list(BUNDLE).orEmpty().toList()
                if (assets.containsAll(listOf("bundle.nshc", "app.json", "capabilities.json"))) {
                    context.startActivity(Intent(context, NshPerpsActivity::class.java))
                } else {
                    toast(R.string.Alert_Not_Support)
                }
            }
        }
    }

    @Inject lateinit var wallets: Provider<Web3Repository>
    internal val signingModel by viewModels<BottomSheetViewModel>()
    private lateinit var host: PerpsHost
    private lateinit var page: NshView
    private var foreground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureSystemBars()
        page = NshView(this)
        page.setErrorListener { Timber.e("NSH Perps: %s", it) }
        val network = if (BuildConfig.PERPS_MAINNET) "mainnet" else "testnet"
        host = PerpsHost(this, { wallets.get() }, network) { event, payload -> page.send(event, payload) }
        page.setParams(
            mapOf(
                "v" to 1,
                "network" to network,
                "locale" to resources.configuration.locales[0].toLanguageTag(),
                "theme" to themeName(),
                "initialMarket" to mapOf("network" to network, "dex" to "", "coin" to "BTC"),
            ),
        )
        onBackPressedDispatcher.addCallback(this) {
            if (!page.handleBack()) finish()
        }
        page.handle("perps.close") { _, _ -> runOnUiThread { finish() } }
        page.handle("perps.ready") { _, _ ->
            sendConfiguration()
            sendLifecycle()
        }
        for (method in listOf(
            "bootstrap", "selectWallet", "signUserAction", "agentKey.store", "agentKey.load", "agentKey.clear", "deposit", "openSwap",
        )) {
            page.handle("perps.$method") { data, reply ->
                lifecycleScope.launch { reply.resolve(host.call(method, data)) }
            }
        }
        page.loadAssetBundle(BUNDLE)
        setContentView(page)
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
        page.send("perps.theme", mapOf("scheme" to themeName()))
        page.send("perps.locale", mapOf("locale" to locale.toLanguageTag()))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configureSystemBars()
        sendConfiguration()
    }

    private fun sendLifecycle() {
        page.send("perps.lifecycle", mapOf("state" to if (foreground) "foreground" else "background"))
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        host.resume()
        sendLifecycle()
    }

    override fun onStop() {
        foreground = false
        host.invalidate()
        sendLifecycle()
        super.onStop()
    }

    override fun onDestroy() {
        page.destroy()
        super.onDestroy()
    }
}
