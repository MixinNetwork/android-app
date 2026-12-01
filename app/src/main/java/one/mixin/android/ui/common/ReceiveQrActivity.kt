package one.mixin.android.ui.common

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.core.view.doOnPreDraw
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.uber.autodispose.android.lifecycle.autoDispose
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.Observable
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.schedulers.Schedulers
import kotlinx.coroutines.launch
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.compose.InputAmountBottomSheetDialogFragment
import one.mixin.android.databinding.ActivityReceiveQrBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.generateQRCode
import one.mixin.android.extension.getClipboardManager
import one.mixin.android.extension.heavyClickVibrate
import one.mixin.android.extension.isExternalTransferUrl
import one.mixin.android.extension.isLightningUrl
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.openUrl
import one.mixin.android.extension.toast
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.link.LinkBottomSheetDialogFragment
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.ui.home.MainActivity.Companion.SCAN
import one.mixin.android.ui.home.reminder.RecoveryReminderBottomSheetDialogFragment
import one.mixin.android.ui.qr.CaptureActivity
import one.mixin.android.ui.qr.CaptureActivity.Companion.ARGS_SHOW_SCAN
import one.mixin.android.ui.wallet.DepositShareActivity
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment
import one.mixin.android.ui.wallet.TokenListBottomSheetDialogFragment.Companion.TYPE_FROM_RECEIVE
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.toUser
import one.mixin.android.widget.BadgeCircleImageView

@AndroidEntryPoint
class ReceiveQrActivity : BaseActivity() {

    companion object {
        const val ARGS_USER_ID = "args_user_id"

        fun show(context: Context, userId: String) {
            val intent = Intent(context, ReceiveQrActivity::class.java)
            intent.putExtra(ARGS_USER_ID, userId)
            context.startActivity(intent)
        }
    }

    private val binding by lazy { ActivityReceiveQrBinding.inflate(layoutInflater) }

    private val getScanResult =
        registerForActivityResult(CaptureActivity.CaptureContract()) { data ->
            if (data != null) {
                handlerCode(data)
            }
        }

    fun showCapture(scan: Boolean) {
        getScanResult.launch(Pair(ARGS_SHOW_SCAN, scan))
    }

    private var bottomSheet: DialogFragment? = null
    private fun handlerCode(intent: Intent) {
        if (intent.hasExtra(SCAN)) {
            val scan = intent.getStringExtra(SCAN)!!
            bottomSheet?.dismiss()
            showScanBottom(scan)
            clearCodeAfterConsume(intent, SCAN)
        }
    }

    private fun showScanBottom(scan: String) {
        if (scan.isLightningUrl() || scan.isExternalTransferUrl()) {
            LinkBottomSheetDialogFragment.newInstance(scan).show(
                supportFragmentManager,
                LinkBottomSheetDialogFragment.TAG
            )
        } else {
            bottomSheet = QrScanBottomSheetDialogFragment.newInstance(scan)
            bottomSheet?.showNow(supportFragmentManager, QrScanBottomSheetDialogFragment.TAG)
        }
    }

    private fun clearCodeAfterConsume(
        intent: Intent,
        code: String,
    ) {
        intent.removeExtra(code)
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        binding.titleView.setSubTitle(getString(R.string.Receive_Money), getString(R.string.Privacy_Wallet), R.drawable.ic_wallet_privacy)
        binding.titleView.leftIb.setOnClickListener {
            finish()
        }
        binding.titleView.rightIb.setOnClickListener {
            openUrl(
                Constants.HelpLink.CUSTOMER_SERVICE,
                source = AnalyticsTracker.CustomerServiceSource.DEPOSIT,
                wallet = AnalyticsTracker.TradeWallet.MAIN,
            )
        }
        Session.getAccount()?.let { user ->
            binding.apply {
                scan.setOnClickListener {
                    RxPermissions(this@ReceiveQrActivity).request(Manifest.permission.CAMERA)
                        .autoDispose(stopScope).subscribe { granted ->
                            if (granted) {
                                showCapture(true)
                            } else {
                                this@ReceiveQrActivity.openPermissionSetting()
                            }
                        }
                }
                amount.setOnClickListener {
                    if (!Session.saltExported() && Session.isAnonymous()) {
                        RecoveryReminderBottomSheetDialogFragment.showForRiskAction(supportFragmentManager) {
                            showReceiveAssetList()
                        }
                    } else {
                        showReceiveAssetList()
                    }
                }
                share.setOnClickListener {
                    DepositShareActivity.show(
                        this@ReceiveQrActivity,
                        token = null,
                        "${Constants.Scheme.HTTPS_PAY}/${Session.getAccountId()}",
                    )
                }
                badgeView.bg.setInfo(user.fullName, user.avatarUrl, user.userId)
                nameTv.text = user.fullName
                numberTv.text = getString(R.string.contact_mixin_id, user.identityNumber)
                badgeView.badge.setImageResource(R.drawable.ic_contacts_receive_blue)
                badgeView.pos = BadgeCircleImageView.END_BOTTOM
                qr.doOnPreDraw {
                    Observable.create<Pair<Bitmap, Int>> { e ->
                        val code = "${Constants.Scheme.HTTPS_PAY}/${user.userId}"
                        val r = code.generateQRCode(
                            qrSize = qrFl.measuredWidth,
                            padding = 16.dp,
                            cornerRadius = 12.dp.toFloat(),
                            innerRatio = 0.24f,
                            maxInnerPadding = 72.dp,
                        )
                        e.onNext(r)
                    }.subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .autoDispose(this@ReceiveQrActivity)
                        .subscribe(
                            { r ->
                                badgeView.layoutParams =
                                    badgeView.layoutParams.apply {
                                        width = r.second
                                        height = r.second
                                    }
                                qr.setImageBitmap(r.first)
                            },
                            {
                            },
                        )
                }
            }
        }
    }

    private fun showReceiveAssetList() {
        TokenListBottomSheetDialogFragment.newInstance(TYPE_FROM_RECEIVE)
            .setOnAssetClick { asset ->
                InputAmountBottomSheetDialogFragment.newInstance(
                    asset,
                    null,
                ).apply {
                    this.onCopyClick = { address ->
                        this@ReceiveQrActivity.lifecycleScope.launch {
                            context?.heavyClickVibrate()
                            context?.getClipboardManager()?.setPrimaryClip(ClipData.newPlainText(null, address))
                            toast(R.string.copied_to_clipboard)
                        }
                    }
                    this.onForwardClick = { message ->
                        ForwardActivity.show(requireContext(), arrayListOf(message), ForwardAction.App.Resultless())
                    }
                    this.onShareClick = { amount, address ->
                        this@ReceiveQrActivity.lifecycleScope.launch {
                            DepositShareActivity.show(
                                requireContext(),
                                asset,
                                "${Constants.Scheme.HTTPS_PAY}/${Session.getAccountId()}",
                                        address,
                                amount,
                                user = Session.getAccount()?.toUser(),
                            )
                        }
                    }
                }.showNow(supportFragmentManager, InputAmountBottomSheetDialogFragment.TAG)
            }.showNow(supportFragmentManager, TokenListBottomSheetDialogFragment.TAG)
    }

}
