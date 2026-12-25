package one.mixin.android.ui.home.web3.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import one.mixin.android.compose.theme.MixinAppTheme
import kotlin.math.max
import kotlin.math.roundToInt

private val SegmentedPillIndicatorSpec = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = 0.001f,
)

/**
 * Pill position for [SegmentedPillSelector]. Item geometry is written by the selector's measure pass into plain
 * fields, so layout never feeds back into composition; [targetIndex] and [progress] are only read during layout.
 */
private class SegmentedPillIndicatorState(selectedIndex: Int) {
    var itemLefts = IntArray(0)
        private set
    var itemWidths = IntArray(0)
        private set
    var targetIndex by mutableIntStateOf(selectedIndex)
        private set
    val progress = Animatable(1f)
    var displayedLeft = 0f
    var displayedWidth = 0f
    var measured = false
    private var fromLeft = 0f
    private var fromWidth = 0f

    fun ensureCapacity(count: Int) {
        if (itemLefts.size != count) {
            itemLefts = IntArray(count)
            itemWidths = IntArray(count)
        }
    }

    fun itemCenter(index: Int): Float? =
        if (measured && index in itemLefts.indices) itemLefts[index] + itemWidths[index] / 2f else null

    /** Interpolates from where the pill was when the selection changed toward the target item. */
    fun resolve(targetLeft: Int, targetWidth: Int, fraction: Float) {
        displayedLeft = fromLeft + (targetLeft - fromLeft) * fraction
        displayedWidth = fromWidth + (targetWidth - fromWidth) * fraction
    }

    suspend fun animateTo(index: Int) {
        if (index != targetIndex) {
            fromLeft = displayedLeft
            fromWidth = displayedWidth
            // Reset progress before moving the target so no frame shows the pill at the new item early.
            progress.snapTo(if (measured) 0f else 1f)
            targetIndex = index
        }
        progress.animateTo(1f, SegmentedPillIndicatorSpec)
    }
}

@Composable
fun SegmentedPillSelector(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fillMaxWidth: Boolean = true,
    pillHeight: Dp = 36.dp,
    trackPadding: Dp = 3.dp,
    itemHorizontalPadding: Dp = 8.dp,
    fontSize: TextUnit = 14.sp,
    showDividers: Boolean = true,
    unselectedTextColor: Color = MixinAppTheme.colors.textPrimary,
) {
    val density = LocalDensity.current
    val scrollState = if (fillMaxWidth) rememberScrollState() else null
    val indicator = remember { SegmentedPillIndicatorState(selectedIndex) }

    LaunchedEffect(selectedIndex, scrollState) {
        if (scrollState != null) {
            launch {
                snapshotFlow { scrollState.viewportSize to scrollState.maxValue }
                    .collectLatest { (viewportWidth, maxScroll) ->
                        if (viewportWidth <= 0) return@collectLatest
                        val center = indicator.itemCenter(selectedIndex) ?: return@collectLatest
                        val centeredOffset = center + with(density) { trackPadding.toPx() } - viewportWidth / 2f
                        scrollState.animateScrollTo(centeredOffset.roundToInt().coerceIn(0, maxScroll))
                    }
            }
        }
        indicator.animateTo(selectedIndex)
    }

    val trackSize = if (fillMaxWidth) Modifier.fillMaxWidth() else Modifier
    // fillMaxWidth before horizontalScroll keeps the viewport width as the content's minWidth,
    // so items can share the track evenly within the same measure pass.
    val contentModifier = if (scrollState != null) {
        Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(trackPadding)
            .selectableGroup()
    } else {
        Modifier
            .padding(trackPadding)
            .selectableGroup()
    }
    Box(
        modifier = modifier
            .then(trackSize)
            .clip(RoundedCornerShape(pillHeight / 2 + trackPadding))
            .background(MixinAppTheme.colors.backgroundWindow),
    ) {
        Layout(
            modifier = contentModifier,
            content = {
                Box(
                    modifier = Modifier
                        .height(pillHeight)
                        .background(MixinAppTheme.colors.background, RoundedCornerShape(pillHeight / 2)),
                )
                labels.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    Box(
                        modifier = Modifier
                            .height(pillHeight)
                            .selectable(
                                selected = selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                            ) { onSelect(index) }
                            .padding(horizontal = itemHorizontalPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = SelectorTextStyle,
                            fontSize = fontSize,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MixinAppTheme.colors.textPrimary else unselectedTextColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (showDividers) {
                    for (index in 1 until labels.size) {
                        // Hide the divider next to the selected pill.
                        val showDivider = index != selectedIndex && index - 1 != selectedIndex
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(12.dp)
                                .background(if (showDivider) MixinAppTheme.colors.borderColor else Color.Transparent),
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val count = labels.size
            val dividerCount = if (showDividers) max(count - 1, 0) else 0
            val dividerPlaceables = List(dividerCount) {
                measurables[1 + count + it].measure(Constraints(maxHeight = constraints.maxHeight))
            }
            val dividersWidth = dividerPlaceables.sumOf { it.width }
            // Share the track evenly when all options fit; narrower screens or large fonts fall back to horizontal scroll.
            val itemMinWidth = if (fillMaxWidth && count > 0) ((constraints.minWidth - dividersWidth) / count).coerceAtLeast(0) else 0
            val itemConstraints = Constraints(minWidth = itemMinWidth, maxHeight = constraints.maxHeight)
            val itemPlaceables = List(count) { measurables[1 + it].measure(itemConstraints) }

            indicator.ensureCapacity(count)
            var x = 0
            var height = constraints.minHeight
            for (i in 0 until count) {
                if (showDividers && i > 0) {
                    height = max(height, dividerPlaceables[i - 1].height)
                    x += dividerPlaceables[i - 1].width
                }
                indicator.itemLefts[i] = x
                indicator.itemWidths[i] = itemPlaceables[i].width
                height = max(height, itemPlaceables[i].height)
                x += itemPlaceables[i].width
            }
            val width = max(x, constraints.minWidth)

            val indicatorPlaceable = if (count > 0) {
                val target = indicator.targetIndex.coerceIn(0, count - 1)
                indicator.resolve(indicator.itemLefts[target], indicator.itemWidths[target], indicator.progress.value)
                indicator.measured = true
                val indicatorWidth = indicator.displayedWidth.roundToInt().coerceAtLeast(0)
                measurables[0].measure(Constraints(minWidth = indicatorWidth, maxWidth = indicatorWidth, maxHeight = constraints.maxHeight))
            } else {
                null
            }

            layout(width, height) {
                indicatorPlaceable?.placeRelative(indicator.displayedLeft.roundToInt(), 0)
                for (i in 0 until count) {
                    if (showDividers && i > 0) {
                        val divider = dividerPlaceables[i - 1]
                        divider.placeRelative(indicator.itemLefts[i] - divider.width, (height - divider.height) / 2)
                    }
                    val item = itemPlaceables[i]
                    item.placeRelative(indicator.itemLefts[i], (height - item.height) / 2)
                }
            }
        }
    }
}

private val SelectorTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
