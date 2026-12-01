package one.mixin.android.tip.wc

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.ui.tip.wc.sessionproposal.PeerUI
import one.mixin.android.ui.tip.wc.sessionproposal.SessionProposalUI
import one.mixin.android.ui.tip.wc.sessionrequest.SessionRequestUI

@Parcelize
data class WalletConnectTIP(val walletId: String, val peer: PeerUI, val message: String? = null) : Parcelable {
    companion object {
        const val TAG = "WalletConnectTIP"
    }

    fun getSessionProposalUI(): SessionProposalUI? {
        if (!isCurrentWalletValid()) return null
        return SessionProposalUI(
            peer = peer,
            chain = Chain.Ethereum,
        )
    }

    fun getSessionRequestUI(): SessionRequestUI<String?>? {
        if (!isCurrentWalletValid()) return null
        return SessionRequestUI(
            peerUI = peer,
            requestId = 0L,
            data = message,
            chain = Chain.Ethereum,
        )
    }

    private fun isCurrentWalletValid(): Boolean {
        val precheck = WalletConnect.checkCurrentSigningWallet()
        return precheck is SigningWalletPrecheck.Eligible && walletId == precheck.walletId
    }
}
