package one.mixin.android.widget

import android.annotation.SuppressLint
import android.app.Application
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.databinding.FragmentTransferBottomSheetBinding
import one.mixin.android.ui.common.BaseActivity
import one.mixin.android.ui.wallet.transfer.widget.TransferContentReceiveItem
import one.mixin.android.ui.wallet.transfer.widget.TransferReceiverItem
import one.mixin.android.vo.User
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [35], qualifiers = "sw360dp-w360dp-h780dp-xhdpi")
@SuppressLint("RestrictedApi")
class BottomSheetReopenLayoutTest {
    private fun fakeUser(id: String, name: String, identity: String, verified: Boolean = false) =
        User(
            userId = id,
            identityNumber = identity,
            relationship = "FRIEND",
            biography = "",
            fullName = name,
            avatarUrl = null,
            phone = null,
            isVerified = verified,
            createdAt = null,
            muteUntil = null,
            hasPin = null,
            appId = null,
            isScam = false,
            isDeactivated = false,
            membership = null,
        )

    private fun populateMultisigTransfer(binding: FragmentTransferBottomSheetBinding): Pair<TextView, TextView> {
        binding.transferAlert.visibility = View.GONE
        binding.header.findViewById<TextView>(R.id.title).text = "Multisig Transaction"
        binding.header.findViewById<TextView>(R.id.sub_title).text = "Signature successful"
        // Robolectric measures ~1px/char; 320+ chars (~348px) fit within a 720px portrait sheet
        // while exceeding the narrower AT_MOST wrap width (~356px) of the ScrollView child.
        val pad = "X".repeat(320)
        val receiver = fakeUser("u1", "Mixin Exchange $pad", "7000105415", verified = true)
        val senders = listOf(
            fakeUser("u2", "Kelly $pad", "37294549", verified = true),
            fakeUser("u3", "TheyAreAll $pad", "1052532", verified = false),
            fakeUser("u4", "crossle $pad", "1000911", verified = true),
            fakeUser("u1", "Mixin Exchange $pad", "7000105415", verified = true),
            fakeUser("u5", "FengXiao $pad", "37294566", verified = false),
        )
        val receiveView = binding.content.findViewById<TransferContentReceiveItem>(R.id.receive)
        val senderView = binding.content.findViewById<TransferContentReceiveItem>(R.id.sender)
        receiveView.visibility = View.VISIBLE
        senderView.visibility = View.VISIBLE
        receiveView.setContent(R.plurals.Receiver_title, listOf(receiver), 1, {})
        senderView.setContent(R.plurals.Sender_title, senders, 3, {}, listOf("u4"))

        val receiverItem = receiveView.findViewById<ViewGroup>(R.id.user_container).children.first() as TransferReceiverItem
        val senderItem = senderView.findViewById<ViewGroup>(R.id.user_container).children.elementAt(3) as TransferReceiverItem
        return receiverItem.findViewById<NameTextView>(R.id.name).textView to
            senderItem.findViewById<NameTextView>(R.id.name).textView
    }

    @Test
    fun bottomSheetReopenAfterHidePreservesFullWidthTextLayout() {
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val binding = FragmentTransferBottomSheetBinding.inflate(LayoutInflater.from(activity))
        val dialog = BottomSheet.Builder(activity, needFocus = true, softInputResize = true, centerOnExpandedScreen = true)
            .setCustomView(binding.root)
            .create()
        val screenW = 720
        val screenH = 1560
        try {
            dialog.setCustomViewHeight(1400)
            dialog.show()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

            val sheet = binding.root.parent as View
            val scrim = sheet.parent as View
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 60, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
                .build()
            fun layoutScrim() {
                scrim.dispatchApplyWindowInsets(insets.toWindowInsets()!!)
                scrim.measure(
                    View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY),
                )
                scrim.layout(0, 0, scrim.measuredWidth, scrim.measuredHeight)
            }
            layoutScrim()

            val (receiverNameTv, senderNameTv) = populateMultisigTransfer(binding)
            layoutScrim()

            val expectedReceiverMeasuredW = receiverNameTv.measuredWidth
            val expectedReceiverLayoutW = receiverNameTv.layout.ellipsizedWidth
            val expectedSenderMeasuredW = senderNameTv.measuredWidth
            val expectedSenderLayoutW = senderNameTv.layout.ellipsizedWidth

            // Simulate lock screen -> unlock: DialogFragment.onStop() calls hide(), onStart() calls show().
            dialog.hide()
            dialog.show()
            scrim.measure(
                View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY),
            )
            scrim.layout(0, 0, scrim.measuredWidth, scrim.measuredHeight)

            assertEquals(expectedReceiverMeasuredW, receiverNameTv.measuredWidth)
            assertEquals(expectedReceiverLayoutW, receiverNameTv.layout.ellipsizedWidth)
            assertEquals(expectedSenderMeasuredW, senderNameTv.measuredWidth)
            assertEquals(expectedSenderLayoutW, senderNameTv.layout.ellipsizedWidth)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun bottomSheetReopenMidOpenAnimationPreservesFullWidthTextLayout() {
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val binding = FragmentTransferBottomSheetBinding.inflate(LayoutInflater.from(activity))
        val (receiverNameTv, senderNameTv) = populateMultisigTransfer(binding)
        val dialog = BottomSheet.Builder(activity, needFocus = true, softInputResize = true, centerOnExpandedScreen = true)
            .setCustomView(binding.root)
            .create()
        val screenW = 720
        val screenH = 1560
        try {
            dialog.setCustomViewHeight(1400)
            dialog.show()
            val sheet = binding.root.parent as View
            val scrim = sheet.parent as View
            scrim.measure(
                View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY),
            )
            scrim.layout(0, 0, scrim.measuredWidth, scrim.measuredHeight)

            val expectedReceiverLayoutW = receiverNameTv.layout.ellipsizedWidth
            val expectedSenderLayoutW = senderNameTv.layout.ellipsizedWidth

            // Hide and re-show before the open animation finishes (isShown is still false).
            dialog.hide()
            dialog.show()
            scrim.measure(
                View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY),
            )
            scrim.layout(0, 0, scrim.measuredWidth, scrim.measuredHeight)

            assertEquals(expectedReceiverLayoutW, receiverNameTv.layout.ellipsizedWidth)
            assertEquals(expectedSenderLayoutW, senderNameTv.layout.ellipsizedWidth)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun mixinBottomSheetDialogKeepsPendingDismissAcrossHideAndShow() {
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val dialog = MixinBottomSheetDialog(activity, R.style.MixinBottomSheet)
        val mainLooper = shadowOf(Looper.getMainLooper())
        var dismissCount = 0
        try {
            dialog.setContentView(View(activity))
            dialog.show()
            mainLooper.idleFor(Duration.ofSeconds(1))

            dialog.dismiss()
            dialog.setOnDismissListener { dismissCount++ }
            dialog.hide()
            dialog.show()
            mainLooper.idleFor(Duration.ofSeconds(1))

            assertEquals(1, dismissCount)
            assertFalse(dialog.isShowing)

            dialog.show()
            mainLooper.idleFor(Duration.ofSeconds(1))
            assertTrue(dialog.isShowing)
            dialog.dismiss()
            mainLooper.idleFor(Duration.ofSeconds(1))
            assertEquals(2, dismissCount)
            assertFalse(dialog.isShowing)
        } finally {
            dialog.dismiss()
            mainLooper.idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun mixinBottomSheetDialogReopenAfterHidePreservesFullWidthTextLayout() {
        val controller = Robolectric.buildActivity(BaseActivity::class.java).setup()
        val activity = controller.get()
        MixinApplication.appContext = activity.applicationContext
        val binding = FragmentTransferBottomSheetBinding.inflate(LayoutInflater.from(activity))
        val dialog = MixinBottomSheetDialog(activity, R.style.MixinBottomSheet)
        val screenW = 720
        val screenH = 1560
        try {
            dialog.setContentView(binding.root)
            dialog.show()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)!!
            val container = dialog.findViewById<View>(com.google.android.material.R.id.container)!!
            fun layoutContainer() {
                container.measure(
                    View.MeasureSpec.makeMeasureSpec(screenW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.EXACTLY),
                )
                container.layout(0, 0, container.measuredWidth, container.measuredHeight)
            }
            layoutContainer()

            val (receiverNameTv, senderNameTv) = populateMultisigTransfer(binding)
            layoutContainer()

            val expectedReceiverMeasuredW = receiverNameTv.measuredWidth
            val expectedReceiverLayoutW = receiverNameTv.layout.ellipsizedWidth
            val expectedSenderMeasuredW = senderNameTv.measuredWidth
            val expectedSenderLayoutW = senderNameTv.layout.ellipsizedWidth

            dialog.hide()
            dialog.show()
            assertEquals(screenW, sheet.measuredWidth)
            layoutContainer()

            assertEquals(expectedReceiverMeasuredW, receiverNameTv.measuredWidth)
            assertEquals(expectedReceiverLayoutW, receiverNameTv.layout.ellipsizedWidth)
            assertEquals(expectedSenderMeasuredW, senderNameTv.measuredWidth)
            assertEquals(expectedSenderLayoutW, senderNameTv.layout.ellipsizedWidth)
        } finally {
            dialog.dismiss()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            controller.pause().stop().destroy()
        }
    }
}
