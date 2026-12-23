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
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.security.MessageDigest

class TronBlockReference(
    val blockNumber: Long,
    blockHash: ByteArray,
    val timestampMs: Long,
) {
    val blockHash: ByteArray = blockHash.copyOf()

    init {
        require(blockNumber >= 0L) { "Invalid Tron block number: $blockNumber" }
        require(this.blockHash.size == 32) { "Tron block hash must be 32 bytes" }
        require(timestampMs > 0L) { "Invalid Tron block timestamp: $timestampMs" }
    }
}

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
    val expiration: Long = 0L,
    val txId: String? = null,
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
        txId?.let { add("TxID: $it") }
    }.joinToString("\n")

    private fun formatSunAsTrx(sun: BigInteger): String =
        BigDecimal(sun).movePointLeft(6).stripTrailingZeros().toPlainString()
}

object TronKeyGenerator {
    private const val ADDRESS_PREFIX = 0x41
    private const val MESSAGE_PREFIX = "\u0019TRON Signed Message:\n"
    private const val TRC20_TRANSFER_SELECTOR = "a9059cbb"
    private const val DEFAULT_EXPIRY_BUFFER_MS = 15_000L
    private const val DEFAULT_TRANSACTION_EXPIRATION_MS = 60 * 60 * 1000L
    private const val CONTRACT_TYPE_TRANSFER = 1
    private const val CONTRACT_TYPE_TRIGGER_SMART = 31
    private val hexPrivateKey = Regex("^(?:0[xX])?[0-9a-fA-F]{64}$")
    private val CONTRACT_TYPES = mapOf(
        1 to "TransferContract",
        2 to "TransferAssetContract",
        4 to "VoteWitnessContract",
        10 to "AccountUpdateContract",
        31 to "TriggerSmartContract",
        33 to "UpdateSettingContract",
        45 to "UpdateEnergyLimitContract",
        46 to "AccountPermissionUpdateContract",
        48 to "ClearABIContract",
        54 to "FreezeBalanceV2Contract",
        55 to "UnfreezeBalanceV2Contract",
        56 to "WithdrawExpireUnfreezeContract",
        57 to "DelegateResourceContract",
        58 to "UnDelegateResourceContract",
        59 to "CancelAllUnfreezeV2Contract",
    )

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
        val (transaction, txId, parsed) = parseVerifiedTransaction(transactionJson)
        val address = privateKeyToAddress(privateKey)
        require(parsed.ownerAddress == address) {
            "Tron transaction owner does not match the selected wallet"
        }
        val signature = Numeric.toHexStringNoPrefix(signDigest(privateKey, txId))
        val signatures = transaction.optJSONArray("signature") ?: JSONArray().also {
            transaction.put("signature", it)
        }
        if ((0 until signatures.length()).none { signatures.optString(it).equals(signature, ignoreCase = true) }) {
            signatures.put(signature)
        }
        return transaction.toString()
    }

    fun isTransactionExpiringSoon(
        transactionJson: String,
        nowMs: Long = System.currentTimeMillis(),
        bufferMs: Long = DEFAULT_EXPIRY_BUFFER_MS,
    ): Boolean {
        val parsed = runCatching { parseVerifiedTransaction(transactionJson).third }.getOrNull() ?: return true
        return parsed.expiration > 0L && nowMs + bufferMs >= parsed.expiration
    }

    fun isTransactionExpired(
        transactionJson: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = isTransactionExpiringSoon(transactionJson, nowMs = nowMs, bufferMs = 0L)

    fun parseTransactionReview(transactionJson: String): TronTransactionReview? =
        runCatching {
            val (_, txId, parsed) = parseVerifiedTransaction(transactionJson)
            buildReview(parsed, txId.hexString())
        }.getOrNull()

    /** [contractAddress] is null for native TRX. */
    fun requireMatchingTransfer(
        transactionJson: String,
        toAddress: String,
        rawAmount: BigInteger,
        contractAddress: String?,
    ) {
        val review = parseTransactionReview(transactionJson)
        val matches = review != null &&
            review.toAddress == toAddress &&
            review.amount == rawAmount &&
            if (contractAddress == null) {
                review.type == "TransferContract"
            } else {
                review.isTrc20Transfer &&
                    review.contractAddress == contractAddress &&
                    review.callValue == BigInteger.ZERO
            }
        require(matches) { "Tron transaction does not match the requested transfer" }
    }

    fun encodeTrc20TransferData(toAddress: String, rawAmount: BigInteger): String {
        require(isAddressValid(toAddress)) { "Invalid Tron recipient address" }
        require(rawAmount >= BigInteger.ZERO && rawAmount.bitLength() <= 256) {
            "TRC-20 transfer amount must fit in uint256"
        }
        val recipientWord = Base58.decodeChecked(toAddress).copyOfRange(1, 21).hexString().padStart(64, '0')
        val amountWord = rawAmount.toString(16).padStart(64, '0')
        return "0x$TRC20_TRANSFER_SELECTOR$recipientWord$amountWord"
    }

    fun buildTransferTransaction(
        fromAddress: String,
        toAddress: String,
        amountSun: Long,
        blockRef: TronBlockReference,
        timestampMs: Long = System.currentTimeMillis(),
        expirationMs: Long = blockRef.timestampMs + DEFAULT_TRANSACTION_EXPIRATION_MS,
    ): String {
        require(amountSun > 0L) { "Invalid Tron transfer amount" }
        val ownerBytes = decodeTronAddress(fromAddress)
        val toBytes = decodeTronAddress(toAddress)
        val contractValueBytes = ProtoWriter().apply {
            writeBytes(1, ownerBytes)
            writeBytes(2, toBytes)
            writeVarintField(3, amountSun)
        }.toByteArray()
        val valueJson = JSONObject()
            .put("amount", amountSun)
            .put("owner_address", fromAddress)
            .put("to_address", toAddress)
        return buildUnsignedTransaction(
            contractTypeEnum = CONTRACT_TYPE_TRANSFER,
            contractTypeName = "TransferContract",
            contractValueBytes = contractValueBytes,
            valueJson = valueJson,
            blockRef = blockRef,
            timestampMs = timestampMs,
            expirationMs = expirationMs,
            feeLimitSun = null,
        )
    }

    fun buildTrc20TransferTransaction(
        fromAddress: String,
        contractAddress: String,
        toAddress: String,
        rawAmount: BigInteger,
        feeLimitSun: Long,
        blockRef: TronBlockReference,
        timestampMs: Long = System.currentTimeMillis(),
        expirationMs: Long = blockRef.timestampMs + DEFAULT_TRANSACTION_EXPIRATION_MS,
    ): String {
        require(rawAmount > BigInteger.ZERO) { "Invalid Tron transfer amount" }
        require(feeLimitSun > 0L) { "Invalid Tron fee limit" }
        val ownerBytes = decodeTronAddress(fromAddress)
        val contractBytes = decodeTronAddress(contractAddress)
        val dataHex = encodeTrc20TransferData(toAddress, rawAmount).removePrefix("0x")
        val dataBytes = Numeric.hexStringToByteArray(dataHex)
        val contractValueBytes = ProtoWriter().apply {
            writeBytes(1, ownerBytes)
            writeBytes(2, contractBytes)
            writeBytes(4, dataBytes)
        }.toByteArray()
        val valueJson = JSONObject()
            .put("owner_address", fromAddress)
            .put("contract_address", contractAddress)
            .put("data", dataHex)
        return buildUnsignedTransaction(
            contractTypeEnum = CONTRACT_TYPE_TRIGGER_SMART,
            contractTypeName = "TriggerSmartContract",
            contractValueBytes = contractValueBytes,
            valueJson = valueJson,
            blockRef = blockRef,
            timestampMs = timestampMs,
            expirationMs = expirationMs,
            feeLimitSun = feeLimitSun,
        )
    }

    private fun buildUnsignedTransaction(
        contractTypeEnum: Int,
        contractTypeName: String,
        contractValueBytes: ByteArray,
        valueJson: JSONObject,
        blockRef: TronBlockReference,
        timestampMs: Long,
        expirationMs: Long,
        feeLimitSun: Long?,
    ): String {
        require(timestampMs > 0L) { "Invalid Tron transaction timestamp" }
        require(expirationMs > blockRef.timestampMs) { "Invalid Tron transaction expiration" }
        val refBlockBytes = byteArrayOf(
            ((blockRef.blockNumber ushr 8) and 0xFFL).toByte(),
            (blockRef.blockNumber and 0xFFL).toByte(),
        )
        val refBlockHash = blockRef.blockHash.copyOfRange(8, 16)
        val typeUrl = "type.googleapis.com/protocol.$contractTypeName"
        val anyBytes = ProtoWriter().apply {
            writeBytes(1, typeUrl.toByteArray(Charsets.UTF_8))
            writeBytes(2, contractValueBytes)
        }.toByteArray()
        val contractBytes = ProtoWriter().apply {
            writeVarintField(1, contractTypeEnum.toLong())
            writeBytes(2, anyBytes)
        }.toByteArray()
        val rawDataBytes = ProtoWriter().apply {
            writeBytes(1, refBlockBytes)
            writeBytes(4, refBlockHash)
            writeVarintField(8, expirationMs)
            writeBytes(11, contractBytes)
            writeVarintField(14, timestampMs)
            if (feeLimitSun != null && feeLimitSun > 0L) {
                writeVarintField(18, feeLimitSun)
            }
        }.toByteArray()
        val txId = MessageDigest.getInstance("SHA-256").digest(rawDataBytes).hexString()
        val rawDataJson = JSONObject()
            .put(
                "contract",
                JSONArray().put(
                    JSONObject()
                        .put(
                            "parameter",
                            JSONObject()
                                .put("value", valueJson)
                                .put("type_url", typeUrl),
                        )
                        .put("type", contractTypeName),
                ),
            )
            .put("ref_block_bytes", refBlockBytes.hexString())
            .put("ref_block_hash", refBlockHash.hexString())
            .put("expiration", expirationMs)
            .put("timestamp", timestampMs)
            .apply {
                if (feeLimitSun != null && feeLimitSun > 0L) {
                    put("fee_limit", feeLimitSun)
                }
            }
        return JSONObject()
            .put("visible", true)
            .put("txID", txId)
            .put("raw_data", rawDataJson)
            .put("raw_data_hex", rawDataBytes.hexString())
            .toString()
    }

    private fun decodeTronAddress(address: String): ByteArray {
        val decoded = try {
            Base58.decodeChecked(address)
        } catch (e: AddressFormatException) {
            throw IllegalArgumentException("Invalid Tron address: $address", e)
        }
        require(decoded.size == 21 && decoded[0].toInt() and 0xff == ADDRESS_PREFIX) {
            "Invalid Tron address: $address"
        }
        return decoded
    }

    fun formatTransactionReview(transactionJson: String): String {
        val review = parseTransactionReview(transactionJson)
            ?: return "Invalid Tron transaction: raw_data_hex does not match txID or raw_data"
        return review.toDisplayText()
    }

    private data class ParsedRawContract(
        val type: String,
        val ownerAddress: String,
        val toAddress: String? = null,
        val contractAddress: String? = null,
        val assetId: String? = null,
        val amount: BigInteger? = null,
        val callValue: BigInteger? = null,
        val dataHex: String? = null,
        val expiration: Long = 0L,
    )

    private fun parseVerifiedTransaction(transactionJson: String): Triple<JSONObject, ByteArray, ParsedRawContract> {
        val transaction = JSONObject(transactionJson)
        val txId = Numeric.hexStringToByteArray(transaction.getString("txID"))
        val rawDataHex = Numeric.cleanHexPrefix(transaction.getString("raw_data_hex"))
        require(rawDataHex.isNotEmpty() && rawDataHex.length % 2 == 0 && rawDataHex.all(::isHexChar)) {
            "Invalid Tron raw_data_hex"
        }
        val rawData = Numeric.hexStringToByteArray(rawDataHex)
        // The signature covers txID only, so bind it to the exact protobuf bytes being signed.
        require(MessageDigest.getInstance("SHA-256").digest(rawData).contentEquals(txId)) {
            "Tron txID does not match raw_data_hex"
        }
        val parsed = decodeRawDataProtobuf(rawData)
        val rawDataJson = transaction.optJSONObject("raw_data")
        if (rawDataJson != null) {
            verifyRawDataJsonMatchesProtobuf(rawDataJson, transaction.optBoolean("visible", false), parsed)
        }
        return Triple(transaction, txId, parsed)
    }

    private fun buildReview(parsed: ParsedRawContract, txIdHex: String): TronTransactionReview {
        val data = parsed.dataHex
        val selector = data?.takeIf { it.length >= 8 && it.substring(0, 8).all(::isHexChar) }?.substring(0, 8)
        val isTrc20Transfer = parsed.type == "TriggerSmartContract" &&
            data != null &&
            data.length == 136 &&
            selector == TRC20_TRANSFER_SELECTOR &&
            data.all(::isHexChar) &&
            data.substring(8, 32).all { it == '0' }
        return TronTransactionReview(
            type = parsed.type,
            ownerAddress = parsed.ownerAddress,
            toAddress = if (isTrc20Transfer) {
                Base58.encodeChecked(ADDRESS_PREFIX, Numeric.hexStringToByteArray(data.substring(32, 72)))
            } else {
                parsed.toAddress
            },
            contractAddress = parsed.contractAddress,
            assetId = parsed.assetId,
            amount = if (isTrc20Transfer) BigInteger(data.substring(72, 136), 16) else parsed.amount,
            callValue = parsed.callValue,
            functionSelector = selector,
            isTrc20Transfer = isTrc20Transfer,
            expiration = parsed.expiration,
            txId = txIdHex,
        )
    }

    private fun verifyRawDataJsonMatchesProtobuf(
        rawDataJson: JSONObject,
        visible: Boolean,
        parsed: ParsedRawContract,
    ) {
        val contracts = rawDataJson.getJSONArray("contract")
        require(contracts.length() == 1) { "Tron raw_data contract count mismatch" }
        val contract = contracts.getJSONObject(0)
        val jsonType = contract.optString("type")
        require(jsonType == parsed.type) { "Tron raw_data contract type does not match raw_data_hex" }
        val value = contract.getJSONObject("parameter").getJSONObject("value")
        val jsonOwner = formatTronAddress(value.getString("owner_address"))
        require(jsonOwner == parsed.ownerAddress) { "Tron raw_data owner_address does not match raw_data_hex" }
        when (parsed.type) {
            "TransferContract" -> {
                val jsonTo = value.optString("to_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress)
                val jsonAmount = value.optBigInteger("amount") ?: BigInteger.ZERO
                require(jsonTo == parsed.toAddress) { "Tron raw_data to_address does not match raw_data_hex" }
                require(jsonAmount == parsed.amount) { "Tron raw_data amount does not match raw_data_hex" }
            }
            "TransferAssetContract" -> {
                val jsonTo = value.optString("to_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress)
                val jsonAsset = value.optString("asset_name").takeIf { it.isNotBlank() }?.let { formatAssetName(it, visible) }
                val jsonAmount = value.optBigInteger("amount") ?: BigInteger.ZERO
                require(jsonTo == parsed.toAddress) { "Tron raw_data to_address does not match raw_data_hex" }
                require(jsonAsset == parsed.assetId) { "Tron raw_data asset_name does not match raw_data_hex" }
                require(jsonAmount == parsed.amount) { "Tron raw_data amount does not match raw_data_hex" }
            }
            "TriggerSmartContract" -> {
                val jsonContract = value.optString("contract_address").takeIf { it.isNotBlank() }?.let(::formatTronAddress)
                val jsonCallValue = value.optBigInteger("call_value") ?: BigInteger.ZERO
                val jsonData = value.optString("data").takeIf { it.isNotBlank() }?.let { Numeric.cleanHexPrefix(it).lowercase().ifEmpty { null } }
                require(jsonContract == parsed.contractAddress) { "Tron raw_data contract_address does not match raw_data_hex" }
                require(jsonCallValue == parsed.callValue) { "Tron raw_data call_value does not match raw_data_hex" }
                require(jsonData == parsed.dataHex) { "Tron raw_data data does not match raw_data_hex" }
            }
        }
    }

    private fun decodeRawDataProtobuf(rawData: ByteArray): ParsedRawContract {
        val reader = ProtoReader(rawData)
        var expiration = 0L
        var contractBytes: ByteArray? = null
        while (reader.hasRemaining()) {
            val (field, wireType) = reader.readTag()
            when (field) {
                8 -> {
                    require(wireType == 0) { "Invalid Tron expiration wire type" }
                    expiration = reader.readVarint()
                }
                11 -> {
                    require(wireType == 2) { "Invalid Tron contract wire type" }
                    require(contractBytes == null) { "Tron transaction must have exactly one contract" }
                    contractBytes = reader.readBytes()
                }
                else -> reader.skip(wireType)
            }
        }
        val contractReader = ProtoReader(requireNotNull(contractBytes) { "Tron transaction has no contract" })
        var contractTypeEnum = -1
        var parameterBytes: ByteArray? = null
        while (contractReader.hasRemaining()) {
            val (field, wireType) = contractReader.readTag()
            when (field) {
                1 -> {
                    require(wireType == 0) { "Invalid Tron contract type wire type" }
                    contractTypeEnum = contractReader.readVarint().toInt()
                }
                2 -> {
                    require(wireType == 2) { "Invalid Tron contract parameter wire type" }
                    parameterBytes = contractReader.readBytes()
                }
                else -> contractReader.skip(wireType)
            }
        }
        val typeName = CONTRACT_TYPES[contractTypeEnum]
            ?: throw IllegalArgumentException("Unsupported Tron contract type: $contractTypeEnum")
        val anyReader = ProtoReader(requireNotNull(parameterBytes) { "Tron contract missing parameter" })
        var typeUrl: String? = null
        var valueBytes: ByteArray? = null
        while (anyReader.hasRemaining()) {
            val (field, wireType) = anyReader.readTag()
            when (field) {
                1 -> {
                    require(wireType == 2) { "Invalid Tron type_url wire type" }
                    typeUrl = String(anyReader.readBytes(), Charsets.UTF_8)
                }
                2 -> {
                    require(wireType == 2) { "Invalid Tron parameter value wire type" }
                    valueBytes = anyReader.readBytes()
                }
                else -> anyReader.skip(wireType)
            }
        }
        val expectedTypeUrl = "type.googleapis.com/protocol.$typeName"
        require(typeUrl.isNullOrEmpty() || typeUrl == expectedTypeUrl) {
            "Tron contract type_url mismatch: $typeUrl"
        }
        val valueReader = ProtoReader(requireNotNull(valueBytes) { "Tron contract missing value" })
        return when (typeName) {
            "TransferContract" -> {
                var owner: String? = null
                var to: String? = null
                var amount = BigInteger.ZERO
                while (valueReader.hasRemaining()) {
                    val (field, wireType) = valueReader.readTag()
                    when (field) {
                        1 -> {
                            require(wireType == 2) { "Invalid owner_address wire type" }
                            owner = encodeTronAddress(valueReader.readBytes())
                        }
                        2 -> {
                            require(wireType == 2) { "Invalid to_address wire type" }
                            to = encodeTronAddress(valueReader.readBytes())
                        }
                        3 -> {
                            require(wireType == 0) { "Invalid amount wire type" }
                            amount = BigInteger.valueOf(valueReader.readVarint())
                        }
                        else -> valueReader.skip(wireType)
                    }
                }
                ParsedRawContract(
                    type = typeName,
                    ownerAddress = requireNotNull(owner) { "Tron TransferContract missing owner_address" },
                    toAddress = to,
                    amount = amount,
                    expiration = expiration,
                )
            }
            "TransferAssetContract" -> {
                var assetName: String? = null
                var owner: String? = null
                var to: String? = null
                var amount = BigInteger.ZERO
                while (valueReader.hasRemaining()) {
                    val (field, wireType) = valueReader.readTag()
                    when (field) {
                        1 -> {
                            require(wireType == 2) { "Invalid asset_name wire type" }
                            assetName = formatAssetNameBytes(valueReader.readBytes())
                        }
                        2 -> {
                            require(wireType == 2) { "Invalid owner_address wire type" }
                            owner = encodeTronAddress(valueReader.readBytes())
                        }
                        3 -> {
                            require(wireType == 2) { "Invalid to_address wire type" }
                            to = encodeTronAddress(valueReader.readBytes())
                        }
                        4 -> {
                            require(wireType == 0) { "Invalid amount wire type" }
                            amount = BigInteger.valueOf(valueReader.readVarint())
                        }
                        else -> valueReader.skip(wireType)
                    }
                }
                ParsedRawContract(
                    type = typeName,
                    ownerAddress = requireNotNull(owner) { "Tron TransferAssetContract missing owner_address" },
                    toAddress = to,
                    assetId = assetName,
                    amount = amount,
                    expiration = expiration,
                )
            }
            "TriggerSmartContract" -> {
                var owner: String? = null
                var contract: String? = null
                var callValue = BigInteger.ZERO
                var dataHex: String? = null
                while (valueReader.hasRemaining()) {
                    val (field, wireType) = valueReader.readTag()
                    when (field) {
                        1 -> {
                            require(wireType == 2) { "Invalid owner_address wire type" }
                            owner = encodeTronAddress(valueReader.readBytes())
                        }
                        2 -> {
                            require(wireType == 2) { "Invalid contract_address wire type" }
                            contract = encodeTronAddress(valueReader.readBytes())
                        }
                        3 -> {
                            require(wireType == 0) { "Invalid call_value wire type" }
                            callValue = BigInteger.valueOf(valueReader.readVarint())
                        }
                        4 -> {
                            require(wireType == 2) { "Invalid data wire type" }
                            dataHex = valueReader.readBytes().takeIf { it.isNotEmpty() }?.hexString()?.lowercase()
                        }
                        else -> valueReader.skip(wireType)
                    }
                }
                ParsedRawContract(
                    type = typeName,
                    ownerAddress = requireNotNull(owner) { "Tron TriggerSmartContract missing owner_address" },
                    contractAddress = contract,
                    callValue = callValue,
                    dataHex = dataHex,
                    expiration = expiration,
                )
            }
            else -> {
                var owner: String? = null
                while (valueReader.hasRemaining()) {
                    val (field, wireType) = valueReader.readTag()
                    when (field) {
                        1 -> {
                            require(wireType == 2) { "Invalid owner_address wire type" }
                            owner = encodeTronAddress(valueReader.readBytes())
                        }
                        else -> valueReader.skip(wireType)
                    }
                }
                ParsedRawContract(
                    type = typeName,
                    ownerAddress = requireNotNull(owner) { "Tron $typeName missing owner_address" },
                    expiration = expiration,
                )
            }
        }
    }

    private fun encodeTronAddress(bytes: ByteArray): String {
        require(bytes.size == 21 && bytes[0] == ADDRESS_PREFIX.toByte()) {
            "Invalid Tron address bytes in raw_data_hex"
        }
        return Base58.encodeChecked(ADDRESS_PREFIX, bytes.copyOfRange(1, 21))
    }

    private fun formatAssetNameBytes(bytes: ByteArray): String {
        if (bytes.isNotEmpty() && bytes.all { it in '0'.code.toByte()..'9'.code.toByte() }) {
            return String(bytes, Charsets.US_ASCII)
        }
        return bytes.hexString().lowercase()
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

    private class ProtoReader(private val bytes: ByteArray) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < bytes.size

        fun readTag(): Pair<Int, Int> {
            val tag = readVarint()
            // Protobuf truncates tags to 32 bits, so an oversized tag could hide a field from this parser.
            require(tag in 0..0xFFFFFFFFL) { "Invalid protobuf tag: $tag" }
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            require(fieldNumber > 0) { "Invalid protobuf field number: $fieldNumber" }
            return fieldNumber to wireType
        }

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                require(pos < bytes.size) { "Truncated protobuf varint" }
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) {
                    return result
                }
                shift += 7
            }
            throw IllegalArgumentException("Protobuf varint overflow")
        }

        fun readBytes(): ByteArray {
            val lengthLong = readVarint()
            require(lengthLong in 0..(bytes.size - pos).toLong()) {
                "Invalid protobuf length: $lengthLong"
            }
            val length = lengthLong.toInt()
            val slice = bytes.copyOfRange(pos, pos + length)
            pos += length
            return slice
        }

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> {
                    require(bytes.size - pos >= 8) { "Truncated protobuf fixed64" }
                    pos += 8
                }
                2 -> readBytes()
                5 -> {
                    require(bytes.size - pos >= 4) { "Truncated protobuf fixed32" }
                    pos += 4
                }
                else -> throw IllegalArgumentException("Unsupported protobuf wire type: $wireType")
            }
        }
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
