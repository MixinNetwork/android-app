package one.mixin.android.ui.wallet

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import one.mixin.android.BuildConfig
import one.mixin.android.R
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.extension.toast

internal object PerpsEntry {
    fun action(context: Context, wallet: WalletItem?): (() -> Unit)? {
        if (BuildConfig.BUILD_TYPE != "debug" || wallet?.isClassic() != true) return null
        return {
            try {
                context.startActivity(Intent("one.mixin.android.action.PERPS").setPackage(context.packageName))
            } catch (_: ActivityNotFoundException) {
                toast(R.string.Alert_Not_Support)
            }
        }
    }
}
