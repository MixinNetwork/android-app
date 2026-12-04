package one.mixin.android.tip.wc

import android.os.Parcelable
import kotlinx.parcelize.Parcelize
import one.mixin.android.tip.wc.WalletConnect.RequestType

@Parcelize
sealed class WCEvent(
    open val version: WalletConnect.Version,
    open val requestType: RequestType,
) : Parcelable {
    @Parcelize
    data class V2(
        override val version: WalletConnect.Version,
        override val requestType: RequestType,
        val topic: String,
        val chainType: String? = null,
        val requestId: Long? = null,
    ) : WCEvent(version, requestType)

    @Parcelize
    data class TIP(
        override val version: WalletConnect.Version,
        override val requestType: RequestType,
    ) : WCEvent(version, requestType)

    @Parcelize
    data class Pay(
        override val version: WalletConnect.Version,
        override val requestType: RequestType,
        val paymentLink: String,
    ) : WCEvent(version, requestType)
}

class WCErrorEvent(val error: WCError)

class WCSessionDeleteEvent(val topic: String)

@Parcelize
data class WCError(val throwable: Throwable) : Parcelable
