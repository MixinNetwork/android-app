package one.mixin.android.ui.wallet.fiatmoney

import java.math.BigDecimal
import java.text.DecimalFormat

object AmountUtil {
    private val full_currency =
        listOf(
            "JPY",
            "KRW",
            "VND",
            // The following are not supported for now
            "BIF",
            "CLF",
            "DJF",
            "GNF",
            "ISK",
            "KMF",
            "PYG",
            "RWF",
            "UGX",
            "VUV",
            "XAF",
            "XOF",
            "XPF",
        )

    private val three_decimal_currency = listOf("BHD", "KWD")

    fun decimalPlaces(currency: String): Int = if (currency in three_decimal_currency) 3 else 2

    // Keep the decimals exactly as typed, including trailing zeros and a trailing separator
    fun formatInput(value: String): String =
        DecimalFormat(",##0").apply {
            val typedDecimals = value.substringAfter('.', "").length
            minimumFractionDigits = typedDecimals
            maximumFractionDigits = typedDecimals
            isDecimalSeparatorAlwaysShown = value.contains('.')
        }.format(BigDecimal(value))

    fun fullCurrency(currency: String): Boolean {
        return full_currency.contains(currency)
    }

    fun toAmount(
        value: String,
        currency: String,
    ): Long? {
        val v = value.toFloatOrNull() ?: return null
        if (currency in full_currency) {
            return v.toLong()
        } else {
            return (v * 100).toLong()
        }
    }

    fun toAmount(
        value: Float,
        currency: String,
    ): Long? {
        if (currency in full_currency) {
            return value.toLong()
        } else {
            return (value * 100).toLong()
        }
    }

    fun realAmount(
        value: Long,
        currency: String,
    ): String {
        return if (currency in full_currency) {
            value.toString()
        } else {
            (value / 100f).toString()
        }
    }

    fun illegal(
        text: String,
        currency: String,
    ): Boolean {
        return if (full_currency.contains(currency)) {
            !text.matches(Regex("^\\d{1,9}\$"))
        } else {
            return !text.matches(Regex("^\\d{1,7}(\\.\\d{0,${decimalPlaces(currency)}})?\$"))
        }
    }
}
