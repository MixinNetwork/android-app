package one.mixin.android.widget

import android.content.Context
import android.view.KeyEvent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import one.mixin.android.web3.js.InjectedWalletSession

class MixinWebView(context: Context) : WebView(context) {
    private var walletOrigin: HttpUrl? = null
    @Volatile
    internal var walletSession = InjectedWalletSession()
        private set
    @Volatile
    internal var onWalletMessage: ((String) -> Unit)? = null
    @Volatile
    internal var onTipRequest: ((String, String?, String) -> Unit)? = null

    init {
        addJavascriptInterface(object {
            @JavascriptInterface
            fun postMessage(json: String) {
                onWalletMessage?.invoke(json)
            }
        }, "_mw_")
    }

    internal fun startWalletPage(url: String?) {
        val origin = url?.toHttpUrlOrNull()?.let { HttpUrl.Builder().scheme(it.scheme).host(it.host).port(it.port).build() }
        if (origin == null || origin != walletOrigin) {
            walletSession.close()
            walletSession = InjectedWalletSession()
            walletOrigin = origin
        }
    }

    override fun destroy() {
        walletSession.close()
        super.destroy()
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent?,
    ): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && canGoBack()) {
            goBack()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}
