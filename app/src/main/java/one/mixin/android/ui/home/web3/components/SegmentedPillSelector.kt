package one.mixin.android.ui.home.web3.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import one.mixin.android.compose.theme.MixinAppTheme
import kotlin.math.roundToInt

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
    var viewportWidth by remember { mutableIntStateOf(0) }
    // Share the track evenly when the labels fit and allow wider items to scroll.
    val itemMinWidth = if (fillMaxWidth && viewportWidth > 0 && labels.isNotEmpty()) {
        with(density) {
            val dividerWidth = if (showDividers) (labels.size - 1) * 1.dp.toPx() else 0f
            val availableWidth = viewportWidth - 2 * trackPadding.toPx() - dividerWidth
            (availableWidth / labels.size).coerceAtLeast(0f).toDp()
        }
    } else {
        0.dp
    }
    val itemBounds = remember(labels.size) { mutableStateListOf<Rect?>().apply { repeat(labels.size) { add(null) } } }
    val indicatorX = remember { Animatable(0f) }
    val indicatorWidth = remember { Animatable(0f) }
    var indicatorPlaced by remember { mutableStateOf(false) }
    val target = itemBounds.getOrNull(selectedIndex)

    LaunchedEffect(target) {
        target ?: return@LaunchedEffect
        if (!indicatorPlaced) {
            indicatorX.snapTo(target.left)
            indicatorWidth.snapTo(target.width)
            indicatorPlaced = true
        } else {
            val spec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            launch { indicatorX.animateTo(target.left, spec) }
            indicatorWidth.animateTo(target.width, spec)
        }
    }
    if (scrollState != null) {
        LaunchedEffect(selectedIndex, target, viewportWidth, scrollState.maxValue) {
            val bounds = target ?: return@LaunchedEffect
            if (viewportWidth <= 0) return@LaunchedEffect
            val centeredOffset = bounds.center.x + with(density) { trackPadding.toPx() } - viewportWidth / 2f
            scrollState.animateScrollTo(centeredOffset.roundToInt().coerceIn(0, scrollState.maxValue))
        }
    }

    val trackSize = if (fillMaxWidth) Modifier.fillMaxWidth().onSizeChanged { viewportWidth = it.width } else Modifier
    val trackScroll = if (scrollState != null) Modifier.horizontalScroll(scrollState) else Modifier
    Box(
        modifier = modifier
            .then(trackSize)
            .clip(RoundedCornerShape(pillHeight / 2 + trackPadding))
            .background(MixinAppTheme.colors.backgroundWindow),
    ) {
        Box(trackScroll.padding(trackPadding)) {
            if (indicatorPlaced) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(indicatorX.value.roundToInt(), 0) }
                        .layout { measurable, constraints ->
                            val width = indicatorWidth.value.roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
                            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                        }
                        .height(pillHeight)
                        .background(MixinAppTheme.colors.background, RoundedCornerShape(pillHeight / 2)),
                )
            }
            Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                labels.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    if (showDividers && index > 0) {
                        // Keep the divider's space when it borders the selected pill.
                        val showDivider = !selected && index - 1 != selectedIndex
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(12.dp)
                                .background(if (showDivider) MixinAppTheme.colors.borderColor else Color.Transparent),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .onPlaced { itemBounds[index] = it.boundsInParent() }
                            .widthIn(min = itemMinWidth)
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
            }
        }
    }
}

private val SelectorTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
