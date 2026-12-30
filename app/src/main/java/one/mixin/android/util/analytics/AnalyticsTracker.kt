package one.mixin.android.util.analytics

import android.content.Context
import android.os.Bundle
import androidx.core.app.NotificationManagerCompat
import com.appsflyer.AppsFlyerLib
import com.google.firebase.analytics.FirebaseAnalytics
import one.mixin.android.BuildConfig
import one.mixin.android.MixinApplication
import one.mixin.android.vo.Account
import one.mixin.android.vo.Plan
import java.math.BigDecimal

object AnalyticsTracker {
    @Volatile
    private var cachedFirebaseAnalytics: FirebaseAnalytics? = null

    private fun firebaseAnalyticsOrNull(): FirebaseAnalytics? {
        cachedFirebaseAnalytics?.let { return it }
        if (!MixinApplication.isFirebaseInitialized()) {
            return null
        }
        return FirebaseAnalytics.getInstance(MixinApplication.get()).also {
            cachedFirebaseAnalytics = it
        }
    }

    private fun logEvent(name: String) {
        logEvent(name, null)
    }

    private inline fun logEvent(name: String, block: Bundle.() -> Unit) {
        logEvent(name, Bundle().apply(block))
    }

    private fun logEvent(event: AnalyticsEvent) {
        logEvent(
            event.name,
            Bundle().apply {
                event.params.forEach { (key, value) ->
                    putString(key, value)
                }
            }.takeIf { event.params.isNotEmpty() },
        )
    }

    private fun logEvent(name: String, params: Bundle?) {
        firebaseAnalyticsOrNull()?.logEvent(name, params)
        if (BuildConfig.APPSFLYER_DEV_KEY.isBlank()) {
            return
        }
        AnalyticsRules.appsFlyerEventName(name)?.let { appsFlyerEventName ->
            AppsFlyerLib.getInstance().logEvent(MixinApplication.get(), appsFlyerEventName, params?.toAppsFlyerValues())
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.toAppsFlyerValues(): Map<String, Any>? {
        val values = HashMap<String, Any>()
        keySet().forEach { key ->
            get(key)?.let { values[key] = it }
        }
        return values.takeIf { it.isNotEmpty() }
    }

    fun trackSignUpStart(source: String) {
        logEvent("sign_up_start") {
            putString("source", source)
        }
    }

    fun trackSignUpAccountCreated() {
        logEvent("sign_up_account_created")
    }

    fun trackSignUpCaptcha() {
        logEvent("sign_up_captcha")
    }

    fun trackSignUpSmsVerify() {
        logEvent("sign_up_sms_verify")
    }

    fun trackSignUpFullName() {
        logEvent("sign_up_fullname")
    }

    fun trackSignUpSignalInit() {
        logEvent("sign_up_signal_init")
    }

    fun trackSignUpPinSet() {
        logEvent("sign_up_pin_set")
    }

    fun trackSignUpPinQuiz() {
        logEvent("sign_up_pin_quiz")
    }

    fun trackSignUpEnd() {
        logEvent("sign_up_end")
        MixinApplication.get().startAppsFlyer()
    }

    fun trackLoginStart(type: String, source: String) {
        logEvent("login_start") {
            putString("type", type)
            putString("source", source)
        }
    }

    fun trackLoginSmsSendConfirmed() {
        logEvent("login_sms_send_confirmed")
    }

    fun trackLoginMnemonicPhrase() {
        logEvent("login_mnemonic_phrase")
    }

    fun trackLoginCaptcha(type: String) {
        logEvent("login_captcha") {
            putString("type", type)
        }
    }

    fun trackLoginSmsVerify() {
        logEvent("login_sms_verify")
    }

    fun trackLoginSignalInit() {
        logEvent("login_signal_init")
    }

    fun trackLoginRestore(type: String) {
        logEvent("login_restore") {
            putString("type", type)
        }
    }

    fun trackLoginPinVerify(type: String) {
        logEvent("login_pin_verify") {
            putString("type", type)
        }
    }

    fun trackLoginEnd() {
        logEvent("login_end")
        MixinApplication.get().startAppsFlyer()
    }

    fun setHasRecoveryContact(account: Account) {
        firebaseAnalyticsOrNull()?.setUserProperty("has_recovery_contact", account.hasEmergencyContact.toString())
    }

    fun setMembership(account: Account) {
        firebaseAnalyticsOrNull()?.setUserProperty("membership", account.membership?.toString() ?: Plan.None.value)
    }

    fun setNotificationAuthStatus(context: Context) {
        val status = if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            "authorized"
        } else {
            "denied"
        }
        firebaseAnalyticsOrNull()?.setUserProperty("notification_auth_status", status)
    }

    fun setAssetLevel(totalUsd: Int) {
        val level = when {
            totalUsd >= 10000000 -> "v10,000,000"
            totalUsd >= 1000000 -> "v1,000,000"
            totalUsd >= 100000 -> "v100,000"
            totalUsd >= 10000 -> "v10,000"
            totalUsd >= 1000 -> "v1,000"
            totalUsd >= 100 -> "v100"
            totalUsd >= 1 -> "v1"
            else -> "v0"
        }
        firebaseAnalyticsOrNull()?.setUserProperty("asset_level", level)
    }

    fun updateAppsFlyerConversionUserProperties(conversionData: Map<String, Any?>) {
        val analytics = firebaseAnalyticsOrNull() ?: return
        AnalyticsRules.conversionUserProperties(conversionData).forEach { (key, value) ->
            analytics.setUserProperty(key, value)
        }
    }

    fun trackAssetDetail(wallet: String, source: String) {
        logEvent("asset_detail") {
            putString("wallet", wallet)
            putString("source", source)
        }
    }

    fun trackAssetVisibility(hidden: Boolean, wallet: String, source: String) {
        logEvent(AnalyticsRules.assetVisibilityEvent(hidden, wallet, source))
    }

    fun trackAllTransactions(source: String) {
        logEvent("all_transactions") {
            putString("source", source)
        }
    }

    fun trackTransactionDetail(source: String) {
        logEvent("transaction_detail") {
            putString("source", source)
        }
    }

    fun trackAdBanner(trackingKey: String?, placement: String, source: String) {
        val key = trackingKey?.takeIf { it.isNotBlank() } ?: return
        logEvent(key) {
            putString("placement", placement)
            putString("source", source)
        }
    }

    object AdBannerSource {
        const val BACKGROUND = "ad_banner_background"
        const val BUTTON = "ad_banner_button"
    }

    object AssetSource {
        const val WALLET_HOME = "wallet_home"
        const val TOKEN_LIST = "token_list"
        const val ASSET_DETAIL = "asset_detail"
        const val PROFILE = "profile"
        const val MARKET_DETAIL = "market_detail"
        const val TRANSACTION_DETAIL = "transaction_detail"
        const val WALLET_SEARCH = "wallet_search"
        const val CHAT_SEARCH = "chat_search"
        const val MORE_SEARCH = "more_search"
        const val HIDDEN_ASSETS = "hidden_assets"
        const val ALL_TRANSACTIONS = "all_transactions"
        const val SCHEMA = "schema"
        const val CHAT = "chat"
    }

    fun trackAssetReceiveStart(source: String, wallet: String) {
        logEvent("asset_receive_start") {
            putString("source", source)
            putString("wallet", wallet)
        }
    }

    fun trackAssetReceiveTokenSelect(method: String) {
        logEvent("asset_receive_token_select") {
            putString("method", method)
        }
    }

    fun trackAssetReceiveSuccess(price: String?) {
        logEvent("asset_receive_success") {
            putString("asset_level", getAssetLevel(BigDecimal.ONE, price))
        }
    }

    fun trackAssetSendStart(wallet: String, source: String) {
        logEvent("asset_send_start") {
            putString("wallet", wallet)
            putString("source", source)
        }
    }

    fun trackAssetSendTokenSelect(method: String) {
        logEvent("asset_send_token_select") {
            putString("method", method)
        }
    }

    fun trackAssetSendRecipient(type: String) {
        logEvent("asset_send_recipient") {
            putString("type", type)
        }
    }

    fun trackAssetSendAmount() {
        logEvent("asset_send_amount")
    }

    fun trackAssetSendPreview() {
        logEvent("asset_send_preview")
    }

    fun trackAssetSendEnd(
        wallet: String,
        destination: String,
        assetSymbol: String? = null,
        amountValue: BigDecimal? = null,
        price: String? = null,
    ) {
        logEvent("asset_send_end") {
            putString("wallet", wallet)
            putString("destination", destination)
            assetSymbol?.let { putString("asset_symbol", it) }
            amountValue?.let { putString("asset_level", getAssetLevel(it, price)) }
        }
    }

    object AssetSendDestination {
        const val USER = "user"
        const val MULTISIG = "multisig"
        const val MAINNET = "mainnet"
        const val WITHDRAWAL = "withdrawal"
    }

    object AssetSendRecipientType {
        const val ADDRESS = "address"
        const val WALLET = "wallet"
        const val ADDRESS_BOOK = "address_book"
        const val CONTACT = "contact"
        const val CASH_ACCOUNT = "cash_account"
    }

    fun trackAddressBookAddStart() {
        logEvent("address_book_add_start")
    }

    fun trackAddressBookAddMemo(type: String) {
        logEvent("address_book_add_memo") {
            putString("type", type)
        }
    }

    fun trackAddressBookAddLabel() {
        logEvent("address_book_add_label")
    }

    fun trackAddressBookAddPreview() {
        logEvent("address_book_add_preview")
    }

    fun trackAddressBookAddEnd() {
        logEvent("address_book_add_end")
    }

    fun trackAccountResumePin(type: String) {
        logEvent("account_resume_pin") {
            putString("type", type)
        }
    }

    object AccountResumePinType {
        const val PIN_CREATE = "pin_create"
        const val PIN_CHANGE = "pin_change"
    }

    fun trackHomeTabSwitch(method: String) {
        logEvent("home_tab_switch") {
            putString("method", method)
        }
    }

    object HomeTabMethod {
        const val CHATS = "chats"
        const val WALLETS = "wallets"
        const val COLLECTIBLES = "collectibles"
        const val MORE = "more"
    }

    fun trackMoreTabSwitch(method: String) {
        logEvent("more_tab_switch") {
            putString("method", method)
        }
    }

    object MoreTabMethod {
        const val BOTS = "bots"
        const val MARKETS = "markets"
    }

    fun trackSearchItemSelect(type: String, source: String) {
        logEvent("search_item_select") {
            putString("type", type)
            putString("source", source)
        }
    }

    object SearchItemType {
        const val CONTACT = "contact"
        const val CONVERSATION = "conversation"
        const val MESSAGES = "messages"
        const val ASSET = "asset"
        const val BOT = "bot"
        const val LINK = "link"
        const val PHONE = "phone"
    }

    object SearchSource {
        const val CHAT = "chat"
        const val WALLET = "wallet"
        const val MORE = "more"
    }

    fun trackTradeTokenSelect(method: String) {
        logEvent("trade_token_select") {
            putString("method", method)
        }
    }

    object TradeTokenSelectMethod {
        const val RECENT_CLICK = "recent_click"
        const val SEARCH_ITEM_CLICK = "search_item_click"
        const val ALL_ITEM_CLICK = "all_item_click"
        const val CHAIN_ITEM_CLICK = "chain_item_click"
    }

    fun trackTradeQuote(result: String, type: String, reason: String? = null) {
        logEvent("trade_quote") {
            putString("result", result)
            putString("type", type)
            reason?.let { putString("reason", it) }
        }
    }

    object TradeQuoteResult {
        const val SUCCESS = "success"
        const val FAILURE = "failure"
    }

    object TradeQuoteType {
        const val SWAP = "swap"
        const val LIMIT = "limit"
        const val RECURRING = "recurring"
    }

    object TradeQuoteReason {
        const val INVALID_AMOUNT = "invalid_amount"
        const val NO_AVAILABLE_QUOTE = "no_available_quote"
        const val OTHER = "other"
    }

    fun trackTradeStart(wallet: String, source: String) {
        logEvent("trade_start") {
            putString("wallet", wallet)
            putString("source", source)
        }
    }

    object TradeWallet {
        const val MAIN = "main"
        const val WEB3 = "web3"
    }

    object TradeSource {
        const val MARKET_BANNER = "market_banner"
        const val WALLET_HOME = "wallet_home"
        const val MARKET_DETAIL = "market_detail"
        const val APP_CARD = "app_card"
        const val TRADE_DETAIL = "trade_detail"
        const val SCHEMA = "scheme"
        const val ASSET_DETAIL = "asset_detail"
        const val TOKEN_LIST = "token_list"
        const val EXPLORE = "explore"
        const val FEE = "fee"
        const val BALANCE = "balance"
    }

    object SpotTradeType {
        const val SIMPLE = "simple"
        const val ADVANCED = "advanced"
        const val PERPETUAL = "perpetual"
    }

    object SpotTokenType {
        const val SEND = "send"
        const val RECEIVE = "receive"
    }

    object SpotGuideSource {
        const val FIRST_GUIDE = "first_guide"
        const val MENU = "menu"
    }

    object SpotExpiryMethod {
        const val NEVER = "never"
        const val MIN_10 = "10m"
        const val HOUR_1 = "1h"
        const val DAY_1 = "1d"
        const val DAY_3 = "3d"
        const val WEEK_1 = "1w"
        const val MONTH_1 = "1m"
        const val YEAR_1 = "1y"
    }

    object CustomerServiceSource {
        const val SIGN_UP = "sign_up"
        const val SIGN_UP_MNEMONIC_PHRASE = "sign_up_mnemonic_phrase"
        const val SIGN_UP_MNEMONIC_PHRASE_CREATING = "sign_up_mnemonic_phrase_creating"
        const val SIGN_UP_PHONE_NUMBER = "sign_up_phone_number"
        const val SIGN_UP_SMS_VERIFY = "sign_up_sms_verify"
        const val SIGN_UP_FULL_NAME = "sign_up_full_name"
        const val SIGN_UP_SIGNAL_INIT = "sign_up_signal_init"
        const val SIGN_UP_PIN_SET_1 = "sign_up_pin_set_1"
        const val SIGN_UP_PIN_SET_2 = "sign_up_pin_set_2"
        const val SIGN_UP_PIN_SET_3 = "sign_up_pin_set_3"
        const val SIGN_UP_PIN_SET_QUIZ = "sign_up_pin_set_quiz"
        const val SIGN_UP_PIN_SETTING = "sign_up_pin_setting"
        const val LOGIN_BY = "login_by"
        const val LOGIN_PHONE_NUMBER = "login_phone_number"
        const val LOGIN_MNEMONIC_PHRASE = "login_mnemonic_phrase"
        const val LOGIN_MNEMONIC_PHRASE_12 = "login_mnemonic_phrase_12"
        const val LOGIN_MNEMONIC_PHRASE_13 = "login_mnemonic_phrase_13"
        const val LOGIN_MNEMONIC_PHRASE_SIGNING = "login_mnemonic_phrase_signing"
        const val LOGIN_SIGNAL_INIT = "login_signal_init"
        const val LOGIN_SMS_VERIFY = "login_sms_verify"
        const val LOGIN_PIN_VERIFY = "login_pin_verify"
        const val LOGIN_WALLET_FETCHING = "login_wallet_fetching"
        const val LOGIN_WALLET_IMPORT = "login_wallet_import"
        const val PHONE_NUMBER_ADD = "phone_number_add"
        const val PHONE_NUMBER_ADD_SMS_VERIFY = "phone_number_add_sms_verify"
        const val PHONE_NUMBER_CHANGE = "phone_number_change"
        const val PHONE_NUMBER_CHANGE_SMS_VERIFY = "phone_number_change_sms_verify"
        const val TRADE_HOME = "trade_home"
        const val TRADE_DETAIL = "trade_detail"
        const val DEPOSIT = "deposit"
        const val SEND_RECIPIENT = "send_recipient"
        const val SEND_AMOUNT = "send_amount"
        const val ADDRESS_BOOK_ADD_ADDRESS = "address_book_add_address"
        const val ADDRESS_BOOK_ADD_MEMO = "address_book_add_memo"
        const val ADDRESS_BOOK_ADD_TAG = "address_book_add_tag"
        const val ADDRESS_BOOK_ADD_LABEL = "address_book_add_label"
        const val RECOVERY_KIT = "recovery_kit"
        const val MARKET_DETAIL = "market_detail"
        const val PRICE_ALERT_ADD = "price_alert_add"
        const val MORE_BOTS = "more_bots"
        const val TRANSACTION_DETAIL = "transaction_detail"
        const val ASSET_DETAIL = "asset_detail"
        const val COLLECTIBLE_DETAIL = "collectible_detail"
        const val PERPS_OPEN_POSITION = "perps_open_position"
        const val PERPS_MARKET_DETAIL = "perps_market_detail"
        const val PERPS_ALL_POSITIONS = "perps_all_positions"
        const val PERPS_ACTIVITY_DETAIL = "perps_activity_detail"
        const val PERPS_HOME_MENU = "perps_home_menu"
        const val TRADE_SIMPLE_HOME_MENU = "trade_simple_home_menu"
        const val TRADE_ADVANCED_HOME_MENU = "trade_advanced_home_menu"
        const val ADD_PHONE_NOTICE = "add_phone_notice"
        const val ADD_PHONE_VERIFY_PIN = "add_phone_verify_pin"
        const val ADD_PHONE_INPUT_PHONE = "add_phone_input_phone"
        const val ADD_PHONE_SMS_VERIFY = "add_phone_sms_verify"
    }

    object AddPhoneSource {
        const val SETTINGS = "settings"
        const val RECOVERY_KEY_GUIDE = "recovery_key_guide"
        const val BUY_GUIDE = "buy_guide"
    }

    object CaptchaType {
        const val GEETEST = "geetest"
        const val HCAPTCHA = "hcaptcha"
        const val RECAPTCHA = "recaptcha"
    }

    object BotSource {
        const val MORE_EXPLORE_DIALOG = "more_explore_dialog"
        const val MORE_EXPLORE_FAVORITE = "more_explore_favorite"
        const val CHAT_AVATAR_DIALOG = "chat_avatar_dialog"
        const val CHAT_BOTTOM_MENU = "chat_bottom_menu"
        const val CHAT_MORE_MENU = "chat_more_menu"
        const val CHAT_MESSAGE_CONTACT = "chat_message_contact"
        const val SEARCH_MAO_NAME = "search_mao_name"
        const val SEARCH_RECENT = "search_recent"
        const val SEARCH_KEY_CONTACT = "search_key_contact"
        const val SEARCH_KEY_CONVERSATION = "search_key_conversation"
        const val SEARCH_KEY_MESSAGE = "search_key_message"
        const val SCHEME = TradeSource.SCHEMA
    }

    object MarketSource {
        const val MORE_MARKET_CAP = MarketDetailSource.MARKETS_LIST
        const val MORE_FAVORITES = MarketDetailSource.MARKETS_LIST
        const val MORE_SEARCH = MarketDetailSource.MARKETS_SEARCH
        const val WALLET_SEARCH = MarketDetailSource.WALLET_SEARCH
        const val TOKEN_DETAIL = "token_detail"
        const val APP_CARD = "app_card"
        const val SCHEMA = "schema"
        const val MARKET_DETAIL = "market_detail"
        const val PRICE_ALERT_LIST = "price_alert_list"
    }

    object MarketShareType {
        const val SHARE_IMAGE = "share_image"
        const val MIXIN_CONTACT = "mixin_contact"
        const val COPY_LINK = "copy_link"
        const val SAVE_TO_ALBUM = "save_to_album"
    }

    object MarketType {
        const val SPOT = "spot"
        const val PERPS = "perps"
    }

    object MarketsTabLevel {
        const val PRIMARY = "primary"
        const val SECONDARY = "secondary"
    }

    object MarketsTab {
        const val WATCHLIST = "watchlist"
        const val CRYPTO = "crypto"
        const val PERPETUAL = "perpetual"
        const val STOCK = "stock"
        const val INDICATOR = "indicator"
        const val TRENDING = "trending"
        const val TOP_GAINERS = "top_gainers"
        const val TOP_LOSERS = "top_losers"
        const val ALL = "all"
        const val MEMES = "memes"
        const val INDICES = "indices"
        const val COMMODITIES = "commodities"
        const val FOREX = "forex"
    }

    object MarketsPeriod {
        const val TWENTY_FOUR_HOURS = "24h"
        const val SEVEN_DAYS = "7d"
    }

    object MarketsColorScheme {
        const val GREEN_UP_RED_DOWN = "green_up_red_down"
        const val RED_UP_GREEN_DOWN = "red_up_green_down"
    }

    object MarketsSortDirection {
        const val DESCENDING = "descending"
        const val ASCENDING = "ascending"
    }

    object MarketsSortField {
        const val VOLUME = "vol"
        const val PRICE = "price"
        const val TWENTY_FOUR_HOURS = "24h"
        const val SEVEN_DAYS = "7d"
        const val MARKET_CAP = "market_cap"
        const val SCORE = "score"
    }

    object MarketDetailSource {
        const val MARKETS_SEARCH = "markets_search"
        const val MARKETS_LIST = "markets_list"
        const val TOKEN_DETAIL = "token_detail"
        const val APP_CARD = "app_card"
        const val SCHEMA = "schema"
        const val WALLET_SEARCH = "wallet_search"
    }

    object MarketWatchlistSource {
        const val MARKET_DETAIL = "market_detail"
        const val MARKETS = "markets"
        const val PERPS_MARKETS_DIALOG = "perps_markets_dialog"
    }

    object MarketAlertsType {
        const val ONE = "single"
        const val ALL = "all"
    }

    object PerpsSource {
        const val MARKET_BANNER = TradeSource.MARKET_BANNER
        const val WALLET_HOME = TradeSource.WALLET_HOME
        const val MORE_EXPLORE = "more_explore"
        const val WALLET_SEARCH = MarketDetailSource.WALLET_SEARCH
        const val APP_CARD = TradeSource.APP_CARD
        const val FIRST_GUIDE = SpotGuideSource.FIRST_GUIDE
        const val PERPS_HOME_MENU = "perps_home_menu"
        const val PERPS_HOME_CARD = "perps_home_card"
        const val PERPS_HOME_CARD_MORE = "perps_home_card_more"
        const val PERPS_HOME_CARD_ARROW = "perps_home_card_arrow"
        const val PERPS_DETAIL_CARD = "perps_detail_card"
        const val PERPS_OPEN_POSITION_SIZE = "perps_open_position_size"
        const val SPOT_MARKET_DETAIL = "spot_market_detail"
        const val PERPS_MARKET_DETAIL = "perps_market_detail"
        const val PERPS_MARKET_DETAIL_ADJUST = "perps_market_detail_adjust"
        const val URL = "url"
        const val PERPS_ALL_POSITIONS = "perps_all_positions"
        const val PERPS_ACTIVITY_DETAIL = "perps_activity_detail"
        const val PERPS_HOME_LIST = "perps_home_list"
        const val PERPS_ACTIVITY_LIST = "perps_activity_list"
    }

    object PerpsDirection {
        const val LONG = "long"
        const val SHORT = "short"
    }

    fun trackTradePreview() {
        logEvent("trade_preview")
    }

    fun trackTradeEnd(wallet: String, amountValue: BigDecimal, price: String?) {
        logEvent("trade_end") {
            putString("wallet", wallet)
            putString("asset_level", getAssetLevel(amountValue, price))
        }
    }

    private fun getAssetLevel(amountValue: BigDecimal, price: String?): String {
        val priceValue = price?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: return "N/A"
        val amountUsd = runCatching {
            amountValue.multiply(priceValue).toDouble()
        }.getOrNull() ?: return "N/A"

        return when {
            amountUsd >= 1000000 -> "v1,000,000"
            amountUsd >= 100000 -> "v100,000"
            amountUsd >= 10000 -> "v10,000"
            amountUsd >= 1000 -> "v1,000"
            amountUsd >= 100 -> "v100"
            else -> "v1"
        }
    }

    fun trackTradeTransactions() {
        logEvent("trade_transactions")
    }

    fun trackTradeDetail() {
        logEvent("trade_detail")
    }

    fun trackBuyStart(wallet: String, source: String) {
        logEvent("buy_start") {
            putString("wallet", wallet)
            putString("source", source)
        }
    }

    fun trackBuyTokenSelect() {
        logEvent("buy_token_select")
    }

    fun trackBuyFiatSelect() {
        logEvent("buy_fiat_select")
    }

    fun trackBuyPreview() {
        logEvent("buy_preview")
    }

    fun trackPerpsOpenStart(direction: String, source: String) {
        logEvent("perps_open_start") {
            putString("direction", direction)
            putString("source", source)
        }
    }

    fun trackPerpsOpenTokenSelect(chain: String?, assetSymbol: String?) {
        logEvent("perps_open_token_select") {
            putString("chain", chain)
            putString("asset_symbol", assetSymbol)
        }
    }

    fun trackPerpsOpenAmountPercent(percent: String) {
        logEvent("perps_open_amount_percent") {
            putString("percent", percent)
        }
    }

    fun trackPerpsOpenAmountBalance() {
        logEvent("perps_open_amount_balance")
    }

    fun trackPerpsOpenLeverageSelect(leverage: String) {
        logEvent("perps_open_leverage_select") {
            putString("leverage", leverage)
        }
    }

    fun trackPerpsOpenPreview() {
        logEvent("perps_open_preview")
    }

    fun trackPerpsOpenPreviewConfirm() {
        logEvent("perps_open_preview_confirm")
    }

    fun trackPerpsOpenPreviewCancel() {
        logEvent("perps_open_preview_cancel")
    }

    fun trackPerpsOpenEnd(leverage: Int, amountValue: BigDecimal, price: String?) {
        logEvent("perps_open_end") {
            putString("leverage", leverage.toString())
            putString("asset_level", getAssetLevel(amountValue, price))
        }
    }

    fun trackPerpsAddPositionStart(source: String) {
        logEvent("perps_add_position_start") {
            putString("source", AnalyticsRules.perpsAdjustmentSource(source, PerpsSource.PERPS_MARKET_DETAIL_ADJUST))
        }
    }

    fun trackPerpsAddPositionTokenSelect(chain: String?, assetSymbol: String?) {
        logEvent("perps_add_position_token_select") {
            putString("chain", chain)
            putString("asset_symbol", assetSymbol)
        }
    }

    fun trackPerpsAddPositionPreview() {
        logEvent("perps_add_position_preview")
    }

    fun trackPerpsAddPositionPreviewConfirm() {
        logEvent("perps_add_position_preview_confirm")
    }

    fun trackPerpsAddPositionPreviewCancel() {
        logEvent("perps_add_position_preview_cancel")
    }

    fun trackPerpsAddPositionEnd() {
        logEvent("perps_add_position_end")
    }

    fun trackPerpsAddPositionCancel() {
        logEvent("perps_add_position_cancel")
    }

    fun trackPerpsAddMarginStart(source: String) {
        logEvent("perps_add_margin_start") {
            putString("source", AnalyticsRules.perpsAdjustmentSource(source, PerpsSource.PERPS_MARKET_DETAIL_ADJUST))
        }
    }

    fun trackPerpsAddMarginTokenSelect(chain: String?, assetSymbol: String?) {
        logEvent("perps_add_margin_token_select") {
            putString("chain", chain)
            putString("asset_symbol", assetSymbol)
        }
    }

    fun trackPerpsAddMarginPreview() {
        logEvent("perps_add_margin_preview")
    }

    fun trackPerpsAddMarginPreviewConfirm() {
        logEvent("perps_add_margin_preview_confirm")
    }

    fun trackPerpsAddMarginPreviewCancel() {
        logEvent("perps_add_margin_preview_cancel")
    }

    fun trackPerpsAddMarginEnd() {
        logEvent("perps_add_margin_end")
    }

    fun trackPerpsAddMarginCancel() {
        logEvent("perps_add_margin_cancel")
    }

    fun trackPerpsReduceMarginStart(source: String) {
        logEvent("perps_reduce_margin_start") {
            putString("source", AnalyticsRules.perpsAdjustmentSource(source, PerpsSource.PERPS_MARKET_DETAIL_ADJUST))
        }
    }

    fun trackPerpsReduceMarginPreview() {
        logEvent("perps_reduce_margin_preview")
    }

    fun trackPerpsReduceMarginPreviewConfirm() {
        logEvent("perps_reduce_margin_preview_confirm")
    }

    fun trackPerpsReduceMarginPreviewCancel() {
        logEvent("perps_reduce_margin_preview_cancel")
    }

    fun trackPerpsReduceMarginCancel() {
        logEvent("perps_reduce_margin_cancel")
    }

    fun trackPerpsReduceMarginEnd() {
        logEvent("perps_reduce_margin_end")
    }

    fun trackPerpsCloseStart(type: String) {
        logEvent("perps_close_start") {
            putString("type", type)
        }
    }

    fun trackPerpsReducePositionPreview() {
        logEvent("perps_reduce_position_preview")
    }

    fun trackPerpsReducePositionCancel() {
        logEvent("perps_reduce_position_cancel")
    }

    fun trackPerpsClosePreviewConfirm(isFullClose: Boolean) {
        logEvent(if (isFullClose) "perps_close_preview_confirm" else "perps_reduce_position_preview_confirm")
    }

    fun trackPerpsClosePreviewCancel(isFullClose: Boolean) {
        logEvent(if (isFullClose) "perps_close_preview_cancel" else "perps_reduce_position_preview_cancel")
    }

    fun trackPerpsCloseEnd(isFullClose: Boolean) {
        logEvent(if (isFullClose) "perps_close_end" else "perps_reduce_position_end")
    }

    object PerpsCloseType {
        const val REDUCTION = "reduction"
        const val SINGLE = "single"
        const val MULTIPLE = "multiple"
    }

    fun trackPerpsAllPositions(source: String) {
        logEvent("perps_all_positions") {
            putString("source", source)
        }
    }

    fun trackPerpsActivities(source: String) {
        logEvent("perps_activities") {
            putString("source", source)
        }
    }

    fun trackPerpsActivityDetail(source: String) {
        logEvent("perps_activity_detail") {
            putString("source", source)
        }
    }

    fun trackPerpsGuide(source: String) {
        logEvent("perps_guide") {
            putString("source", source)
        }
    }

    fun trackSpotStart(wallet: String, type: String, source: String) {
        logEvent("trade_spot_start") {
            putString("wallet", wallet)
            putString("type", type)
            putString("source", source)
        }
    }

    fun trackSpotTokensSwitch() {
        logEvent("trade_spot_tokens_switch")
    }

    fun trackSpotQuoteDirectionSwitch() {
        logEvent("trade_spot_quote_direction_switch")
    }

    fun trackSpotPreview(sendChain: String?, sendAssetSymbol: String?, receiveChain: String?, receiveAssetSymbol: String?) {
        logEvent("trade_spot_preview") {
            putString("send_chain", sendChain)
            putString("send_asset_symbol", sendAssetSymbol)
            putString("receive_chain", receiveChain)
            putString("receive_asset_symbol", receiveAssetSymbol)
        }
    }

    fun trackSpotPreviewConfirm() {
        logEvent("trade_spot_preview_confirm")
    }

    fun trackSpotPreviewCancel() {
        logEvent("trade_spot_preview_cancel")
    }

    fun trackSpotSendAmountPercent(percent: String) {
        logEvent("trade_spot_send_amount_percent") {
            putString("percent", percent)
        }
    }

    fun trackSpotSendAmountBalance() {
        logEvent("trade_spot_send_amount_balance")
    }

    fun trackSpotPricePercent(percent: String) {
        logEvent("trade_spot_price_percent") {
            putString("percent", percent)
        }
    }

    fun trackSpotTokenSelect(method: String, side: String, chain: String?, assetSymbol: String?) {
        logEvent("trade_spot_token_select") {
            putString("method", method)
            putString("side", side)
            putString("chain", chain)
            putString("asset_symbol", assetSymbol)
        }
    }

    fun trackSpotExpirySelect(method: String) {
        logEvent("trade_spot_expiry_select") {
            putString("method", method)
        }
    }

    fun trackSpotQuote(result: String, type: String, reason: String? = null) {
        logEvent("trade_spot_quote") {
            putString("result", result)
            putString("type", type)
            reason?.let { putString("reason", it) }
        }
    }

    fun trackSpotEnd(wallet: String, assetSymbol: String, amountValue: BigDecimal, price: String?) {
        logEvent("trade_spot_end") {
            putString("wallet", wallet)
            putString("asset_symbol", assetSymbol)
            putString("asset_level", getAssetLevel(amountValue, price))
        }
    }

    fun trackTradeMoreMenu(tab: String) {
        logEvent("trade_more_menu") {
            putString("tab", tab)
        }
    }

    fun trackTradeProClick() {
        logEvent("trade_pro_click") {
            putString("source", "trade_more_menu")
        }
    }

    fun trackTradeTypeSelect(type: String) {
        logEvent("trade_type_select") {
            putString("type", type)
        }
    }

    fun trackSpotOrders(type: String) {
        logEvent(AnalyticsRules.spotOrdersEvent(type))
    }

    fun trackSpotOrderDetail(type: String) {
        logEvent(AnalyticsRules.spotOrderDetailEvent(type))
    }

    fun trackSpotGuide(type: String, source: String) {
        logEvent("trade_spot_guide") {
            putString("type", type)
            putString("source", source)
        }
    }

    fun trackCustomerServiceDialog(source: String, wallet: String = TradeWallet.MAIN) {
        logEvent("customer_service_dialog") {
            putString("source", source)
            putString("wallet", wallet)
        }
    }

    fun trackAddPhoneStart(source: String) {
        logEvent("add_phone_start") {
            putString("source", source)
        }
    }

    fun trackAddPhoneVerifyPin() {
        logEvent("add_phone_verify_pin")
    }

    fun trackAddPhoneInputPhone() {
        logEvent("add_phone_input_phone")
    }

    fun trackAddPhoneInputPhoneCountry() {
        logEvent("add_phone_input_phone_country")
    }

    fun trackAddPhoneSmsSendConfirmed() {
        logEvent("add_phone_sms_send_confirmed")
    }

    fun trackAddPhoneCaptcha(type: String) {
        logEvent("add_phone_captcha") {
            putString("type", type)
        }
    }

    fun trackAddPhoneSmsVerify() {
        logEvent("add_phone_sms_verify")
    }

    fun trackAddPhoneEnd() {
        logEvent("add_phone_end")
    }

    fun trackOpenBotHomePage(source: String, identityNumber: String?) {
        logEvent("open_bot_home_page") {
            putString("source", source)
            putString("identity_number", identityNumber)
        }
    }

    fun trackOpenBotConversation(source: String, identityNumber: String?) {
        logEvent("open_bot_conversation") {
            putString("source", source)
            putString("identity_number", identityNumber)
        }
    }

    fun trackMarketListRange(rangeTop: Int) {
        logEvent("market_list_range") {
            putString("range_top", rangeTop.toString())
        }
    }

    fun trackMarketListPriceChange() {
        logEvent("market_list_price_change")
    }

    fun trackMarketListOrder(column: String) {
        logEvent("market_list_order") {
            putString("column", column)
        }
    }

    fun trackMarketsTabSwitch(level: String, tab: String) {
        logEvent("markets_tab_switch") {
            putString("level", level)
            putString("tab", tab)
        }
    }

    fun trackMarketsPriceChangePeriodSwitch(
        primaryTab: String,
        secondaryTab: String,
        period: String,
    ) {
        logEvent("markets_price_change_period_switch") {
            putString("primary_tab", primaryTab)
            putString("secondary_tab", secondaryTab)
            putString("period", period)
        }
    }

    fun trackMarketsQuoteColorSwitch(
        primaryTab: String,
        secondaryTab: String,
        colorScheme: String,
    ) {
        logEvent("markets_quote_color_switch") {
            putString("primary_tab", primaryTab)
            putString("secondary_tab", secondaryTab)
            putString("color_scheme", colorScheme)
        }
    }

    fun trackMarketsListSort(
        sortDirection: String,
        primaryTab: String,
        secondaryTab: String,
        sortField: String,
    ) {
        logEvent("markets_list_sort") {
            putString("sort_direction", sortDirection)
            putString("primary_tab", primaryTab)
            putString("secondary_tab", secondaryTab)
            putString("sort_field", sortField)
        }
    }

    fun trackMarketDetail(type: String, source: String) {
        logEvent(AnalyticsRules.marketDetailEvent(type, source))
    }

    fun normalizeMarketDetailSource(source: String): String =
        when (source) {
            MarketDetailSource.MARKETS_SEARCH,
            MarketDetailSource.MARKETS_LIST,
            MarketDetailSource.TOKEN_DETAIL,
            MarketDetailSource.APP_CARD,
            MarketDetailSource.SCHEMA,
            MarketDetailSource.WALLET_SEARCH,
            -> source
            PerpsSource.SPOT_MARKET_DETAIL -> MarketDetailSource.TOKEN_DETAIL
            else -> MarketDetailSource.MARKETS_LIST
        }

    fun trackMarketShare(type: String, target: String) {
        logEvent(AnalyticsRules.marketShareEvent(type, target))
    }

    fun trackMarketWatchlist(adding: Boolean, type: String, source: String) {
        logEvent(AnalyticsRules.marketWatchlistEvent(adding, type, source))
    }

    fun trackMarketPriceAlerts(type: String) {
        logEvent("market_price_alerts") {
            putString("type", type)
        }
    }

    fun trackMarketPriceAlertAdd(source: String, frequency: String, type: String) {
        logEvent("market_price_alert_add") {
            putString("source", source)
            putString("frequency", frequency)
            putString("type", type)
        }
    }

    object SignUpStartSource {
        const val LANDING = "landing"
        const val LOGIN_MNEMONIC_PHRASE = "login_mnemonic_phrase"
        const val LOGIN_START = "login_start"
    }

    object LoginStartType {
        const val PHONE_NUMBER = "phone_number"
        const val LOGIN_MNEMONIC_PHRASE_12 = "login_mnemonic_phrase_12"
        const val LOGIN_MNEMONIC_PHRASE_13 = "login_mnemonic_phrase_13"
    }

    object LoginStartSource {
        const val LOGIN_METHODS = "login_methods"
        const val SIGN_UP_INTRO_DIALOG = "sign_up_intro_dialog"
    }

    object ReferralSource {
        const val SIGNUP = "signup"
        const val URL = "url"
    }

    object ReferralEndStatus {
        const val CANCEL = "cancel"
        const val ERROR = "error"
        const val SUCCESS = "success"
    }

    fun trackReferralStart(source: String) {
        logEvent(AnalyticsRules.referralStartEvent(source))
    }

    fun trackReferralInput() {
        logEvent(AnalyticsRules.referralInputEvent())
    }

    fun trackReferralPreview() {
        logEvent(AnalyticsRules.referralPreviewEvent())
    }

    fun trackReferralEnd(status: String) {
        logEvent(AnalyticsRules.referralEndEvent(status))
    }
}
