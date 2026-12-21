package one.mixin.android.ui.tip.wc.sessionproposal

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class PeerUI(
    val uri: String,
    val name: String,
    val icon: String,
    val desc: String,
    val account: String,
) : Parcelable
