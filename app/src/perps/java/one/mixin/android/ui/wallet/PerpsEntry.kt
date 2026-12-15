package one.mixin.android.ui.wallet

import android.content.Context
import android.content.Intent
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.isClassic
import one.mixin.android.ui.home.web3.NshPerpsActivity

internal object PerpsEntry {
    fun action(context: Context, wallet: WalletItem?): (() -> Unit)? {
        if (wallet?.isClassic() != true) return null
        return { context.startActivity(Intent(context, NshPerpsActivity::class.java)) }
    }
}
