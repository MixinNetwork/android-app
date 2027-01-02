package one.mixin.android.ui.wallet

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CancellationException
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.vo.TransactionStatus
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.buildTransaction
import one.mixin.android.db.web3.vo.isTransferSupported
import one.mixin.android.extension.sharedPreferences
import one.mixin.android.ui.common.BottomSheetViewModel
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.web3.Rpc
import one.mixin.android.web3.js.JsSignMessage
import org.json.JSONObject
import org.sol4k.exception.RpcException
import java.math.BigDecimal
import java.math.BigInteger

/** TRX is spent on top of the network fee only when it is the token being sent. */
internal fun tronSpendAmount(token: Web3TokenItem, amount: BigDecimal): BigDecimal =
    if (token.assetId == Constants.ChainId.TRON_CHAIN_ID) amount else BigDecimal.ZERO

internal fun hasEnoughTrx(
    token: Web3TokenItem,
    trxToken: Web3TokenItem?,
    amount: BigDecimal,
    fee: BigDecimal,
): Boolean {
    val balance = trxToken?.balance?.toBigDecimalOrNull() ?: return false
    return tronSpendAmount(token, amount) + fee <= balance
}

/** Builds the transaction for a confirmation sheet opened without preview data. */
internal suspend fun prepareTronTradeTransaction(
    context: Context,
    rpc: Rpc,
    web3ViewModel: Web3ViewModel,
    token: Web3TokenItem,
    trxToken: Web3TokenItem?,
    fromAddress: String,
    toAddress: String,
    amount: BigDecimal,
): JsSignMessage {
    val plainAmount = amount.toPlainString()
    val estimate = web3ViewModel.calcTronFee(token, fromAddress, toAddress, plainAmount)
    val fee = requireNotNull(estimate.fee) { context.getString(R.string.Network_error) }
    require(hasEnoughTrx(token, trxToken, amount, fee)) { context.getString(R.string.insufficient_gas, "TRX") }
    return token.buildTransaction(
        rpc = rpc,
        fromAddress = fromAddress,
        toAddress = toAddress,
        v = plainAmount,
        tronFeeLimit = estimate.feeLimitSun,
        tronFee = fee,
    )
}

/**
 * Signs only a transaction matching what the user confirmed, never trusting [signMessage] itself.
 * [allowRebuild] must be false once a broadcast was attempted, so that a retry can only resend the same txID.
 */
internal suspend fun verifyAndSignTronTradeTransaction(
    signMessage: JsSignMessage,
    token: Web3TokenItem,
    depositDestination: String,
    inAmount: BigDecimal,
    privateKey: ByteArray,
    rebuildTransaction: suspend (BigInteger?) -> String,
    allowRebuild: Boolean = true,
    nowMs: Long = System.currentTimeMillis(),
): String {
    require(token.chainId == Constants.ChainId.TRON_CHAIN_ID && token.isTransferSupported()) {
        "Unsupported Tron token ${token.assetId}"
    }
    val preparedTransaction = requireNotNull(signMessage.data) { "Transaction not ready" }
    if (!allowRebuild && TronKeyGenerator.isTransactionExpired(preparedTransaction, nowMs)) {
        throw TronBroadcastUnconfirmedException()
    }
    val unsignedTransaction = if (allowRebuild && TronKeyGenerator.isTransactionExpiringSoon(preparedTransaction, nowMs)) {
        rebuildTransaction(signMessage.tronFeeLimit?.toBigIntegerOrNull())
    } else {
        preparedTransaction
    }
    TronKeyGenerator.requireMatchingTransfer(
        transactionJson = unsignedTransaction,
        toAddress = depositDestination,
        rawAmount = inAmount.movePointRight(token.precision).toBigIntegerExact(),
        contractAddress = token.assetKey.takeIf { token.assetId != Constants.ChainId.TRON_CHAIN_ID },
    )
    require(!TronKeyGenerator.isTransactionExpired(unsignedTransaction, nowMs)) { "Tron transaction has expired" }
    return TronKeyGenerator.signTransaction(privateKey, unsignedTransaction)
}

/** The broadcast may have reached the chain, so sending another transaction could pay twice. */
internal class TronBroadcastUnconfirmedException(cause: Throwable? = null) :
    IllegalStateException("Tron broadcast result is unconfirmed", cause)

/** Only an explicit rejection keeps its own error, any other failure leaves the result unknown. */
internal suspend fun broadcastTronTrade(post: suspend () -> Unit) {
    try {
        post()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is RpcException && e.code !in 500..599) throw e
        throw TronBroadcastUnconfirmedException(e)
    }
}

/**
 * The only transaction of a trade order, written before its first broadcast.
 * [signedTransaction] is null once pruned, then the order can only be resolved by [txId].
 */
internal class TronBroadcastRecord(
    val txId: String,
    val signedTransaction: String?,
    val fee: BigDecimal?,
) {
    fun toSignMessage() = JsSignMessage(
        callbackId = 0L,
        type = JsSignMessage.TYPE_TRON_TRANSACTION,
        data = signedTransaction,
        fee = fee,
        broadcast = true,
    )
}

/** Survives process death, unlike saved instance state, which may be captured before the broadcast. */
internal class TronBroadcastStore(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.sharedPreferences(PREFERENCES_NAME))

    fun get(orderKey: String): TronBroadcastRecord? {
        val record = JSONObject(preferences.getString(orderKey, null) ?: return null)
        return TronBroadcastRecord(
            txId = record.getString(KEY_TX_ID),
            signedTransaction = if (record.has(KEY_SIGNED_TRANSACTION)) record.getString(KEY_SIGNED_TRANSACTION) else null,
            fee = record.optString(KEY_FEE).toBigDecimalOrNull(),
        )
    }

    /** Returns true only when the record reached the disk. An existing record is never replaced or removed. */
    fun save(
        orderKey: String,
        signedTransaction: String,
        fee: BigDecimal?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = synchronized(lock) {
        if (preferences.contains(orderKey)) return false
        val record = JSONObject()
            .put(KEY_TX_ID, JSONObject(signedTransaction).getString("txID"))
            .put(KEY_SIGNED_TRANSACTION, signedTransaction)
            .put(KEY_FEE, fee?.toPlainString())
            .put(KEY_CREATED_AT, nowMs)
        val editor = preferences.edit()
        preferences.all.forEach { (key, value) ->
            val old = JSONObject(value as String)
            if (old.has(KEY_SIGNED_TRANSACTION) && nowMs - old.getLong(KEY_CREATED_AT) > SIGNED_TRANSACTION_RETENTION_MS) {
                old.remove(KEY_SIGNED_TRANSACTION)
                editor.putString(key, old.toString())
            }
        }
        editor.putString(orderKey, record.toString())
        val saved = editor.commit()
        // A failed commit still changes the in-memory values.
        if (!saved) preferences.edit().remove(orderKey).commit()
        saved
    }

    companion object {
        const val PREFERENCES_NAME = "tron_trade_broadcast"
        private const val KEY_TX_ID = "tx_id"
        private const val KEY_SIGNED_TRANSACTION = "signed_transaction"
        private const val KEY_FEE = "fee"
        private const val KEY_CREATED_AT = "created_at"
        private const val SIGNED_TRANSACTION_RETENTION_MS = 30 * 24 * 60 * 60 * 1000L
        private val lock = Any()
    }
}

private suspend fun verifyRecordedTronTransaction(
    txId: String,
    fetchState: suspend (String) -> String?,
    cause: Throwable? = null,
) {
    val state = try {
        fetchState(txId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw TronBroadcastUnconfirmedException(cause ?: e)
    }
    if (state != TransactionStatus.SUCCESS.value) throw TronBroadcastUnconfirmedException(cause)
}

/**
 * Pays [orderKey] with a single transaction. Once one is recorded it is the only one ever broadcast,
 * and after it expires or is pruned only its status is checked. [sign] receives the recorded transaction, if any.
 */
internal suspend fun sendTronTrade(
    store: TronBroadcastStore,
    orderKey: String,
    fee: () -> BigDecimal?,
    sign: suspend (JsSignMessage?) -> String,
    broadcast: suspend (String) -> Unit,
    fetchState: suspend (String) -> String?,
    nowMs: Long = System.currentTimeMillis(),
) {
    val record = store.get(orderKey)
    if (record != null && (record.signedTransaction == null || TronKeyGenerator.isTransactionExpired(record.signedTransaction, nowMs))) {
        verifyRecordedTronTransaction(record.txId, fetchState)
        return
    }
    val signedTransaction = sign(record?.toSignMessage())
    if (record == null) {
        check(store.save(orderKey, signedTransaction, fee(), nowMs)) { "Failed to save the Tron transaction" }
        broadcastTronTrade { broadcast(signedTransaction) }
    } else {
        try {
            broadcast(record.signedTransaction!!)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            verifyRecordedTronTransaction(record.txId, fetchState, cause = e)
        }
    }
}

internal suspend fun submitTronTrade(
    store: TronBroadcastStore,
    orderKey: String,
    signMessage: JsSignMessage,
    token: Web3TokenItem,
    fromAddress: String,
    toAddress: String,
    inAmount: BigDecimal,
    tronFee: BigDecimal?,
    privateKey: ByteArray,
    rpc: Rpc,
    bottomViewModel: BottomSheetViewModel,
    web3ViewModel: Web3ViewModel,
    onTransactionRebuilt: (JsSignMessage) -> Unit,
) = sendTronTrade(
    store = store,
    orderKey = orderKey,
    fee = { tronFee },
    sign = { recorded ->
        verifyAndSignTronTradeTransaction(
            signMessage = recorded ?: signMessage,
            token = token,
            depositDestination = toAddress,
            inAmount = inAmount,
            privateKey = privateKey,
            rebuildTransaction = { feeLimit ->
                val rebuilt = token.buildTransaction(
                    rpc = rpc,
                    fromAddress = fromAddress,
                    toAddress = toAddress,
                    v = inAmount.toPlainString(),
                    tronFeeLimit = feeLimit,
                    tronFee = tronFee,
                )
                onTransactionRebuilt(rebuilt)
                requireNotNull(rebuilt.data)
            },
            allowRebuild = recorded == null,
        )
    },
    broadcast = { signedTransaction ->
        bottomViewModel.postRawTx(
            signedTransaction,
            Constants.ChainId.TRON_CHAIN_ID,
            fromAddress,
            to = toAddress,
            assetId = token.assetId,
        )
    },
    fetchState = { txId -> web3ViewModel.transaction(txId, Constants.ChainId.TRON_CHAIN_ID).data?.state },
)
