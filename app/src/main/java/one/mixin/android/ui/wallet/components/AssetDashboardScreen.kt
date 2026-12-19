package one.mixin.android.ui.wallet.components

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.CompositeDisposable
import one.mixin.android.Constants.Account.PREF_HAS_USED_ADD_WALLET
import one.mixin.android.Constants.Account.PREF_WALLET_CATEGORY_FILTER
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.databinding.ViewWalletTransactionsBottomBinding
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isImported
import one.mixin.android.db.web3.vo.isOwner
import one.mixin.android.db.web3.vo.isWatch
import one.mixin.android.event.WalletRefreshedEvent
import one.mixin.android.extension.openUrl
import one.mixin.android.session.Session
import one.mixin.android.tip.wc.WCChangeEvent
import one.mixin.android.tip.wc.WCSessionDeleteEvent
import one.mixin.android.ui.home.homeNavigationInset
import one.mixin.android.ui.home.homeNavigationScroll
import one.mixin.android.ui.wallet.alert.components.cardBackground
import one.mixin.android.vo.WalletCategory
import one.mixin.android.widget.BottomSheet

const val PREF_NAME = "wallet_info_card"
const val KEY_HIDE_PRIVACY_WALLET_INFO = "hide_privacy_wallet_info"
const val KEY_HIDE_COMMON_WALLET_INFO = "hide_common_wallet_info"
const val KEY_HIDE_SAFE_WALLET_INFO = "hide_safe_wallet_info"
const val KEY_SAFE_CATEGORY_BADGE_SEEN = "safe_category_badge_seen"
private const val KEY_ADDRESS_BOOK_BADGE_SEEN = "address_book_badge_seen"

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssetDashboardScreen(
    onWalletCardClick: (destination: WalletDestination) -> Unit,
    onAddWalletClick: () -> Unit,
    onAddressBookClick: () -> Unit,
    onUpgradePlan: () -> Unit,
) {
    val viewModel: AssetDistributionViewModel = hiltViewModel()
    val context = LocalContext.current
    val safeCreateGuidelineUrl: String = stringResource(R.string.safe_create_guideline_url)
    val safeLearnMoreUrl: String = stringResource(R.string.safe_learn_more_url)
    val importWalletTitle = stringResource(R.string.import_wallet_title)
    val importWalletDescription = stringResource(R.string.import_wallet_empty_description)
    val importWalletGuideUrl = stringResource(R.string.import_mnemonic_phrase_url)
    val watchWalletDescription = stringResource(R.string.watch_wallet_empty_description)
    val watchWalletGuideUrl = stringResource(R.string.watch_wallet_guide_url)
    val importWalletIconRes = R.drawable.ic_import_wallet
    val watchWalletIconRes = R.drawable.ic_add_watch_wallet
    val prefs = remember { context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) }
    val hidePrivacyWalletInfo = remember { mutableStateOf(prefs.getBoolean(KEY_HIDE_PRIVACY_WALLET_INFO, false)) }
    val hideCommonWalletInfo = remember { mutableStateOf(prefs.getBoolean(KEY_HIDE_COMMON_WALLET_INFO, false)) }
    val hideSafeWalletInfo = remember { mutableStateOf(prefs.getBoolean(KEY_HIDE_SAFE_WALLET_INFO, false)) }
    val hasSeenSafeCategoryBadge = remember { mutableStateOf(prefs.getBoolean(KEY_SAFE_CATEGORY_BADGE_SEEN, false)) }
    val addWalletClicked = remember { mutableStateOf(prefs.getBoolean(PREF_HAS_USED_ADD_WALLET, false)) }
    val hasSeenAddressBookBadge = remember { mutableStateOf(prefs.getBoolean(KEY_ADDRESS_BOOK_BADGE_SEEN, false)) }
    val wallets by viewModel.wallets.collectAsStateWithLifecycle()
    val connectedWalletIds by viewModel.connectedWalletIds.collectAsStateWithLifecycle()
    var selectedCategory by remember { mutableStateOf<String?>(prefs.getString(PREF_WALLET_CATEGORY_FILTER, null)) }
    var isWalletInfoCardVisible by remember { mutableStateOf(true) }

    var refreshTrigger by remember { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val disposables =
            CompositeDisposable().apply {
                add(
                    RxBus.listen(WalletRefreshedEvent::class.java)
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe { _ ->
                            refreshTrigger++
                        },
                )
                add(
                    RxBus.listen(WCChangeEvent::class.java)
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe { _ ->
                            viewModel.refreshConnectedWalletIds()
                        },
                )
                add(
                    RxBus.listen(WCSessionDeleteEvent::class.java)
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe { _ ->
                            viewModel.refreshConnectedWalletIds()
                        },
                )
            }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            disposables.dispose()
        }
    }

    LaunchedEffect(refreshTrigger) {
        viewModel.loadWallets()
    }

    LaunchedEffect(selectedCategory, wallets.size) {
        isWalletInfoCardVisible = false
        withFrameNanos { }
        isWalletInfoCardVisible = true
    }

    MixinAppTheme {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.Wallets),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MixinAppTheme.colors.textPrimary,
                    modifier = Modifier
                        .height(56.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                )
                Spacer(modifier = Modifier.weight(1f))
                Row(
                    modifier = Modifier.offset(x = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        if (!addWalletClicked.value) {
                            addWalletClicked.value = true
                            prefs.edit { putBoolean(PREF_HAS_USED_ADD_WALLET, true) }
                        }
                        onAddWalletClick()
                    }) {
                        Box {
                            Icon(
                                painter = painterResource(R.drawable.ic_add_black_24dp),
                                contentDescription = null,
                                tint = MixinAppTheme.colors.icon,
                            )
                            if (!addWalletClicked.value) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(6.dp)
                                        .background(color = Color.Red, shape = CircleShape)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = {
                        val menuBinding = ViewWalletTransactionsBottomBinding.bind(
                            View.inflate(ContextThemeWrapper(context, R.style.Custom), R.layout.view_wallet_transactions_bottom, null),
                        )
                        val bottomSheet = BottomSheet.Builder(context).setCustomView(menuBinding.root).create()
                        menuBinding.hide.setText(R.string.Address_Book)
                        menuBinding.hide.setOnClickListener {
                            bottomSheet.dismiss()
                            if (!hasSeenAddressBookBadge.value) {
                                hasSeenAddressBookBadge.value = true
                                prefs.edit { putBoolean(KEY_ADDRESS_BOOK_BADGE_SEEN, true) }
                            }
                            onAddressBookClick()
                        }
                        menuBinding.cancel.setOnClickListener { bottomSheet.dismiss() }
                        bottomSheet.show()
                    }) {
                        Box {
                            Icon(
                                painter = painterResource(R.drawable.ic_more),
                                contentDescription = stringResource(R.string.More),
                                tint = MixinAppTheme.colors.icon,
                            )
                            if (!hasSeenAddressBookBadge.value) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(6.dp)
                                        .background(color = Color.Red, shape = CircleShape)
                                )
                            }
                        }
                    }
                }
            }
            val hasImportedWallets = wallets.any { it.isImported() }
            val hasWatchWallets = wallets.any { it.isWatch() }
            val hasSafeWallets = wallets.any { it.category == WalletCategory.MIXIN_SAFE.value }
            val filteredWallets = remember(wallets, selectedCategory) {
                wallets.filter { wallet ->
                    shouldShowWallet(
                        wallet = wallet,
                        selectedCategory = selectedCategory,
                    )
                }
            }
            val showTotalAssetsCard = selectedCategory == null || filteredWallets.isNotEmpty()

            WalletCategoryFilter(
                selectedCategory = selectedCategory,
                hasImported = true,
                hasWatch = true,
                hasSafe = true,
                showSafeBadge = !hasSeenSafeCategoryBadge.value,
                onCategorySelected = {
                    isWalletInfoCardVisible = false
                    if (it == WalletCategory.MIXIN_SAFE.value) {
                        prefs.edit { putBoolean(KEY_SAFE_CATEGORY_BADGE_SEEN, true) }
                        hasSeenSafeCategoryBadge.value = true
                    }
                    prefs.edit {
                        if (it.isNullOrBlank()) {
                            remove(PREF_WALLET_CATEGORY_FILTER)
                        } else {
                            putString(PREF_WALLET_CATEGORY_FILTER, it)
                        }
                    }
                    selectedCategory = it
                }
            )
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .homeNavigationScroll()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = homeNavigationInset())
            ) {
                if (showTotalAssetsCard) {
                    TotalAssetsCard(selectedCategory = selectedCategory)
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (selectedCategory == "import" && !hasImportedWallets) {
                    WalletEmptyGuideCard(
                        title = importWalletTitle,
                        description = importWalletDescription,
                        iconRes = importWalletIconRes,
                        primaryActionText = stringResource(R.string.Import),
                        onPrimaryActionClick = onAddWalletClick,
                        onLearnMoreClick = {
                            context.openUrl(importWalletGuideUrl)
                        },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (selectedCategory == "watch" && !hasWatchWallets) {
                    WalletEmptyGuideCard(
                        title = stringResource(R.string.add_watch_address),
                        description = watchWalletDescription,
                        iconRes = watchWalletIconRes,
                        primaryActionText = stringResource(R.string.Add),
                        onPrimaryActionClick = onAddWalletClick,
                        onLearnMoreClick = {
                            context.openUrl(watchWalletGuideUrl)
                        },
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                // Privacy wallet - always show if no filter or "all" selected
                if (selectedCategory == null) {
                    WalletCard(
                        destination = WalletDestination.Privacy,
                        onClick = { onWalletCardClick.invoke(WalletDestination.Privacy) }
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (selectedCategory == WalletCategory.MIXIN_SAFE.value && !hasSafeWallets) {
                    if (Session.getAccount()?.membership?.isMembership() == true) {
                        CreateSafeCard(
                            onCreateClick = {
                                context.openUrl(safeCreateGuidelineUrl)
                            },
                        )
                    } else {
                        UpgradeSafeCard(
                            onUpgradeClick = {
                                onUpgradePlan.invoke()
                            },
                            onLearnMoreClick = {
                                context.openUrl(safeLearnMoreUrl)
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                filteredWallets.forEach { wallet ->
                    val isWalletConnected = wallet.id in connectedWalletIds
                    if (wallet.category == WalletCategory.MIXIN_SAFE.value) {
                        WalletCard(
                            name = wallet.name,
                            destination = WalletDestination.Safe(wallet.id, wallet.isOwner(), wallet.safeChainId, wallet.safeUrl),
                            onClick = { onWalletCardClick.invoke(WalletDestination.Safe(wallet.id, wallet.isOwner(), wallet.safeChainId, wallet.safeUrl)) }
                        )
                    } else if (wallet.isWatch()) {
                        WalletCard(
                            name = wallet.name,
                            destination = WalletDestination.Watch(wallet.id, wallet.category),
                            isConnected = isWalletConnected,
                            onClick = { onWalletCardClick.invoke(WalletDestination.Watch(wallet.id, wallet.category)) }
                        )
                    } else if (wallet.isImported()) {
                        WalletCard(
                            name = wallet.name,
                            hasLocalPrivateKey = wallet.hasLocalPrivateKey,
                            destination = WalletDestination.Import(wallet.id, wallet.category),
                            isConnected = isWalletConnected,
                            onClick = { onWalletCardClick.invoke(WalletDestination.Import(wallet.id, wallet.category)) },
                        )
                    } else {
                        WalletCard(
                            name = wallet.name,
                            destination = WalletDestination.Classic(wallet.id),
                            isConnected = isWalletConnected,
                            onClick = { onWalletCardClick.invoke(WalletDestination.Classic(wallet.id)) }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (isWalletInfoCardVisible && (!hidePrivacyWalletInfo.value || !hideCommonWalletInfo.value || !hideSafeWalletInfo.value)) {
                    Spacer(modifier = Modifier.weight(1f))
                    WalletInfoCard(
                        hidePrivacyWalletInfo = hidePrivacyWalletInfo.value,
                        hideCommonWalletInfo = hideCommonWalletInfo.value,
                        hideSafeWalletInfo = hideSafeWalletInfo.value,
                        onPrivacyClose = {
                            hidePrivacyWalletInfo.value = true
                            prefs.edit { putBoolean(KEY_HIDE_PRIVACY_WALLET_INFO, true) }
                        },
                        onCommonClose = {
                            hideCommonWalletInfo.value = true
                            prefs.edit { putBoolean(KEY_HIDE_COMMON_WALLET_INFO, true) }
                        },
                        onSafeClose = {
                            hideSafeWalletInfo.value = true
                            prefs.edit { putBoolean(KEY_HIDE_SAFE_WALLET_INFO, true) }
                        }
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun shouldShowWallet(
    wallet: WalletItem,
    selectedCategory: String?,
): Boolean {
    return when (selectedCategory) {
        null -> wallet.category != WalletCategory.MIXIN_SAFE.value && wallet.category != WalletCategory.WATCH_ADDRESS.value
        WalletCategory.MIXIN_SAFE.value -> wallet.category == WalletCategory.MIXIN_SAFE.value
        WalletCategory.CLASSIC.value -> wallet.category == WalletCategory.CLASSIC.value
        "import" -> wallet.isImported()
        "watch" -> wallet.isWatch()
        else -> true
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WalletInfoCard(
    hidePrivacyWalletInfo: Boolean,
    hideCommonWalletInfo: Boolean,
    hideSafeWalletInfo: Boolean,
    onPrivacyClose: () -> Unit,
    onCommonClose: () -> Unit,
    onSafeClose: () -> Unit,
) {
    val context = LocalContext.current
    val privacyWalletUrl: String = stringResource(R.string.url_privacy_wallet)
    val classicWalletUrl: String = stringResource(R.string.url_classic_wallet)
    val safeLearnMoreUrl: String = stringResource(R.string.safe_learn_more_url)

    // Build list of visible pages
    val pages = buildList {
        if (!hidePrivacyWalletInfo) add("privacy")
        if (!hideCommonWalletInfo) add("common")
        if (!hideSafeWalletInfo) add("safe")
    }

    val pageCount = pages.size
    if (pageCount == 0) return

    val pagerState = rememberPagerState(initialPage = 0) { pageCount }

    Box(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
                key = { page -> pages[page] },
            ) { page ->
                when (pages[page]) {
                    "privacy" -> PrivacyWalletInfo(
                        onLearnMoreClick = {
                            context.openUrl(privacyWalletUrl)
                        },
                        onClose = onPrivacyClose
                    )

                    "common" -> CommonWalletInfo(
                        onLearnMoreClick = {
                            context.openUrl(classicWalletUrl)
                        },
                        onClose = onCommonClose
                    )

                    "safe" -> SafeWalletInfo(
                        onLearnMoreClick = {
                            context.openUrl(safeLearnMoreUrl)
                        },
                        onClose = onSafeClose
                    )
                }
            }

            if (pageCount > 1) {
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    repeat(pageCount) { index ->
                        val isSelected = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .size(if (isSelected) 8.dp else 6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MixinAppTheme.colors.accent else MixinAppTheme.colors.borderColor
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WalletEmptyGuideCard(
    title: String,
    description: String,
    iconRes: Int?,
    primaryActionText: String,
    onPrimaryActionClick: () -> Unit,
    onLearnMoreClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MixinAppTheme.colors.textPrimary,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = description,
                    fontSize = 14.sp,
                    lineHeight = 17.5.sp,
                    color = MixinAppTheme.colors.textMinor,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            iconRes?.let { icon ->
                Image(
                    painter = painterResource(id = icon),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MixinAppTheme.colors.backgroundWindow,
                    shape = RoundedCornerShape(16.dp)
                ),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                    .clickable { onPrimaryActionClick() }
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = primaryActionText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MixinAppTheme.colors.accent,
                    modifier = Modifier
                        .padding(6.dp)
                        .clip(RoundedCornerShape(bottomStart = 16.dp, topStart = 16.dp))
                )
            }
            Spacer(
                modifier = Modifier
                    .width(2.dp)
                    .height(24.dp)
                    .background(Color.Black.copy(alpha = 0.05f))
                    .align(Alignment.CenterVertically)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                    .clickable { onLearnMoreClick() }
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.Learn_More),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MixinAppTheme.colors.textPrimary,
                    modifier = Modifier
                        .padding(6.dp)
                        .clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                )

                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_top_right_small),
                    contentDescription = null,
                    tint = MixinAppTheme.colors.backgroundDark,
                    modifier = Modifier
                        .size(8.dp)
                        .align(Alignment.TopEnd)
                )
            }
        }
    }
}

@Composable
fun PrivacyWalletInfo(
    onLearnMoreClick: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.Whats_Privacy_Wallet),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MixinAppTheme.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )

            Image(
                painter = painterResource(id = R.drawable.ic_close_grey),
                contentDescription = stringResource(R.string.Close),
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onClose() }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.Privacy_Wallet_Description),
                fontSize = 14.sp,
                color = MixinAppTheme.colors.textMinor,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Image(
                painter = painterResource(id = R.drawable.ic_privacy),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onLearnMoreClick() }
        ) {
            Text(
                text = stringResource(R.string.Learn_More),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MixinAppTheme.colors.accent
            )
        }
    }
}

@Composable
fun SafeWalletInfo(
    onLearnMoreClick: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.Whats_Safe_Wallet),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MixinAppTheme.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )

            Image(
                painter = painterResource(id = R.drawable.ic_close_grey),
                contentDescription = stringResource(R.string.Close),
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onClose() }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.Safe_Wallet_Description),
                fontSize = 14.sp,
                color = MixinAppTheme.colors.textMinor,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Image(
                painter = painterResource(id = R.drawable.ic_safe),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onLearnMoreClick() }
        ) {
            Text(
                text = stringResource(R.string.Learn_More),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MixinAppTheme.colors.accent
            )
        }
    }
}

@Composable
fun CommonWalletInfo(
    onLearnMoreClick: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.Whats_Common_Wallet),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MixinAppTheme.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )

            Image(
                painter = painterResource(id = R.drawable.ic_close_grey),
                contentDescription = stringResource(R.string.Close),
                modifier = Modifier
                    .size(16.dp)
                    .clickable { onClose() }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.Common_Wallet_Description),
                fontSize = 14.sp,
                color = MixinAppTheme.colors.textMinor,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Image(
                painter = painterResource(id = R.drawable.ic_common),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { onLearnMoreClick() }
        ) {
            Text(
                text = stringResource(R.string.Learn_More),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MixinAppTheme.colors.accent
            )
        }
    }
}

@Composable
fun UpgradeSafeCard(
    onUpgradeClick: () -> Unit,
    onLearnMoreClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {

        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.Upgrade_Plan),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MixinAppTheme.colors.textPrimary,
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.Upgrade_Safe_Description),
                    fontSize = 14.sp,
                    lineHeight = 17.5.sp,
                    color = MixinAppTheme.colors.textMinor,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))

            Image(
                painter = painterResource(id = R.drawable.ic_safe),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MixinAppTheme.colors.backgroundWindow,
                    shape = RoundedCornerShape(16.dp)
                ),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                    .clickable { onUpgradeClick() }
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = stringResource(R.string.Upgrade),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MixinAppTheme.colors.accent,
                    modifier = Modifier
                        .padding(6.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))

            }
            Spacer(
                modifier = Modifier
                    .width(2.dp)
                    .height(24.dp)
                    .background(Color.Black.copy(alpha = 0.05f))
                    .align(Alignment.CenterVertically)
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                    .clickable { onLearnMoreClick() }
                    .padding(6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.Learn_More),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MixinAppTheme.colors.textPrimary,
                    modifier = Modifier
                        .padding(6.dp)
                )

                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_top_right_small),
                    contentDescription = null,
                    tint = MixinAppTheme.colors.backgroundDark,
                    modifier = Modifier
                        .size(8.dp)
                        .align(Alignment.TopEnd)
                )
            }
        }
    }
}

@Composable
fun CreateSafeCard(
    onCreateClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .cardBackground(MixinAppTheme.colors.background, MixinAppTheme.colors.borderColor)
            .padding(16.dp)
    ) {


        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.Create_Safe),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MixinAppTheme.colors.textPrimary,
                )

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.Create_Safe_Description),
                    fontSize = 14.sp,
                    lineHeight = 17.5.sp,
                    color = MixinAppTheme.colors.textMinor
                )
            }

            Image(
                painter = painterResource(id = R.drawable.ic_safe),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(
                    color = MixinAppTheme.colors.accent,
                    shape = RoundedCornerShape(16.dp)
                )
                .clickable { onCreateClick() }
                .padding(6.dp),
        ) {
            Text(
                text = stringResource(R.string.Guideline),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(6.dp),
            )
            Icon(
                painter = painterResource(id = R.drawable.ic_arrow_top_right_small),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .size(8.dp)
                    .align(Alignment.TopEnd)
            )
        }
    }
}

@Preview
@Composable
fun CardPreview() {
    Column {
        CreateSafeCard {}
        Spacer(modifier = Modifier.height(8.dp))
        UpgradeSafeCard({}, {})
    }
}
