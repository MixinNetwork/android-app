package one.mixin.android.ui.nsh

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import java.net.URI
import javax.inject.Inject
import kotlinx.serialization.Serializable
import one.mixin.android.BuildConfig
import one.mixin.android.R
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.toast
import one.mixin.android.repository.Web3Repository
import one.mixin.android.ui.web.WebActivity
import timber.log.Timber

@Serializable
private class OpenURL(val url: String)

internal enum class NshModule(val bundle: String) {
    Perps("nsh-perps");

    fun useDevServer(context: Context) = BuildConfig.DEBUG && File(context.cacheDir, "$bundle.dev").isFile
}

internal fun perpsAction(context: Context, wallet: WalletItem?): (() -> Unit)? {
    if (wallet?.isClassic() != true) return null
    return { NshActivity.show(context, NshModule.Perps) }
}

@AndroidEntryPoint
class NshActivity : AppCompatActivity() {
    companion object {
        private const val MODULE = "module"

        internal fun show(context: Context, module: NshModule) {
            val assets = context.assets.list(module.bundle).orEmpty().toList()
            if (!module.useDevServer(context) && !assets.containsAll(listOf("bundle.nshc", "app.json", "capabilities.json"))) {
                toast(R.string.Alert_Not_Support)
                return
            }
            context.startActivity(Intent(context, NshActivity::class.java).putExtra(MODULE, module.name))
        }
    }

    @Inject lateinit var wallets: Web3Repository
    private lateinit var page: NshView
    private var foreground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val module = NshModule.valueOf(requireNotNull(intent.getStringExtra(MODULE)))
        configureSystemBars()
        page = NshView(this)
        page.setErrorListener { Timber.e("NSH %s: %s", module, it) }
        installMixinHost()
        val walletHost = WalletHost(this, page, wallets)
        walletHost.installSecureStorage(this, module)
        walletHost.installSigning(this)
        if (module.useDevServer(this)) {
            page.connectDevServer("ws://127.0.0.1:8791/ws")
        } else {
            page.loadAssetBundle(module.bundle)
        }
        setContentView(page)
    }

    private fun installMixinHost() {
        page.setParams(
            mapOf(
                "locale" to resources.configuration.locales[0].toLanguageTag(),
                "theme" to themeName(),
            ),
        )
        onBackPressedDispatcher.addCallback(this) {
            if (!page.handleBack()) finish()
        }
        page.handleRequest<OpenURL>("mixin.openURL", lifecycleScope) { request ->
            val uri = URI(request.url)
            require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
            if (!foreground) fail("STALE_SESSION")
            WebActivity.show(this, request.url, null)
            mapOf("opened" to true)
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
        page.destroy()
        super.onDestroy()
    }
}
