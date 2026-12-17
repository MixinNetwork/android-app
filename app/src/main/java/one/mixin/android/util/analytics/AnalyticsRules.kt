package one.mixin.android.util.analytics

import java.math.BigDecimal

internal data class AnalyticsEvent(
    val name: String,
    val params: Map<String, String> = emptyMap(),
)

internal object AnalyticsRules {
    private const val NON_ORGANIC = "Non-organic"

    private val directAppsFlyerEvents = setOf(
        "sign_up_start",
        "sign_up_account_created",
        "login_start",
        "buy_start",
        "asset_receive_start",
        "asset_receive_end",
        "asset_receive_success",
        "trade_spot_start",
        "trade_spot_end",
        "trade_perps_open_start",
        "trade_perps_open_end",
        "trade_perps_close_start",
        "trade_perps_close_end",
        "asset_send_start",
        "asset_send_end",
    )

    fun appsFlyerEventName(eventName: String): String? =
        when (eventName) {
            "login_end" -> "af_login"
            "sign_up_end" -> "af_complete_registration"
            in directAppsFlyerEvents -> eventName
            else -> null
        }

    fun conversionUserProperties(conversionData: Map<String, Any?>): Map<String, String> {
        val status = conversionData["af_status"]?.toString()?.takeIf { it.isNotBlank() } ?: return emptyMap()
        val properties = linkedMapOf("af_source" to status)
        if (status == NON_ORGANIC) {
            conversionData["media_source"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                properties["af_media_source"] = it
            }
            conversionData["campaign"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                properties["af_campaign"] = it
            }
        }
        return properties
    }

    fun marketShareEvent(type: String, target: String) =
        AnalyticsEvent(
            "market_share",
            mapOf(
                "type" to type,
                "target" to target,
            ),
        )

    fun marketDetailEvent(type: String, source: String) =
        AnalyticsEvent(
            "market_detail",
            mapOf(
                "type" to type,
                "source" to source,
            ),
        )

    fun marketWatchlistEvent(adding: Boolean, type: String, source: String) =
        AnalyticsEvent(
            if (adding) "market_watchlist_add" else "market_watchlist_remove",
            mapOf(
                "type" to type,
                "source" to source,
            ),
        )

    fun spotOrdersEvent(type: String) =
        AnalyticsEvent("trade_spot_orders", mapOf("type" to type))

    fun spotOrderDetailEvent(type: String) =
        AnalyticsEvent("trade_spot_order_detail", mapOf("type" to type))

    fun referralStartEvent(source: String) =
        AnalyticsEvent("referral_start", mapOf("source" to source))

    fun referralInputEvent() =
        AnalyticsEvent("referral_input")

    fun referralPreviewEvent() =
        AnalyticsEvent("referral_preview")

    fun referralEndEvent(status: String) =
        AnalyticsEvent("referral_end", mapOf("status" to status))

    fun perpsAdjustmentSource(source: String, defaultSource: String): String =
        when (source) {
            AnalyticsTracker.PerpsSource.APP_CARD -> AnalyticsTracker.PerpsSource.APP_CARD
            AnalyticsTracker.MarketDetailSource.SCHEMA, AnalyticsTracker.TradeSource.SCHEMA, AnalyticsTracker.PerpsSource.URL -> AnalyticsTracker.PerpsSource.URL
            else -> defaultSource
        }

    fun assetVisibilityEvent(
        hidden: Boolean,
        wallet: String,
        source: String,
    ) =
        if (hidden) {
            AnalyticsEvent(
                "hide_asset",
                mapOf(
                    "wallet" to wallet,
                    "source" to source,
                ),
            )
        } else {
            AnalyticsEvent("show_asset", mapOf("wallet" to wallet))
        }

    fun receiveAssetLevel(amountUsd: BigDecimal): String =
        when {
            amountUsd >= BigDecimal("1000000") -> "v1,000,000"
            amountUsd >= BigDecimal("100000") -> "v100,000"
            amountUsd >= BigDecimal("10000") -> "v10,000"
            amountUsd >= BigDecimal("1000") -> "v1,000"
            amountUsd >= BigDecimal("100") -> "v100"
            amountUsd > BigDecimal.ZERO -> "v1"
            else -> "v0"
        }
}
