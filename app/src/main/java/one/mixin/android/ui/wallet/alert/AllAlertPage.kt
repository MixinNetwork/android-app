package one.mixin.android.ui.wallet.alert

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.ui.home.web3.components.PageScaffold
import one.mixin.android.ui.wallet.alert.components.AlertGroupItem
import one.mixin.android.ui.wallet.alert.components.AssetFilter
import one.mixin.android.ui.wallet.alert.vo.Alert
import one.mixin.android.ui.wallet.alert.vo.CoinItem

@Composable
fun AllAlertPage(coins: Set<CoinItem>?, openFilter: () -> Unit, pop: () -> Unit, to: () -> Unit, onEdit: (Alert) -> Unit) {
    val viewModel = hiltViewModel<AlertViewModel>()
    val alertGroupsFlow = remember(coins) {
        if (coins.isNullOrEmpty()) {
            viewModel.alertGroups()
        } else {
            viewModel.alertGroups(coins.map { it.coinId })
        }
    }
    val alertGroups by alertGroupsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val coinIds = remember(alertGroups) { alertGroups.map { it.coinId } }
    val alertsFlow = remember(coinIds) { viewModel.alertsByCoinIds(coinIds) }
    val alertsByCoinId by alertsFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
    val context = LocalContext.current
    val quoteColorPref = remember(context) {
        context.defaultSharedPreferences.getBoolean(Constants.Account.PREF_QUOTE_COLOR, false)
    }

    PageScaffold(
        title = stringResource(id = R.string.Price_Alerts),
        verticalScrollable = false,
        pop = pop,
    ) {
        if (alertGroups.isEmpty()) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .fillMaxSize()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AssetFilter(coins, openFilter)
                    TextButton(
                        onClick = to,
                        modifier = Modifier.wrapContentSize(),
                    ) {
                        Image(
                            modifier = Modifier.size(18.dp),
                            painter = painterResource(R.drawable.ic_alert_add),
                            contentDescription = null,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.Add_Alert), color = Color(0xFF3D75E3)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Image(painter = painterResource(R.drawable.ic_empty_file), contentDescription = null)
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(text = stringResource(R.string.NO_ALERTS), color = MixinAppTheme.colors.textRemarks)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssetFilter(coins, openFilter)
                TextButton(
                    onClick = to,
                    modifier = Modifier.wrapContentSize(),
                ) {
                    Image(
                        modifier = Modifier.size(18.dp),
                        painter = painterResource(R.drawable.ic_alert_add),
                        contentDescription = null,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.Add_Alert), color = Color(0xFF3D75E3)
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .padding(horizontal = 10.dp)
                    .fillMaxSize()
            ) {
                itemsIndexed(
                    items = alertGroups,
                    key = { _, group -> group.coinId },
                    contentType = { _, _ -> "alert_group" },
                ) { index, group ->
                    AlertGroupItem(
                        alertGroup = group,
                        alerts = alertsByCoinId[group.coinId].orEmpty(),
                        initiallyExpanded = index == 0,
                        quoteColorPref = quoteColorPref,
                        onEdit = onEdit,
                        onUpdate = { alertId, action -> viewModel.updateAlert(alertId, action) },
                    )
                }
            }
        }
    }
}

