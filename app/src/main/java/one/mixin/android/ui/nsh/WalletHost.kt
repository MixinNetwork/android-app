package one.mixin.android.ui.nsh

import android.app.KeyguardManager
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.longbridge.nsh.NshView
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mixin.android.Constants
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.ui.home.web3.trade.SwapActivity
import one.mixin.android.ui.wallet.WalletListBottomSheetDialogFragment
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

@Serializable
private class SwapRequest(val output: String)

internal data class Owner(val user: String, val wallet: String, val address: String, val index: Int, val name: String)

internal class WalletHost(
    private val activity: NshActivity,
    private val page: NshView,
    private val repository: Web3Repository,
) : DefaultLifecycleObserver {
    private var pending: Job? = null
    private var dirty = false
    private var ref = UUID.randomUUID().toString()
    private var owner: Owner? = null

    init {
        activity.lifecycle.addObserver(this)
        page.handleRequest<EmptyRequest>("wallet.bootstrap", activity.lifecycleScope) { _ ->
            withWallet(bootstrap = true) { current, _ ->
                mapOf(
                    "walletRef" to ref,
                    "address" to current?.address,
                    "wallet" to mapOf("name" to current?.name.orEmpty()),
                )
            }
        }
        installTransfers(activity, repository)
        handle<SwapRequest>("wallet.openSwap") { request, session ->
            require(request.output.isNotBlank())
            session.checkSelected()
            SwapActivity.show(activity, output = request.output, inMixin = false, walletId = session.owner.wallet)
            mapOf("opened" to true)
        }
        handle<EmptyRequest>("wallet.select") { _, session ->
            val changed = selectWallet(session.owner, session.start)
            checkSession(session.start, session.owner)
            if (changed) {
                pending = null
                invalidate()
                activity.window.decorView.post { if (!activity.isDestroyed) notifyChange() }
            }
            mapOf("changed" to changed)
        }
    }

    override fun onStop(owner: LifecycleOwner) = invalidate()
    override fun onStart(owner: LifecycleOwner) = notifyChange()

    private fun invalidate() {
        pending?.cancel()
        pending = null
        owner = null
        dirty = true
        ref = UUID.randomUUID().toString()
    }

    private fun notifyChange() {
        if (!dirty) return
        dirty = false
        page.send("wallet.changed", emptyMap<String, Any>())
    }

    private suspend fun resolve(): Owner? {
        val user = Session.getAccountId() ?: return null
        val selected = Web3Signer.currentWalletIdSnapshot()
        val active = selected.takeIf { it.isNotBlank() }?.let { repository.findWalletById(it) }
        if (active != null) resolveWallet(user, active)?.let { return it }
        return eligible(user).firstOrNull()
    }

    private suspend fun resolveWallet(user: String, wallet: WalletItem): Owner? {
        if (!wallet.isClassic()) return null
        val address = repository.getAddressesByChainId(wallet.id, Constants.ChainId.ETHEREUM_CHAIN_ID) ?: return null
        if (!address.destination.matches(evmAddress) || address.destination == ZERO_ADDRESS) return null
        val index = CryptoWalletHelper.extractIndexFromPaths(listOf(address.path)) ?: 0
        return Owner(user, wallet.id, address.destination, index, wallet.name)
    }

    private suspend fun eligible(user: String) =
        repository.getWalletsExcluding("", Constants.ChainId.ETHEREUM_CHAIN_ID, "").mapNotNull { resolveWallet(user, it) }

    private suspend fun selectWallet(current: Owner, start: String): Boolean {
        val expected = Web3Signer.currentWalletIdSnapshot()
        val choices = eligible(current.user)
        checkSession(start, current)
        val id = suspendCancellableCoroutine<String?> { continuation ->
            val sheet = WalletListBottomSheetDialogFragment.forWallets(
                Constants.ChainId.ETHEREUM_CHAIN_ID, choices.map { it.wallet }, current.wallet,
            )
            var selected: String? = null
            sheet.setOnWalletClickListener { selected = it?.id }
            sheet.setOnDismissListener { if (continuation.isActive) continuation.resume(selected) }
            continuation.invokeOnCancellation { activity.runOnUiThread { sheet.dismissAllowingStateLoss() } }
            sheet.show(activity.supportFragmentManager, WalletListBottomSheetDialogFragment.TAG)
        } ?: return false
        if (id == current.wallet) return false
        val choice = choices.singleOrNull { it.wallet == id } ?: fail("STALE_SESSION")
        val wallet = repository.findWalletById(id) ?: fail("STALE_SESSION")
        val addresses = repository.getAddresses(id)
        if (resolveWallet(current.user, wallet) != choice || resolve() != current) fail("STALE_SESSION")
        checkSession(start, current)
        return withContext(Dispatchers.IO) {
            if (!Web3Signer.setWalletIfCurrent(expected, id, wallet.category) { addresses }) fail("STALE_SESSION")
            true
        }
    }

    private fun checkSession(start: String, current: Owner?) {
        if (ref != start || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            activity.getSystemService(KeyguardManager::class.java).isDeviceLocked ||
            current != null && Session.getAccountId() != current.user
        ) fail("STALE_SESSION")
    }

    inner class WalletSession(val owner: Owner, val start: String) {
        suspend fun checkSelected() {
            if (Web3Signer.currentWalletIdSnapshot() != owner.wallet ||
                !Web3Signer.addressByChainId(Constants.ChainId.ETHEREUM_CHAIN_ID).equals(owner.address, true)
            ) fail("STALE_SESSION")
            checkCurrent()
        }

        suspend fun checkCurrent() {
            checkSession(start, owner)
            if (resolve() != owner) fail("STALE_SESSION")
            checkSession(start, owner)
        }
    }

    inline fun <reified T> handle(name: String, crossinline action: suspend (T, WalletSession) -> Any?) {
        page.handleRequest<WalletRequest<T>>(name, activity.lifecycleScope) { request ->
            val params = request.paramsFor(ref)
            withWallet { current, start ->
                action(params, WalletSession(requireNotNull(current), start))
            }
        }
    }

    private suspend fun withWallet(bootstrap: Boolean = false, action: suspend (Owner?, String) -> Any?): Any? {
        val start = ref
        if (pending != null) fail("INVALID_REQUEST")
        val job = currentCoroutineContext()[Job]
        pending = job
        try {
            val current = resolve()
            if (owner != null && owner != current) {
                pending = null
                invalidate()
                notifyChange()
                fail("STALE_SESSION")
            }
            checkSession(start, current)
            if (!bootstrap && (current == null || current != owner)) fail("NEEDS_ENABLE")
            val result = action(current, start)
            if (pending === job) checkSession(start, current)
            if (bootstrap) owner = current
            return result
        } finally {
            if (pending === job) pending = null
        }
    }
}
