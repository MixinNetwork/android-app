package one.mixin.android.crypto

import blockchain.Blockchain
import one.mixin.android.extension.hexString
import one.mixin.android.tip.bip44.Bip44Path
import one.mixin.android.tip.bip44.generateBip44Key
import org.bitcoinj.base.Base58
import org.bitcoinj.base.exceptions.AddressFormatException
import org.bitcoinj.crypto.MnemonicCode
import org.json.JSONArray
import org.json.JSONObject
import org.web3j.crypto.Bip32ECKeyPair
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Hash
import org.web3j.crypto.Keys
import org.web3j.crypto.Sign
import org.web3j.utils.Numeric
import java.security.MessageDigest

object TronKeyGenerator {
    private const val ADDRESS_PREFIX = 0x41
    private const val MESSAGE_PREFIX = "\u0019TRON Signed Message:\n"
    private val hexPrivateKey = Regex("^(?:0[xX])?[0-9a-fA-F]{64}$")

    fun getPrivateKeyFromMnemonic(mnemonic: String, passphrase: String = "", index: Int = 0): ByteArray {
        val words = mnemonic.split(" ")
        MnemonicCode.INSTANCE.check(words)
        return getPrivateKeyFromSeed(MnemonicCode.toSeed(words, passphrase), index)
    }

    fun getPrivateKeyFromSeed(seed: ByteArray, index: Int = 0): ByteArray {
        require(seed.size in 16..64) { "Tron seed must be between 16 and 64 bytes" }
        val keyPair = generateBip44Key(Bip32ECKeyPair.generateKeyPair(seed), Bip44Path.tron(index))
        return Numeric.toBytesPadded(keyPair.privateKey, 32)
    }

    fun parsePrivateKey(privateKey: String): ByteArray {
        require(hexPrivateKey.matches(privateKey)) { "Invalid Tron private key encoding" }
        return Numeric.hexStringToByteArray(privateKey.removePrefix("0x").removePrefix("0X"))
            .also(::validateSecp256k1PrivateKey)
    }

    fun privateKeyToAddress(privateKey: ByteArray): String {
        validateSecp256k1PrivateKey(privateKey)
        val address = Keys.getAddress(ECKeyPair.create(privateKey).publicKey)
        return Base58.encodeChecked(ADDRESS_PREFIX, Numeric.hexStringToByteArray(address))
    }

    fun isAddressValid(address: String): Boolean {
        return try {
            val decoded = Base58.decodeChecked(address)
            decoded.size == 21 && decoded[0].toInt() and 0xff == ADDRESS_PREFIX
        } catch (e: AddressFormatException) {
            false
        }
    }

    fun signMessageV2(privateKey: ByteArray, message: String): String =
        signMessageV2(privateKey, message.toByteArray(Charsets.UTF_8))

    fun signMessageV2(privateKey: ByteArray, messageBytes: ByteArray): String {
        val prefix = "$MESSAGE_PREFIX${messageBytes.size}".toByteArray(Charsets.UTF_8)
        return Numeric.toHexString(signDigest(privateKey, Hash.sha3(prefix + messageBytes)))
    }

    fun signTransaction(privateKey: ByteArray, transactionJson: String): String {
        val transaction = JSONObject(transactionJson)
        val txId = Numeric.hexStringToByteArray(transaction.getString("txID"))
        val rawData = Numeric.hexStringToByteArray(transaction.getString("raw_data_hex"))
        // The signature covers txID only, so bind it to the raw data being signed.
        require(MessageDigest.getInstance("SHA-256").digest(rawData).contentEquals(txId)) {
            "Tron txID does not match raw_data_hex"
        }
        val contracts = transaction.getJSONObject("raw_data").getJSONArray("contract")
        require(contracts.length() > 0) { "Tron transaction has no contract" }
        val address = privateKeyToAddress(privateKey)
        val ownerAddress = contracts.getJSONObject(0)
            .getJSONObject("parameter")
            .getJSONObject("value")
            .getString("owner_address")
        val expectedHexAddress = Base58.decodeChecked(address).hexString()
        require(
            ownerAddress == address || Numeric.cleanHexPrefix(ownerAddress).equals(expectedHexAddress, ignoreCase = true),
        ) { "Tron transaction owner does not match the selected wallet" }
        val signature = Numeric.toHexStringNoPrefix(signDigest(privateKey, txId))
        val signatures = transaction.optJSONArray("signature") ?: JSONArray().also {
            transaction.put("signature", it)
        }
        if ((0 until signatures.length()).none { signatures.optString(it).equals(signature, ignoreCase = true) }) {
            signatures.put(signature)
        }
        return transaction.toString()
    }

    private fun signDigest(privateKey: ByteArray, digest: ByteArray): ByteArray {
        validateSecp256k1PrivateKey(privateKey)
        require(digest.size == 32) { "Tron digest must be 32 bytes" }
        val signature = Sign.signMessage(digest, ECKeyPair.create(privateKey), false)
        return signature.r + signature.s + signature.v
    }

    internal fun deriveFromTipSeed(seed: ByteArray, index: Int): TipDerivedKey {
        val privateKey = getPrivateKeyFromSeed(seed, index)
        val address = privateKeyToAddress(privateKey)
        val privateKeyAddressFromGo = Blockchain.generateTronAddressFromPrivateKey(privateKey.hexString())
        check(address == privateKeyAddressFromGo) { "Tron private key address mismatch" }
        val seedAddressFromGo = Blockchain.generateTronAddress(seed.hexString(), Bip44Path.tronPathString(index))
        check(address == seedAddressFromGo) { "Tron seed address mismatch" }
        return TipDerivedKey(privateKey, address)
    }
}
