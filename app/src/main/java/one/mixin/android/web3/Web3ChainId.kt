package one.mixin.android.web3

import one.mixin.android.tip.bip44.Bip44Path
import one.mixin.android.tip.wc.internal.Chain

@Suppress("ConstPropertyName")
object Web3ChainId {
    // bip44
    const val BtcChainId = 0
    const val TronChainId = Bip44Path.TRON_COIN_TYPE
    const val SolanaChainId = 501
    const val MixinChainId = 2365

    // eip155
    const val EthChainId = 1
    const val OptimismChainId = 10
    const val BscChainId = 56
    const val PolygonChainId = 137
    const val XLayerChainId = 196
    const val BaseChainId = 8453
    const val ArbitrumChainId = 42161
    const val AvalancheChainId = 43114
    const val HyperEvmChainId = 999
    const val RobinhoodChainId = 4663
    const val ArcChainId = 5042

    val eip155ChainIds = listOf(EthChainId, OptimismChainId, BscChainId, PolygonChainId, XLayerChainId, BaseChainId, ArbitrumChainId, AvalancheChainId,  HyperEvmChainId, RobinhoodChainId, ArcChainId)

    fun getChainType(id: Int): ChainType =
        when {
            eip155ChainIds.contains(id) -> ChainType.ethereum
            TronChainId == id -> ChainType.tron
            SolanaChainId == id -> ChainType.solana
            else -> ChainType.solana
        }

    fun getChain(id: Int): Chain =
        when (id) {
            EthChainId -> Chain.Ethereum
            OptimismChainId -> Chain.Optimism
            BscChainId -> Chain.BinanceSmartChain
            PolygonChainId -> Chain.Polygon
            XLayerChainId -> Chain.XLayer
            BaseChainId -> Chain.Base
            ArbitrumChainId -> Chain.Arbitrum
            AvalancheChainId -> Chain.Avalanche
            HyperEvmChainId -> Chain.HyperEVM
            RobinhoodChainId -> Chain.Robinhood
            ArcChainId -> Chain.Arc
            TronChainId -> Chain.Tron
            else -> Chain.Solana
        }
}
