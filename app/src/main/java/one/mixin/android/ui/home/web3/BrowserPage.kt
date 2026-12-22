@file:Suppress("DEPRECATION")

package one.mixin.android.ui.home.web3

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import one.mixin.android.R
import one.mixin.android.api.response.web3.ParsedTx
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.extension.composeDp
import one.mixin.android.extension.notNullWithElse
import one.mixin.android.extension.toast
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.TipGas
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.ui.home.web3.components.ActionBottom
import one.mixin.android.ui.home.web3.components.MessagePreview
import one.mixin.android.ui.home.web3.components.ParsedTxPreview
import one.mixin.android.ui.home.web3.components.TokenTransactionPreview
import one.mixin.android.ui.home.web3.components.TransactionPreview
import one.mixin.android.ui.home.web3.components.Warning
import one.mixin.android.ui.tip.wc.WalletConnectBottomSheetDialogFragment
import one.mixin.android.ui.tip.wc.compose.ItemContent
import one.mixin.android.ui.tip.wc.compose.ItemWalletContent
import one.mixin.android.ui.tip.wc.sessionrequest.FeeInfo
import one.mixin.android.ui.tip.wc.sessionrequest.SessionRequestViewModel
import one.mixin.android.ui.wallet.components.WalletLabel
import one.mixin.android.util.ErrorHandler
import one.mixin.android.vo.User
import one.mixin.android.vo.priceUSD
import one.mixin.android.vo.safe.Token
import one.mixin.android.web3.js.JsSignMessage
import one.mixin.android.web3.js.SolanaTxSource
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.widget.components.MixinButton
import org.web3j.utils.Convert
import org.web3j.utils.Numeric
import java.math.BigDecimal

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserPage(
    account: String,
    chain: Chain,
    amount: String?,
    token: Web3TokenItem?,
    feeAmount: String?,
    feeToken: Web3TokenItem?,
    toAddress: String?,
    toUser: User?,
    type: Int,
    step: WalletConnectBottomSheetDialogFragment.Step,
    isCancel: Boolean,
    isSpeedUp: Boolean,
    tipGas: TipGas?,
    solanaFee: BigDecimal?,
    utxoFee: BigDecimal?,
    parsedTx: ParsedTx?,
    solanaTxSource: SolanaTxSource,
    asset: Token?,
    transaction: WCEthereumTransaction?,
    data: String?,
    url: String?,
    title: String?,
    errorInfo: String?,
    insufficientGas: Boolean,
    isFeeWaived: Boolean,
    onFreeClick: () -> Unit,
    showPin: () -> Unit,
    onPreviewMessage: (String) -> Unit,
    onDismissRequest: () -> Unit,
    onRejectAction: () -> Unit,
) {
    val viewModel = hiltViewModel<SessionRequestViewModel>()
    val context = LocalContext.current
    val commonWallet = stringResource(R.string.Common_Wallet)
    val showWarning = parsedTx?.code == ErrorHandler.SIMULATE_TRANSACTION_FAILED
    var walletName by remember { mutableStateOf<String?>(null) }
    var addressDisplayInfo by remember { mutableStateOf<Triple<String?, Int, Boolean?>?>(null) }
    var walletDisplayInfo by remember { mutableStateOf<Triple<String?, Int, Boolean?>?>(null) }

    LaunchedEffect(Unit) {
        val wallet = viewModel.findWalletById(Web3Signer.currentWalletId)
        walletName = wallet?.name.takeIf { !it.isNullOrEmpty() } ?: commonWallet
    }

    LaunchedEffect(toAddress, token?.chainId) {
        if (toAddress != null) {
            try {
                addressDisplayInfo = viewModel.checkAddressAndGetDisplayName(toAddress, token?.chainId)
            } catch (e: Exception) {
                addressDisplayInfo = null
            }
        }
    }

    LaunchedEffect(account) {
        try {
            walletDisplayInfo = viewModel.checkAddressAndGetDisplayName(account,null)
        } catch (e: Exception) {
            walletDisplayInfo = null
        }
    }

    MixinAppTheme {
        Column(
            modifier =
                Modifier
                    .clip(shape = RoundedCornerShape(topStart = 8.composeDp, topEnd = 8.composeDp))
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .background(MixinAppTheme.colors.background)
                    ,
        ) {
            WalletLabel(
                walletName = walletName,
                isWeb3 = true
            )
            Column(
                modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .weight(weight = 1f, fill = true),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(modifier = Modifier.height(32.dp))
                when (step) {
                    WalletConnectBottomSheetDialogFragment.Step.Loading -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(70.dp),
                            color = MixinAppTheme.colors.accent,
                        )
                    }
                    WalletConnectBottomSheetDialogFragment.Step.Sending -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(70.dp),
                            color = MixinAppTheme.colors.accent,
                        )
                    }

                    WalletConnectBottomSheetDialogFragment.Step.Error -> {
                        Icon(
                            modifier = Modifier.size(70.dp),
                            painter = painterResource(id = R.drawable.ic_transfer_status_failed),
                            contentDescription = null,
                            tint = Color.Unspecified,
                        )
                    }

                    WalletConnectBottomSheetDialogFragment.Step.Done -> {
                        Icon(
                            modifier = Modifier.size(70.dp),
                            painter = painterResource(id = R.drawable.ic_transfer_status_success),
                            contentDescription = null,
                            tint = Color.Unspecified,
                        )
                    }

                    else -> {
                        Icon(
                            modifier = Modifier.size(70.dp),
                            painter =
                                painterResource(
                                    id = if (isCancel) R.drawable.ic_web3_cancel else if (isSpeedUp) R.drawable.ic_web3_speed_up else if (token != null) R.drawable.ic_web3_transaction else R.drawable.ic_no_dapp,
                                ),
                            contentDescription = null,
                            tint = Color.Unspecified,
                        )
                    }
                }

                Box(modifier = Modifier.height(16.dp))

                Text(
                    text =
                        stringResource(
                            id =
                                if (JsSignMessage.isSignMessage(type)) {
                                    when (step) {
                                        WalletConnectBottomSheetDialogFragment.Step.Loading -> R.string.web3_message_request
                                        WalletConnectBottomSheetDialogFragment.Step.Done -> R.string.web3_sending_success
                                        WalletConnectBottomSheetDialogFragment.Step.Error -> if (insufficientGas) R.string.insufficient_balance else if (tipGas == null) R.string.Data_error else R.string.web3_signing_failed
                                        WalletConnectBottomSheetDialogFragment.Step.Sending -> R.string.Sending
                                        else -> R.string.web3_message_request
                                    }
                                } else {
                                    when (step) {
                                        WalletConnectBottomSheetDialogFragment.Step.Loading -> if (isCancel) R.string.Cancel_Transaction else if (isSpeedUp) R.string.Speed_Up_Transaction else R.string.web3_signing_confirmation
                                        WalletConnectBottomSheetDialogFragment.Step.Done -> R.string.web3_sending_success
                                        WalletConnectBottomSheetDialogFragment.Step.Error -> if (insufficientGas) R.string.insufficient_balance else if (tipGas == null) R.string.Data_error else R.string.web3_signing_failed
                                        WalletConnectBottomSheetDialogFragment.Step.Sending -> R.string.Sending
                                        else -> if (isCancel) R.string.Cancel_Transaction else if (isSpeedUp) R.string.Speed_Up_Transaction else R.string.web3_signing_confirmation
                                    }
                                },
                        ),
                    style =
                        TextStyle(
                            color = MixinAppTheme.colors.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.W600,
                        ),
                )
                Box(modifier = Modifier.height(8.dp))
                val clipboardManager = LocalClipboardManager.current
                val haptics = LocalHapticFeedback.current
                Text(
                    modifier =
                    Modifier
                        .padding(horizontal = 24.dp)
                        .combinedClickable(
                            indication = null,
                            interactionSource = remember { MutableInteractionSource() },
                            enabled = !errorInfo.isNullOrBlank(),
                            onClick = {},
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                clipboardManager.setText(AnnotatedString(errorInfo ?: "Nothing"))
                                toast(R.string.copied_to_clipboard)
                            },
                            onLongClickLabel = stringResource(id = R.string.copied_to_clipboard)
                        ),
                    text =
                        errorInfo ?: stringResource(
                            id =
                                if (step == WalletConnectBottomSheetDialogFragment.Step.Done) {
                                    if (type == JsSignMessage.TYPE_TRANSACTION) {
                                        R.string.web3_signing_transaction_success
                                    } else {
                                        R.string.web3_signing_message_success
                                    }
                                } else {
                                    if (isCancel) {
                                        R.string.web3_transaction_cancel_warning
                                    } else if (isSpeedUp) {
                                        R.string.web3_transaction_speed_up_warning
                                    } else {
                                        R.string.web3_ensure_trust
                                    }
                                },
                        ),
                    textAlign = TextAlign.Center,
                    style =
                        TextStyle(
                            color = if (errorInfo != null) MixinAppTheme.colors.tipError else MixinAppTheme.colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.W400,
                        ),
                    maxLines = 3,
                    minLines = 3,
                )
                Box(modifier = Modifier.height(10.dp))
                Box(
                    modifier =
                    Modifier
                        .height(10.dp)
                        .fillMaxWidth()
                        .background(MixinAppTheme.colors.backgroundWindow),
                )
                if (isCancel) {
                  // empty
                } else if (JsSignMessage.isSignMessage(type)) {
                    MessagePreview(content = data ?: "") {
                        onPreviewMessage.invoke(it)
                    }
                    Box(modifier = Modifier.height(10.dp))
                } else if (type == JsSignMessage.TYPE_TRON_TRANSACTION) {
                    if (parsedTx != null && parsedTx.code == null && parsedTx.hasChanges()) {
                        ParsedTxPreview(parsedTx = parsedTx, asset = asset)
                    } else {
                        MessagePreview(content = data ?: "") {
                            onPreviewMessage.invoke(it)
                        }
                    }
                    Box(modifier = Modifier.height(10.dp))
                } else if (type == JsSignMessage.TYPE_GASLESS_TRANSFER && token != null && amount != null) {
                    TokenTransactionPreview(amount = amount, token = token)
                    Box(modifier = Modifier.height(10.dp))
                } else if (chain == Chain.Solana) {
                    ParsedTxPreview(parsedTx = parsedTx, asset = asset, solanaTxSource = solanaTxSource)
                    Box(modifier = Modifier.height(10.dp))
                } else if (type == JsSignMessage.TYPE_TRANSACTION) {
                    ParsedTxPreview(parsedTx = parsedTx, asset = asset)
                    Box(modifier = Modifier.height(10.dp))
                } else if (token != null && amount != null) {
                    TokenTransactionPreview(amount = amount, token = token)
                    Box(modifier = Modifier.height(10.dp))
                } else {
                    TransactionPreview(
                        balance =
                            Convert.fromWei(
                                Numeric.decodeQuantity(transaction?.value ?: "0").toBigDecimal(),
                                Convert.Unit.ETHER,
                            ),
                        chain,
                        asset,
                    )
                    Box(modifier = Modifier.height(10.dp))
                }
                val customFeeValue = feeAmount?.toBigDecimalOrNull()
                val feePrice = feeToken?.priceUsd?.toBigDecimalOrNull() ?: asset.priceUSD()
                val fee = customFeeValue ?: tipGas?.displayValue(transaction?.maxFeePerGas) ?: solanaFee?.stripTrailingZeros()?: utxoFee?.stripTrailingZeros() ?: BigDecimal.ZERO
                val isFeeLoading = step != WalletConnectBottomSheetDialogFragment.Step.Error && when {
                    transaction != null -> tipGas == null
                    chain == Chain.Solana && type == JsSignMessage.TYPE_RAW_TRANSACTION -> solanaFee == null
                    else -> false
                }
                val isFeeReady = step != WalletConnectBottomSheetDialogFragment.Step.Error && !isFeeLoading
                if (fee == BigDecimal.ZERO) {
                    FeeInfo(
                        amount = "$fee",
                        fee = fee.multiply(feePrice),
                        isFree = isFeeWaived && isFeeReady,
                        isLoading = isFeeLoading,
                        onFreeClick = onFreeClick,
                    )
                } else {
                    FeeInfo(
                        amount = "$fee ${feeToken?.symbol ?: asset?.symbol ?: ""}",
                        fee = fee.multiply(feePrice),
                        gasPrice = tipGas?.displayGas(transaction?.maxFeePerGas)?.toPlainString(),
                        isFree = isFeeWaived && isFeeReady,
                        isLoading = isFeeLoading,
                        onFreeClick = onFreeClick,
                    )
                }
                if (url != null && title != null) {
                    Box(modifier = Modifier.height(20.dp))
                    ItemContent(title = stringResource(id = R.string.From).uppercase(), subTitle = title, footer = url)
                }
                if (toAddress != null) {
                    Box(modifier = Modifier.height(20.dp))
                    val displayInfo = addressDisplayInfo
                    if (toUser != null) {
                        ItemContent(
                            title = stringResource(id = R.string.Receivers).uppercase(),
                            subTitle = toAddress,
                            toUser = toUser,
                        )
                    } else if (displayInfo != null) {
                        val (displayName, index, isOwner) = displayInfo
                        when (index) {
                            1 -> {
                                // Privacy Wallet
                                ItemWalletContent(
                                    title = stringResource(id = R.string.Receivers).uppercase(),
                                )
                            }
                            2 -> {
                                // Safe Wallet - show name with icon
                                ItemWalletContent(
                                    walletId = "",
                                    title = stringResource(id = R.string.Receivers).uppercase(),
                                    walletName = displayName,
                                    iconRes = R.drawable.ic_wallet_safe,
                                    isWalletOwner = isOwner,
                                )
                            }
                            0 -> {
                                // Address label
                                ItemContent(
                                    title = stringResource(id = R.string.Receivers).uppercase(),
                                    subTitle = toAddress,
                                    label = displayName,
                                    isAddress = true,
                                )
                            }
                            else -> {
                                // Common wallet (3) or fee free wallet (4)
                                ItemContent(
                                    title = stringResource(id = R.string.Receivers).uppercase(),
                                    subTitle = toAddress,
                                    label = displayName,
                                    isAddress = false,
                                )
                            }
                        }
                    } else {
                        ItemContent(
                            title = stringResource(id = R.string.Receivers).uppercase(), 
                            subTitle = toAddress,
                        )
                    }
                }
                Box(modifier = Modifier.height(20.dp))
                walletDisplayInfo.notNullWithElse({ walletDisplayInfo ->
                    val (displayName, _, _) = walletDisplayInfo
                    ItemContent(title = stringResource(id = R.string.Wallet).uppercase(), subTitle = account, displayName)
                }, {
                    ItemContent(title = stringResource(id = R.string.Wallet).uppercase(), subTitle = account)
                })
                Box(modifier = Modifier.height(20.dp))
                ItemContent(title = stringResource(id = R.string.network).uppercase(), subTitle = token?.getChainDisplayName() ?: chain.name)
                Box(modifier = Modifier.height(20.dp))
            }
            Box(modifier = Modifier.fillMaxWidth()) {
                if (type != JsSignMessage.TYPE_GASLESS_TRANSFER &&
                    tipGas == null &&
                    data == null &&
                    step != WalletConnectBottomSheetDialogFragment.Step.Error
                ) {
                    Column(modifier = Modifier.align(Alignment.BottomCenter)) {
                        Box(modifier = Modifier.height(20.dp))
                        CircularProgressIndicator(
                            modifier =
                                Modifier
                                    .size(40.dp)
                                    .align(Alignment.CenterHorizontally),
                            color = MixinAppTheme.colors.accent,
                        )
                        Box(modifier = Modifier.height(20.dp))
                    }
                } else if (step == WalletConnectBottomSheetDialogFragment.Step.Loading || step == WalletConnectBottomSheetDialogFragment.Step.Sending) {
                    Column(modifier = Modifier.align(Alignment.BottomCenter)) {
                        Box(modifier = Modifier.height(80.dp))
                    }
                } else if (step == WalletConnectBottomSheetDialogFragment.Step.Done || step == WalletConnectBottomSheetDialogFragment.Step.Error) {
                    Row(
                        modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .background(MixinAppTheme.colors.background)
                            .padding(8.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        MixinButton(
                            onClick = onDismissRequest,
                            shape = RoundedCornerShape(30.dp),
                            contentPadding = PaddingValues(horizontal = 35.dp, vertical = 10.dp),
                        ) {
                            Text(fontSize = 16.sp, text = stringResource(id = if (step == WalletConnectBottomSheetDialogFragment.Step.Done) R.string.Done else R.string.Got_it), color = Color.White)
                        }
                    }
                } else {
                    ActionBottom(
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter),
                        cancelTitle = stringResource(R.string.Cancel),
                        confirmTitle = stringResource(id = R.string.Continue),
                        cancelAction = onRejectAction,
                        confirmAction = showPin,
                    )
                }

                if (showWarning) {
                    Warning(modifier = Modifier.align(Alignment.BottomCenter))
                }
            }
            Box(modifier = Modifier.height(32.dp))
        }
    }
}
