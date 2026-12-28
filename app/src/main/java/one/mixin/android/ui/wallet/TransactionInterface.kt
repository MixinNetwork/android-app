package one.mixin.android.ui.wallet

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.FragmentNavigator
import androidx.navigation.fragment.findNavController
import com.skydoves.balloon.BalloonAnimation
import com.skydoves.balloon.createBalloon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import one.mixin.android.BuildConfig
import one.mixin.android.R
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.databinding.FragmentTransactionBinding
import one.mixin.android.extension.buildAmountSymbol
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.formatTransactionHash
import one.mixin.android.extension.fullDate
import one.mixin.android.extension.isTransactionHashLike
import one.mixin.android.extension.navigate
import one.mixin.android.extension.navigateUp
import one.mixin.android.extension.numberFormat
import one.mixin.android.extension.numberFormat2
import one.mixin.android.extension.priceFormat2
import one.mixin.android.extension.textColor
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.session.Session
import one.mixin.android.ui.common.showUserBottom
import one.mixin.android.ui.home.inscription.InscriptionActivity
import one.mixin.android.vo.Fiats
import one.mixin.android.vo.SnapshotItem
import one.mixin.android.vo.Ticker
import one.mixin.android.vo.notMessengerUser
import one.mixin.android.vo.safe.SafeSnapshotType
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.widget.linktext.RoundBackgroundColorSpan
import java.math.BigDecimal

interface TransactionInterface {
    fun initView(
        fragment: Fragment,
        contentBinding: FragmentTransactionBinding,
        lifecycleScope: CoroutineScope,
        walletViewModel: WalletViewModel,
        assetId: String?,
        snapshotId: String?,
        tokenItem: TokenItem?,
        snapshotItem: SnapshotItem?,
    ) {
        if (snapshotItem == null || tokenItem == null) {
            if (snapshotId != null && assetId != null) {
                lifecycleScope.launch {
                    val asset = walletViewModel.simpleAssetItem(assetId)
                    val snapshot = walletViewModel.snapshotLocal(assetId, snapshotId)
                    if (asset == null || snapshot == null) {
                        toast(R.string.Data_error)
                    } else {
                        contentBinding.avatarVa.setOnClickListener {
                            clickAvatar(fragment, asset, snapshot.inscriptionHash)
                        }
                        updateUI(fragment, contentBinding, lifecycleScope, walletViewModel, asset, snapshot)
                        fetchThatTimePrice(
                            fragment,
                            lifecycleScope,
                            walletViewModel,
                            contentBinding,
                            asset.assetId,
                            snapshot,
                        )
                        refreshIncompleteSnapshot(
                            fragment,
                            contentBinding,
                            lifecycleScope,
                            walletViewModel,
                            snapshot,
                            asset,
                        )
                    }
                }
            } else {
                toast(R.string.Data_error)
            }
        } else {
            contentBinding.avatarVa.setOnClickListener {
                clickAvatar(fragment, tokenItem, snapshotItem.inscriptionHash)
            }
            updateUI(fragment, contentBinding, lifecycleScope, walletViewModel, tokenItem, snapshotItem)
            if (snapshotItem.label.isNullOrBlank() && snapshotItem.withdrawal != null) {
                lifecycleScope.launch {
                    val mapped = walletViewModel.mapSnapshotItem(snapshotItem, tokenItem.chainId)
                    if (!mapped.label.isNullOrBlank() && !checkDestroyed(fragment)) {
                        updateUI(fragment, contentBinding, lifecycleScope, walletViewModel, tokenItem, mapped)
                    }
                }
            }
            fetchThatTimePrice(
                fragment,
                lifecycleScope,
                walletViewModel,
                contentBinding,
                tokenItem.assetId,
                snapshotItem,
            )
            refreshIncompleteSnapshot(
                fragment,
                contentBinding,
                lifecycleScope,
                walletViewModel,
                snapshotItem,
                tokenItem,
            )
        }
    }

    private fun clickAvatar(
        fragment: Fragment,
        asset: TokenItem,
        inscriptionHash: String?,
    ) {
        val curActivity = fragment.requireActivity()
        if (inscriptionHash != null) {
            InscriptionActivity.show(curActivity, inscriptionHash)
        } else if (curActivity is WalletActivity) {
            if ((fragment.findNavController().previousBackStackEntry?.destination as FragmentNavigator.Destination?)?.label == AllTransactionsFragment.TAG) {
                fragment.view?.navigate(
                    R.id.action_transaction_fragment_to_transactions,
                    Bundle().apply { putParcelable(TransactionsFragment.ARGS_ASSET, asset) },
                )
            } else {
                fragment.view?.navigateUp()
            }
        } else {
            val back = kotlin.runCatching {
                return@runCatching fragment.parentFragmentManager.let { fm ->
                    val backStackEntryCount = fm.backStackEntryCount
                    fm.getBackStackEntryAt(backStackEntryCount - 2).name == AllTransactionsFragment.TAG
                }
            }.getOrElse {
                false
            }
            if (back) {
                fragment.parentFragmentManager.popBackStack()
            } else {
                WalletActivity.showWithToken(curActivity, asset, WalletActivity.Destination.Transactions)
            }
        }
    }

    private fun fetchThatTimePrice(
        fragment: Fragment,
        lifecycleScope: CoroutineScope,
        walletViewModel: WalletViewModel,
        contentBinding: FragmentTransactionBinding,
        assetId: String,
        snapshot: SnapshotItem,
    ) = lifecycleScope.launch {
        if (checkDestroyed(fragment)) return@launch

        contentBinding.thatVa.displayedChild = POS_PB
        handleMixinResponse(
            invokeNetwork = { walletViewModel.ticker(assetId, snapshot.createdAt) },
            successBlock = {
                if (checkDestroyed(fragment)) return@handleMixinResponse

                val ticker = it.data
                if (ticker != null) {
                    updateTickerText(contentBinding, ticker, fragment, snapshot)
                } else {
                    showRetry(
                        fragment,
                        lifecycleScope,
                        walletViewModel,
                        contentBinding,
                        assetId,
                        snapshot,
                    )
                }
            },
            exceptionBlock = {
                showRetry(
                    fragment,
                    lifecycleScope,
                    walletViewModel,
                    contentBinding,
                    assetId,
                    snapshot,
                )
                return@handleMixinResponse false
            },
            failureBlock = {
                showRetry(
                    fragment,
                    lifecycleScope,
                    walletViewModel,
                    contentBinding,
                    assetId,
                    snapshot,
                )
                return@handleMixinResponse false
            },
        )
    }

    fun updateTickerText(
        contentBinding: FragmentTransactionBinding,
        ticker: Ticker,
        fragment: Fragment,
        snapshot: SnapshotItem,
    ) {
        if (checkDestroyed(fragment)) return

        contentBinding.thatVa.displayedChild = POS_TEXT
        contentBinding.thatTv.apply {
            text =
                if (ticker.priceUsd == "0") {
                    fragment.getString(R.string.value_then, fragment.getString(R.string.NA))
                } else {
                    val amount =
                        (BigDecimal(snapshot.amount).abs() * ticker.priceFiat()).numberFormat2()
                    val pricePerUnit =
                        if (BuildConfig.DEBUG) {
                            "(${Fiats.getSymbol()}${
                                ticker.priceFiat().priceFormat2()
                            }/${snapshot.assetSymbol})"
                        } else {
                            ""
                        }
                    fragment.getString(
                        R.string.value_then,
                        "${Fiats.getSymbol()}$amount $pricePerUnit",
                    )
                }
            fragment.context?.let { c ->
                setTextColor(c.colorFromAttribute(R.attr.text_assist))
                setOnClickListener {
                    if (checkDestroyed(fragment)) return@setOnClickListener

                    val balloon =
                        createBalloon(c) {
                            setArrowSize(10)
                            setHeight(45)
                            setCornerRadius(4f)
                            setAlpha(0.9f)
                            setAutoDismissDuration(3000L)
                            setBalloonAnimation(BalloonAnimation.FADE)
                            setText(fragment.getString(R.string.wallet_transaction_that_time_value_tip))
                            setTextColorResource(R.color.white)
                            setPaddingLeft(10)
                            setPaddingRight(10)
                            setBackgroundColorResource(R.color.colorLightBlue)
                            setLifecycleOwner(fragment.viewLifecycleOwner)
                        }
                    balloon.showAlignTop(this)
                }
            }
        }
    }

    private fun showRetry(
        fragment: Fragment,
        lifecycleScope: CoroutineScope,
        walletViewModel: WalletViewModel,
        contentBinding: FragmentTransactionBinding,
        assetId: String,
        snapshot: SnapshotItem,
    ) {
        if (checkDestroyed(fragment)) return

        contentBinding.apply {
            thatVa.displayedChild = POS_TEXT
            thatTv.apply {
                text = fragment.getString(R.string.Click_to_retry)
                setTextColor(fragment.resources.getColor(R.color.colorDarkBlue, null))
                setOnClickListener {
                    fetchThatTimePrice(
                        fragment,
                        lifecycleScope,
                        walletViewModel,
                        contentBinding,
                        assetId,
                        snapshot,
                    )
                }
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateUI(
        fragment: Fragment,
        contentBinding: FragmentTransactionBinding,
        lifecycleScope: CoroutineScope,
        walletViewModel: WalletViewModel,
        asset: TokenItem,
        snapshot: SnapshotItem,
    ) {
        if (checkDestroyed(fragment)) return

        contentBinding.apply {
            fromUserItem.tag = snapshot
            fromUserItem.isVisible = false
            fromUserItem.setOnClickListener(null)
            fromTv.isVisible = true
            fromTv.text = null
            fromTv.textColor = fromTv.context.colorFromAttribute(R.attr.text_primary)
            fromUserItem.matchTextStyle(fromTv)
            fromTitle.setText(R.string.From)

            val amountVal = snapshot.amount.toFloatOrNull()
            val isPositive = if (amountVal == null) false else amountVal > 0
            if (snapshot.inscriptionHash.isNullOrEmpty()) {
                avatarVa.displayedChild = 0
                contentBinding.avatar.loadToken(asset)
                avatar
            } else {
                avatarVa.displayedChild = 1
                inscription.render(snapshot)
            }
            if (!snapshot.inscriptionHash.isNullOrEmpty()) {
                inscriptionHashLayout.isVisible = true
                idLayout.isVisible = true
                collectionLayout.isVisible = true
                inscriptionHashTv.text = snapshot.inscriptionHash
                idTv.text = "#${snapshot.sequence}"
                collectionTv.text = snapshot.name
            }

            val amountText =
                if (snapshot.inscriptionHash.isNullOrEmpty()) {
                    if (isPositive) {
                        "+${snapshot.amount.numberFormat()}"
                    } else {
                        snapshot.amount.numberFormat()
                    }
                } else {
                    if (isPositive) {
                        "+1"
                    } else {
                        "-1"
                    }
                }
            val amountColor =
                fragment.resources.getColor(
                    when {
                        snapshot.type == SafeSnapshotType.pending.name -> {
                            R.color.wallet_text_gray
                        }
                        isPositive -> {
                            R.color.wallet_green
                        }
                        else -> {
                            R.color.wallet_pink
                        }
                    },
                    null,
                )
            val symbolColor = fragment.requireContext().colorFromAttribute(R.attr.text_primary)
            valueTv.text = buildAmountSymbol(fragment.requireContext(), amountText, if (snapshot.inscriptionHash.isNullOrEmpty()) asset.symbol else "", amountColor, symbolColor)
            val amount = (BigDecimal(snapshot.amount).abs() * asset.priceFiat()).numberFormat2()
            val pricePerUnit =
                "(${Fiats.getSymbol()}${asset.priceFiat().priceFormat2()}/${snapshot.assetSymbol})"

            valueAsTv.text =
                fragment.getString(
                    R.string.value_now,
                    "${Fiats.getSymbol()}$amount $pricePerUnit",
                )
            transactionIdTv.text = snapshot.snapshotId
            transactionHashLayout.isVisible = !snapshot.transactionHash.isNullOrBlank()
            transactionHashTv.text = snapshot.transactionHash
            dateTv.text = snapshot.createdAt.fullDate()
            memoLl.isVisible = snapshot.formatMemo != null
            memoTv.text = snapshot.formatMemo?.utf ?: snapshot.formatMemo?.hex
            memoLayout.setOnClickListener {
                val memo = snapshot.formatMemo ?: return@setOnClickListener
                MemoBottomSheetDialogFragment.newInstance(memo).showNow(fragment.parentFragmentManager, MemoBottomSheetDialogFragment.TAG)
            }
            val type = snapshot.simulateType()
            when (type) {
                SafeSnapshotType.snapshot -> {
                    val opponentId = snapshot.opponentId
                    fromTitle.setText(if (isPositive) R.string.From else R.string.To)
                    fromTv.text =
                        if (opponentId.isBlank()) {
                            fromTv.textColor = fromTv.context.colorFromAttribute(R.attr.text_assist)
                            "N/A"
                        } else {
                            snapshot.opponentFullName?.takeIf { it.isNotBlank() } ?: opponentId
                        }
                    if (opponentId.isNotBlank() && !opponentId.startsWith("XIN", ignoreCase = true) && !opponentId.isTransactionHashLike()) {
                        lifecycleScope.launch {
                            val user = walletViewModel.refreshUser(opponentId, quiet = true) ?: return@launch
                            if (checkDestroyed(fragment) || fromUserItem.tag !== snapshot || user.notMessengerUser()) return@launch

                            fromUserItem.setContent(user)
                            fromUserItem.setOnClickListener {
                                if (user.userId != Session.getAccountId()) {
                                    showUserBottom(fragment.parentFragmentManager, user)
                                }
                            }
                            fromTv.isVisible = false
                            fromUserItem.isVisible = true
                        }
                    }
                }
                SafeSnapshotType.pending -> {
                    memoLl.isVisible = false
                    transactionIdLl.isVisible = false
                    transactionHashLayout.isVisible = false
                    confirmationLl.isVisible = true
                    val maxConfirmations = snapshot.assetConfirmations.coerceAtLeast(0)
                    val currentConfirmations = (snapshot.confirmations ?: 0)
                        .coerceAtLeast(0)
                        .coerceAtMost(maxConfirmations)
                    confirmationTv.text =
                        fragment.requireContext().resources.getQuantityString(
                            R.plurals.pending_confirmation,
                            currentConfirmations,
                            currentConfirmations,
                            maxConfirmations,
                        )
                    if (snapshot.deposit != null) {
                        hashLl.isVisible = true
                        hashTitle.text = fragment.getString(R.string.deposit_hash)
                        hashTv.text = snapshot.deposit.depositHash.formatTransactionHash()
                        if (snapshot.deposit.sender.isNotBlank()) {
                            fromTv.text = snapshot.deposit.sender
                        } else {
                            fromTv.text = "N/A"
                        }
                    }
                }
                SafeSnapshotType.deposit -> {
                    memoLl.isVisible = false
                    if (snapshot.deposit != null) {
                        hashLl.isVisible = true
                        hashTitle.text = fragment.getString(R.string.deposit_hash)
                        hashTv.text = snapshot.deposit.depositHash
                        if (snapshot.deposit.sender.isNotBlank()) {
                            fromTv.text = snapshot.deposit.sender
                        } else {
                            fromTv.text = "N/A"
                        }
                    }
                }
                SafeSnapshotType.withdrawal -> {
                    memoLl.isVisible = false
                    fromTitle.text = fragment.getString(R.string.To)
                    if (snapshot.withdrawal != null) {
                        hashLl.isVisible = true
                        hashTitle.text = fragment.getString(R.string.withdrawal_hash)
                        if (snapshot.withdrawal.withdrawalHash.isBlank()) {
                            hashTv.text = fragment.getString(R.string.withdrawal_pending)
                        } else {
                            hashTv.text = snapshot.withdrawal.withdrawalHash
                        }
                        fromTitle.text = fragment.getString(R.string.To)
                        if (snapshot.withdrawal.receiver.isNotBlank()) {
                            val label = snapshot.label
                            if (!label.isNullOrBlank()) {
                                val fullText = "${snapshot.withdrawal.receiver} $label"
                                val spannableString = SpannableString(fullText)
                                val start = fullText.lastIndexOf(label)
                                val end = start + label.length

                                val backgroundColor = Color.parseColor(WalletTransferLabelStyle.backgroundColorHex(label))
                                val backgroundColorSpan = RoundBackgroundColorSpan(backgroundColor, Color.WHITE)
                                spannableString.setSpan(RelativeSizeSpan(0.8f), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                spannableString.setSpan(backgroundColorSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                fromTv.text = spannableString
                            } else {
                                fromTv.text = snapshot.withdrawal.receiver
                            }
                        } else {
                            fromTv.text = "N/A"
                        }
                    }
                }
            }
        }
    }

    private fun refreshIncompleteSnapshot(
        fragment: Fragment,
        contentBinding: FragmentTransactionBinding,
        lifecycleScope: CoroutineScope,
        walletViewModel: WalletViewModel,
        snapshot: SnapshotItem,
        asset: TokenItem,
    ) {
        if (snapshot.isDataIncomplete()) {
            lifecycleScope.launch {
                resolveRefreshedSnapshot(
                    snapshot = snapshot,
                    asset = asset,
                    refreshSnapshot = walletViewModel::refreshSnapshot,
                    mapSnapshot = walletViewModel::mapSnapshotItem,
                )?.let { resolved ->
                    if (!checkDestroyed(fragment)) {
                        updateUI(fragment, contentBinding, lifecycleScope, walletViewModel, asset, resolved)
                    }
                }
            }
        }
    }

    private fun checkDestroyed(fragment: Fragment) =
        if (fragment is DialogFragment) {
            !fragment.isAdded
        } else {
            fragment.viewDestroyed()
        }

    companion object {
        const val POS_PB = 0
        const val POS_TEXT = 1
    }
}

internal suspend fun resolveRefreshedSnapshot(
    snapshot: SnapshotItem,
    asset: TokenItem,
    refreshSnapshot: suspend (String) -> SnapshotItem?,
    mapSnapshot: suspend (SnapshotItem, String) -> SnapshotItem,
): SnapshotItem? {
    if (!snapshot.isDataIncomplete()) return null
    val refreshed = refreshSnapshot(snapshot.snapshotId) ?: return null
    return mapSnapshot(refreshed, asset.chainId)
}
