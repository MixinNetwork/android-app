package one.mixin.android.tip.wc.internal

import com.reown.walletkit.client.Wallet
import one.mixin.android.Constants
import one.mixin.android.Constants.ChainId.BITCOIN_CHAIN_ID
import one.mixin.android.Constants.ChainId.ETHEREUM_CHAIN_ID
import one.mixin.android.Constants.ChainId.SOLANA_CHAIN_ID
import one.mixin.android.MixinApplication
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.extension.defaultSharedPreferences

sealed class Chain(
    val assetId: String,
    val chainNamespace: String,
    val chainReference: String,
    val hexReference: String,
    val name: String,
    val symbol: String,
    private val rpcServers: List<String>,
    private val walletConnectChainIdAliases: List<String> = emptyList(),
) {
    object Ethereum : Chain(ETHEREUM_CHAIN_ID, "eip155", "1", "0x1", "Ethereum", "ETH", listOf("https://ethereum-rpc.publicnode.com"))

    object Arbitrum : Chain(Constants.ChainId.Arbitrum, "eip155", "42161", "0xa4b1", "Arbitrum One", "ETH", listOf("https://arb1.arbitrum.io/rpc"))

    object Optimism : Chain(Constants.ChainId.Optimism, "eip155", "10", "0xa", "OP Mainnet", "ETH", listOf("https://mainnet.optimism.io"))

    object Base : Chain(Constants.ChainId.Base, "eip155", "8453", "0x2105", "Base", "ETH", listOf("https://mainnet.base.org"))

    object BinanceSmartChain : Chain(Constants.ChainId.BinanceSmartChain, "eip155", "56", "0x38", "BNB Smart Chain", "BNB", listOf("https://bsc-dataseed.bnbchain.org"))

    object Polygon : Chain(Constants.ChainId.Polygon, "eip155", "137", "0x89", "Polygon", "MATIC", listOf("https://polygon.drpc.org"))

    object Avalanche : Chain(Constants.ChainId.Avalanche, "eip155", "43114", "0xa86a", "Avalanche C-Chain", "AVAX", listOf("https://api.avax.network/ext/bc/C/rpc"))

    object HyperEVM : Chain(Constants.ChainId.HyperEVM, "eip155", "999", "0x3e7", "HyperEVM", "HYPE", listOf("https://rpc.hyperliquid.xyz/evm"))

    object XLayer : Chain(Constants.ChainId.XLayer, "eip155", "196", "0xc4", "X Layer", "OKB", listOf("https://rpc.xlayer.tech"))

    object Robinhood : Chain(Constants.ChainId.Robinhood, "eip155", "4663", "0x1237", "Robinhood", "ETH", listOf("https://rpc.mainnet.chain.robinhood.com"))

    object Arc : Chain(Constants.ChainId.Arc, "eip155", "5042", "0x13b2", "ARC Mainnet", "USDC", listOf("https://rpc.mainnet.arc.io"))

    object Solana : Chain(
        SOLANA_CHAIN_ID,
        "solana",
        "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp",
        "5eykt4UsFv8P8NJdTREpY1vzqKqZKvdp",
        "Solana",
        "SOL",
        listOf("https://api.mainnet-beta.solana.com"),
        listOf("solana:4sGjMW1sUnHzSxGspuhpqLDx6wiyjNtZ"),
    )

    object Bitcoin : Chain(BITCOIN_CHAIN_ID, "bip122", "000000000019d6689c085ae165831e93", "000000000019d6689c085ae165831e93", "Bitcoin", "BTC", listOf(""))

    val chainId: String
        get() {
            return "$chainNamespace:$chainReference"
        }

    val walletConnectChainIds: List<String>
        get() = listOf(chainId) + walletConnectChainIdAliases

    val rpcUrl: String
        get() {
            return MixinApplication.appContext.defaultSharedPreferences.getString(chainId, null) ?: rpcServers.first()
        }

    fun supportsWalletConnectChainId(chainId: String): Boolean = chainId in walletConnectChainIds

    fun getWeb3ChainId(): String =
        when (this) {
            Ethereum -> ETHEREUM_CHAIN_ID
            BinanceSmartChain -> Constants.ChainId.BinanceSmartChain
            Optimism -> Constants.ChainId.Optimism
            Arbitrum ->  Constants.ChainId.Arbitrum
            Polygon ->  Constants.ChainId.Polygon
            Base ->  Constants.ChainId.Base
            Avalanche -> Constants.ChainId.Avalanche
            HyperEVM -> Constants.ChainId.HyperEVM
            XLayer -> Constants.ChainId.XLayer
            Robinhood -> Constants.ChainId.Robinhood
            Arc -> Constants.ChainId.Arc
            Solana -> Constants.ChainId.Solana
            Bitcoin -> BITCOIN_CHAIN_ID
        }
}
internal val supportChainList = listOf(Chain.Solana, Chain.Bitcoin, Chain.Ethereum, Chain.Base, Chain.BinanceSmartChain, Chain.Polygon, Chain.Optimism, Chain.Arbitrum, Chain.Avalanche, Chain.HyperEVM, Chain.XLayer, Chain.Robinhood, Chain.Arc)
internal val evmChainList = listOf(Chain.Ethereum, Chain.Base, Chain.BinanceSmartChain, Chain.Polygon, Chain.Optimism, Chain.Arbitrum, Chain.Avalanche, Chain.HyperEVM, Chain.XLayer, Chain.Robinhood, Chain.Arc)

data class WalletConnectAddresses(
    val evm: String,
    val solana: String,
    val bitcoin: String,
)

internal fun List<Web3Address>.toWalletConnectAddresses() =
    WalletConnectAddresses(
        evm = firstOrNull { it.chainId in Constants.Web3ChainIds }?.destination.orEmpty(),
        solana = firstOrNull { it.chainId == SOLANA_CHAIN_ID }?.destination.orEmpty(),
        bitcoin = firstOrNull { it.chainId == BITCOIN_CHAIN_ID }?.destination.orEmpty(),
    )

internal fun WalletConnectAddresses.accountFor(chain: Chain): String =
    when (chain) {
        Chain.Solana -> solana
        Chain.Bitcoin -> bitcoin
        else -> evm
    }

internal fun WalletConnectAddresses.accountForChainId(chainId: String): String? =
    getChainByChainId(chainId)?.let { chain ->
        accountFor(chain).takeIf { it.isNotBlank() }
    }

internal fun buildUpdatedNamespaces(
    namespaces: Map<String, Wallet.Model.Namespace.Session>,
    addresses: WalletConnectAddresses,
): Map<String, Wallet.Model.Namespace.Session>? =
    namespaces.takeIf { it.isNotEmpty() }?.mapValues { (_, namespace) ->
        val chains = namespace.chains
        if (chains.isNullOrEmpty()) return@mapValues namespace

        val accounts =
            chains.map { chainId ->
                val address = addresses.accountForChainId(chainId) ?: return null
                "$chainId:$address"
            }

        Wallet.Model.Namespace.Session(
            chains = chains,
            accounts = accounts,
            methods = namespace.methods,
            events = namespace.events,
        )
    }

internal fun String.getChain(): Chain? {
    return supportChainList.firstOrNull { chain ->
        this == chain.chainReference || chain.supportsWalletConnectChainId(this)
    }
}

internal fun getChainByChainId(chainId: String?): Chain? {
    if (chainId == null) return null

    return supportChainList.firstOrNull { chain ->
        chain.supportsWalletConnectChainId(chainId)
    }
}

fun getSupportedNamespaces(addresses: WalletConnectAddresses): Map<String, Wallet.Model.Namespace.Session> =
    buildMap {
        if (addresses.evm.isNotBlank()) {
            putAll(getEvmNamespaces(addresses.evm))
        }
        if (addresses.solana.isNotBlank()) {
            putAll(getSolanaNamespaces(addresses.solana))
        }
        if (addresses.bitcoin.isNotBlank()) {
            putAll(getBitcoinNamespaces(addresses.bitcoin))
        }
    }

private fun getEvmNamespaces(address: String): Map<String, Wallet.Model.Namespace.Session> {
    val chainIds = evmChainList.map { chain -> chain.chainId }
    val accounts = evmChainList.map { chain -> "${chain.chainNamespace}:${chain.chainReference}:$address" }
    return mapOf(
        "eip155" to
            Wallet.Model.Namespace.Session(
                chains = chainIds,
                methods = evmSupportedMethods,
                events = listOf("connect", "disconnect", "chainChanged", "accountsChanged", "message"),
                accounts = accounts,
            ),
    )
}

private fun getBitcoinNamespaces(address: String): Map<String, Wallet.Model.Namespace.Session> {
    return mapOf(
        "bip122" to
            Wallet.Model.Namespace.Session(
                chains = listOf(Chain.Bitcoin.chainId),
                methods = bitcoinSupportedMethods,
                events = listOf("bip122_addressesChanged"),
                accounts = listOf("${Chain.Bitcoin.chainId}:$address"),
            ),
    )
}

private fun getSolanaNamespaces(address: String): Map<String, Wallet.Model.Namespace.Session> {
    val chainIds = Chain.Solana.walletConnectChainIds
    return mapOf(
        "solana" to
            Wallet.Model.Namespace.Session(
                chains = chainIds,
                methods = solanaSupportedMethods,
                events = listOf(""),
                accounts = chainIds.map { chainId -> "$chainId:$address" },
            ),
    )
}
