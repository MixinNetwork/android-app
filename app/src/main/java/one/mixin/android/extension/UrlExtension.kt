package one.mixin.android.extension

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.WebView
import androidx.fragment.app.FragmentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.crypto.Base64
import one.mixin.android.db.MixinDatabase
import one.mixin.android.db.PerpsDatabase
import one.mixin.android.db.TokenDao
import one.mixin.android.job.RefreshExternalSchemeJob.Companion.PREF_EXTERNAL_SCHEMES
import one.mixin.android.pay.externalTransferAssetIdMap
import one.mixin.android.session.Session
import one.mixin.android.ui.common.QrScanBottomSheetDialogFragment
import one.mixin.android.ui.common.share.ShareMessageBottomSheetDialogFragment
import one.mixin.android.ui.common.showUserBottom
import one.mixin.android.ui.conversation.ConversationActivity
import one.mixin.android.ui.conversation.link.LinkBottomSheetDialogFragment
import one.mixin.android.ui.device.ConfirmBottomFragment
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.ui.home.web3.trade.SwapActivity
import one.mixin.android.ui.home.web3.trade.TRADE_INPUT_MAX_DECIMAL_PLACES
import one.mixin.android.ui.home.web3.trade.TradeFragment.Companion.PREF_TRADE_SELECTED_TAB_PREFIX
import one.mixin.android.ui.home.web3.trade.TradeFragment.Companion.TAB_PERPETUAL
import one.mixin.android.ui.home.web3.trade.perps.PerpsActivity
import one.mixin.android.ui.nsh.NshActivity
import one.mixin.android.ui.setting.SettingActivity
import one.mixin.android.ui.setting.member.MixinMemberUpgradeBottomSheetDialogFragment
import one.mixin.android.ui.url.UrlInterpreterActivity
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.analytics.AnalyticsTracker.TradeSource
import one.mixin.android.util.analytics.AnalyticsTracker.TradeWallet
import one.mixin.android.vo.App
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.ShareCategory
import one.mixin.android.vo.User
import one.mixin.android.vo.generateConversationId
import one.mixin.android.vo.getShareCategory
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.widget.gallery.MimeType
import timber.log.Timber
import java.math.BigDecimal
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

fun String.openAsUrlOrWeb(
    context: Context,
    conversationId: String?,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
    app: App? = null,
    appCard: AppCardData? = null,
    saveName: Boolean = false,
) = openAsUrl(context, supportFragmentManager, scope, currentConversation = conversationId, app = app) {
    WebActivity.show(context, this, conversationId, app, appCard, saveName)
}

fun String.openAsUrlOrQrScan(
    context: Context,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
) = openAsUrl(context, supportFragmentManager, scope) {
    QrScanBottomSheetDialogFragment.newInstance(this)
        .showNow(supportFragmentManager, QrScanBottomSheetDialogFragment.TAG)
}

fun String.isMixinUrl(): Boolean {
    return if (startsWith(Constants.Scheme.HTTPS_PAY, true) ||
        startsWith(Constants.Scheme.PAY, true) ||
        startsWith(Constants.Scheme.USERS, true) ||
        startsWith(Constants.Scheme.HTTPS_USERS, true) ||
        startsWith(Constants.Scheme.HTTPS_INSCRIPTION, true) ||
        startsWith(Constants.Scheme.MIXIN_MARKET, true) ||
        startsWith(Constants.Scheme.HTTPS_MARKET, true) ||
        startsWith(Constants.Scheme.MIXIN_REFERRALS, true) ||
        startsWith(Constants.Scheme.HTTPS_REFERRALS, true) ||
        startsWith(Constants.Scheme.HTTPS_MEMBERSHIP, true) ||
        startsWith(Constants.Scheme.DEVICE, true) ||
        startsWith(Constants.Scheme.SEND, true) ||
        startsWith(Constants.Scheme.MIXIN_SEND, true) ||
        startsWith(Constants.Scheme.ADDRESS, true) ||
        startsWith(Constants.Scheme.APPS, true) ||
        startsWith(Constants.Scheme.SNAPSHOTS, true) ||
        startsWith(Constants.Scheme.CONVERSATIONS, true) ||
        startsWith(Constants.Scheme.TIP, true) ||
        startsWith(Constants.Scheme.BUY, true) ||
        startsWith(Constants.Scheme.MIXIN_BUY, true) ||
        startsWith(Constants.Scheme.MIXIN_PAY, true) ||
        startsWith(Constants.Scheme.HTTPS_SEND, true) ||
        startsWith(Constants.Scheme.HTTPS_MULTISIGS, true) ||
        startsWith(Constants.Scheme.MIXIN_MULTISIGS, true) ||
        startsWith(Constants.Scheme.HTTPS_SCHEME, true) ||
        startsWith(Constants.Scheme.MIXIN_SCHEME, true) ||
        startsWith(Constants.Scheme.HTTPS_MIXIN_WC, true) ||
        startsWith(Constants.Scheme.MIXIN_WC, true) ||
        startsWith(Constants.Scheme.WALLET_CONNECT_PREFIX, true) ||
        startsWith(Constants.Scheme.HTTPS_TIP_SIGN, true) ||
        startsWith(Constants.Scheme.MIXIN_TIP_SIGN, true) ||
        startsWith(Constants.Scheme.HTTPS_SWAP, true) ||
        startsWith(Constants.Scheme.MIXIN_SWAP, true) ||
        startsWith(Constants.Scheme.HTTPS_TRADE, true) ||
        startsWith(Constants.Scheme.HTTPS_BUY, true) ||
        startsWith(Constants.Scheme.MIXIN_TRADE, true) ||
        startsWith(Constants.Scheme.DEBUG, true)
    ) {
        true
    } else {
        val segments = Uri.parse(this).pathSegments
        if (startsWith(Constants.Scheme.HTTPS_CODES, true) ||
            startsWith(Constants.Scheme.HTTPS_USERS, true) ||
            startsWith(Constants.Scheme.HTTPS_APPS, true)
        ) {
            segments.size >= 2 && segments[1].isUUID()
        } else if (startsWith(Constants.Scheme.CODES, true) ||
            startsWith(Constants.Scheme.USERS, true) ||
            startsWith(Constants.Scheme.APPS, true)
        ) {
            segments.size >= 1 && segments[0].isUUID()
        } else if (startsWith(Constants.Scheme.TRANSFER, true)) {
            segments.size >= 1 && segments[0].isUUID()
        } else if (startsWith(Constants.Scheme.HTTPS_TRANSFER, true)) {
            segments.size >= 2 && segments[1].isUUID()
        } else {
            startsWith(Constants.Scheme.HTTPS_ADDRESS, true) || startsWith(Constants.Scheme.HTTPS_INSCRIPTION, true) || startsWith(Constants.Scheme.MIXIN_MARKET, true) || startsWith(Constants.Scheme.HTTPS_MARKET, true) || startsWith(Constants.Scheme.HTTPS_BUY, true) || startsWith(Constants.Scheme.MIXIN_BUY, true) || startsWith(Constants.Scheme.MIXIN_REFERRALS, true) || startsWith(Constants.Scheme.HTTPS_REFERRALS, true)
        }
    }
}

@SuppressLint("HardwareIds")
fun String.openAsUrl(
    context: Context,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
    currentConversation: String? = null,
    app: App? = null,
    host: String? = null,
    extraAction: () -> Unit,
) {
    if (startsWith(Constants.Scheme.SEND, true) || startsWith(Constants.Scheme.MIXIN_SEND, true) || startsWith(Constants.Scheme.HTTPS_SEND, true)) {
        val uri = Uri.parse(this)
        uri.handleSchemeSend(
            context,
            scope,
            supportFragmentManager,
            currentConversation,
            app,
            host,
            onError = { err ->
                Timber.e(IllegalStateException(err))
            },
        )
    } else if (startsWith(Constants.Scheme.DEBUG, true)) {
        SettingActivity.showDebug(context)
    } else if (startsWith(Constants.Scheme.INFO, true)) {
        val content = """
Brand: ${Build.BRAND} 
App Version: ${BuildConfig.VERSION_NAME}
App ID: ${BuildConfig.APPLICATION_ID}
Device ID: ${Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)} 
Model: ${Build.MODEL} 
ID: ${Build.ID} 
SDK: ${Build.VERSION.SDK_INT}  
Incremental: ${Build.VERSION.INCREMENTAL} 
Version Code: ${Build.VERSION.RELEASE}
User ID: ${Session.getAccountId()}
Is Anonymous: ${Session.isAnonymous()}
Has Phone: ${Session.hasPhone()}
Phone Verified At: ${Session.getAccount()?.phoneVerifiedAt}
Salt Exported: ${Session.saltExported()}
Has Safe: ${Session.hasSafe()}
Google Available: ${context.isGooglePlayServicesAvailable()}
User-agent: ${WebView(context).settings.userAgentString}
Solana Address: ${Web3Signer.solanaAddress}
EVM Address: ${Web3Signer.address}
BTC Address: ${Web3Signer.btcAddress}
"""
        context.alert(content).setPositiveButton(android.R.string.copy) { dialog, _ ->
            context.getClipboardManager().setPrimaryClip(
                ClipData.newPlainText(
                    null,
                    content,
                ),
            )
            toast(R.string.copied_to_clipboard)
            dialog.dismiss()
        }.show()
    } else if (startsWith(Constants.Scheme.DEVICE, true)) {
        ConfirmBottomFragment.show(MixinApplication.appContext, supportFragmentManager, this)
    } else if (isUserScheme() || isAppScheme()) {
        checkUserOrApp(context, supportFragmentManager, scope)
    } else if (isTradeScheme()) {
        checkTradeUrl(context, supportFragmentManager, scope)
    } else if (isMembershipScheme()) {
        MixinMemberUpgradeBottomSheetDialogFragment.newInstance(Session.getAccount()?.membership?.plan).showNow(supportFragmentManager,
            MixinMemberUpgradeBottomSheetDialogFragment.TAG)
    } else if (isConversationScheme()) {
        checkConversation(context, scope) {
            if (isMixinUrl() || isExternalScheme(context) || isExternalTransferUrl() || isLightningUrl()) {
                LinkBottomSheetDialogFragment.newInstance(this)
                    .showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
            } else {
                extraAction()
            }
        }
    } else {
        if (isMixinUrl() || isExternalScheme(context) || isExternalTransferUrl()) {
            LinkBottomSheetDialogFragment.newInstance(this)
                .showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
        } else {
            extraAction()
        }
    }
}

fun String.isExternalScheme(context: Context): Boolean {
    val externalSchemes = context.defaultSharedPreferences.getStringSet(PREF_EXTERNAL_SCHEMES, emptySet())
    return !externalSchemes.isNullOrEmpty() && this.matchResourcePattern(externalSchemes)
}

fun Uri.checkUserOrApp(
    context: Context,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
) = this.toString().checkUserOrApp(context, supportFragmentManager, scope)

fun String.checkUserOrApp(
    context: Context,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
) {
    val isAppScheme = isAppScheme()
    val ctx = MixinApplication.appContext
    val uri = Uri.parse(this)
    val segments = uri.pathSegments
    if (segments.isEmpty()) return

    val userId =
        if (segments.size >= 2) {
            segments[1]
        } else {
            segments[0]
        }
    if (!userId.isUUID()) {
        toast(getUserOrAppNotFoundTip(isAppScheme))
        return
    }

    val identityNumber = Session.getAccount()?.identityNumber
    if (identityNumber.isNullOrBlank()) {
        val bottomSheet = LinkBottomSheetDialogFragment.newInstance(uri.toString())
        bottomSheet.showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
        return
    }
    val db = MixinDatabase.getDatabase(ctx, identityNumber)
    val userDao = db.userDao()
    val appDao = db.appDao()
    scope.launch {
        val isOpenApp = uri.shouldOpenAppHome()
        if (isOpenApp) {
            val localApp = appDao.findAppById(userId)
            if (localApp != null) {
                openSchemeApp(context, uri, localApp)
                return@launch
            }
        }
        val user = userDao.suspendFindUserById(userId)
        if (user == null) {
            val bottomSheet = LinkBottomSheetDialogFragment.newInstance(uri.toString())
            bottomSheet.showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
        } else {
            if (isOpenApp && user.appId != null) {
                val app = appDao.findAppById(user.appId!!)
                if (app != null) {
                    openSchemeApp(context, uri, app)
                    return@launch
                }
            }
            showUserBottom(supportFragmentManager, user, botEntrySource = AnalyticsTracker.BotSource.SCHEME)
        }
    }
}

internal fun Uri.shouldOpenAppHome(): Boolean =
    (toString().isAppScheme() && !getQueryParameter("page").isNullOrBlank()) ||
        ((toString().isAppScheme() || toString().isUserScheme()) && getQueryParameter("action") == "open")

internal fun App.homeUriWithSchemeParameters(uri: Uri): String =
    runCatching {
        homeUri.appendQueryParamsFromOtherUri(uri)
    }.getOrDefault(homeUri)

private fun openSchemeApp(
    context: Context,
    uri: Uri,
    app: App,
) {
    AnalyticsTracker.trackOpenBotHomePage(AnalyticsTracker.BotSource.SCHEME, app.appNumber)
    WebActivity.show(context, app.homeUriWithSchemeParameters(uri), null, app)
    if (context is UrlInterpreterActivity) {
        context.finish()
    }
}

fun String.checkConversation(
    context: Context,
    scope: CoroutineScope,
    elseAction: () -> Unit,
) {
    val uri = Uri.parse(this)
    val segments = uri.pathSegments
    if (segments.isEmpty()) return
    scope.launch {
        val identityNumber = Session.getAccount()?.identityNumber ?: run {
            elseAction.invoke()
            return@launch
        }
        val db = MixinDatabase.getDatabase(context, identityNumber)
        val conversationDao = db.conversationDao()
        val conversationId = segments[0]
        if (!conversationId.isNullOrBlank() && conversationId.isUUID()) { // Judge in advance before displaying the interface
            val startParam = uri.getQueryParameter("start")
            if (startParam != null && !startParam.isValidStartParam()) {
                elseAction.invoke()
                return@launch
            }
            val conversation = conversationDao.getConversationByIdSuspend(conversationId)
            if (conversation != null) {
                ConversationActivity.show(context, conversation.conversationId, startParam = startParam)
                return@launch
            }
        }
        elseAction.invoke()
    }
}

fun String.isValidStartParam(): Boolean {
    return this.length <= 64
}

fun String.isExternalTransferUrl() = externalTransferAssetIdMap.keys.any { startsWith("$it:", ignoreCase = true) }

fun String.isLightningUrl() = startsWith("lnbc", true)  || startsWith("lnurl", true) || startsWith("lightning:", true)

private fun String.isUserScheme() =
    startsWith(Constants.Scheme.USERS, true) ||
        startsWith(Constants.Scheme.HTTPS_USERS, true)

private fun String.isMembershipScheme() =
    startsWith(Constants.Scheme.HTTPS_MEMBERSHIP, true)

private fun String.isInscriptionScheme() = startsWith(Constants.Scheme.HTTPS_INSCRIPTION, true)

private fun String.isConversationScheme() =
    startsWith(Constants.Scheme.CONVERSATIONS, true)

private fun String.isAppScheme() =
    startsWith(Constants.Scheme.APPS, true) ||
        startsWith(Constants.Scheme.HTTPS_APPS, true)

fun String.isTradeScheme() =
    startsWith(Constants.Scheme.HTTPS_SWAP, true) ||
        startsWith(Constants.Scheme.MIXIN_SWAP, true) ||
        startsWith(Constants.Scheme.HTTPS_TRADE, true) ||
        startsWith(Constants.Scheme.MIXIN_TRADE, true)

fun String.checkTradeUrl(
    context: Context,
    supportFragmentManager: FragmentManager,
    scope: CoroutineScope,
    from: Int = LinkBottomSheetDialogFragment.FROM_INTERNAL,
) {
    scope.launch {
        if (openLocalMixinTradeAction(context)) return@launch

        LinkBottomSheetDialogFragment.newInstance(this@checkTradeUrl, from)
            .showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
    }
}

internal data class PerpsTradeAction(
    val marketId: String?,
    val leaderPositionId: String?,
    val openPosition: PerpsOpenPositionAction? = null,
    val addMargin: PerpsAddMarginAction? = null,
)

internal data class PerpsAddMarginAction(val margin: String?)

internal data class PerpsOpenPositionAction(
    val isLong: Boolean?,
    val leverage: Int?,
    val margin: String?,
    val orderId: String? = null,
)

internal data class SpotTradeAction(
    val input: String?,
    val output: String?,
    val amount: String?,
    val referral: String?,
    val openLimit: Boolean,
)

internal fun String.isPerpsProTradeUrl(): Boolean {
    if (!startsWith(Constants.Scheme.HTTPS_TRADE, true) && !startsWith(Constants.Scheme.MIXIN_TRADE, true)) {
        return false
    }
    val query = runCatching { URI(this).rawQuery }.getOrNull() ?: return false
    return query.queryParameter("type").equals("perps-pro", true)
}

internal fun String.toPerpsProMarketId(): String? {
    if (!isPerpsProTradeUrl()) return null
    val query = runCatching { URI(this).rawQuery }.getOrNull() ?: return null
    return query.queryParameter("market")?.takeIf { it.isUUID() }
}

internal fun String.toPerpsTradeAction(): PerpsTradeAction? {
    if (!startsWith(Constants.Scheme.HTTPS_TRADE, true) && !startsWith(Constants.Scheme.MIXIN_TRADE, true)) {
        return null
    }

    val query = runCatching { URI(this).rawQuery }.getOrNull() ?: return null
    val type = query.queryParameter("type") ?: return null
    if (!type.equals("perps", true) && !type.equals("perpetual", true)) {
        return null
    }

    val hasLeaderPositionId = query.hasQueryParameter("leader_position")
    val leaderPositionId = query.queryParameter("leader_position")
    if (hasLeaderPositionId && (leaderPositionId == null || !leaderPositionId.isUUID())) return null
    val isAddMarginAction = query.queryParameter("action").equals("add_margin", true)
    val marketId = query.queryParameter("market")?.takeIf(String::isNotBlank)
        ?: return if (!hasLeaderPositionId && !isAddMarginAction) PerpsTradeAction(null, null) else null
    if (!marketId.isUUID()) return null

    if (isAddMarginAction) {
        val margin = query.queryParameter("margin")?.toPerpsMarginOrNull()
        if (query.hasQueryParameter("margin") && margin == null) return null
        return PerpsTradeAction(marketId, leaderPositionId, addMargin = PerpsAddMarginAction(margin))
    }

    val isOpenAction = query.queryParameter("action").equals("open", true)
    val openPosition = if (isOpenAction) {
        val hasSide = query.hasQueryParameter("side")
        val isLong = when {
            !hasSide -> null
            query.queryParameter("side").equals("long", true) -> true
            query.queryParameter("side").equals("short", true) -> false
            else -> return null
        }
        val hasLeverage = query.hasQueryParameter("leverage")
        val leverage = query.queryParameter("leverage")?.toIntOrNull()?.takeIf { value -> value > 0 }
        if (hasLeverage && leverage == null) return null

        val hasMargin = query.hasQueryParameter("margin")
        val margin = query.queryParameter("margin")?.toPerpsMarginOrNull()
        if (hasMargin && margin == null) return null

        val hasOrderId = query.hasQueryParameter("order_id")
        val orderId = query.queryParameter("order_id")
        if (hasOrderId && (orderId == null || !orderId.isUUID())) return null

        PerpsOpenPositionAction(
            isLong = isLong,
            leverage = leverage,
            margin = margin,
            orderId = orderId,
        )
    } else {
        null
    }
    return PerpsTradeAction(marketId, leaderPositionId, openPosition)
}

internal fun String.toSpotTradeAction(): SpotTradeAction? {
    val isSwap = startsWith(Constants.Scheme.HTTPS_SWAP, true) || startsWith(Constants.Scheme.MIXIN_SWAP, true)
    val isTrade = startsWith(Constants.Scheme.HTTPS_TRADE, true) || startsWith(Constants.Scheme.MIXIN_TRADE, true)
    if (!isSwap && !isTrade) {
        return null
    }

    val query = runCatching { URI(this).rawQuery }.getOrElse { return null }
    val type = query?.queryParameter("type")
    if (type.equals("perps", true) || type.equals("perpetual", true) || type.equals("perps-pro", true)) {
        return null
    }

    val input = query?.queryParameter("input")?.takeIf(String::isNotBlank)
    val output = query?.queryParameter("output")?.takeIf(String::isNotBlank)
    if (input != null && !input.isUUID()) return null
    if (output != null && !output.isUUID()) return null

    return SpotTradeAction(
        input = input,
        output = output,
        amount = query?.queryParameter("amount"),
        referral = query?.queryParameter("referral"),
        openLimit = type.equals("limit", true),
    )
}

internal suspend fun String.openLocalMixinTradeAction(context: Context): Boolean {
    if (isPerpsProTradeUrl()) {
        if (!NshActivity.openPerpsPro(context, toPerpsProMarketId())) return false
        closeSourceWebActivityIfNeeded(context)
        return true
    }

    val perpsTradeAction = toPerpsTradeAction()
    if (perpsTradeAction != null) {
        return openLocalPerpsTradeAction(context, perpsTradeAction)
    }

    val spotTradeAction = toSpotTradeAction() ?: return false
    if (!hasLocalSpotTradeData(context, spotTradeAction)) return false

    val source = tradeSource(context)
    AnalyticsTracker.trackTradeStart(TradeWallet.MAIN, source)
    context.defaultSharedPreferences.putInt(
        "$PREF_TRADE_SELECTED_TAB_PREFIX${Session.getAccountId() ?: ""}",
        if (spotTradeAction.openLimit) 1 else 0,
    )
    SwapActivity.show(
        context,
        spotTradeAction.input,
        spotTradeAction.output,
        spotTradeAction.amount,
        spotTradeAction.referral,
        entrySource = source,
        entryType = if (spotTradeAction.openLimit) {
            AnalyticsTracker.SpotTradeType.ADVANCED
        } else {
            AnalyticsTracker.SpotTradeType.SIMPLE
        },
    )
    closeSourceWebActivityIfNeeded(context)
    return true
}

private suspend fun openLocalPerpsTradeAction(
    context: Context,
    action: PerpsTradeAction,
): Boolean {
    if (action.openPosition != null || action.addMargin != null) return false

    val marketId = action.marketId
    if (marketId == null) {
        context.defaultSharedPreferences.putInt(
            "$PREF_TRADE_SELECTED_TAB_PREFIX${Session.getAccountId() ?: ""}",
            TAB_PERPETUAL,
        )
        SwapActivity.show(
            context,
            entrySource = tradeSource(context),
            entryType = AnalyticsTracker.SpotTradeType.PERPETUAL,
        )
        closeSourceWebActivityIfNeeded(context)
        return true
    }

    val market = withContext(Dispatchers.IO) {
        val identityNumber = Session.getAccount()?.identityNumber ?: return@withContext null
        PerpsDatabase.getDatabase(context, identityNumber).perpsMarketDao().getMarket(marketId)
    } ?: return false

    PerpsActivity.showDetail(
        context,
        market.marketId,
        market.displaySymbol,
        market.displaySymbol,
        market.tokenSymbol,
        tradeSource(context),
        leaderPositionId = action.leaderPositionId,
    )
    closeSourceWebActivityIfNeeded(context)
    return true
}

private suspend fun hasLocalSpotTradeData(
    context: Context,
    action: SpotTradeAction,
): Boolean {
    val assetIds = listOfNotNull(action.input, action.output)
    if (assetIds.isEmpty()) return true

    return withContext(Dispatchers.IO) {
        val identityNumber = Session.getAccount()?.identityNumber ?: return@withContext false
        val tokenDao = MixinDatabase.getDatabase(context, identityNumber).tokenDao()
        assetIds.all { assetId -> hasLocalTokenData(tokenDao, assetId) }
    }
}

private suspend fun hasLocalTokenData(
    tokenDao: TokenDao,
    assetId: String,
): Boolean {
    val token = tokenDao.findAssetItemById(assetId) ?: return false
    return token.assetId == token.chainId || tokenDao.findAssetItemById(token.chainId) != null
}

private fun tradeSource(context: Context) =
    if (context is ConversationActivity) TradeSource.APP_CARD else TradeSource.SCHEMA

private fun closeSourceWebActivityIfNeeded(context: Context) {
    (context as? WebActivity)?.finish()
}

private fun String.queryParameter(name: String): String? =
    split("&")
        .asSequence()
        .mapNotNull { parameter ->
            val parts = parameter.split("=", limit = 2)
            val key = parts.getOrNull(0)?.urlDecode()
            val value = parts.getOrNull(1)?.urlDecode()
            if (key == name) value else null
        }
        .firstOrNull()

private fun String.hasQueryParameter(name: String): Boolean =
    split("&").any { parameter ->
        parameter.substringBefore("=").urlDecode() == name
    }

private fun String.urlDecode(): String? =
    runCatching { URLDecoder.decode(this, StandardCharsets.UTF_8.name()) }.getOrNull()

private fun String.toPerpsMarginOrNull(): String? {
    if (isEmpty() || length > 64) return null
    var hasDigit = false
    var hasDecimalPoint = false
    for (character in this) {
        when {
            character.isDigit() -> hasDigit = true
            character == '.' && !hasDecimalPoint -> hasDecimalPoint = true
            else -> return null
        }
    }
    if (!hasDigit) return null
    val amount = toBigDecimalOrNull()?.stripTrailingZeros() ?: return null
    if (amount <= BigDecimal.ZERO || amount.scale() > TRADE_INPUT_MAX_DECIMAL_PLACES) return null
    return amount.toPlainString()
}

private fun getUserOrAppNotFoundTip(isApp: Boolean) =
    if (isApp) R.string.Bot_not_found else R.string.User_not_found

fun Uri.getRawQueryParameter(key: String): String? {
    val parameters = this.getQueryParameters(key)
    return if (parameters.isEmpty()) {
        null
    } else {
        parameters.first()
    }
}

fun Uri.handleSchemeSend(
    context: Context,
    scope: CoroutineScope,
    supportFragmentManager: FragmentManager,
    currentConversation: String? = null,
    app: App? = null,
    host: String? = null,
    showNow: Boolean = true,
    afterShareText: (() -> Unit)? = null,
    afterShareData: (() -> Unit)? = null,
    onError: ((String) -> Unit)? = null,
) {
    val text = this.getQueryParameter("text")
    val userId = this.getQueryParameter("user")
    if (text != null) {
        if (userId != null) {
            scope.launch {
                val identityNumber = Session.getAccount()?.identityNumber ?: return@launch
                val db = MixinDatabase.getDatabase(context, identityNumber)
                val userDao = db.userDao()
                val user = userDao.suspendFindUserById(userId)
                if (user == null) {
                    val bottomSheet = LinkBottomSheetDialogFragment.newInstance(this@handleSchemeSend.toString())
                    bottomSheet.showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
                } else {
                    sendMessage(context, scope, user, currentConversation, message = ForwardMessage(ShareCategory.Text, text))
                }
            }
        } else {
            ForwardActivity.show(
                context,
                arrayListOf(ForwardMessage(ShareCategory.Text, text)),
                ForwardAction.App.Resultless(),
            )
            afterShareText?.invoke()
        }
    } else {
        val category = this.getQueryParameter("category")
        val conversationId =
            this.getQueryParameter("conversation").let {
                if (it == currentConversation) {
                    it
                } else {
                    null
                }
            }
        val data = this.getRawQueryParameter("data")
        val shareCategory = category?.getShareCategory()
        if (shareCategory != null && data != null) {
            if (userId != null) {
                scope.launch {
                    val identityNumber = Session.getAccount()?.identityNumber ?: return@launch
                    val db = MixinDatabase.getDatabase(context, identityNumber)
                    val userDao = db.userDao()
                    val user = userDao.suspendFindUserById(userId)
                    if (user == null) {
                        val bottomSheet = LinkBottomSheetDialogFragment.newInstance(this@handleSchemeSend.toString())
                        bottomSheet.showNow(supportFragmentManager, LinkBottomSheetDialogFragment.TAG)
                    } else {
                        sendMessage(context, scope, user, currentConversation, message = ForwardMessage(shareCategory, String(Base64.decode(data))))
                    }
                }
            } else {
                try {
                    afterShareData?.invoke()
                    val fragment =
                        ShareMessageBottomSheetDialogFragment.newInstance(
                            ForwardMessage(shareCategory, String(Base64.decode(data))),
                            conversationId,
                            app,
                            host,
                        )
                    if (showNow) {
                        fragment.showNow(supportFragmentManager, ShareMessageBottomSheetDialogFragment.TAG)
                    } else {
                        fragment.show(supportFragmentManager, ShareMessageBottomSheetDialogFragment.TAG)
                    }
                } catch (e: Exception) {
                    onError?.invoke("Error data:${e.message}")
                }
            }
        } else {
            onError?.invoke("Error data")
        }
    }
}

fun sendMessage(context: Context, scope: CoroutineScope, user: User, currentConversation: String?, message: ForwardMessage) {
    val toConversation = generateConversationId(Session.getAccountId()!!, user.userId)
    ForwardActivity.show(
        context, arrayListOf(message), ForwardAction.Bot(name = context.getString(R.string.Send), userId = user.userId), toConversation = if (toConversation != currentConversation) {
            toConversation
        } else {
            null
        }
    )
}

fun Uri.getCapturedImage(contentResolver: ContentResolver): Bitmap =
    when {
        Build.VERSION.SDK_INT < 28 -> {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.getBitmap(contentResolver, this)
        }

        else -> {
            val source = ImageDecoder.createSource(contentResolver, this)
            ImageDecoder.decodeBitmap(source)
        }
    }

fun Uri.isVideo(context: Context): Boolean {
    val mimeType = context.contentResolver.getType(this)
    return mimeType.equals(MimeType.MPEG.toString())
        || mimeType.equals(MimeType.MP4.toString())
        || mimeType.equals(MimeType.QUICKTIME.toString())
        || mimeType.equals(MimeType.THREEGPP.toString())
        || mimeType.equals(MimeType.THREEGPP2.toString())
        || mimeType.equals(MimeType.MKV.toString())
        || mimeType.equals(MimeType.WEBM.toString())
        || mimeType.equals(MimeType.TS.toString())
        || mimeType.equals(MimeType.AVI.toString())
}

fun Uri.isWebp(context: Context): Boolean {
    val mimeType = context.contentResolver.getType(this)
    return mimeType.equals(MimeType.WEBP.toString(), true)
}

fun Uri.isGif(context: Context): Boolean {
    val mimeType = context.contentResolver.getType(this)
    return mimeType.equals(MimeType.GIF.toString(), true)
}
