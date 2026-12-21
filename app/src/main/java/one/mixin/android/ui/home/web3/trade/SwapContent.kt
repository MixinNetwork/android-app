@file:OptIn(FlowPreview::class)

package one.mixin.android.ui.home.web3.trade

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import one.mixin.android.Constants.Account.PREF_MARKET_TOP_PERCENTAGE
import one.mixin.android.Constants.Account.PREF_QUOTE_COLOR
import one.mixin.android.Constants.Account.PREF_SWAP_LAST_PAIR
import one.mixin.android.Constants.Account.PREF_WEB3_SWAP_LAST_PAIR
import one.mixin.android.R
import one.mixin.android.api.response.web3.QuoteResult
import one.mixin.android.api.response.web3.SwapToken
import one.mixin.android.api.response.web3.rate
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.clickVibrate
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.putString
import one.mixin.android.ui.home.web3.components.InputAction
import one.mixin.android.ui.home.web3.components.InputArea
import one.mixin.android.ui.home.web3.components.PriceInfo
import one.mixin.android.ui.home.web3.components.TradeLayout
import one.mixin.android.ui.home.web3.market.MarketPriceChangePeriod
import one.mixin.android.ui.tip.wc.compose.Loading
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.vo.market.MarketItem
import one.mixin.android.web3.SOLANA_RENT_EXEMPTION
import one.mixin.android.web3.isNativeSolAsset
import java.math.BigDecimal

@Composable
fun SwapContent(
    from: SwapToken?,
    to: SwapToken?,
    inMixin: Boolean,
    initialAmount: String?,
    lastOrderTime: Long?,
    reviewing: Boolean,
    autoFocus: Boolean,
    onAutoFocusConsumed: () -> Unit = {},
    source: String,
    stockMarkets: List<MarketItem>,
    trendingMarkets: List<MarketItem>,
    topGainerMarkets: List<MarketItem>,
    topLoserMarkets: List<MarketItem>,
    scrollToTopSignal: Long,
    onSelectToken: (Boolean, SelectTokenType) -> Unit,
    onReview: (QuoteResult, SwapToken, SwapToken, String) -> Unit,
    onDeposit: (SwapToken) -> Unit,
    onRecommendedMarketClick: (MarketItem) -> Unit,
    onRecommendedMarketViewAllClick: (SwapRecommendedMarketType, Boolean) -> Unit,
    onSwitchToLimitOrder: (String, SwapToken, SwapToken) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel = hiltViewModel<SwapViewModel>()
    val allMarkets by remember { viewModel.observeAllMarkets() }.collectAsStateWithLifecycle(initialValue = emptyList())
    var priceChangePeriod by remember {
        mutableStateOf(
            if (context.defaultSharedPreferences.getInt(PREF_MARKET_TOP_PERCENTAGE, 0) == 0) {
                MarketPriceChangePeriod.SEVEN_DAYS
            } else {
                MarketPriceChangePeriod.TWENTY_FOUR_HOURS
            },
        )
    }
    var quoteColorReversed by remember {
        mutableStateOf(context.defaultSharedPreferences.getBoolean(PREF_QUOTE_COLOR, false))
    }
    DisposableEffect(context) {
        val prefs = context.defaultSharedPreferences
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                when (key) {
                    PREF_MARKET_TOP_PERCENTAGE -> {
                        priceChangePeriod =
                            if (prefs.getInt(PREF_MARKET_TOP_PERCENTAGE, 0) == 0) {
                                MarketPriceChangePeriod.SEVEN_DAYS
                            } else {
                                MarketPriceChangePeriod.TWENTY_FOUR_HOURS
                            }
                    }

                    PREF_QUOTE_COLOR -> {
                        quoteColorReversed = prefs.getBoolean(PREF_QUOTE_COLOR, false)
                    }
                }
            }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    var quoteResult by remember { mutableStateOf<QuoteResult?>(null) }
    var quoteError by remember { mutableStateOf<Throwable?>(null) }
    var quoteMin by remember { mutableStateOf<String?>(null) }
    var quoteMax by remember { mutableStateOf<String?>(null) }

    var isLoading by remember { mutableStateOf(false) }
    var isReverse by remember { mutableStateOf(false) }
    var invalidFlag by remember { mutableStateOf(false) }
    var isSendFocused by remember { mutableStateOf(false) }

    var fromToken by remember(from, to, isReverse) {
        mutableStateOf(if (isReverse) to else from)
    }
    var toToken by remember(from, to, isReverse) {
        mutableStateOf(if (isReverse) from else to)
    }
    val fromMaxDecimalPlaces = fromToken.tradeInputMaxDecimalPlaces()

    var inputText by rememberSaveable {
        mutableStateOf(limitTradeInputDecimalPlaces(initialAmount ?: "", fromMaxDecimalPlaces))
    }
    LaunchedEffect(lastOrderTime) {
        inputText = limitTradeInputDecimalPlaces(initialAmount ?: "", fromMaxDecimalPlaces)
    }
    LaunchedEffect(fromMaxDecimalPlaces) {
        inputText = limitTradeInputDecimalPlaces(inputText, fromMaxDecimalPlaces)
    }

    val shouldRefreshQuote = remember { MutableStateFlow(inputText) }
    var isButtonEnabled by remember { mutableStateOf(true) }

    LaunchedEffect(inputText, invalidFlag, reviewing, fromToken, toToken) {
        shouldRefreshQuote.emit(inputText)
    }

    LaunchedEffect(inputText, invalidFlag, reviewing, fromToken, toToken) {
        shouldRefreshQuote
            .debounce(300L)
            .collectLatest { text ->
                fromToken?.let { from ->
                    toToken?.let { to ->
                        val amount = runCatching { BigDecimal(text) }.getOrDefault(BigDecimal.ZERO)
                        if (reviewing) {
                            isLoading = false
                            return@collectLatest
                        }
                        if (text.isNotBlank() && amount > BigDecimal.ZERO) {
                            isLoading = true
                            quoteError = null
                            quoteMin = null
                            quoteMax = null
                            val quoteAmount = if (source == "") from.toLongAmount(text).toString() else text
                            viewModel.quote(context, from.symbol, from.assetId, to.assetId, quoteAmount, source)
                                .onSuccess { value ->
                                    quoteResult = value
                                    isLoading = false
                                }
                                .onFailure { exception ->
                                    if (exception is CancellationException) return@onFailure
                                    val mixinError = exception as? TradeQuoteMixinErrorException
                                    if (mixinError?.code == ErrorHandler.INVALID_QUOTE_AMOUNT) {
                                        quoteMin = mixinError.min
                                        quoteMax = mixinError.max
                                    }
                                    quoteError = exception
                                    quoteResult = null
                                    isLoading = false
                                }
                        } else {
                            quoteError = null
                            quoteResult = null
                            quoteMin = null
                            quoteMax = null
                            isLoading = false
                        }
                    }
                }
            }
    }

    val rotation = animateFloatAsState(if (isReverse) 180f else 0f, label = "rotation")

    fromToken?.let { from ->
        val fromBalanceFlow = remember(from.walletId, from.assetId) { viewModel.tokenExtraFlow(from) }
        val fromBalance = fromBalanceFlow.collectAsStateWithLifecycle(from.balance).value
        val rawFromBalanceValue = fromBalance?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        val availableFromBalanceValue = rawFromBalanceValue
        val isNativeSolBalanceError = isNativeSolSwapBalanceError(
            inputText = inputText,
            balance = rawFromBalanceValue,
            isNativeSol = from.isNativeSolAsset(),
        )
        val availableFromBalance = availableFromBalanceValue.stripTrailingZeros().toPlainString()

        KeyboardAwareBox(
            modifier = Modifier.fillMaxHeight(),
            content = { availableHeight ->
            val listState = rememberLazyListState()
            LaunchedEffect(scrollToTopSignal) {
                if (scrollToTopSignal > 0L) {
                    listState.scrollToItem(0)
                }
            }
            Column(
                modifier = if (availableHeight != null) {
                    Modifier
                        .fillMaxWidth()
                        .height(availableHeight / 5 * 4)
                } else {
                    Modifier.fillMaxSize()
                }
            ) {
                val hasRecommendedCards =
                    stockMarkets.isNotEmpty() ||
                        trendingMarkets.isNotEmpty() ||
                        topGainerMarkets.isNotEmpty() ||
                        topLoserMarkets.isNotEmpty() ||
                        allMarkets.isNotEmpty()
                val showRecommendedCards = shouldShowSwapRecommendedMarketCards(
                    hasRecommendedCards = hasRecommendedCards,
                    inMixin = inMixin,
                    inputText = inputText,
                    isSendFocused = isSendFocused,
                    isKeyboardVisible = availableHeight != null,
                )
                val recommendedMarketState =
                    if (showRecommendedCards) {
                        rememberSwapRecommendedMarketState(
                            stockMarkets = stockMarkets,
                            trendingMarkets = trendingMarkets,
                            topGainerMarkets = topGainerMarkets,
                            topLoserMarkets = topLoserMarkets,
                            allMarkets = allMarkets,
                            priceChangePeriod = priceChangePeriod,
                        )
                    } else {
                        null
                    }
                LaunchedEffect(availableHeight, inputText) {
                    if (shouldResetSwapSendFocusState(inputText, availableHeight != null)) {
                        isSendFocused = false
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    item(key = "trade_layout") {
                        TradeLayout(
                            centerCompose = {
                                Box(
                                    modifier = Modifier
                                        .width(32.dp)
                                        .height(32.dp)
                                        .clip(CircleShape)
                                        .background(MixinAppTheme.colors.accent)
                                        .clickable {
                                            AnalyticsTracker.trackSpotTokensSwitch()
                                            isLoading = true
                                            isReverse = !isReverse
                                            invalidFlag = !invalidFlag
                                            fromToken?.let { f ->
                                                toToken?.let { t ->
                                                    val tokenPair = if (isReverse) listOf(t, f) else listOf(
                                                        f, t
                                                    )
                                                    val serializedPair = GsonHelper.customGson.toJson(tokenPair)
                                                    context.defaultSharedPreferences.putString(
                                                        if (inMixin) PREF_SWAP_LAST_PAIR else PREF_WEB3_SWAP_LAST_PAIR, serializedPair
                                                    )
                                                }
                                            }
                                            quoteResult?.let {
                                                val nextFromMaxDecimalPlaces = toToken.tradeInputMaxDecimalPlaces()
                                                inputText = limitTradeInputDecimalPlaces(it.outAmount, nextFromMaxDecimalPlaces)
                                                quoteResult = null
                                            }
                                            context.clickVibrate()
                                        }
                                        .graphicsLayer { rotationZ = rotation.value },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(id = R.drawable.ic_switch),
                                        contentDescription = null,
                                        tint = Color.White,
                                    )
                                }
                            },
                            headerCompose = {
                                InputArea(
                                    modifier = Modifier,
                                    token = fromToken,
                                    text = inputText,
                                    title = stringResource(id = R.string.swap_send),
                                    readOnly = false,
                                    autoFocus = autoFocus,
                                    onAutoFocusConsumed = onAutoFocusConsumed,
                                    selectClick = { onSelectToken(isReverse, if (isReverse) SelectTokenType.To else SelectTokenType.From) },
                                    onInputChanged = { inputText = it },
                                    onDeposit = onDeposit,
                                    displayBalanceOverride = if (from.isNativeSolAsset()) fromBalance else null,
                                    maxDecimalPlaces = fromMaxDecimalPlaces,
                                    onFocusChanged = { isSendFocused = it },
                                    onMax = {
                                        AnalyticsTracker.trackSpotSendAmountBalance()
                                        val balance = availableFromBalanceValue
                                        if (balance > BigDecimal.ZERO) {
                                            inputText = limitTradeInputDecimalPlaces(balance.stripTrailingZeros().toPlainString(), fromMaxDecimalPlaces)
                                        } else {
                                            inputText = ""
                                        }
                                    },
                                )
                            },
                            bottomCompose = {
                                Column {
                                    InputArea(
                                        modifier = Modifier,
                                        token = toToken,
                                        text = toToken?.toStringAmount(quoteResult?.outAmount ?: "0") ?: "",
                                        title = stringResource(id = R.string.swap_receive),
                                        readOnly = true,
                                        selectClick = { onSelectToken(isReverse, if (isReverse) SelectTokenType.From else SelectTokenType.To) },
                                        onDeposit = null,
                                    )
                                    if (!showRecommendedCards) {
                                        Spacer(modifier = Modifier.height(10.dp))
                                        QuoteInfoBox(
                                            availableHeight = availableHeight,
                                            quoteError = quoteError,
                                            quoteResult = quoteResult,
                                            fromToken = fromToken,
                                            toToken = toToken,
                                            isLoading = isLoading,
                                            inputText = inputText,
                                            isNativeSolBalanceError = isNativeSolBalanceError,
                                            quoteMin = quoteMin,
                                            quoteMax = quoteMax,
                                            onInputTextChange = {
                                                inputText = limitTradeInputDecimalPlaces(it, fromMaxDecimalPlaces)
                                            },
                                            onInvalidFlagChange = { invalidFlag = !invalidFlag },
                                            onSwitchToLimitOrder = onSwitchToLimitOrder,
                                        )
                                    }
                                }

                            },
                            margin = 6.dp,
                        )
                    }
                    if (showRecommendedCards) {
                        swapRecommendedMarketCardItems(
                            state = recommendedMarketState,
                            priceChangePeriod = priceChangePeriod,
                            quoteColorReversed = quoteColorReversed,
                            onMarketClick = onRecommendedMarketClick,
                        )
                    }
                }
                if (!showRecommendedCards) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp)
                    ) {
                        ReviewButton(
                            inputText = inputText,
                            fromBalance = availableFromBalance,
                            fromToken = fromToken!!,
                            quoteResult = quoteResult,
                            quoteError = quoteError,
                            isNativeSolBalanceError = isNativeSolBalanceError,
                            isLoading = isLoading,
                            reviewing = reviewing,
                            isButtonEnabled = isButtonEnabled,
                            onButtonEnabledChange = { isButtonEnabled = it },
                            onReview = { onReview(it, fromToken!!, toToken!!, inputText) },
                            keyboardController = keyboardController,
                            focusManager = focusManager,
                            scope = scope
                        )
                    }
                }
            }
        }, floating = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MixinAppTheme.colors.backgroundWindow)
                    .padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val balance = availableFromBalanceValue

                InputAction("25%", showBorder = true) {
                    AnalyticsTracker.trackSpotSendAmountPercent("25%")
                    if (balance > BigDecimal.ZERO) {
                        inputText = limitTradeInputDecimalPlaces((balance * BigDecimal("0.25")).stripTrailingZeros().toPlainString(), fromMaxDecimalPlaces)
                    } else {
                        inputText = ""
                    }
                }
                InputAction("50%", showBorder = true) {
                    AnalyticsTracker.trackSpotSendAmountPercent("50%")
                    if (balance > BigDecimal.ZERO) {
                        inputText = limitTradeInputDecimalPlaces((balance * BigDecimal("0.5")).stripTrailingZeros().toPlainString(), fromMaxDecimalPlaces)
                    } else {
                        inputText = ""
                    }
                }
                InputAction(stringResource(R.string.Max), showBorder = true) {
                    AnalyticsTracker.trackSpotSendAmountPercent("max")
                    if (balance > BigDecimal.ZERO) {
                        inputText = limitTradeInputDecimalPlaces(balance.stripTrailingZeros().toPlainString(), fromMaxDecimalPlaces)
                    } else {
                        inputText = ""
                    }
                }
                InputAction(stringResource(R.string.Done), showBorder = false) {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                }
            }
        })
    } ?: run {
        Loading()
    }
}

internal fun shouldShowSwapRecommendedMarketCards(
    hasRecommendedCards: Boolean,
    inMixin: Boolean,
    inputText: String,
    isSendFocused: Boolean,
    isKeyboardVisible: Boolean,
): Boolean = inMixin && hasRecommendedCards && inputText.isBlank() && !isSendFocused && !isKeyboardVisible

internal fun isNativeSolSwapBalanceError(
    inputText: String,
    balance: BigDecimal,
    isNativeSol: Boolean,
): Boolean {
    if (!isNativeSol) return false
    val amount = inputText.toBigDecimalOrNull() ?: return false
    if (amount <= BigDecimal.ZERO || amount > balance) return false
    val remaining = balance.subtract(amount)
    return remaining > BigDecimal.ZERO && remaining < SOLANA_RENT_EXEMPTION
}

internal fun shouldResetSwapSendFocusState(
    inputText: String,
    isKeyboardVisible: Boolean,
): Boolean = inputText.isBlank() && !isKeyboardVisible

@Composable
fun ReviewButton(
    inputText: String,
    fromBalance: String?,
    fromToken: SwapToken,
    quoteResult: QuoteResult?,
    quoteError: Throwable?,
    isNativeSolBalanceError: Boolean,
    isLoading: Boolean,
    reviewing: Boolean,
    isButtonEnabled: Boolean,
    onButtonEnabledChange: (Boolean) -> Unit,
    onReview: (QuoteResult) -> Unit,
    keyboardController: SoftwareKeyboardController?,
    focusManager: FocusManager,
    scope: CoroutineScope
) {
    val checkBalance = checkBalance(inputText, fromBalance)
    val isBusy = isLoading || reviewing
    val hasError = quoteError != null
    val canReview = quoteResult != null && !hasError && !isBusy && checkBalance == true && !isNativeSolBalanceError
    Button(
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .height(48.dp),
        onClick = {
            if (isButtonEnabled) {
                onButtonEnabledChange(false)
                quoteResult?.let { onReview(it) }
                keyboardController?.hide()
                focusManager.clearFocus()
                scope.launch {
                    delay(1000)
                    onButtonEnabledChange(true)
                }
            }
        },
        enabled = canReview,
        colors = ButtonDefaults.outlinedButtonColors(
            backgroundColor = if (canReview) {
                MixinAppTheme.colors.accent
            } else {
                MixinAppTheme.colors.backgroundGrayLight
            },
        ),
        shape = RoundedCornerShape(32.dp),
        elevation = ButtonDefaults.elevation(
            pressedElevation = 0.dp,
            defaultElevation = 0.dp,
            hoveredElevation = 0.dp,
            focusedElevation = 0.dp,
        ),
    ) {
        if (isBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = if (canReview) {
                    Color.White
                } else {
                    MixinAppTheme.colors.textAssist
                },
            )
        } else {
            Text(
                text = if (checkBalance == false) {
                    "${fromToken.symbol} ${stringResource(R.string.insufficient_balance)}"
                } else {
                    stringResource(R.string.Review_Order)
                },
                color = if (!canReview) {
                    MixinAppTheme.colors.textAssist
                } else {
                    Color.White
                },
            )
        }
    }
}

private fun isInputGreaterThanQuoteMax(inputText: String, quoteMax: String?): Boolean {
    val inputAmount = inputText.toBigDecimalOrNull() ?: return false
    val maxAmount = quoteMax?.toBigDecimalOrNull() ?: return false
    return inputAmount > maxAmount
}

private fun buildSwapDisplayedErrorInfo(
    context: Context,
    quoteError: Throwable?,
    quoteMax: String?,
    inputText: String,
): String? {
    if (quoteError == null) return null
    return when (quoteError) {
        is TradeQuoteMixinErrorException -> {
            when (quoteError.code) {
                ErrorHandler.INVALID_QUOTE_AMOUNT -> {
                    if (isInputGreaterThanQuoteMax(inputText, quoteMax)) {
                        context.getString(R.string.error_invalid_quote_amount_detailed, quoteMax)
                    } else {
                        context.getString(R.string.error_invalid_quote_amount)
                    }
                }
                ErrorHandler.NO_AVAILABLE_QUOTE -> {
                    context.getString(R.string.error_no_quote_detailed)
                }
                ErrorHandler.INVALID_SWAP -> {
                    context.getString(R.string.error_trading_pair_not_supported_detailed)
                }
                else -> context.getMixinErrorStringByCode(quoteError.code, quoteError.description)
            }
        }
        else -> ErrorHandler.getErrorMessage(quoteError)
    }
}

@Composable
fun QuoteInfoBox(
    availableHeight: Dp?,
    quoteError: Throwable?,
    quoteResult: QuoteResult?,
    fromToken: SwapToken?,
    toToken: SwapToken?,
    isLoading: Boolean,
    inputText: String,
    isNativeSolBalanceError: Boolean,
    quoteMin: String?,
    quoteMax: String?,
    onInputTextChange: (String) -> Unit,
    onInvalidFlagChange: () -> Unit,
    onSwitchToLimitOrder: (String, SwapToken, SwapToken) -> Unit,
) {
    val context = LocalContext.current
    val displayedErrorInfo = remember(quoteError, quoteMax, inputText, isNativeSolBalanceError) {
        if (isNativeSolBalanceError) {
            context.getString(
                R.string.send_sol_for_rent,
                SOLANA_RENT_EXEMPTION.stripTrailingZeros().toPlainString(),
            )
        } else {
            buildSwapDisplayedErrorInfo(context, quoteError, quoteMax, inputText)
        }
    }
    Box(
        modifier = if (availableHeight == null) Modifier.heightIn(48.dp) else Modifier
    ) {
        if (displayedErrorInfo.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .padding(horizontal = 16.dp)
                    .alpha(if (quoteResult == null) 0f else 1f),
            ) {
                quoteResult?.let { quote ->
                    val rate = quote.rate(fromToken, toToken)
                    if (rate != BigDecimal.ZERO) {
                        PriceInfo(
                            fromToken = fromToken!!,
                            toToken = toToken,
                            isLoading = isLoading,
                            exchangeRate = rate,
                            onPriceExpired = {
                                onInvalidFlagChange()
                            }
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .padding(horizontal = 16.dp)
                    .alpha(if (displayedErrorInfo.isBlank()) 0f else 1f)
            ) {
                Text(
                    text = displayedErrorInfo,
                    modifier = Modifier.clickable {
                        if (quoteMax != null || quoteMin != null) {
                            if (quoteMax != null && runCatching { BigDecimal(inputText) }.getOrDefault(BigDecimal.ZERO) > runCatching { BigDecimal(quoteMax) }.getOrDefault(BigDecimal.ZERO)) {
                                onInputTextChange(quoteMax)
                            } else if (quoteMin != null) {
                                onInputTextChange(quoteMin)
                            }
                        }
                    },
                    style = TextStyle(
                        fontSize = 14.sp,
                        color = MixinAppTheme.colors.tipError,
                    ),
                )
                val mixinError: TradeQuoteMixinErrorException? = quoteError as? TradeQuoteMixinErrorException
                val canSwitchToLimitOrder: Boolean = if (isNativeSolBalanceError || mixinError == null) {
                    false
                } else if (mixinError.code == ErrorHandler.INVALID_QUOTE_AMOUNT) {
                    isInputGreaterThanQuoteMax(inputText, mixinError.max)
                } else {
                    mixinError.code in setOf(
                        ErrorHandler.INVALID_SWAP,
                        ErrorHandler.NO_AVAILABLE_QUOTE,
                    )
                }
                if (canSwitchToLimitOrder) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.trade_switch_to_limit_order),
                            modifier = Modifier.clickable {
                                val from: SwapToken = fromToken ?: return@clickable
                                val to: SwapToken = toToken ?: return@clickable
                                onSwitchToLimitOrder(inputText, from, to)
                            },
                            style = TextStyle(
                                fontSize = 14.sp,
                                color = MixinAppTheme.colors.accent,
                            ),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            painter = painterResource(id = R.drawable.ic_blue_arrow),
                            contentDescription = null,
                            tint = MixinAppTheme.colors.accent,
                        )
                    }
                }
            }
        }
    }
}
