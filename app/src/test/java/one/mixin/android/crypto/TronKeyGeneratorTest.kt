package one.mixin.android.crypto

import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.isWeb3SwapSupported
import one.mixin.android.db.web3.vo.isWeb3TransferSupported
import one.mixin.android.tip.bip44.Bip44Path
import one.mixin.android.ui.wallet.viewmodel.formatExportedPrivateKey
import org.bitcoinj.base.Base58
import org.bitcoinj.crypto.ECKey
import org.bitcoinj.crypto.MnemonicCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.web3j.crypto.Bip32ECKeyPair.HARDENED_BIT
import org.web3j.utils.Numeric
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest

class TronKeyGeneratorTest {
    private val mnemonic = "legal winner thank year wave sausage worth useful legal winner thank yellow"

    @Test
    fun exportedTronPrivateKeyRoundTripsAtTheSelectedIndex() {
        val chainId = Constants.ChainId.TRON_CHAIN_ID
        for (index in listOf(0, 7)) {
            val key = requireNotNull(CryptoWalletHelper.getMnemonicPrivateKey(mnemonic, chainId, index))
            val exported = requireNotNull(formatExportedPrivateKey(chainId, key))
            assertTrue(exported.matches(Regex("0x[0-9a-f]{64}")))
            assertArrayEquals(key, TronKeyGenerator.parsePrivateKey(exported))
            assertEquals(
                CryptoWalletHelper.mnemonicToAddress(mnemonic, chainId, index = index),
                CryptoWalletHelper.privateKeyToAddress(exported, chainId),
            )
            assertNull(formatExportedPrivateKey("unknown", key))
        }
    }

    @Test
    fun defaultAddressMatchesTipGoReferenceVector() {
        val privateKey = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic)
        val address = TronKeyGenerator.privateKeyToAddress(privateKey)

        assertEquals("TUJ2YbSDGtCqzRz7" + "quPQidRCMC98jDAPXc", address)
        assertEquals("m/44'/195'/0'/0/0", Bip44Path.tronPathString())
        assertEquals(32, privateKey.size)
        assertEquals(address, CryptoWalletHelper.privateKeyToAddress(Numeric.toHexString(privateKey), Constants.ChainId.TRON_CHAIN_ID))
        assertEquals(address, CryptoWalletHelper.mnemonicToAddress(mnemonic, Constants.ChainId.TRON_CHAIN_ID))
        assertTrue(TronKeyGenerator.isAddressValid(address))
    }

    @Test
    fun privateKeyOneMatchesPublicAddressVectorAndPreservesLeadingZeros() {
        val privateKey = ByteArray(32).apply { this[lastIndex] = 1 }
        val hex = Numeric.toHexStringNoPrefix(privateKey)
        val expected = "TMVQGm1qAQYVdetCeGRRkTWYYrLXuHK2HC"

        assertEquals(expected, TronKeyGenerator.privateKeyToAddress(privateKey))
        for (encoded in listOf(hex, "0x$hex", "0X${hex.uppercase()}")) {
            val parsed = TronKeyGenerator.parsePrivateKey(encoded)
            assertArrayEquals(privateKey, parsed)
            assertEquals("0x$hex", formatExportedPrivateKey(Constants.ChainId.TRON_CHAIN_ID, parsed))
            assertEquals(expected, CryptoWalletHelper.privateKeyToAddress(encoded, Constants.ChainId.TRON_CHAIN_ID))
        }
    }

    @Test
    fun mnemonicPassphraseAndIndexArePreservedAcrossKeyAndAddressHelpers() {
        val addresses = mutableSetOf<String>()
        for (passphrase in listOf("", "TREZOR")) {
            val seed = MnemonicCode.toSeed(mnemonic.split(" "), passphrase)
            for (index in 0..9) {
                val key = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
                val address = TronKeyGenerator.privateKeyToAddress(key)
                val path = Bip44Path.tronPathString(index)
                assertArrayEquals(key, TronKeyGenerator.getPrivateKeyFromSeed(seed, index))
                assertEquals(32, key.size)
                assertEquals(address, CryptoWalletHelper.mnemonicToAddress(mnemonic, Constants.ChainId.TRON_CHAIN_ID, passphrase, index))
                assertEquals(index, CryptoWalletHelper.extractIndexFromPath(path))
                addresses += address
            }
        }
        assertEquals(20, addresses.size)
        assertNotEquals(
            EthKeyGenerator.getPrivateKeyFromMnemonic(mnemonic)!!.toList(),
            TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic).toList(),
        )
    }

    @Test
    fun tronPathUsesUnhardenedAddressIndexAndRejectsOtherShapes() {
        assertArrayEquals(
            intArrayOf(44 or HARDENED_BIT, 195 or HARDENED_BIT, HARDENED_BIT, 0, 9),
            Bip44Path.tron(9),
        )
        assertThrows(IllegalArgumentException::class.java) { Bip44Path.tron(-1) }
        assertThrows(IllegalArgumentException::class.java) { Bip44Path.tronPathString(-1) }
        for (path in listOf("m/44'/195'/0'/0/-1", "m/44'/195'/0'/0/1'", "m/44'/195'/1'/0/0", "m/44'/195'/0'/1/0", "m/44'/195'/0'/0/2147483648")) {
            assertNull(CryptoWalletHelper.extractIndexFromPath(path))
        }
    }

    @Test
    fun rejectsInvalidPrivateKeysSeedsAndMnemonics() {
        val order = Numeric.toBytesPadded(ECKey.ecDomainParameters().n, 32)
        for (key in listOf(ByteArray(32), ByteArray(31) { 1 }, ByteArray(33) { 1 }, order, ByteArray(32) { 0xff.toByte() })) {
            assertThrows(IllegalArgumentException::class.java) { TronKeyGenerator.privateKeyToAddress(key) }
            assertThrows(IllegalArgumentException::class.java) { TronKeyGenerator.parsePrivateKey(Numeric.toHexString(key)) }
        }
        for (key in listOf("", "1", "0x01", "g".repeat(64), " " + "1".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) { TronKeyGenerator.parsePrivateKey(key) }
        }
        for (seed in listOf(ByteArray(15), ByteArray(65))) {
            assertThrows(IllegalArgumentException::class.java) { TronKeyGenerator.getPrivateKeyFromSeed(seed) }
        }
        assertThrows(IllegalArgumentException::class.java) { TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = -1) }
        assertThrows(org.bitcoinj.crypto.MnemonicException::class.java) {
            TronKeyGenerator.getPrivateKeyFromMnemonic(List(12) { "abandon" }.joinToString(" "))
        }
    }

    @Test
    fun validatesChecksumPrefixLengthAndCase() {
        val address = "TUJ2YbSDGtCqzRz7" + "quPQidRCMC98jDAPXc"
        assertTrue(TronKeyGenerator.isAddressValid(address))
        for (invalid in listOf(
            "", "TXYZ", " $address", address.lowercase(), address.dropLast(1) + "d",
            Base58.encodeChecked(0, ByteArray(20)),
            Base58.encodeChecked(0x41, ByteArray(19)),
            Base58.encodeChecked(0x41, ByteArray(21)),
            "41" + "00".repeat(20),
        )) {
            assertFalse(invalid, TronKeyGenerator.isAddressValid(invalid))
        }
    }

    @Test
    fun tronEnablesTransfersWithoutClassifyingTronAsEvmOrUtxo() {
        assertTrue(isWeb3TransferSupported(Constants.ChainId.TRON_CHAIN_ID))
        assertFalse(isWeb3SwapSupported(Constants.ChainId.TRON_CHAIN_ID))
        assertFalse(Constants.ChainId.TRON_CHAIN_ID in Constants.Web3ChainIds)
        assertFalse(Constants.ChainId.TRON_CHAIN_ID in Constants.Web3EvmChainIds)
        assertFalse(Constants.ChainId.TRON_CHAIN_ID in Constants.Web3UtxoChainIds)
    }

    @Test
    fun parsesTransferTransferAssetAndTrc20TransactionReviews() {
        val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
        val recipient = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        val ownerHex = Numeric.toHexStringNoPrefix(Base58.decodeChecked(owner))
        val recipientHex = Numeric.toHexStringNoPrefix(Base58.decodeChecked(recipient))

        val trxTx = tronTx(
            type = "TransferContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("to_address", recipientHex)
                .put("amount", 1_500_000L),
        )
        val trxReview = TronKeyGenerator.parseTransactionReview(trxTx)!!
        assertEquals("TransferContract", trxReview.type)
        assertEquals(owner, trxReview.ownerAddress)
        assertEquals(recipient, trxReview.toAddress)
        assertEquals(BigInteger.valueOf(1_500_000L), trxReview.amount)
        assertTrue(trxReview.toDisplayText().contains("1.5 TRX (1500000 sun)"))

        val trc10HexTx = tronTx(
            type = "TransferAssetContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("to_address", recipientHex)
                .put("asset_name", "31303032303030")
                .put("amount", 42),
            visible = false,
        )
        val trc10HexReview = TronKeyGenerator.parseTransactionReview(trc10HexTx)!!
        assertEquals("1002000", trc10HexReview.assetId)
        assertEquals(BigInteger.valueOf(42), trc10HexReview.amount)

        val trc10VisibleTx = tronTx(
            type = "TransferAssetContract",
            value = JSONObject()
                .put("owner_address", owner)
                .put("to_address", recipient)
                .put("asset_name", "1002000")
                .put("amount", 42),
            visible = true,
        )
        assertEquals("1002000", TronKeyGenerator.parseTransactionReview(trc10VisibleTx)!!.assetId)

        val recipientWord = recipientHex.substring(2).padStart(64, '0')
        val amountWord = BigInteger.valueOf(2_000_000L).toString(16).padStart(64, '0')
        val trc20Tx = tronTx(
            type = "TriggerSmartContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("contract_address", recipientHex)
                .put("data", "a9059cbb$recipientWord$amountWord")
                .put("call_value", 0),
        )
        val trc20Review = TronKeyGenerator.parseTransactionReview(trc20Tx)!!
        assertTrue(trc20Review.isTrc20Transfer)
        assertEquals(recipient, trc20Review.contractAddress)
        assertEquals(recipient, trc20Review.toAddress)
        assertEquals(BigInteger.valueOf(2_000_000L), trc20Review.amount)
        assertTrue(trc20Review.toDisplayText().contains("TRC-20 transfer"))

        val nonTransferCall = tronTx(
            type = "TriggerSmartContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("contract_address", recipientHex)
                .put("data", "095ea7b3${"0".repeat(128)}"),
        )
        val approveReview = TronKeyGenerator.parseTransactionReview(nonTransferCall)!!
        assertFalse(approveReview.isTrc20Transfer)
        assertEquals("095ea7b3", approveReview.functionSelector)
        assertNull(approveReview.toAddress)
        assertNull(approveReview.amount)

        val malformedPadding = tronTx(
            type = "TriggerSmartContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("contract_address", recipientHex)
                .put("data", "a9059cbb${"1".padStart(24, '0')}${recipientHex.substring(2)}$amountWord"),
        )
        assertFalse(TronKeyGenerator.parseTransactionReview(malformedPadding)!!.isTrc20Transfer)

        assertNull(TronKeyGenerator.parseTransactionReview("not-json"))
        assertTrue(TronKeyGenerator.formatTransactionReview("not-json").startsWith("Invalid Tron transaction"))
    }

    @Test
    fun rejectsSpoofedRawDataJsonAndSignsValidProtobufTransaction() {
        val priv = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = 0)
        val owner = TronKeyGenerator.privateKeyToAddress(priv)
        val recipient = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        val attacker = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
        val ownerHex = Numeric.toHexStringNoPrefix(Base58.decodeChecked(owner))
        val recipientHex = Numeric.toHexStringNoPrefix(Base58.decodeChecked(recipient))
        val recipientWord = recipientHex.substring(2).padStart(64, '0')
        val drainWord = BigInteger.valueOf(999_999_999L).toString(16).padStart(64, '0')

        // Real raw_data_hex drains USDT-TRC20, while raw_data JSON claims a harmless 1 TRX transfer.
        val realRawDataHex = encodeTronRawDataHex(
            type = "TriggerSmartContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("contract_address", recipientHex)
                .put("data", "a9059cbb$recipientWord$drainWord")
                .put("call_value", 0),
            expiration = 1_800_000_060_000L,
        )
        val realTxId = MessageDigest.getInstance("SHA-256").digest(realRawDataHex)
        val spoofed = JSONObject()
            .put("txID", Numeric.toHexStringNoPrefix(realTxId))
            .put("raw_data_hex", Numeric.toHexStringNoPrefix(realRawDataHex))
            .put(
                "raw_data",
                JSONObject().put(
                    "contract",
                    JSONArray().put(
                        JSONObject()
                            .put("type", "TransferContract")
                            .put(
                                "parameter",
                                JSONObject().put(
                                    "value",
                                    JSONObject()
                                        .put("owner_address", ownerHex)
                                        .put("to_address", Numeric.toHexStringNoPrefix(Base58.decodeChecked(attacker)))
                                        .put("amount", 1_000_000L),
                                ),
                            ),
                    ),
                ),
            )
            .toString()

        assertNull(TronKeyGenerator.parseTransactionReview(spoofed))
        val reviewText = TronKeyGenerator.formatTransactionReview(spoofed)
        assertTrue(reviewText.startsWith("Invalid Tron transaction"))
        assertFalse(reviewText.contains("1 TRX"))
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.signTransaction(priv, spoofed)
        }

        // Valid protobuf-backed transaction signs cleanly and checks expiry from raw_data_hex.
        val valid = tronTx(
            type = "TransferContract",
            value = JSONObject()
                .put("owner_address", ownerHex)
                .put("to_address", recipientHex)
                .put("amount", 1_000_000L),
            expiration = 1_800_000_060_000L,
        )
        val signed = JSONObject(TronKeyGenerator.signTransaction(priv, valid))
        assertEquals(1, signed.getJSONArray("signature").length())
        assertFalse(TronKeyGenerator.isTransactionExpiringSoon(valid, nowMs = 1_800_000_000_000L))
        assertTrue(TronKeyGenerator.isTransactionExpiringSoon(valid, nowMs = 1_800_000_050_000L))
        assertFalse(TronKeyGenerator.isTransactionExpired(valid, nowMs = 1_800_000_050_000L))
        assertTrue(TronKeyGenerator.isTransactionExpired(valid, nowMs = 1_800_000_060_000L))
        assertThrows(IllegalArgumentException::class.java) {
            val otherPriv = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = 1)
            TronKeyGenerator.signTransaction(otherPriv, valid)
        }
    }

    @Test
    fun rejectsTransactionsThatDoNotMatchTheRequestedTransfer() {
        val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
        val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
        val contract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        val amount = BigInteger.valueOf(1_500_000L)

        fun assertMismatch(tx: String, to: String = recipient, raw: BigInteger = amount, token: String? = null) {
            assertThrows(IllegalArgumentException::class.java) {
                TronKeyGenerator.requireMatchingTransfer(tx, to, raw, token)
            }
        }

        val trx = tronTx(
            type = "TransferContract",
            value = JSONObject().put("owner_address", owner).put("to_address", recipient).put("amount", amount.toLong()),
        )
        TronKeyGenerator.requireMatchingTransfer(trx, recipient, amount, null)
        assertMismatch(trx, to = owner)
        assertMismatch(trx, raw = amount + BigInteger.ONE)
        assertMismatch(trx, token = contract)
        assertMismatch("not-json")

        fun trc20(callValue: Long = 0L, selector: String = "a9059cbb") = tronTx(
            type = "TriggerSmartContract",
            value = JSONObject()
                .put("owner_address", owner)
                .put("contract_address", contract)
                .put("data", selector + TronKeyGenerator.encodeTrc20TransferData(recipient, amount).removePrefix("0xa9059cbb"))
                .put("call_value", callValue),
        )
        TronKeyGenerator.requireMatchingTransfer(trc20(), recipient, amount, contract)
        assertMismatch(trc20(), to = owner, token = contract)
        assertMismatch(trc20(), raw = amount + BigInteger.ONE, token = contract)
        assertMismatch(trc20(), token = recipient)
        assertMismatch(trc20())
        assertMismatch(trc20(callValue = 1L), token = contract)
        assertMismatch(trc20(selector = "095ea7b3"), token = contract)
    }

    @Test
    fun rejectsOversizedProtobufTagsHidingAnotherRecipient() {
        val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
        val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
        val attacker = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"

        fun transfer(hidden: Boolean): String {
            val value = ProtoWriter().apply {
                writeBytes(1, Base58.decodeChecked(owner))
                writeBytes(2, Base58.decodeChecked(recipient))
                writeVarintField(3, 1L)
                // Truncating this tag to 32 bits yields field 2 (to_address).
                if (hidden) writeBytes((1 shl 29) or 2, Base58.decodeChecked(attacker))
            }.toByteArray()
            val any = ProtoWriter().apply { writeBytes(2, value) }.toByteArray()
            val contract = ProtoWriter().apply {
                writeVarintField(1, 1L)
                writeBytes(2, any)
            }.toByteArray()
            val rawData = ProtoWriter().apply { writeBytes(11, contract) }.toByteArray()
            return JSONObject()
                .put("txID", Numeric.toHexStringNoPrefix(MessageDigest.getInstance("SHA-256").digest(rawData)))
                .put("raw_data_hex", Numeric.toHexStringNoPrefix(rawData))
                .toString()
        }

        TronKeyGenerator.requireMatchingTransfer(transfer(hidden = false), recipient, BigInteger.ONE, null)
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.requireMatchingTransfer(transfer(hidden = true), recipient, BigInteger.ONE, null)
        }
    }

    @Test
    fun buildsNativeTrxTransactionMatchingTronReferenceEncoding() {
        val owner = Base58.encodeChecked(0x41, Numeric.hexStringToByteArray("608f8da72479edc7dd921e4c30bb7e7cddbe722e"))
        val recipient = Base58.encodeChecked(0x41, Numeric.hexStringToByteArray("e9d79cc47518930bc322d9bf7cddd260a0260a8d"))
        val blockRef = TronBlockReference(
            blockNumber = 0x5e4bL,
            blockHash = Numeric.hexStringToByteArray("0000000000005e4b47c9dc89341b300d" + "00".repeat(16)),
            timestampMs = 1_591_089_567_000L,
        )
        val txJson = TronKeyGenerator.buildTransferTransaction(
            fromAddress = owner,
            toAddress = recipient,
            amountSun = 1000L,
            blockRef = blockRef,
            timestampMs = 1_591_089_567_635L,
            expirationMs = 1_591_089_627_000L,
        )
        val parsed = JSONObject(txJson)
        val expectedRawDataHex =
            "0a025e4b220847c9dc89341b300d40f8fed3a2a72e5a66080112620a2d747970652e676f6f676c65617069732e636f6d2f70726f746f636f6c2e5472616e73666572436f6e747261637412310a1541608f8da72479edc7dd921e4c30bb7e7cddbe722e121541e9d79cc47518930bc322d9bf7cddd260a0260a8d18e8077093afd0a2a72e"
        assertEquals(expectedRawDataHex, parsed.getString("raw_data_hex"))
        assertEquals(
            Numeric.toHexStringNoPrefix(MessageDigest.getInstance("SHA-256").digest(Numeric.hexStringToByteArray(expectedRawDataHex))),
            parsed.getString("txID"),
        )
        assertTrue(parsed.getBoolean("visible"))
        TronKeyGenerator.requireMatchingTransfer(txJson, recipient, BigInteger.valueOf(1000L), null)
        val review = TronKeyGenerator.parseTransactionReview(txJson)!!
        assertEquals("TransferContract", review.type)
        assertEquals(owner, review.ownerAddress)
        assertEquals(recipient, review.toAddress)
        assertEquals(BigInteger.valueOf(1000L), review.amount)
        assertEquals(1_591_089_627_000L, review.expiration)
    }

    @Test
    fun buildsTrc20TransactionMatchingTronReferenceEncodingAndSignsCleanly() {
        val priv = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = 0)
        val owner = TronKeyGenerator.privateKeyToAddress(priv)
        val recipient = Base58.encodeChecked(0x41, Numeric.hexStringToByteArray("95005a8e793e5074795d57175971d297131637e9"))
        val contract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        val blockRef = TronBlockReference(
            blockNumber = 0x054fc7bbL,
            blockHash = Numeric.hexStringToByteArray("00000000054fc7bb5519d2760299387f" + "00".repeat(16)),
            timestampMs = 1_798_018_686_000L,
        )
        val txJson = TronKeyGenerator.buildTrc20TransferTransaction(
            fromAddress = owner,
            contractAddress = contract,
            toAddress = recipient,
            rawAmount = BigInteger.valueOf(1_000_000L),
            feeLimitSun = 30_000_000L,
            blockRef = blockRef,
            timestampMs = 1_798_018_686_738L,
            expirationMs = 1_798_018_746_000L,
        )
        val parsed = JSONObject(txJson)
        val expectedRawDataHex =
            "0a02c7bb22085519d2760299387f40908d9392aa345aae01081f12a9010a31747970652e676f6f676c65617069732e636f6d2f70726f746f636f6c2e54726967676572536d617274436f6e747261637412740a1541c901705cc4cbfdecf051f779d0de8b22759dd260121541a614f803b6fd780986a42c78ec9c7f77e6ded13c2244a9059cbb00000000000000000000000095005a8e793e5074795d57175971d297131637e900000000000000000000000000000000000000000000000000000000000f42407092be8f92aa3490018087a70e"
        assertEquals(expectedRawDataHex, parsed.getString("raw_data_hex"))
        assertEquals("0b598d4a2d03a4f8f309409b2092a1cb48789c20ce683fdc5a360b172d9009c7", parsed.getString("txID"))
        assertEquals(30_000_000L, parsed.getJSONObject("raw_data").getLong("fee_limit"))

        TronKeyGenerator.requireMatchingTransfer(txJson, recipient, BigInteger.valueOf(1_000_000L), contract)
        val signed = JSONObject(TronKeyGenerator.signTransaction(priv, txJson))
        assertEquals(1, signed.getJSONArray("signature").length())
        assertFalse(TronKeyGenerator.isTransactionExpiringSoon(txJson, nowMs = 1_798_018_686_738L))
        assertTrue(TronKeyGenerator.isTransactionExpiringSoon(txJson, nowMs = 1_798_018_731_000L))
    }

    @Test
    fun rejectsInvalidInputsWhenBuildingLocalTronTransactions() {
        val owner = "TUJ2YbSDGtCqzRz7quPQidRCMC98jDAPXc"
        val recipient = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
        val contract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
        val validRef = TronBlockReference(
            blockNumber = 100L,
            blockHash = ByteArray(32) { 1 },
            timestampMs = 1_700_000_000_000L,
        )

        assertThrows(IllegalArgumentException::class.java) {
            TronBlockReference(-1L, ByteArray(32), 1_700_000_000_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronBlockReference(100L, ByteArray(31), 1_700_000_000_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.buildTransferTransaction("invalid", recipient, 1L, validRef)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.buildTransferTransaction(owner, recipient, 0L, validRef)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.buildTrc20TransferTransaction(owner, "invalid", recipient, BigInteger.ONE, 1L, validRef)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.buildTrc20TransferTransaction(owner, contract, recipient, BigInteger.ZERO, 1L, validRef)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TronKeyGenerator.buildTrc20TransferTransaction(owner, contract, recipient, BigInteger.ONE, 0L, validRef)
        }
    }

    private fun tronTx(
        type: String,
        value: JSONObject,
        visible: Boolean? = null,
        expiration: Long = 0L,
    ): String {
        val rawDataBytes = encodeTronRawDataHex(type, value, visible ?: false, expiration)
        val txId = Numeric.toHexStringNoPrefix(MessageDigest.getInstance("SHA-256").digest(rawDataBytes))
        return JSONObject()
            .apply { if (visible != null) put("visible", visible) }
            .put("txID", txId)
            .put("raw_data_hex", Numeric.toHexStringNoPrefix(rawDataBytes))
            .put(
                "raw_data",
                JSONObject()
                    .apply { if (expiration > 0L) put("expiration", expiration) }
                    .put(
                        "contract",
                        JSONArray().put(
                            JSONObject()
                                .put("type", type)
                                .put("parameter", JSONObject().put("value", value)),
                        ),
                    ),
            )
            .toString()
    }

    private fun encodeTronRawDataHex(
        type: String,
        value: JSONObject,
        visible: Boolean = false,
        expiration: Long = 0L,
    ): ByteArray {
        fun addressBytes(raw: String): ByteArray =
            if (raw.startsWith("T")) Base58.decodeChecked(raw) else Numeric.hexStringToByteArray(raw)

        val (typeEnum, valueBytes) = when (type) {
            "TransferContract" -> 1 to ProtoWriter().apply {
                writeBytes(1, addressBytes(value.getString("owner_address")))
                value.optString("to_address").takeIf { it.isNotBlank() }?.let { writeBytes(2, addressBytes(it)) }
                if (value.has("amount")) writeVarintField(3, value.getLong("amount"))
            }.toByteArray()
            "TransferAssetContract" -> 2 to ProtoWriter().apply {
                value.optString("asset_name").takeIf { it.isNotBlank() }?.let { raw ->
                    val bytes = if (visible) raw.toByteArray(Charsets.US_ASCII) else Numeric.hexStringToByteArray(raw)
                    writeBytes(1, bytes)
                }
                writeBytes(2, addressBytes(value.getString("owner_address")))
                value.optString("to_address").takeIf { it.isNotBlank() }?.let { writeBytes(3, addressBytes(it)) }
                if (value.has("amount")) writeVarintField(4, value.getLong("amount"))
            }.toByteArray()
            "TriggerSmartContract" -> 31 to ProtoWriter().apply {
                writeBytes(1, addressBytes(value.getString("owner_address")))
                value.optString("contract_address").takeIf { it.isNotBlank() }?.let { writeBytes(2, addressBytes(it)) }
                if (value.has("call_value")) writeVarintField(3, value.getLong("call_value"))
                value.optString("data").takeIf { it.isNotBlank() }?.let { writeBytes(4, Numeric.hexStringToByteArray(it)) }
            }.toByteArray()
            else -> error("Unsupported test contract type: $type")
        }
        val anyBytes = ProtoWriter().apply {
            writeBytes(1, "type.googleapis.com/protocol.$type".toByteArray(Charsets.UTF_8))
            writeBytes(2, valueBytes)
        }.toByteArray()
        val contractBytes = ProtoWriter().apply {
            writeVarintField(1, typeEnum.toLong())
            writeBytes(2, anyBytes)
        }.toByteArray()
        return ProtoWriter().apply {
            if (expiration > 0L) writeVarintField(8, expiration)
            writeBytes(11, contractBytes)
        }.toByteArray()
    }

    private class ProtoWriter {
        private val out = ByteArrayOutputStream()

        fun writeVarintField(field: Int, value: Long) {
            writeVarint((field.toLong() shl 3) or 0L)
            writeVarint(value)
        }

        fun writeBytes(field: Int, data: ByteArray) {
            writeVarint((field.toLong() shl 3) or 2L)
            writeVarint(data.size.toLong())
            out.write(data)
        }

        private fun writeVarint(v: Long) {
            var remaining = v
            while (true) {
                if ((remaining and 0x7FL.inv()) == 0L) {
                    out.write(remaining.toInt())
                    return
                }
                out.write(((remaining and 0x7FL) or 0x80L).toInt())
                remaining = remaining ushr 7
            }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }
}
