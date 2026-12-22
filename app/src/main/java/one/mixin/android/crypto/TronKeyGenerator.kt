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
import java.math.BigDecimal
import java.math.BigInteger
import java.security.MessageDigest

data class TronTransactionReview(
    val type: String,
    val ownerAddress: String,
    val toAddress: String? = null,
    val contractAddress: String? = null,
    val assetId: String? = null,
    val amount: BigInteger? = null,
    val callValue: BigInteger? = null,
    val functionSelector: String? = null,
    val isTrc20Transfer: Boolean = false,
) {
    fun toDisplayText(): String = buildList {
        add(if (isTrc20Transfer) "Type: $type (TRC-20 transfer)" else "Type: $type")
        add("From: $ownerAddress")
        contractAddress?.let { add("Contract: $it") }
        assetId?.let { add("Asset ID: $it") }
        toAddress?.let { add("To: $it") }
        amount?.let {
            if (type == "TransferContract") {
                add("Amount: ${formatSunAsTrx(it)} TRX ($it sun)")
            } else {
                add("Amount: $it (raw)")
            }
        }
        if (callValue != null && callValue > BigInteger.ZERO) {
            add("Call Value: ${formatSunAsTrx(callValue)} TRX ($callValue sun)")
        }
        if (!isTrc20Transfer && functionSelector != null) {
            add("Selector: 0x$functionSelector")
        }
    }.joinToString("\n")

    private fun formatSunAsTrx(sun: BigInteger): String =
        BigDecimal(sun).movePointLeft(6).stripTrailingZeros().toPlainString()
}

object TronKeyGenerator {
    private const val ADDRESS_PREFIX = 0x41
    private const val MESSAGE_PREFIX = "\u0019TRON Signed Message:\n"
    private const val TRC20_TRANSFER_SELECTOR = "a9059cbb"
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

    fun parseTransactionReview(transactionJson: String): TronTransactionReview? =
        runCatching {
            val transaction = JSONObject(transactionJson)
            val contracts = transaction.getJSONObject("raw_data").getJSONArray("contract")
            if (contracts.length() == 0) return null
            val contract = contracts.getJSONObject(0)
            val type = contract.optString("type").ifBlank { "Unknown" }
            val value = contract.getJSONObject("parameter").getJSONObject("value")
            val ownerAddress = formatTronAddress(value.getString("owner_address"))
            val visible = transaction.optBoolean("visible", false)
            when (type) {
                "TransferContract" -> TronTransactionReview(
                    type = type,
                    ownerAddress = ownerAddress,
                    toAddress = value.optString("to_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress),
                    amount = value.optBigInteger("amount"),
                )
                "TransferAssetContract" -> TronTransactionReview(
                    type = type,
                    ownerAddress = ownerAddress,
                    toAddress = value.optString("to_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress),
                    assetId = value.optString("asset_name").takeIf { it.isNotBlank() }?.let { formatAssetName(it, visible) },
                    amount = value.optBigInteger("amount"),
                )
                "TriggerSmartContract" -> {
                    val contractAddress = value.optString("contract_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress)
                    val callValue = value.optBigInteger("call_value")
                    val data = value.optString("data").takeIf { it.isNotBlank() }?.let { Numeric.cleanHexPrefix(it).lowercase() }
                    val selector = data?.takeIf { it.length >= 8 && it.substring(0, 8).all(::isHexChar) }?.substring(0, 8)
                    val isTrc20Transfer = data != null &&
                        data.length == 136 &&
                        selector == TRC20_TRANSFER_SELECTOR &&
                        data.all(::isHexChar) &&
                        data.substring(8, 32).all { it == '0' }
                    TronTransactionReview(
                        type = type,
                        ownerAddress = ownerAddress,
                        toAddress = if (isTrc20Transfer) {
                            Base58.encodeChecked(ADDRESS_PREFIX, Numeric.hexStringToByteArray(data.substring(32, 72)))
                        } else {
                            null
                        },
                        contractAddress = contractAddress,
                        amount = if (isTrc20Transfer) BigInteger(data.substring(72, 136), 16) else null,
                        callValue = callValue,
                        functionSelector = selector,
                        isTrc20Transfer = isTrc20Transfer,
                    )
                }
                else -> TronTransactionReview(
                    type = type,
                    ownerAddress = ownerAddress,
                )
            }
        }.getOrNull()

    fun encodeTrc20TransferData(toAddress: String, rawAmount: BigInteger): String {
        require(isAddressValid(toAddress)) { "Invalid Tron recipient address" }
        require(rawAmount >= BigInteger.ZERO && rawAmount.bitLength() <= 256) {
            "TRC-20 transfer amount must fit in uint256"
        }
        val recipientWord = Base58.decodeChecked(toAddress).copyOfRange(1, 21).hexString().padStart(64, '0')
        val amountWord = rawAmount.toString(16).padStart(64, '0')
        return "0x$TRC20_TRANSFER_SELECTOR$recipientWord$amountWord"
    }

    fun formatTransactionReview(transactionJson: String): String {
        val review = parseTransactionReview(transactionJson) ?: return transactionJson
        return "${review.toDisplayText()}\n\n$transactionJson"
    }

    private fun formatTronAddress(address: String): String {
        val cleaned = Numeric.cleanHexPrefix(address)
        if (cleaned.length == 42 && cleaned.startsWith("41", ignoreCase = true) && cleaned.all(::isHexChar)) {
            val bytes = Numeric.hexStringToByteArray(cleaned)
            return Base58.encodeChecked(ADDRESS_PREFIX, bytes.copyOfRange(1, 21))
        }
        return address
    }

    private fun formatAssetName(raw: String, visible: Boolean): String {
        if (!visible && raw.length % 2 == 0 && raw.all(::isHexChar)) {
            val bytes = Numeric.hexStringToByteArray(raw)
            if (bytes.isNotEmpty() && bytes.all { it in '0'.code.toByte()..'9'.code.toByte() }) {
                return String(bytes, Charsets.US_ASCII)
            }
        }
        return raw
    }

    private fun JSONObject.optBigInteger(key: String): BigInteger? {
        if (!has(key) || isNull(key)) return null
        return get(key).toString().toBigIntegerOrNull()
    }

    private fun isHexChar(ch: Char): Boolean = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'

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
