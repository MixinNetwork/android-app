package one.mixin.android.ui.wallet

import android.content.Context
import one.mixin.android.db.web3.vo.WalletItem

internal object PerpsEntry {
    fun action(context: Context, wallet: WalletItem?): (() -> Unit)? = null
}
