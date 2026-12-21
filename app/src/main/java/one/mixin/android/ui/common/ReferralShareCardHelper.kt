package one.mixin.android.ui.common

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.TextView
import one.mixin.android.R
import java.math.BigDecimal

private const val REFERRAL_REBATE_COLOR = "#FFEE70"

fun buildReferralDescription(context: Context, rebatePercent: String): CharSequence {
    if (rebatePercent.isZeroPercent()) {
        return context.getString(R.string.referral_share_desc_zero)
    }

    val text = context.getString(R.string.referral_share_desc, rebatePercent)
    val start = text.indexOf(rebatePercent)
    return SpannableString(text).apply {
        if (start >= 0) {
            setSpan(
                ForegroundColorSpan(Color.parseColor(REFERRAL_REBATE_COLOR)),
                start,
                start + rebatePercent.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(
                StyleSpan(Typeface.BOLD),
                start,
                start + rebatePercent.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
}

fun String.isZeroPercent(): Boolean {
    val normalized = replace("%", "").trim()
    return normalized.toBigDecimalOrNull()?.compareTo(BigDecimal.ZERO) == 0
}

fun TextView.applyReferralTitleTypeface() {
    typeface = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        Typeface.create(typeface, 600, false)
    } else {
        Typeface.create(typeface, Typeface.BOLD)
    }
}
