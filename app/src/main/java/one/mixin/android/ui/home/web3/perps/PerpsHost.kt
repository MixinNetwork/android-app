package one.mixin.android.ui.home.web3.perps

import android.app.KeyguardManager
import androidx.lifecycle.Lifecycle
import com.google.gson.Gson
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.repository.Web3Repository
import one.mixin.android.session.Session
import one.mixin.android.ui.wallet.WalletListBottomSheetDialogFragment
import one.mixin.android.web3.js.Web3Signer
import org.web3j.utils.Numeric
import kotlin.coroutines.resume
import timber.log.Timber

internal data class Owner(val user: String, val wallet: String, val address: String, val index: Int, val name: String)

internal class PerpsHost(
    private val activity: NshPerpsActivity,
    private val repository: () -> Web3Repository,
    private val network: String,
    private val send: (String, Fields) -> Unit,
) {
    private val api = PerpsApi()
    private var pending: Job? = null
    private var dirty = false
    private var epoch = System.currentTimeMillis()
    private var seq = 0L
    private var ref = UUID.randomUUID().toString()
    private var owner: Owner? = null
    private val session get() = mapOf("v" to 1, "walletRef" to ref, "sessionEpoch" to epoch.toString())

    fun invalidate() {
        pending?.cancel()
        pending = null
        epoch++
        owner = null
        dirty = true
        ref = UUID.randomUUID().toString()
    }

    fun resume() {
        if (!dirty) return
        dirty = false
        send("perps.sessionChanged", session + mapOf("event" to "perps.sessionChanged", "seq" to ++seq))
    }

    private suspend fun resolve(): Owner? {
        val user = Session.getAccountId() ?: return null
        val repo = repository()
        val selected = Web3Signer.currentWalletIdSnapshot()
        val active = selected.takeIf { it.isNotBlank() }?.let { repo.findWalletById(it) }
        if (active != null) resolveWallet(user, active)?.let { return it }
        return eligible(user).firstOrNull()
    }

    private suspend fun resolveWallet(user: String, wallet: WalletItem): Owner? {
        if (!wallet.isClassic()) return null
        val address = repository().getAddressesByChainId(wallet.id, Constants.ChainId.ETHEREUM_CHAIN_ID) ?: return null
        if (!address.destination.matches(evmAddress) || address.destination == ZERO_ADDRESS) return null
        val index = CryptoWalletHelper.extractIndexFromPaths(listOf(address.path)) ?: 0
        return Owner(user, wallet.id, address.destination, index, wallet.name)
    }

    private suspend fun eligible(user: String) =
        repository().getWalletsExcluding("", Constants.ChainId.ETHEREUM_CHAIN_ID, "").mapNotNull { resolveWallet(user, it) }

    private suspend fun selectWallet(current: Owner, start: Long): Boolean {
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
        val wallet = repository().findWalletById(id) ?: fail("STALE_SESSION")
        val addresses = repository().getAddresses(id)
        if (resolveWallet(current.user, wallet) != choice || resolve() != current) fail("STALE_SESSION")
        checkSession(start, current)
        return withContext(Dispatchers.IO) {
            if (!Web3Signer.setWalletIfCurrent(expected, id, wallet.category) { addresses }) fail("STALE_SESSION")
            true
        }
    }

    private fun checkSession(start: Long, current: Owner?) {
        if (epoch != start || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            activity.getSystemService(KeyguardManager::class.java).isDeviceLocked ||
            current != null && Session.getAccountId() != current.user
        ) fail("STALE_SESSION")
    }

    suspend fun call(method: String, data: Any?): Fields {
        val r = data as? Map<*, *> ?: emptyMap<Any, Any>()
        val first = method == "bootstrap"
        val envelope = mapOf("v" to 1, "requestId" to (r["requestId"] as? String)) +
            if (first) emptyMap() else mapOf("walletRef" to r["walletRef"], "sessionEpoch" to r["sessionEpoch"])
        return envelope + try {
            require(r.int("v") == 1 && r.str("network") in setOf("testnet", "mainnet"))
            r.str("requestId")
            val start = epoch
            if (!first && (r["network"] != network || r["walletRef"] != ref || r["sessionEpoch"] != epoch.toString())) fail("STALE_SESSION")
            if (pending != null) fail("INVALID_REQUEST", "Another request is in progress")
            val job = currentCoroutineContext()[Job]
            pending = job
            try {
                val current = resolve()
                if (owner != null && owner != current) {
                    pending = null
                    invalidate()
                    resume()
                    fail("STALE_SESSION")
                }
                checkSession(start, current)
                val result = if (first) {
                    bootstrap(current)
                } else {
                    if (current == null || current != owner) fail("NEEDS_ENABLE", "Sign in and set up the embedded wallet")
                    if (method == "selectWallet") {
                        val changed = selectWallet(current, start)
                        checkSession(start, current)
                        if (changed) {
                            pending = null
                            invalidate()
                            activity.window.decorView.post { if (!activity.isDestroyed) resume() }
                        }
                        return envelope + mapOf("changed" to changed)
                    }
                    dispatch(method, r, current, start)
                }
                checkSession(start, current)
                if (first) owner = current
                result
            } finally {
                if (pending === job) pending = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PerpsFailure) {
            mapOf("code" to e.code, "error" to e.message)
        } catch (e: Exception) {
            Timber.w("Perps %s failed (%s)", method, e.javaClass.simpleName)
            mapOf("code" to "INVALID_REQUEST", "error" to "Unable to complete $method")
        }
    }

    private suspend fun bootstrap(current: Owner?): Fields = withContext(Dispatchers.IO) {
        val wallet = current?.takeIf { network == "testnet" }
        val fee = if (wallet == null) 0 else BuildConfig.PERPS_BUILDER_FEE
        val builder = BuildConfig.PERPS_BUILDER
        val agent = if (wallet == null) mapOf("state" to "none") else api.agent(wallet, PerpsKeys(activity, wallet, network).address())
        session + buildMap<String, Any?> {
            put("network", network)
            put("address", current?.address)
            put("wallet", mapOf("name" to current?.name.orEmpty()))
            put("agent", agent)
            put("builderFeeTenthBps", fee)
            put("builderFeeApproved", fee == 0 || api.maxFee(requireNotNull(wallet), builder) >= fee)
            if (fee > 0) put("builder", mapOf("address" to builder, "maxFeeTenthBps" to fee))
        }
    }

    private suspend fun dispatch(method: String, r: Map<*, *>, wallet: Owner, start: Long): Fields {
        suspend fun checkCurrent() {
            checkSession(start, wallet)
            if (resolve() != wallet) fail("STALE_SESSION")
            checkSession(start, wallet)
        }
        if (method == "deposit" || method == "openSwap") {
            return activity.fund(method == "openSwap", r, wallet, network, repository(), ::checkCurrent)
        }
        require(network == "testnet")
        if (method == "signUserAction") {
            return withTimeoutOrNull(85_000) { sign(r, wallet, ::checkCurrent) } ?: fail("USER_REJECTED")
        }
        return withContext(Dispatchers.IO) {
            val keys = PerpsKeys(activity, wallet, network)
            when (method) {
                "agentKey.store" -> keys.save(r.str("address"), r.str("privateKey"))
                "agentKey.load" -> keys.load()
                "agentKey.clear" -> {
                    keys.clear()
                    mapOf("cleared" to true)
                }
                else -> fail("NOT_IMPLEMENTED")
            }
        }
    }

    private suspend fun sign(r: Map<*, *>, wallet: Owner, checkCurrent: suspend () -> Unit): Fields {
        val json = Gson().toJson(r["typedData"] as? Map<*, *> ?: fail("INVALID_REQUEST"))
        val action = withContext(Dispatchers.Default) {
            PerpsSigning.validate(json, wallet.address, builder = BuildConfig.PERPS_BUILDER, fee = BuildConfig.PERPS_BUILDER_FEE)
        }
        checkCurrent()
        val pin = activity.requestPin(action.summary)
        checkCurrent()
        val secret = activity.signingModel.getTipPrivateKey(activity, pin, Constants.ChainId.ETHEREUM_CHAIN_ID, wallet.index)
        try {
            checkCurrent()
            val sig = withContext(Dispatchers.Default) { action.sign(secret) }
            return mapOf("signature" to mapOf(
                "r" to Numeric.toHexString(sig.r), "s" to Numeric.toHexString(sig.s), "v" to sig.v.single().toInt(),
            ))
        } finally {
            secret.fill(0)
        }
    }
}
