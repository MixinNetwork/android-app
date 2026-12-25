package one.mixin.android.ui.nsh

import android.app.KeyguardManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.db.web3.vo.isImported
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.web3.js.Web3Signer

internal const val ZERO_ADDRESS = "0x0000000000000000000000000000000000000000"
internal val evmAddress = Regex("0x[0-9a-fA-F]{40}")

@Serializable
internal object EmptyRequest

@Serializable
internal class WalletRequest<T>(private val walletRef: String, private val params: T) {
    fun paramsFor(currentRef: String): T {
        if (walletRef != currentRef) fail("STALE_SESSION")
        return params
    }
}

internal data class Owner(val user: String, val wallet: String, val address: String, val name: String)

internal suspend fun WalletItem.signableEvmAddress(lookup: suspend (String, String) -> String?): String? {
    if (!isClassic() && !(isImported() && hasLocalPrivateKey)) return null
    return lookup(id, Constants.ChainId.ETHEREUM_CHAIN_ID)?.takeIf { it.matches(evmAddress) && it != ZERO_ADDRESS }
}

/** Serves the module for the wallet it was opened from, for as long as the page lives. */
internal class WalletHost(
    private val activity: NshActivity,
    private val page: NshView,
    private val repository: Web3Repository,
    private val walletId: String,
) : DefaultLifecycleObserver {
    private val user = Session.getAccountId()
    private val ref = UUID.randomUUID().toString()
    private var pending: Job? = null

    init {
        activity.lifecycle.addObserver(this)
        page.handleRequest<EmptyRequest>("wallet.bootstrap", activity.lifecycleScope) { _ ->
            withWallet { current ->
                mapOf(
                    "walletRef" to ref,
                    "address" to current?.address,
                    "wallet" to mapOf("name" to current?.name.orEmpty()),
                )
            }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        pending?.cancel()
        pending = null
    }

    private suspend fun resolve(): Owner? {
        val wallet = repository.findWalletById(walletId) ?: return null
        val address = wallet.signableEvmAddress { id, chain ->
            repository.getAddressesByChainId(id, chain)?.destination
        } ?: return null
        return Owner(user ?: return null, wallet.id, address, wallet.name)
    }

    private fun checkSession() {
        if (user == null || Session.getAccountId() != user ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            activity.getSystemService(KeyguardManager::class.java).isDeviceLocked
        ) fail("STALE_SESSION")
    }

    inner class WalletSession(val owner: Owner) {
        /** The signing key comes from the wallet selected in the app, which must still be the module's. */
        suspend fun checkSelected() {
            if (Web3Signer.currentWalletIdSnapshot() != owner.wallet ||
                !Web3Signer.addressByChainId(Constants.ChainId.ETHEREUM_CHAIN_ID).equals(owner.address, true) ||
                resolve() != owner
            ) fail("STALE_SESSION")
            checkSession()
        }
    }

    inline fun <reified T> handle(name: String, crossinline action: suspend (T, WalletSession) -> Any?) {
        page.handleRequest<WalletRequest<T>>(name, activity.lifecycleScope) { request ->
            val params = request.paramsFor(ref)
            withWallet { current ->
                action(params, WalletSession(current ?: fail("NEEDS_ENABLE")))
            }
        }
    }

    private suspend fun withWallet(action: suspend (Owner?) -> Any?): Any? {
        if (pending != null) fail("INVALID_REQUEST")
        val job = currentCoroutineContext()[Job]
        pending = job
        try {
            checkSession()
            val result = action(resolve())
            currentCoroutineContext().ensureActive()
            checkSession()
            return result
        } finally {
            if (pending === job) pending = null
        }
    }
}
