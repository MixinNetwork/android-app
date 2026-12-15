package one.mixin.android.ui.nsh

import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import one.mixin.android.R
import one.mixin.android.ui.common.PinInputBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricInfo

private suspend fun NshActivity.confirm(summary: String) {
    val accepted = suspendCancellableCoroutine { continuation ->
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.signature_request)
            .setMessage(summary)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> continuation.resume(true) }
            .setOnDismissListener { if (continuation.isActive) continuation.resume(false) }
            .show()
        continuation.invokeOnCancellation { runOnUiThread { dialog.dismiss() } }
    }
    if (!accepted) fail("USER_REJECTED")
}

internal suspend fun NshActivity.requestPin(summary: String): String {
    confirm(summary)
    return suspendCancellableCoroutine<String?> { continuation ->
        val manager = supportFragmentManager
        val title = getString(R.string.signature_request)
        val sheet = PinInputBottomSheetDialogFragment.newInstance(title, BiometricInfo(title, "EIP-712", summary))
            .setOnPinComplete { if (continuation.isActive) continuation.resume(it) }
        val callback = object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentDetached(fm: FragmentManager, f: Fragment) {
                if (f !== sheet) return
                fm.unregisterFragmentLifecycleCallbacks(this)
                if (continuation.isActive) continuation.resume(null)
            }
        }
        manager.registerFragmentLifecycleCallbacks(callback, false)
        continuation.invokeOnCancellation { runOnUiThread { sheet.dismissAllowingStateLoss() } }
        sheet.show(manager, PinInputBottomSheetDialogFragment.TAG)
    } ?: fail("USER_REJECTED")
}
