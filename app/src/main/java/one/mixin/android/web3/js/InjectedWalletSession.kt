package one.mixin.android.web3.js

import one.mixin.android.RxBus
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WCChangeEvent
import java.util.WeakHashMap

internal class InjectedWalletSession {
    var wallet: SigningWalletPrecheck.Eligible? = null
        private set

    fun bind(selected: SigningWalletPrecheck.Eligible) {
        val previous = wallet
        check(previous == null || previous.walletId == selected.walletId)
        wallet = selected
        if (previous == null) {
            synchronized(connections) { connections[this] = selected.walletId }
            RxBus.publish(WCChangeEvent())
        }
    }

    fun close() {
        if (wallet == null) return
        wallet = null
        synchronized(connections) { connections.remove(this) }
        RxBus.publish(WCChangeEvent())
    }

    companion object {
        private val connections = WeakHashMap<InjectedWalletSession, String>()

        fun connectedWalletIds(): Set<String> = synchronized(connections) { connections.values.toSet() }
    }
}
