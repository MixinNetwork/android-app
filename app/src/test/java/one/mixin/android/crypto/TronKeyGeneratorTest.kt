package one.mixin.android.crypto

import one.mixin.android.Constants
import one.mixin.android.db.web3.vo.isWeb3TransferSupported
import one.mixin.android.tip.bip44.Bip44Path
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
import java.math.BigInteger

class TronKeyGeneratorTest {
    private val mnemonic = "legal winner thank year wave sausage worth useful legal winner thank yellow"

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
            assertArrayEquals(privateKey, TronKeyGenerator.parsePrivateKey(encoded))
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
        assertEquals("not-json", TronKeyGenerator.formatTransactionReview("not-json"))
    }

    private fun tronTx(type: String, value: JSONObject, visible: Boolean? = null): String =
        JSONObject()
            .apply { if (visible != null) put("visible", visible) }
            .put(
                "raw_data",
                JSONObject().put(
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
