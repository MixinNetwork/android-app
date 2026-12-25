package one.mixin.android.vo

import android.annotation.SuppressLint
import android.os.Parcelable
import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.google.gson.annotations.SerializedName
import kotlinx.parcelize.Parcelize

@SuppressLint("ParcelCreator")
@Parcelize
@Entity(
    tableName = "addresses",
    indices = [
        Index(value = ["chain_id", "updated_at"])
    ]
)
data class Address(
    @PrimaryKey
    @ColumnInfo(name = "address_id")
    @SerializedName("address_id")
    val addressId: String,
    @ColumnInfo(name = "type")
    @SerializedName("type")
    val type: String,
    @ColumnInfo(name = "asset_id")
    @SerializedName("asset_id")
    val assetId: String,
    @ColumnInfo(name = "chain_id")
    @SerializedName("chain_id")
    val chainId: String,
    @ColumnInfo(name = "destination")
    @SerializedName("destination")
    val destination: String,
    @ColumnInfo(name = "label")
    @SerializedName("label")
    val label: String,
    @ColumnInfo(name = "updated_at")
    @SerializedName("updated_at")
    val updatedAt: String,
    @ColumnInfo(name = "tag")
    @SerializedName("tag")
    val tag: String?,
    @ColumnInfo(name = "dust")
    @SerializedName("dust")
    val dust: String?,
    @ColumnInfo(name = "last_used_at")
    val lastUsedAt: String? = null,
) : Parcelable


fun Address.displayAddress(): String {
    return if (!tag.isNullOrEmpty()) {
        "$destination:$tag"
    } else {
        destination
    }
}
