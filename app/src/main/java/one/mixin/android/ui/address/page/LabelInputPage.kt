package one.mixin.android.ui.address.page

import one.mixin.android.ui.home.web3.components.PageScaffold
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.Constants.ChainId.RIPPLE_CHAIN_ID
import one.mixin.android.R
import one.mixin.android.compose.CoilImage
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.extension.openUrl
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.vo.safe.TokenItem

@Composable
fun LabelInputPage(
    token: TokenItem?,
    web3Token: Web3TokenItem?,
    networkName: String,
    networkIconUrl: String?,
    address: String,
    memo: String?,
    contentText: String = "",
    onComplete: (String) -> Unit,
    pop: () -> Unit,
    onScan: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val labelState = rememberTextFieldState(initialText = contentText)
    SideEffect(contentText) {
        if (labelState.text.toString() != contentText) {
            labelState.setTextAndPlaceCursorAtEnd(contentText)
        }
    }
    val label = labelState.text.toString()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        awaitFrame()
        focusRequester.requestFocus()
    }

    PageScaffold(
        title = stringResource(R.string.Label),
        verticalScrollable = false,
        pop = pop,
        actions = {
            IconButton(onClick = {
                context.openUrl(
                    Constants.HelpLink.CUSTOMER_SERVICE,
                    source = AnalyticsTracker.CustomerServiceSource.ADDRESS_BOOK_ADD_LABEL,
                )
            }) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_support),
                    contentDescription = null,
                    tint = MixinAppTheme.colors.icon,
                )
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp)
        ) {
            Column(modifier = Modifier.imePadding()) {
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .cardBackground(
                            Color.Transparent,
                            MixinAppTheme.colors.borderColor,
                            cornerRadius = 8.dp
                        ),
                ) {
                    BasicTextField(
                        state = labelState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .focusRequester(focusRequester),
                        cursorBrush = SolidColor(MixinAppTheme.colors.textBlue),
                        textStyle = TextStyle(
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MixinAppTheme.colors.textPrimary,
                            textAlign = TextAlign.Start
                        ),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text, imeAction = ImeAction.Done
                        ),
                        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 3),
                        decorator = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                            ) {
                                if (label.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.withdrawal_label_placeholder),
                                        color = MixinAppTheme.colors.textAssist,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )

                    if (label.isNotBlank()) {
                        IconButton(
                            onClick = {
                                labelState.clearText()
                            }, modifier = Modifier.align(Alignment.BottomEnd)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_addr_remove),
                                contentDescription = null,
                                tint = MixinAppTheme.colors.iconGray
                            )
                        }
                    } else {
                        Row(modifier = Modifier.align(Alignment.BottomEnd)) {
                            IconButton(
                                onClick = {
                                    coroutineScope.launch {
                                        clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.let {
                                            labelState.setTextAndPlaceCursorAtEnd(it)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_paste),
                                    contentDescription = null,
                                    tint = MixinAppTheme.colors.iconGray
                                )
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            IconButton(
                                onClick = {
                                    onScan?.invoke()
                                }
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_scan),
                                    contentDescription = null,
                                    tint = MixinAppTheme.colors.iconGray
                                )
                            }
                        }
                    }
                }
                AddressInfoRows(
                    networkName = networkName,
                    networkIconUrl = networkIconUrl,
                    address = address,
                    memoTitle = if (token?.assetId == RIPPLE_CHAIN_ID) R.string.Tag else R.string.Memo,
                    memo = memo,
                )

                Spacer(modifier = Modifier.weight(1f))

                Button(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    onClick = {
                        onComplete.invoke(label)
                    },
                    enabled = label.isBlank().not(),
                    colors = ButtonDefaults.outlinedButtonColors(
                        backgroundColor = if (label.isNullOrBlank()
                                .not()
                        ) MixinAppTheme.colors.accent else MixinAppTheme.colors.backgroundGrayLight,
                    ),
                    shape = RoundedCornerShape(32.dp),
                    elevation = ButtonDefaults.elevation(
                        pressedElevation = 0.dp,
                        defaultElevation = 0.dp,
                        hoveredElevation = 0.dp,
                        focusedElevation = 0.dp,
                    ),
                ) {
                    Text(
                        text = stringResource(R.string.Preview),
                        fontSize = 16.sp,
                        color = if (label.isNullOrBlank()) MixinAppTheme.colors.textAssist else Color.White,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

        }
    }
}

@Composable
internal fun AddressInfoRows(
    networkName: String,
    networkIconUrl: String?,
    address: String,
    memoTitle: Int,
    memo: String?,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.network), color = MixinAppTheme.colors.textAssist, fontSize = 14.sp, lineHeight = 17.sp)
            Spacer(modifier = Modifier.weight(1f))
            CoilImage(networkIconUrl, R.drawable.ic_avatar_place_holder, Modifier.size(18.dp).clip(CircleShape))
            Spacer(modifier = Modifier.width(4.dp))
            Text(networkName, color = MixinAppTheme.colors.textMinor, fontSize = 14.sp, lineHeight = 17.sp)
        }
        Row(verticalAlignment = Alignment.Top) {
            Text(stringResource(R.string.Address), color = MixinAppTheme.colors.textAssist, fontSize = 14.sp, lineHeight = 17.sp)
            Spacer(modifier = Modifier.width(68.dp))
            Text(address, modifier = Modifier.weight(1f), color = MixinAppTheme.colors.textMinor, fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.End)
        }
        if (memo.isNullOrBlank().not()) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(memoTitle),
                    color = MixinAppTheme.colors.textAssist,
                    fontSize = 14.sp, lineHeight = 17.sp
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(memo, modifier = Modifier.weight(1f), color = MixinAppTheme.colors.textMinor, fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.End)
            }
        }
    }
}
