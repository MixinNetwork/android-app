package one.mixin.android.db.web3.vo

import android.os.Parcelable
import androidx.room3.ColumnInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import one.mixin.android.Constants
import one.mixin.android.api.response.web3.SwapChain
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.api.response.web3.Swappable
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.extension.base64Encode
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.ui.common.biometric.EmptyUtxoException
import one.mixin.android.util.TronTokenType
import one.mixin.android.util.resolveTronTokenType
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.web3.Rpc
import one.mixin.android.web3.Web3Exception
import one.mixin.android.web3.isNativeSolAsset
import one.mixin.android.web3.js.JsSignMessage
import one.mixin.android.web3.js.SolanaTxSource
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.send.BtcTransactionBuilder
import org.sol4k.Constants.TOKEN_2022_PROGRAM_ID
import org.sol4k.Constants.TOKEN_PROGRAM_ID
import org.sol4k.Convert.solToLamport
import org.sol4k.PublicKey
import org.sol4k.Transaction
import org.sol4k.instruction.Instruction
import org.sol4k.instruction.TransferInstruction
import org.sol4kt.addPlaceholderSignature
import org.sol4kt.instruction.CreateAssociatedTokenAccountInstructionCompat
import org.sol4kt.instruction.SplTransferInstructionCompat
import org.web3j.abi.FunctionEncoder
import org.web3j.abi.datatypes.Address
import org.web3j.abi.datatypes.Function
import org.web3j.abi.datatypes.Uint
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

@Parcelize
data class Web3TokenItem(
    @ColumnInfo(name = "wallet_id")
    val walletId: String,
    @ColumnInfo(name = "asset_id")
    val assetId: String,
    @ColumnInfo(name = "chain_id")
    val chainId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "asset_key")
    val assetKey: String,
    @ColumnInfo(name = "symbol")
    val symbol: String,
    @ColumnInfo(name = "icon_url")
    val iconUrl: String,
    @ColumnInfo(name = "precision")
    val precision: Int,
    @ColumnInfo(name = "kernel_asset_id")
    val kernelAssetId: String = "",
    @ColumnInfo(name = "amount")
    val balance: String,
    @ColumnInfo(name = "price_usd")
    val priceUsd: String,
    @ColumnInfo(name = "change_usd")
    val changeUsd: String,
    @ColumnInfo(name = "chain_icon_url")
    val chainIcon: String?,
    @ColumnInfo(name = "chain_name")
    val chainName: String?,
    @ColumnInfo(name = "chain_symbol")
    val chainSymbol: String?,
    @ColumnInfo(name = "hidden")
    val hidden: Boolean?,
    @ColumnInfo(name = "level")
    val level: Int,
) : Parcelable, Swappable {
    
    fun getChainDisplayName(): String {
        return chainName ?: when {
            chainId == Constants.ChainId.ETHEREUM_CHAIN_ID -> "Ethereum"
            chainId == Constants.ChainId.Base -> "ETH"
            chainId == Constants.ChainId.Arbitrum -> "Arbitrum One"
            chainId == Constants.ChainId.Optimism -> "Optimism"
            chainId == Constants.ChainId.Polygon -> "Polygon"
            chainId == Constants.ChainId.BinanceSmartChain -> "BNB Chain"
            chainId == Constants.ChainId.XLayer -> "X Layer"
            chainId == Constants.ChainId.Robinhood -> "Robinhood"
            chainId == Constants.ChainId.Arc -> "Arc"
            chainId == Constants.ChainId.BITCOIN_CHAIN_ID -> "Bitcoin"
            chainId == Constants.ChainId.PEARL_CHAIN_ID -> "Pearl"
            chainId == Constants.ChainId.Litecoin -> "Litecoin"
            chainId == Constants.ChainId.SOLANA_CHAIN_ID -> "Solana"
            chainId == Constants.ChainId.TRON_CHAIN_ID -> "TRON"
            else -> chainId
        }
    }
    
    fun isSolanaChain(): Boolean {
        return chainId.equals(Constants.ChainId.SOLANA_CHAIN_ID, true)
    }
    
    override fun toSwapToken(): SwapToken {
        return SwapToken(
            walletId = walletId,
            address = assetKey,
            assetId = assetId,
            decimals = precision,
            name = name,
            symbol = symbol,
            icon = iconUrl,
            chain = SwapChain(
                chainId = chainId,
                name = getChainDisplayName(),
                symbol = chainSymbol ?: "",
                icon = chainIcon ?: "",
                price = null,
            ),
            balance = balance,
            price = priceUsd,
            isWeb3 =  true,
            level = level
        )
    }
    
    override fun getUnique(): String {
       return assetId
    }

    fun toStringAmount(amount: Long): String {
        return realAmount(amount).stripTrailingZeros().toPlainString()
    }

    fun realAmount(amount: Long): BigDecimal {
        return BigDecimal(amount).divide(BigDecimal.TEN.pow(precision)).setScale(9, RoundingMode.CEILING)
    }

    fun btcValue(btcPrice: BigDecimal): BigDecimal = try {
        BigDecimal(balance).multiply(btcPrice)
    } catch (e: NumberFormatException) {
        BigDecimal.ZERO
    }
    
    fun fiat(): BigDecimal = try {
        if (balance.isBlank()) BigDecimal.ZERO
        else BigDecimal(balance).multiply(priceFiat())
    } catch (e: NumberFormatException) {
        BigDecimal.ZERO
    }

    fun priceFiat(): BigDecimal = when (priceUsd) {
        "0" -> BigDecimal.ZERO
        "" -> BigDecimal.ZERO
        else -> BigDecimal(priceUsd).multiply(Fiats.getRate().toBigDecimal())
    }

    fun Long.solLamportToAmount(scale: Int = 9): BigDecimal {
        return BigDecimal(this).divide(BigDecimal.TEN.pow(9)).setScale(scale, RoundingMode.CEILING)
    }

    fun isSpam() = level <= Constants.AssetLevel.SPAM

    fun toTokenItem(): TokenItem {
        return TokenItem(
            assetId = assetId,
            symbol = symbol,
            name = name,
            iconUrl = iconUrl,
            balance = balance,
            priceBtc = "0",
            priceUsd = priceUsd,
            chainId = chainId,
            changeUsd = changeUsd.toBigDecimalOrNull()?.divide(BigDecimal.TEN.pow(2), 16, RoundingMode.HALF_UP)?.toPlainString() ?: "0",
            changeBtc = "0",
            hidden = hidden,
            confirmations = 0,
            chainIconUrl = chainIcon,
            chainSymbol = chainSymbol,
            chainName = chainName,
            assetKey = assetKey,
            dust = null,
            withdrawalMemoPossibility = null,
            collectionHash = null,
            level = level,
            precision = precision
        )
    }
}

fun Web3TokenItem.getChainFromName(): Chain {
    return when {
        chainId == Constants.ChainId.ETHEREUM_CHAIN_ID -> Chain.Ethereum
        chainId == Constants.ChainId.Base -> Chain.Base
        chainId == Constants.ChainId.Optimism -> Chain.Optimism
        chainId == Constants.ChainId.Arbitrum -> Chain.Arbitrum
        chainId == Constants.ChainId.Polygon-> Chain.Polygon
        chainId == Constants.ChainId.BinanceSmartChain-> Chain.BinanceSmartChain
        chainId == Constants.ChainId.Avalanche -> Chain.Avalanche
        chainId == Constants.ChainId.HyperEVM -> Chain.HyperEVM
        chainId == Constants.ChainId.XLayer -> Chain.XLayer
        chainId == Constants.ChainId.Robinhood -> Chain.Robinhood
        chainId == Constants.ChainId.Arc -> Chain.Arc
        chainId == Constants.ChainId.SOLANA_CHAIN_ID -> Chain.Solana
        chainId == Constants.ChainId.TRON_CHAIN_ID -> Chain.Tron
        chainId == Constants.ChainId.BITCOIN_CHAIN_ID -> Chain.Bitcoin
        chainId == Constants.ChainId.PEARL_CHAIN_ID -> Chain.Bitcoin
        chainId == Constants.ChainId.Litecoin -> Chain.Bitcoin
        else -> throw IllegalArgumentException("Not support: $chainId")
    }
}

fun Web3TokenItem.isTransferSupported(): Boolean =
    if (chainId == Constants.ChainId.TRON_CHAIN_ID) {
        val type = resolveTronTokenType(assetId, chainId, assetKey)
        type == TronTokenType.NATIVE_TRX || type == TronTokenType.TRC20
    } else {
        isWeb3TransferSupported(chainId)
    }

fun isWeb3TransferSupported(chainId: String): Boolean =
    chainId in Constants.Web3EvmChainIds ||
        chainId == Constants.ChainId.SOLANA_CHAIN_ID ||
        chainId == Constants.ChainId.TRON_CHAIN_ID ||
        chainId in Constants.Web3UtxoChainIds

fun isWeb3SwapSupported(chainId: String): Boolean =
    chainId != Constants.ChainId.TRON_CHAIN_ID && isWeb3TransferSupported(chainId)

fun Web3TokenItem.getChainSymbolFromName(): String {
    return when {
        chainId == Constants.ChainId.ETHEREUM_CHAIN_ID -> "ETH"
        chainId == Constants.ChainId.Base -> "ETH"
        chainId == Constants.ChainId.Optimism -> "ETH"
        chainId == Constants.ChainId.Arbitrum -> "ETH"
        chainId == Constants.ChainId.Avalanche -> "AVAX"
        chainId == Constants.ChainId.HyperEVM -> "HYPE"
        chainId == Constants.ChainId.BinanceSmartChain -> "BNB"
        chainId == Constants.ChainId.Polygon -> "POL"
        chainId == Constants.ChainId.XLayer -> "OKB"
        chainId == Constants.ChainId.Robinhood -> "ETH"
        chainId == Constants.ChainId.Arc -> "USDC"
        chainId == Constants.ChainId.BITCOIN_CHAIN_ID -> "BTC"
        chainId == Constants.ChainId.PEARL_CHAIN_ID -> "PRL"
        chainId == Constants.ChainId.Litecoin -> "LTC"
        chainId == Constants.ChainId.SOLANA_CHAIN_ID -> "SOL"
        chainId == Constants.ChainId.TRON_CHAIN_ID -> "TRX"
        else -> throw IllegalArgumentException("Not support: $chainId")
    }
}

fun Web3TokenItem.isNativeEvmAsset(): Boolean =
    when (chainId) {
        Constants.ChainId.Polygon ->
            assetKey == "0x0000000000000000000000000000000000000000" ||
                assetKey == "0x0000000000000000000000000000000000001010"
        Constants.ChainId.Arc ->
            assetKey == "0x0000000000000000000000000000000000000000" ||
                assetKey == "0x3600000000000000000000000000000000000000"
        Constants.ChainId.ETHEREUM_CHAIN_ID,
        Constants.ChainId.Base,
        Constants.ChainId.Optimism,
        Constants.ChainId.Arbitrum,
        Constants.ChainId.Avalanche,
        Constants.ChainId.HyperEVM,
        Constants.ChainId.BinanceSmartChain,
        Constants.ChainId.XLayer,
        Constants.ChainId.Robinhood,
        -> assetKey == "0x0000000000000000000000000000000000000000"
        else -> false
    }


suspend fun Web3TokenItem.buildTransaction(
    rpc: Rpc,
    fromAddress: String,
    toAddress: String,
    v: String,
    localUtxos: List<WalletOutput>? = null,
    rate: BigDecimal? = BigDecimal.ONE,
    minFee: String? = null,
    tronFeeLimit: BigInteger? = null,
    tronFee: BigDecimal? = null,
): JsSignMessage {
    if (chainId == Constants.ChainId.SOLANA_CHAIN_ID) {
        Web3Signer.useSolana()
        val sender = PublicKey(fromAddress)
        val receiver = PublicKey(toAddress)
        val instructions = mutableListOf<Instruction>()
        if (isNativeSolAsset()) {
            val amount = solToLamport(v).toLong()
            instructions.add(TransferInstruction(sender, receiver, amount))
        } else {
            val tokenMintAddress = PublicKey(assetKey)
            val tokenMintAccount = withContext(Dispatchers.IO) {
                rpc.getAccountInfo(tokenMintAddress)
            }
            if (tokenMintAccount == null) {
                throw Web3Exception(Web3Exception.ErrorCode.InvalidWeb3Token, "rpc getAccountInfo $assetKey is null")
            }
            val tokenProgramId = if (tokenMintAccount.owner == TOKEN_PROGRAM_ID) {
                TOKEN_PROGRAM_ID
            } else if (tokenMintAccount.owner == TOKEN_2022_PROGRAM_ID) {
                TOKEN_2022_PROGRAM_ID
            } else {
                throw Web3Exception(Web3Exception.ErrorCode.InvalidWeb3Token, "invalid account owner ${tokenMintAccount.owner}")
            }

            val (receiveAssociatedAccount) = PublicKey.findProgramDerivedAddress(receiver, tokenMintAddress, tokenProgramId)
            val receiveAssociatedAccountInfo =
                withContext(Dispatchers.IO) {
                    rpc.getAccountInfo(receiveAssociatedAccount)
                }
            if (receiveAssociatedAccountInfo == null) {
                instructions.add(
                    CreateAssociatedTokenAccountInstructionCompat(
                        payer = sender,
                        associatedToken = receiveAssociatedAccount,
                        owner = receiver,
                        mint = tokenMintAddress,
                        tokenProgramId,
                    ),
                )
            }
            val tokenAmount =
                withContext(Dispatchers.IO) {
                    rpc.getTokenSupply(assetKey)
                }
            if (tokenAmount == null) {
                throw Web3Exception(Web3Exception.ErrorCode.InvalidWeb3Token, "rpc getTokenSupply Web3Token $assetKey is null")
            }
            if (tokenAmount.decimals != precision) {
                throw Web3Exception(Web3Exception.ErrorCode.InvalidWeb3Token, "Web3Token decimals $precision not equal rpc decimals ${tokenAmount.decimals}")
            }
            val (sendAssociatedAccount) = PublicKey.findProgramDerivedAddress(sender, tokenMintAddress, tokenProgramId)
            instructions.add(
                SplTransferInstructionCompat(
                    from = sendAssociatedAccount,
                    to = receiveAssociatedAccount,
                    mint = tokenMintAddress,
                    owner = sender,
                    signers = emptyList(),
                    amount = BigDecimal(v).multiply(BigDecimal.TEN.pow(precision)).toLong(),
                    decimals = tokenAmount.decimals,
                    tokenProgramId = tokenProgramId,
                ),
            )
        }
        val transaction =
            Transaction(
                fromAddress, // use address as temp placeholder, will replace when signing
                instructions,
                sender,
            )
        transaction.addPlaceholderSignature()
        val tx = transaction.serialize().base64Encode()
        return JsSignMessage(0, JsSignMessage.TYPE_RAW_TRANSACTION, data = tx, solanaTxSource = SolanaTxSource.InnerTransfer)
    } else if (chainId in Constants.Web3EvmChainIds) {
        Web3Signer.useEvm()
        val transaction =
            if (isNativeEvmAsset()) {
                val value = Numeric.toHexStringWithPrefix(Convert.toWei(v, Convert.Unit.ETHER).toBigInteger())
                WCEthereumTransaction(fromAddress, toAddress, null, null, null, null, null, null, value, null)
            } else {
                val function =
                    Function(
                        "transfer",
                        listOf(
                            Address(toAddress),
                            Uint(BigDecimal(v).multiply(BigDecimal.TEN.pow(precision)).toBigInteger(),),
                        ),
                        emptyList(),
                    )
                val data = FunctionEncoder.encode(function)
                WCEthereumTransaction(fromAddress, assetKey, null, null, null, null, null, null, "0x0", data)
            }
        return JsSignMessage(0, JsSignMessage.TYPE_TRANSACTION, transaction)
    } else if (chainId in Constants.Web3UtxoChainIds) {
        if (!localUtxos.isNullOrEmpty()) {
            val feeRate: BigDecimal = rate ?: BigDecimal.ONE
            val minFeeBtc: BigDecimal? = minFee?.toBigDecimalOrNull()
            val built: BtcTransactionBuilder.BuiltBtcTransaction = BtcTransactionBuilder.buildSendTransaction(
                chainId = chainId,
                fromAddress = fromAddress,
                toAddress = toAddress,
                amountBtc = v,
                localUtxos = localUtxos,
                feeRate = feeRate,
                minFeeBtc = minFeeBtc,
            )
            Timber.e("rawTxHex: ${built.rawHex} virtualSize: ${built.virtualSize} rate: $rate")
            return JsSignMessage(
                callbackId = 0,
                type = JsSignMessage.TYPE_UTXO_TRANSACTION,
                data = built.rawHex,
                fee = built.feeBtc,
                virtualSize = built.virtualSize,
                utxoChainId = chainId,
            )

        } else {
            throw EmptyUtxoException
        }
    } else if (chainId == Constants.ChainId.TRON_CHAIN_ID) {
        Web3Signer.useTron()
        val unsignedTxJson = rpc.createTronTransaction(this, fromAddress, toAddress, v, tronFeeLimit)
        return JsSignMessage(
            callbackId = 0L,
            type = JsSignMessage.TYPE_TRON_TRANSACTION,
            data = unsignedTxJson,
            fee = tronFee,
            broadcast = true,
            tronFeeLimit = tronFeeLimit?.toString(),
        )
    } else {
        throw IllegalStateException("Not support: $chainId")
    }
}
