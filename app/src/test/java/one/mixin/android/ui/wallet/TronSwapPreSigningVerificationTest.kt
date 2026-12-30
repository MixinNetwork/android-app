package one.mixin.android.ui.wallet

import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.crypto.TronBlockReference
import one.mixin.android.crypto.TronKeyGenerator
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.web3.js.JsSignMessage
import org.bitcoinj.base.Base58
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.utils.Numeric
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.security.MessageDigest

class TronSwapPreSigningVerificationTest {
    private val mnemonic = "legal winner thank year wave sausage worth useful legal winner thank yellow"
    private val privateKey = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = 0)
    private val ownerAddress = TronKeyGenerator.privateKeyToAddress(privateKey)
    private val depositDestination = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
    private val attackerAddress = "TWd4WrZ9wn84f5x1hZhL4DHvk738ns5jwb"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val otherContract = "TEkxiTehnzSmSe2XqrBj4w32RUN966rdz8"
    private val nowMs = 1_798_030_000_000L
    private val validExpirationMs = nowMs + 600_000L
    private val nearExpiryMs = nowMs + 5_000L
    private val blockRef = TronBlockReference(
        blockNumber = 89_118_157L,
        blockHash = Numeric.hexStringToByteArray("00000000054fd5cda568cfe36336a8593cc9a401344312efb6527061a812edfa"),
        timestampMs = 1_798_029_447_000L,
    )

    private val trxToken = tronToken(
        assetId = Constants.ChainId.TRON_CHAIN_ID,
        assetKey = "trx",
        symbol = "TRX",
    )
    private val trc20Token = tronToken(
        assetId = "usdt-trc20",
        assetKey = usdtContract,
        symbol = "USDT",
    )

    @Test
    fun signsValidNativeTrxTransactionWithoutRebuild() = runBlocking {
        val unsignedTx = buildTrxTx(to = depositDestination, amountSun = 1_500_000L)
        var rebuildCalls = 0

        val signedJson = verifyAndSignTronTradeTransaction(
            signMessage = tronSignMessage(unsignedTx),
            token = trxToken,
            depositDestination = depositDestination,
            inAmount = BigDecimal("1.5"),
            privateKey = privateKey,
            rebuildTransaction = {
                rebuildCalls++
                error("Non-expiring transaction must not be rebuilt")
            },
            nowMs = nowMs,
        )

        assertEquals(0, rebuildCalls)
        assertValidSignedTransaction(signedJson, expectedTxId = JSONObject(unsignedTx).getString("txID"))
    }

    @Test
    fun signsValidTrc20TransactionWithoutRebuild() = runBlocking {
        val unsignedTx = buildTrc20Tx(contract = usdtContract, to = depositDestination, rawAmount = BigInteger.valueOf(2_250_000L))
        var rebuildCalls = 0

        val signedJson = verifyAndSignTronTradeTransaction(
            signMessage = tronSignMessage(unsignedTx, feeLimitSun = 10_401_730L),
            token = trc20Token,
            depositDestination = depositDestination,
            inAmount = BigDecimal("2.25"),
            privateKey = privateKey,
            rebuildTransaction = {
                rebuildCalls++
                error("Non-expiring transaction must not be rebuilt")
            },
            nowMs = nowMs,
        )

        assertEquals(0, rebuildCalls)
        assertValidSignedTransaction(signedJson, expectedTxId = JSONObject(unsignedTx).getString("txID"))
    }

    @Test
    fun rejectsWrongRecipientForTrxAndTrc20() {
        val wrongTrxTx = buildTrxTx(to = attackerAddress, amountSun = 1_500_000L)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(wrongTrxTx),
                    token = trxToken,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("1.5"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }

        val wrongTrc20Tx = buildTrc20Tx(contract = usdtContract, to = attackerAddress, rawAmount = BigInteger.valueOf(2_250_000L))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(wrongTrc20Tx, feeLimitSun = 10_401_730L),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }
    }

    @Test
    fun rejectsWrongAmountForTrxAndTrc20() {
        val wrongTrxTx = buildTrxTx(to = depositDestination, amountSun = 1_500_001L)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(wrongTrxTx),
                    token = trxToken,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("1.5"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }

        val wrongTrc20Tx = buildTrc20Tx(contract = usdtContract, to = depositDestination, rawAmount = BigInteger.valueOf(22_500_000L))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(wrongTrc20Tx, feeLimitSun = 10_401_730L),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }
    }

    @Test
    fun rejectsWrongTokenContractOrAssetTypeAndNonZeroCallValue() {
        val wrongContractTx = buildTrc20Tx(contract = otherContract, to = depositDestination, rawAmount = BigInteger.valueOf(2_250_000L))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(wrongContractTx, feeLimitSun = 10_401_730L),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }

        // Expecting TRC-20 USDT, but parcelled tx is native TRX transfer.
        val trxInsteadOfTrc20 = buildTrxTx(to = depositDestination, amountSun = 2_250_000L)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(trxInsteadOfTrc20),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }

        // Expecting native TRX, but parcelled tx is TRC-20 contract transfer.
        val trc20InsteadOfTrx = buildTrc20Tx(contract = usdtContract, to = depositDestination, rawAmount = BigInteger.valueOf(1_500_000L))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(trc20InsteadOfTrx, feeLimitSun = 10_401_730L),
                    token = trxToken,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("1.5"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }

        // TRC-20 transfer carrying unexpected TRX call_value must be rejected.
        val nonZeroCallValueTx = buildTrc20TxWithCallValue(
            contract = usdtContract,
            to = depositDestination,
            rawAmount = BigInteger.valueOf(2_250_000L),
            callValueSun = 1_000_000L,
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(nonZeroCallValueTx, feeLimitSun = 10_401_730L),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { error("Should not rebuild") },
                    nowMs = nowMs,
                )
            }
        }
    }

    @Test
    fun rebuildsNearExpiryTransactionAndStillVerifiesBeforeSigning() = runBlocking {
        val expiringTx = buildTrc20Tx(
            contract = usdtContract,
            to = depositDestination,
            rawAmount = BigInteger.valueOf(2_250_000L),
            expirationMs = nearExpiryMs,
        )
        val freshTx = buildTrc20Tx(
            contract = usdtContract,
            to = depositDestination,
            rawAmount = BigInteger.valueOf(2_250_000L),
            expirationMs = validExpirationMs,
        )
        var capturedFeeLimit: BigInteger? = null

        val signedJson = verifyAndSignTronTradeTransaction(
            signMessage = tronSignMessage(expiringTx, feeLimitSun = 10_401_730L),
            token = trc20Token,
            depositDestination = depositDestination,
            inAmount = BigDecimal("2.25"),
            privateKey = privateKey,
            rebuildTransaction = { feeLimit ->
                capturedFeeLimit = feeLimit
                freshTx
            },
            nowMs = nowMs,
        )

        assertEquals(BigInteger.valueOf(10_401_730L), capturedFeeLimit)
        assertValidSignedTransaction(signedJson, expectedTxId = JSONObject(freshTx).getString("txID"))

        val tamperedFreshTx = buildTrc20Tx(
            contract = usdtContract,
            to = attackerAddress,
            rawAmount = BigInteger.valueOf(2_250_000L),
            expirationMs = validExpirationMs,
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                verifyAndSignTronTradeTransaction(
                    signMessage = tronSignMessage(expiringTx, feeLimitSun = 10_401_730L),
                    token = trc20Token,
                    depositDestination = depositDestination,
                    inAmount = BigDecimal("2.25"),
                    privateKey = privateKey,
                    rebuildTransaction = { tamperedFreshTx },
                    nowMs = nowMs,
                )
            }
        }
        Unit
    }

    private fun buildTrxTx(
        to: String,
        amountSun: Long,
        expirationMs: Long = validExpirationMs,
    ): String = TronKeyGenerator.buildTransferTransaction(
        fromAddress = ownerAddress,
        toAddress = to,
        amountSun = amountSun,
        blockRef = blockRef,
        timestampMs = nowMs,
        expirationMs = expirationMs,
    )

    private fun buildTrc20Tx(
        contract: String,
        to: String,
        rawAmount: BigInteger,
        feeLimitSun: Long = 10_401_730L,
        expirationMs: Long = validExpirationMs,
    ): String = TronKeyGenerator.buildTrc20TransferTransaction(
        fromAddress = ownerAddress,
        contractAddress = contract,
        toAddress = to,
        rawAmount = rawAmount,
        feeLimitSun = feeLimitSun,
        blockRef = blockRef,
        timestampMs = nowMs,
        expirationMs = expirationMs,
    )

    private fun buildTrc20TxWithCallValue(
        contract: String,
        to: String,
        rawAmount: BigInteger,
        callValueSun: Long,
    ): String {
        fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var remaining = value
            while (true) {
                if ((remaining and 0x7FL.inv()) == 0L) {
                    out.write(remaining.toInt())
                    return
                }
                out.write(((remaining and 0x7FL) or 0x80L).toInt())
                remaining = remaining ushr 7
            }
        }
        fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Long) {
            writeVarint(out, (field.toLong() shl 3) or 0L)
            writeVarint(out, value)
        }
        fun writeBytes(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
            writeVarint(out, (field.toLong() shl 3) or 2L)
            writeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }
        val dataHex = TronKeyGenerator.encodeTrc20TransferData(to, rawAmount).removePrefix("0x")
        val valueBytes = ByteArrayOutputStream().apply {
            writeBytes(this, 1, Base58.decodeChecked(ownerAddress))
            writeBytes(this, 2, Base58.decodeChecked(contract))
            writeVarintField(this, 3, callValueSun)
            writeBytes(this, 4, Numeric.hexStringToByteArray(dataHex))
        }.toByteArray()
        val anyBytes = ByteArrayOutputStream().apply {
            writeBytes(this, 1, "type.googleapis.com/protocol.TriggerSmartContract".toByteArray(Charsets.UTF_8))
            writeBytes(this, 2, valueBytes)
        }.toByteArray()
        val contractBytes = ByteArrayOutputStream().apply {
            writeVarintField(this, 1, 31L)
            writeBytes(this, 2, anyBytes)
        }.toByteArray()
        val rawDataBytes = ByteArrayOutputStream().apply {
            writeVarintField(this, 8, validExpirationMs)
            writeBytes(this, 11, contractBytes)
            writeVarintField(this, 14, nowMs)
        }.toByteArray()
        val txId = Numeric.toHexStringNoPrefix(MessageDigest.getInstance("SHA-256").digest(rawDataBytes))
        return JSONObject()
            .put("visible", true)
            .put("txID", txId)
            .put("raw_data_hex", Numeric.toHexStringNoPrefix(rawDataBytes))
            .put(
                "raw_data",
                JSONObject()
                    .put("expiration", validExpirationMs)
                    .put("timestamp", nowMs)
                    .put(
                        "contract",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "TriggerSmartContract")
                                .put(
                                    "parameter",
                                    JSONObject()
                                        .put("type_url", "type.googleapis.com/protocol.TriggerSmartContract")
                                        .put(
                                            "value",
                                            JSONObject()
                                                .put("owner_address", ownerAddress)
                                                .put("contract_address", contract)
                                                .put("call_value", callValueSun)
                                                .put("data", dataHex),
                                        ),
                                ),
                        ),
                    ),
            )
            .toString()
    }

    private fun tronSignMessage(txJson: String, feeLimitSun: Long? = null) =
        JsSignMessage(
            callbackId = 0L,
            type = JsSignMessage.TYPE_TRON_TRANSACTION,
            data = txJson,
            broadcast = true,
            tronFeeLimit = feeLimitSun?.toString(),
        )

    private fun assertValidSignedTransaction(signedJson: String, expectedTxId: String) {
        val parsed = JSONObject(signedJson)
        assertEquals(expectedTxId, parsed.getString("txID"))
        val signatures = parsed.getJSONArray("signature")
        assertTrue(signatures.length() >= 1)
        assertEquals(130, signatures.getString(0).length)
    }

    private fun tronToken(assetId: String, assetKey: String, symbol: String) =
        Web3TokenItem(
            walletId = "wallet-1",
            assetId = assetId,
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            name = symbol,
            assetKey = assetKey,
            symbol = symbol,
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
}
