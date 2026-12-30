package one.mixin.android.ui.wallet

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import one.mixin.android.crypto.TronBlockReference
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.vo.TransactionStatus
import one.mixin.android.web3.js.JsSignMessage
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.sol4k.exception.RpcException
import java.math.BigDecimal
import java.net.SocketTimeoutException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class TronTradeBroadcastTest {
    private val expirationMs = 1_798_030_600_000L
    private val nowMs = expirationMs - 600_000L
    private val privateKey = ByteArray(32).apply { this[31] = 1 }
    private val orderKey = "wallet-1:order-1"
    private val preferences = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(TronBroadcastStore.PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val original = signedTransaction(amountSun = 1_500_000L)
    private val rebuilt = signedTransaction(amountSun = 1_500_001L)
    private val broadcasts = mutableListOf<String>()

    private fun signedTransaction(amountSun: Long) = TronKeyGenerator.signTransaction(
        privateKey,
        TronKeyGenerator.buildTransferTransaction(
            fromAddress = TronKeyGenerator.privateKeyToAddress(privateKey),
            toAddress = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d",
            amountSun = amountSun,
            blockRef = TronBlockReference(89_118_157L, ByteArray(32), 1_798_029_447_000L),
            timestampMs = nowMs,
            expirationMs = expirationMs,
        ),
    )

    // Every call uses a new store, like a new process would.
    private suspend fun send(
        key: String = orderKey,
        prefs: SharedPreferences = preferences,
        now: Long = nowMs,
        sign: suspend (JsSignMessage?) -> String = { it?.data ?: original },
        fetchState: suspend (String) -> String? = { throw AssertionError("Must not query a valid transaction") },
        onBroadcast: () -> Unit = {},
    ) = sendTronTrade(
        store = TronBroadcastStore(prefs),
        orderKey = key,
        fee = { BigDecimal("1.1") },
        sign = sign,
        broadcast = {
            broadcasts.add(it)
            onBroadcast()
        },
        fetchState = fetchState,
        nowMs = now,
    )

    private suspend fun loseReply() {
        assertFailsWith<TronBroadcastUnconfirmedException> { send { throw SocketTimeoutException() } }
    }

    @Test
    fun originalIsPersistedBeforeBroadcast() = runBlocking {
        send {
            val record = assertNotNull(TronBroadcastStore(preferences).get(orderKey))
            assertEquals(original, record.signedTransaction)
            assertEquals(JSONObject(original).getString("txID"), record.txId)
            assertEquals(BigDecimal("1.1"), record.fee)
        }
        assertEquals(listOf(original), broadcasts)
    }

    @Test
    fun failedWriteBlocksBroadcastAndLeavesNoRecord() = runBlocking {
        val failing = object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun commit(): Boolean {
                        editor.commit()
                        return false
                    }
                }
            }
        }
        assertFailsWith<IllegalStateException> { send(prefs = failing) }
        assertTrue(broadcasts.isEmpty())
        assertNull(TronBroadcastStore(preferences).get(orderKey))
    }

    @Test
    fun staleSheetResendsTheOriginalInsteadOfItsRebuiltTransaction() = runBlocking {
        loseReply()
        send(sign = { recorded -> if (recorded == null) rebuilt else recorded.data!! })
        assertEquals(listOf(original, original), broadcasts)
    }

    @Test
    fun successfulTradeIsNeverPaidAgainByAStaleSheet() = runBlocking {
        send()
        send(sign = { recorded -> if (recorded == null) rebuilt else recorded.data!! })
        assertEquals(listOf(original, original), broadcasts)
    }

    @Test
    fun expiredOriginalOnlyChecksItsStatus() = runBlocking {
        loseReply()
        val queried = mutableListOf<String>()
        val neverSign: suspend (JsSignMessage?) -> String = { throw AssertionError("Must not sign after expiry") }
        send(now = expirationMs, sign = neverSign, fetchState = { queried.add(it); TransactionStatus.SUCCESS.value })
        val inconclusive: List<suspend (String) -> String?> = listOf(
            { null },
            { TransactionStatus.PENDING.value },
            { TransactionStatus.NOT_FOUND.value },
            { throw SocketTimeoutException() },
        )
        for (fetchState in inconclusive) {
            assertFailsWith<TronBroadcastUnconfirmedException> {
                send(now = expirationMs + 1, sign = neverSign, fetchState = fetchState)
            }
        }
        assertEquals(listOf(JSONObject(original).getString("txID")), queried)
        assertEquals(1, broadcasts.size)
    }

    @Test
    fun otherOrdersAndWalletsAreIndependent() = runBlocking {
        send()
        for (key in listOf("wallet-1:order-2", "wallet-2:order-1")) send(key = key, sign = { it?.data ?: rebuilt })
        assertEquals(listOf(original, rebuilt, rebuilt), broadcasts)
    }

    @Test
    fun oldRecordsKeepTheirTxIdAndLoseOnlyTheSignedTransaction() {
        val store = TronBroadcastStore(preferences)
        val dayMs = 24 * 60 * 60 * 1000L
        assertTrue(store.save("old", original, BigDecimal("1.1"), nowMs))
        assertTrue(store.save("recent", original, null, nowMs + 20 * dayMs))
        assertTrue(store.save("new", original, null, nowMs + 31 * dayMs))
        assertTrue(store.save("newest", original, null, nowMs + 400 * dayMs))
        for (key in listOf("old", "recent", "new")) {
            val record = assertNotNull(store.get(key), key)
            assertEquals(JSONObject(original).getString("txID"), record.txId)
            assertNull(record.signedTransaction)
        }
        assertEquals(BigDecimal("1.1"), store.get("old")?.fee)
        assertEquals(original, store.get("newest")?.signedTransaction)
        assertFalse(store.save("old", rebuilt, null, nowMs + 401 * dayMs))
    }

    @Test
    fun recentRecordsKeepTheirSignedTransaction() {
        val store = TronBroadcastStore(preferences)
        assertTrue(store.save("recent", original, null, nowMs))
        assertTrue(store.save("new", original, null, nowMs + 29 * 24 * 60 * 60 * 1000L))
        assertEquals(original, store.get("recent")?.signedTransaction)
    }

    @Test
    fun prunedOrderIsResolvedByTxIdAndNeverPaidAgain() = runBlocking {
        loseReply()
        val later = nowMs + 31 * 24 * 60 * 60 * 1000L
        assertTrue(TronBroadcastStore(preferences).save("other", rebuilt, null, later))
        val neverSign: suspend (JsSignMessage?) -> String = { throw AssertionError("Must not sign a pruned order") }
        val queried = mutableListOf<String>()
        // A clock set back must not make the order payable either.
        for (now in listOf(later, nowMs)) {
            send(now = now, sign = neverSign, fetchState = { queried.add(it); TransactionStatus.SUCCESS.value })
            assertFailsWith<TronBroadcastUnconfirmedException> { send(now = now, sign = neverSign, fetchState = { null }) }
        }
        val txId = JSONObject(original).getString("txID")
        assertEquals(listOf(txId, txId), queried)
        assertEquals(listOf(original), broadcasts)
    }

    @Test
    fun retryRejectionChecksStatusAndResolvesSuccessOrUnconfirmed() = runBlocking {
        loseReply()
        val txId = JSONObject(original).getString("txID")
        val queried = mutableListOf<String>()
        val rejection = RpcException(10_631, "duplicate or insufficient balance", "")

        send(
            fetchState = {
                queried.add(it)
                TransactionStatus.SUCCESS.value
            },
            onBroadcast = { throw rejection },
        )

        val inconclusive: List<suspend (String) -> String?> = listOf(
            { null },
            { TransactionStatus.PENDING.value },
            { TransactionStatus.NOT_FOUND.value },
            { throw SocketTimeoutException() },
        )
        for (fetchState in inconclusive) {
            val thrown = assertFailsWith<TronBroadcastUnconfirmedException> {
                send(fetchState = fetchState, onBroadcast = { throw rejection })
            }
            assertEquals(rejection, thrown.cause)
        }

        assertFailsWith<CancellationException> {
            send(
                fetchState = { throw AssertionError("Must not query on cancellation") },
                onBroadcast = { throw CancellationException() },
            )
        }
        assertEquals(listOf(txId), queried)
    }

    @Test
    fun firstBroadcastExplicitRejectionKeepsOriginalError() = runBlocking {
        val rejection = RpcException(10_611, "rejected", "")
        val thrown = assertFailsWith<RpcException> {
            send(
                fetchState = { throw AssertionError("Must not query on first broadcast") },
                onBroadcast = { throw rejection },
            )
        }
        assertEquals(rejection, thrown)
    }
}
