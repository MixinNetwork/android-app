package one.mixin.android.ui.setting.ui.components

import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import one.mixin.android.R
import one.mixin.android.vo.Plan
import one.mixin.android.widget.lottie.TlottieAnimation

@Composable
fun MembershipIcon(plan: Plan, modifier: Modifier = Modifier) {
    when (plan) {
        Plan.ADVANCE -> AdvanceIcon(modifier)
        Plan.ELITE -> EliteIcon(modifier)
        Plan.PROSPERITY -> ProsperityAnimation(modifier)
        else -> Icon(
            painter = painterResource(id = R.drawable.ic_avatar_place_holder),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = modifier
        )
    }
}

@Composable
fun MembershipIcon(plan: String, modifier: Modifier = Modifier) {
    when (plan) {
        "basic" -> AdvanceIcon(modifier)
        "standard" -> EliteIcon(modifier)
        else -> ProsperityAnimation(modifier)
    }
}

@Composable
private fun AdvanceIcon(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(id = R.drawable.ic_membership_advance),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier
    )
}

@Composable
private fun EliteIcon(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(id = R.drawable.ic_membership_elite),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier
    )
}

@Composable
private fun ProsperityAnimation(modifier: Modifier = Modifier) {
    TlottieAnimation(
        rawRes = R.raw.prosperity,
        iterations = Int.MAX_VALUE,
        modifier = modifier,
    )
}