package one.mixin.android.ui.home.web3.trade

import com.google.gson.JsonPrimitive
import kotlinx.coroutines.runBlocking
import one.mixin.android.Constants
import one.mixin.android.api.response.web3.GaslessTxResponse
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.home.web3.resolveGasCheckSwapSenderAddress
import one.mixin.android.ui.wallet.probeSwapSheetGaslessIfSupported
import one.mixin.android.ui.wallet.resolveLimitSenderAddress
import one.mixin.android.ui.wallet.resolveSwapSenderAddress
import one.mixin.android.web3.js.JsSignMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.BigInteger

class TronSwapFeeAndAddressTest {
    private val tronAddress = "TWd4WrZ9wn84f5x1hZhL4DHvk738ns5jwb"
    private val depositDestination = "TPY6vUAMVTBGbaDChy4NWEgLfapU1pKh9d"
    private val usdtContract = "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t"
    private val evmAddress = "0x1111111111111111111111111111111111111111"
    private val solanaAddress = "So11111111111111111111111111111111111111112"
    private val btcAddress = "bc1qxy2kgdygjrsqtzq2n0yrf2493p83kkfjhx0wlh"

    @Test
    fun tradeFeePreviewSenderUsesTronAddressInsteadOfEvm() = runBlocking {
        val resolved = resolveTradeFeePreviewSenderAddress(
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            solanaAddress = solanaAddress,
            evmAddress = evmAddress,
            tronAddress = tronAddress,
            resolveAddressByChainId = { null },
        )

        assertEquals(tronAddress, resolved)
    }

    @Test
    fun swapSheetSenderUsesTronAddress() = runBlocking {
        val resolved = resolveSwapSenderAddress(
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            solanaAddress = solanaAddress,
            evmAddress = evmAddress,
            tronAddress = tronAddress,
            resolveAddressByChainId = { null },
        )

        assertEquals(tronAddress, resolved)
    }

    @Test
    fun limitSheetSenderUsesTronAddress() = runBlocking {
        val resolved = resolveLimitSenderAddress(
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            solanaAddress = solanaAddress,
            evmAddress = evmAddress,
            tronAddress = tronAddress,
            resolveAddressByChainId = { null },
        )

        assertEquals(tronAddress, resolved)
    }

    @Test
    fun gasCheckSwapSenderUsesTronAddress() {
        val resolved = resolveGasCheckSwapSenderAddress(
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            solanaAddress = solanaAddress,
            evmAddress = evmAddress,
            tronAddress = tronAddress,
        )

        assertEquals(tronAddress, resolved)
    }

    @Test
    fun senderResolversPreserveEvmSolanaAndUtxoAddresses() = runBlocking {
        assertEquals(
            evmAddress,
            resolveTradeFeePreviewSenderAddress(Constants.ChainId.ETHEREUM_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            solanaAddress,
            resolveTradeFeePreviewSenderAddress(Constants.ChainId.SOLANA_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            btcAddress,
            resolveTradeFeePreviewSenderAddress(Constants.ChainId.BITCOIN_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { btcAddress },
        )

        assertEquals(
            evmAddress,
            resolveSwapSenderAddress(Constants.ChainId.ETHEREUM_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            solanaAddress,
            resolveSwapSenderAddress(Constants.ChainId.SOLANA_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            btcAddress,
            resolveSwapSenderAddress(Constants.ChainId.BITCOIN_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { btcAddress },
        )

        assertEquals(
            evmAddress,
            resolveLimitSenderAddress(Constants.ChainId.ETHEREUM_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            solanaAddress,
            resolveLimitSenderAddress(Constants.ChainId.SOLANA_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { null },
        )
        assertEquals(
            btcAddress,
            resolveLimitSenderAddress(Constants.ChainId.BITCOIN_CHAIN_ID, solanaAddress, evmAddress, tronAddress) { btcAddress },
        )
    }

    @Test
    fun tradeFeeCheckNeverCallsGaslessPrepareForTronTrxOrTrc20() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "100")
        val trc20Token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "100")

        for (token in listOf(trxToken, trc20Token)) {
            var gaslessPrepareCalls = 0
            evaluateWeb3SwapFeeSufficiency(
                token = token,
                chainToken = trxToken,
                fromAddress = tronAddress,
                toAddress = depositDestination,
                amount = "10",
                allowGasless = true,
                includeSwapPreviewData = true,
                prepareGasless = {
                    gaslessPrepareCalls++
                    fakeGaslessResponse(Constants.ChainId.TRON_CHAIN_ID)
                },
                estimateOnChainPreview = {
                    OnChainPreviewEstimate(
                        fee = BigDecimal("1.1"),
                        swapPreviewData = null,
                    )
                },
            )

            assertEquals("TRON must never call gaslessPrepare in Trade (${token.assetId})", 0, gaslessPrepareCalls)
        }
    }

    @Test
    fun swapSheetNeverProbesGaslessForTron() = runBlocking {
        var gaslessProbeCalls = 0
        val result = probeSwapSheetGaslessIfSupported(Constants.ChainId.TRON_CHAIN_ID) {
            gaslessProbeCalls++
            fakeGaslessResponse(Constants.ChainId.TRON_CHAIN_ID)
        }

        assertNull(result)
        assertEquals("TRON must never probe gasless fee/prepare in SwapTransferBottomSheet", 0, gaslessProbeCalls)
    }

    @Test
    fun evmAndSolanaStillAllowGaslessWhileUtxoSkipsIt() = runBlocking {
        val ethToken = web3Token(Constants.ChainId.ETHEREUM_CHAIN_ID, Constants.ChainId.ETHEREUM_CHAIN_ID, "0x0000000000000000000000000000000000000000", "ETH", "1")
        var ethGaslessCalls = 0
        val ethOutcome = evaluateWeb3SwapFeeSufficiency(
            token = ethToken,
            chainToken = ethToken,
            fromAddress = evmAddress,
            toAddress = evmAddress,
            amount = "0.1",
            allowGasless = true,
            includeSwapPreviewData = true,
            prepareGasless = {
                ethGaslessCalls++
                fakeGaslessResponse(Constants.ChainId.ETHEREUM_CHAIN_ID)
            },
            estimateOnChainPreview = { error("Should not estimate on-chain when gasless succeeds") },
        )
        assertEquals(1, ethGaslessCalls)
        assertTrue(ethOutcome.isSufficient)

        var evmSheetCalls = 0
        probeSwapSheetGaslessIfSupported(Constants.ChainId.ETHEREUM_CHAIN_ID) {
            evmSheetCalls++
            null
        }
        assertEquals(1, evmSheetCalls)

        var solSheetCalls = 0
        probeSwapSheetGaslessIfSupported(Constants.ChainId.SOLANA_CHAIN_ID) {
            solSheetCalls++
            null
        }
        assertEquals(1, solSheetCalls)

        var btcSheetCalls = 0
        probeSwapSheetGaslessIfSupported(Constants.ChainId.BITCOIN_CHAIN_ID) {
            btcSheetCalls++
            fakeGaslessResponse(Constants.ChainId.BITCOIN_CHAIN_ID)
        }
        assertEquals(0, btcSheetCalls)
    }

    @Test
    fun tronFeeEstimationFailureBlocksTrc20Review() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "100")
        val trc20Token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "50")

        val trc20Outcome = evaluateWeb3SwapFeeSufficiency(
            token = trc20Token,
            chainToken = trxToken,
            fromAddress = tronAddress,
            toAddress = depositDestination,
            amount = "10",
            allowGasless = false,
            includeSwapPreviewData = true,
            prepareGasless = { error("TRON must not call gasless") },
            estimateOnChainPreview = { OnChainPreviewEstimate(fee = null, swapPreviewData = null) },
        )
        assertFalse("TRC-20 review must be blocked when TRON fee estimate is null", trc20Outcome.isSufficient)
    }

    @Test
    fun tronFeeEstimationFailureBlocksNativeTrxReview() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "100")

        val trxOutcome = evaluateWeb3SwapFeeSufficiency(
            token = trxToken,
            chainToken = trxToken,
            fromAddress = tronAddress,
            toAddress = depositDestination,
            amount = "10",
            allowGasless = false,
            includeSwapPreviewData = true,
            prepareGasless = { error("TRON must not call gasless") },
            estimateOnChainPreview = { OnChainPreviewEstimate(fee = null, swapPreviewData = null) },
        )
        assertFalse("Native TRX review must be blocked when TRON fee estimate is null", trxOutcome.isSufficient)
    }

    @Test
    fun missingTrxTokenBlocksTronReview() = runBlocking {
        val outcome = evaluateWeb3SwapFeeSufficiency(
            token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "50"),
            chainToken = null,
            fromAddress = tronAddress,
            toAddress = depositDestination,
            amount = "10",
            allowGasless = true,
            includeSwapPreviewData = true,
            prepareGasless = { error("TRON must not call gasless") },
            estimateOnChainPreview = { error("Nothing to estimate without a TRX balance") },
        )
        assertFalse(outcome.isSufficient)
    }

    @Test
    fun insufficientTrxReportsAmountOnlyWhenSendingTrx() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "1")
        val trc20 = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "50")
        for ((token, expectedAmount) in listOf(trxToken to BigDecimal.TEN, trc20 to BigDecimal.ZERO)) {
            val item = evaluateWeb3SwapFeeSufficiency(
                token = token,
                chainToken = trxToken,
                fromAddress = tronAddress,
                toAddress = depositDestination,
                amount = "10",
                allowGasless = true,
                includeSwapPreviewData = true,
                prepareGasless = { error("TRON must not call gasless") },
                estimateOnChainPreview = { OnChainPreviewEstimate(fee = BigDecimal("1.1")) },
            ).insufficientBalanceItem
            assertEquals(0, expectedAmount.compareTo(item!!.amount))
            assertEquals(0, BigDecimal("1.1").compareTo(item.fee))
        }
    }

    @Test
    fun tronOnChainPreviewUsesCalcTronFeeAndPassesFeeLimitSunToBuildTransaction() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "50")
        val trc20Token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "100")
        val expectedFee = BigDecimal("7.2302")
        val expectedFeeLimitSun = BigInteger.valueOf(10_401_730L)

        var calcTronFeeCalls = 0
        var evmEstimateCalls = 0
        var capturedFeeLimit: BigInteger? = null
        var capturedTronFee: BigDecimal? = null

        val estimate = estimateTradeOnChainPreview(
            token = trc20Token,
            chainToken = trxToken,
            fromAddress = tronAddress,
            toAddress = depositDestination,
            amount = "12.5",
            includeSwapPreviewData = true,
            buildTransaction = { _, _, _, _, _, _, _, tronFeeLimit, tronFee ->
                capturedFeeLimit = tronFeeLimit
                capturedTronFee = tronFee
                JsSignMessage(
                    callbackId = 0L,
                    type = JsSignMessage.TYPE_TRON_TRANSACTION,
                    data = """{"txID":"00"}""",
                    fee = tronFee,
                    broadcast = true,
                    tronFeeLimit = tronFeeLimit?.toString(),
                )
            },
            calcFee = { _, _, _ -> error("TRON must use calcTronFee, not generic calcFee") },
            calcTronFee = { _, from, to, amount ->
                calcTronFeeCalls++
                assertEquals(tronAddress, from)
                assertEquals(depositDestination, to)
                assertEquals("12.5", amount)
                Web3ViewModel.FeeEstimateResult(
                    fee = expectedFee,
                    rate = null,
                    minFee = null,
                    feeLimitSun = expectedFeeLimitSun,
                )
            },
            estimateEvmFee = {
                evmEstimateCalls++
                null
            },
        )

        assertEquals(1, calcTronFeeCalls)
        assertEquals(0, evmEstimateCalls)
        assertEquals(expectedFeeLimitSun, capturedFeeLimit)
        assertEquals(0, expectedFee.compareTo(capturedTronFee))
        assertEquals(0, expectedFee.compareTo(estimate.fee))
        val preview = estimate.swapPreviewData
        assertNotNull(preview)
        assertEquals(JsSignMessage.TYPE_TRON_TRANSACTION, preview!!.web3Transaction.type)
        assertEquals("TRX", preview.feeSymbol)
        assertEquals(expectedFee.stripTrailingZeros().toPlainString(), preview.feeAmount)
    }

    @Test
    fun tronOnChainPreviewReturnsNullFeeWithoutCallingEvmWhenCalcTronFeeFails() = runBlocking {
        val trxToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "50")
        val trc20Token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "100")

        var calcTronFeeCalls = 0
        var evmEstimateCalls = 0
        var buildTxCalls = 0

        val estimate = estimateTradeOnChainPreview(
            token = trc20Token,
            chainToken = trxToken,
            fromAddress = tronAddress,
            toAddress = depositDestination,
            amount = "12.5",
            includeSwapPreviewData = true,
            buildTransaction = { _, _, _, _, _, _, _, _, _ ->
                buildTxCalls++
                JsSignMessage(0L, JsSignMessage.TYPE_TRON_TRANSACTION, data = "{}")
            },
            calcFee = { _, _, _ -> error("TRON must not use generic calcFee") },
            calcTronFee = { _, _, _, _ ->
                calcTronFeeCalls++
                Web3ViewModel.FeeEstimateResult(fee = null, rate = null, minFee = null, feeLimitSun = null)
            },
            estimateEvmFee = {
                evmEstimateCalls++
                null
            },
        )

        assertEquals(1, calcTronFeeCalls)
        assertEquals(0, evmEstimateCalls)
        assertEquals(0, buildTxCalls)
        assertNull(estimate.fee)
        assertNull(estimate.swapPreviewData)
    }

    @Test
    fun tronTrc20RequiresTrxBalanceAtLeastFeeAndNativeTrxRequiresAmountPlusFee() = runBlocking {
        val trc20Token = tronToken(assetId = "usdt-trc20", assetKey = usdtContract, balance = "100")

        suspend fun runCheck(token: Web3TokenItem, trxBalance: String, amount: String, fee: BigDecimal): Web3SwapFeeCheckOutcome {
            val chainToken = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = trxBalance)
            return evaluateWeb3SwapFeeSufficiency(
                token = token,
                chainToken = chainToken,
                fromAddress = tronAddress,
                toAddress = depositDestination,
                amount = amount,
                allowGasless = false,
                includeSwapPreviewData = true,
                prepareGasless = { error("TRON must not call gasless") },
                estimateOnChainPreview = { resolvedChainToken ->
                    estimateTradeOnChainPreview(
                        token = token,
                        chainToken = resolvedChainToken,
                        fromAddress = tronAddress,
                        toAddress = depositDestination,
                        amount = amount,
                        includeSwapPreviewData = true,
                        buildTransaction = { _, _, _, _, _, _, _, tronFeeLimit, tronFee ->
                            JsSignMessage(
                                callbackId = 0L,
                                type = JsSignMessage.TYPE_TRON_TRANSACTION,
                                data = """{"txID":"00"}""",
                                fee = tronFee,
                                broadcast = true,
                                tronFeeLimit = tronFeeLimit?.toString(),
                            )
                        },
                        calcFee = { _, _, _ -> error("TRON must use calcTronFee") },
                        calcTronFee = { _, _, _, _ ->
                            Web3ViewModel.FeeEstimateResult(
                                fee = fee,
                                rate = null,
                                minFee = null,
                                feeLimitSun = BigInteger.valueOf(10_401_730L),
                            )
                        },
                        estimateEvmFee = { null },
                    )
                },
            )
        }

        assertFalse(runCheck(trc20Token, trxBalance = "7.2", amount = "10", fee = BigDecimal("7.2302")).isSufficient)
        assertTrue(runCheck(trc20Token, trxBalance = "7.2302", amount = "10", fee = BigDecimal("7.2302")).isSufficient)

        val trxLowBalance = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "11.0")
        assertFalse(runCheck(trxLowBalance, trxBalance = "11.0", amount = "10", fee = BigDecimal("1.1")).isSufficient)

        val trxExactBalance = tronToken(assetId = Constants.ChainId.TRON_CHAIN_ID, assetKey = "trx", balance = "11.1")
        assertTrue(runCheck(trxExactBalance, trxBalance = "11.1", amount = "10", fee = BigDecimal("1.1")).isSufficient)
    }

    private fun fakeGaslessResponse(chainId: String) =
        GaslessTxResponse(
            chainId = chainId,
            payload = JsonPrimitive("stub"),
        )

    private fun tronToken(assetId: String, assetKey: String, balance: String) =
        web3Token(
            assetId = assetId,
            chainId = Constants.ChainId.TRON_CHAIN_ID,
            assetKey = assetKey,
            symbol = if (assetId == Constants.ChainId.TRON_CHAIN_ID) "TRX" else "USDT",
            balance = balance,
        )

    private fun web3Token(
        assetId: String,
        chainId: String,
        assetKey: String,
        symbol: String,
        balance: String,
    ) = Web3TokenItem(
        walletId = "wallet-1",
        assetId = assetId,
        chainId = chainId,
        name = symbol,
        assetKey = assetKey,
        symbol = symbol,
        iconUrl = "",
        precision = 6,
        balance = balance,
        priceUsd = "1",
        changeUsd = "0",
        chainIcon = null,
        chainName = "TRON",
        chainSymbol = "TRX",
        hidden = false,
        level = 0,
    )
}
