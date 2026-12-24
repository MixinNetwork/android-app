package one.mixin.android.ui.home.web3.trade.perps

import android.content.Context
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import one.mixin.android.R
import one.mixin.android.api.response.perps.PerpsOrderItem
import one.mixin.android.compose.theme.MixinAppTheme
import org.threeten.bp.ZoneId
import org.threeten.bp.ZonedDateTime
import org.threeten.bp.format.DateTimeFormatter

/** Formats activity dates with formatters built once, so list items do not re-parse patterns per row. */
class PerpsActivityDateFormatter(context: Context) {
    private val zone = ZoneId.systemDefault()
    private val currentYear = ZonedDateTime.now(zone).year
    private val monthDayFormatter = formatter(context, R.string.date_format_month_day)
    private val dateFormatter = formatter(context, R.string.date_format_date)

    private fun formatter(context: Context, patternRes: Int): DateTimeFormatter? =
        runCatching { DateTimeFormatter.ofPattern(context.getString(patternRes)).withZone(zone) }.getOrNull()

    fun format(createdAt: String): String =
        runCatching {
            val date = ZonedDateTime.parse(createdAt).withZoneSameInstant(zone)
            val formatter = if (date.year == currentYear) monthDayFormatter else dateFormatter
            date.format(checkNotNull(formatter))
        }.getOrDefault(createdAt).ifBlank { createdAt }
}

@Composable
fun rememberPerpsActivityDateFormatter(): PerpsActivityDateFormatter {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) { PerpsActivityDateFormatter(context) }
}

fun PerpsOrderItem.createdAtDateLabel(formatter: PerpsActivityDateFormatter): String = formatter.format(createdAt)

@Composable
fun PerpsActivityDateHeader(
    date: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = date,
        modifier = modifier,
        fontSize = 14.sp,
        fontWeight = FontWeight.W400,
        color = MixinAppTheme.colors.textAssist,
    )
}
