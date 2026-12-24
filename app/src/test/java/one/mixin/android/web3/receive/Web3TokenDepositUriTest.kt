package one.mixin.android.web3.receive

import one.mixin.android.Constants
import one.mixin.android.pay.generateDepositUri
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.vo.safe.toWeb3TokenItem
import org.junit.Assert.assertEquals
import org.junit.Test

class Web3TokenDepositUriTest {
    private val walletId = "wallet-id"
    private val evmAddress = "0x1111111111111111111111111111111111111111"

    @Test
    fun toWeb3TokenItemPreservesSixDecimalPrecision() {
        val optimismUsdt = tokenItem(
            assetId = Constants.AssetId.USDT_ASSET_OP_ID,
            chainId = Constants.ChainId.Optimism,
            symbol = "USDT",
            name = "Tether",
            assetKey = "0x94b008aa00579c1307b0ef2c499ad98a8ce58e58",
            precision = 6,
        )
        val web3Token = optimismUsdt.toWeb3TokenItem(walletId)

        assertEquals(6, web3Token.precision)
    }

    @Test
    fun uncachedOptimismAndArbitrumStablecoinsEncodeSixDecimalUint256() {
        val cases = listOf(
            Triple(
                tokenItem(
                    assetId = Constants.AssetId.USDT_ASSET_OP_ID,
                    chainId = Constants.ChainId.Optimism,
                    symbol = "USDT",
                    name = "Tether",
                    assetKey = "0x94b008aa00579c1307b0ef2c499ad98a8ce58e58",
                    precision = 6,
                ),
                "10",
                "1",
            ),
            Triple(
                tokenItem(
                    assetId = Constants.AssetId.USDC_ASSET_OP_ID,
                    chainId = Constants.ChainId.Optimism,
                    symbol = "USDC",
                    name = "USD Coin",
                    assetKey = "0x0b2c639c533813f4aa9d7837caf62653d097ff85",
                    precision = 6,
                ),
                "10",
                "1.25",
            ),
            Triple(
                tokenItem(
                    assetId = Constants.AssetId.USDT_ASSET_ARB_ID,
                    chainId = Constants.ChainId.Arbitrum,
                    symbol = "USDT",
                    name = "Tether",
                    assetKey = "0xfd086bc7cd5c481dcc9c85ebe478a1c0b69fcbb9",
                    precision = 6,
                ),
                "42161",
                "1",
            ),
            Triple(
                tokenItem(
                    assetId = Constants.AssetId.USDC_ASSET_ARB_ID,
                    chainId = Constants.ChainId.Arbitrum,
                    symbol = "USDC",
                    name = "USD Coin",
                    assetKey = "0xaf88d065e77c8cc2239327c5edb3a432268e5831",
                    precision = 6,
                ),
                "42161",
                "1.25",
            ),
            Triple(
                tokenItem(
                    assetId = Constants.AssetId.USDC_ASSET_HYPEREVM_ID,
                    chainId = Constants.ChainId.HyperEVM,
                    symbol = "USDC",
                    name = "USDC",
                    assetKey = "0xb88339cb7199b77e23db6e890353e22632ba630f",
                    precision = 6,
                ),
                "999",
                "1.25",
            ),
        )

        for ((token, evmChainId, amount) in cases) {
            val web3Token = token.toWeb3TokenItem(walletId)
            val expectedUint256 = if (amount == "1") "1000000" else "1250000"
            assertEquals(
                "ethereum:${web3Token.assetKey}@$evmChainId/transfer?address=$evmAddress&amount=$amount&uint256=$expectedUint256",
                generateDepositUri(
                    assetId = web3Token.assetId,
                    chainId = web3Token.chainId,
                    assetKey = web3Token.assetKey,
                    address = evmAddress,
                    amount = amount,
                    precision = web3Token.precision,
                ),
            )
        }
    }

    @Test
    fun hyperEvmAndArcUsdcAreRegisteredAndArcUsesNativeUri() {
        assertEquals("HyperEVM", Constants.AssetId.usdcAssets[Constants.AssetId.USDC_ASSET_HYPEREVM_ID])
        assertEquals("Arc", Constants.AssetId.usdcAssets[Constants.AssetId.USDC_ASSET_ARC_ID])

        val arcUsdc = tokenItem(
            assetId = Constants.AssetId.USDC_ASSET_ARC_ID,
            chainId = Constants.ChainId.Arc,
            symbol = "USDC",
            name = "USDC",
            assetKey = "0x0000000000000000000000000000000000000000",
            precision = 18,
        ).toWeb3TokenItem(walletId)

        assertEquals(
            "ethereum:$evmAddress@5042?value=1250000000000000000",
            generateDepositUri(
                assetId = arcUsdc.assetId,
                chainId = arcUsdc.chainId,
                assetKey = arcUsdc.assetKey,
                address = evmAddress,
                amount = "1.25",
                precision = arcUsdc.precision,
            ),
        )
    }

    private fun tokenItem(
        assetId: String,
        chainId: String,
        symbol: String,
        name: String,
        assetKey: String,
        precision: Int,
    ) = TokenItem(
        assetId = assetId,
        symbol = symbol,
        name = name,
        iconUrl = "",
        balance = "0",
        priceBtc = "0",
        priceUsd = "1",
        chainId = chainId,
        changeUsd = "0",
        changeBtc = "0",
        hidden = false,
        confirmations = 0,
        chainIconUrl = null,
        chainSymbol = "ETH",
        chainName = null,
        assetKey = assetKey,
        dust = null,
        withdrawalMemoPossibility = null,
        collectionHash = null,
        level = Constants.AssetLevel.VERIFIED,
        precision = precision,
    )
}
