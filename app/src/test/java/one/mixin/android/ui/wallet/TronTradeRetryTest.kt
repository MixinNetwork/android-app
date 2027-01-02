package one.mixin.android.ui.wallet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.ServerErrorException
import one.mixin.android.crypto.TronBlockReference
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.web3.js.JsSignMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.sol4k.exception.RpcException
import java.math.BigDecimal
import java.math.BigInteger
import java.net.SocketTimeoutException

class TronTradeRetryTest {
    private val privateKey = ByteArray(32).apply { this[31] = 1 }
    private val destination = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
    private val expirationMs = 1_798_030_600_000L
    private val token = Web3TokenItem(
        walletId = "wallet-1",
        assetId = Constants.ChainId.TRON_CHAIN_ID,
        chainId = Constants.ChainId.TRON_CHAIN_ID,
        name = "TRX",
        assetKey = "trx",
        symbol = "TRX",
        iconUrl = "",
        precision = 6,
        balance = "100",
        priceUsd = "1",
        changeUsd = "0",
        chainIcon = null,
        chainName = "TRON",
        chainSymbol = "TRX",
        hidden = false,
        level = 0,
    )
    private val broadcastTransaction = TronKeyGenerator.buildTransferTransaction(
        fromAddress = TronKeyGenerator.privateKeyToAddress(privateKey),
        toAddress = destination,
        amountSun = 1_500_000L,
        blockRef = TronBlockReference(89_118_157L, ByteArray(32), 1_798_029_447_000L),
        timestampMs = expirationMs - 600_000L,
        expirationMs = expirationMs,
    )
    private val message = JsSignMessage(0L, JsSignMessage.TYPE_TRON_TRANSACTION, data = broadcastTransaction, broadcast = true)
    private val neverRebuild: suspend (BigInteger?) -> String = { throw AssertionError("Must not rebuild after a broadcast attempt") }

    private suspend fun sign(nowMs: Long): String = verifyAndSignTronTradeTransaction(
        signMessage = message,
        token = token,
        depositDestination = destination,
        inAmount = BigDecimal("1.5"),
        privateKey = privateKey,
        rebuildTransaction = neverRebuild,
        allowRebuild = false,
        nowMs = nowMs,
    )

    @Test
    fun retryInsideExpiryWindowResendsTheSameTransaction() = runBlocking {
        val txId = JSONObject(broadcastTransaction).getString("txID")
        for (remainingMs in listOf(15_000L, 5_000L, 1L)) {
            assertEquals(txId, JSONObject(sign(expirationMs - remainingMs)).getString("txID"))
        }
    }

    @Test
    fun retryAfterExpiryIsBlocked() {
        for (elapsedMs in listOf(0L, 3_600_000L)) {
            assertThrows(TronBroadcastUnconfirmedException::class.java) {
                runBlocking { sign(expirationMs + elapsedMs) }
            }
        }
    }

    @Test
    fun ambiguousBroadcastFailuresAreReportedAsUnconfirmed() {
        for (error in listOf(SocketTimeoutException(), ServerErrorException(502), RpcException(500, "server error", ""))) {
            val thrown = assertThrows(TronBroadcastUnconfirmedException::class.java) {
                runBlocking { broadcastTronTrade { throw error } }
            }
            assertEquals(error, thrown.cause)
        }
    }

    @Test
    fun explicitRejectionAndCancellationKeepTheirOwnError() {
        assertThrows(RpcException::class.java) {
            runBlocking { broadcastTronTrade { throw RpcException(10_611, "rejected", "") } }
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { broadcastTronTrade { throw CancellationException() } }
        }
    }
}
