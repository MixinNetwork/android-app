package one.mixin.android.vo

import com.google.gson.annotations.SerializedName

data class Account(
    @SerializedName("user_id")
    val userId: String,
    @SerializedName("session_id")
    val sessionId: String,
    @SerializedName("type")
    val type: String,
    @SerializedName("identity_number")
    val identityNumber: String,
    /**
     * @see UserRelationship
     */
    @SerializedName("relationship")
    val relationship: String,
    @SerializedName("full_name")
    val fullName: String?,
    @SerializedName("biography")
    var biography: String?,
    @SerializedName("avatar_url")
    val avatarUrl: String?,
    @SerializedName("phone")
    var phone: String,
    @SerializedName("phone_verified_at")
    var phoneVerifiedAt: String?,
    @SerializedName("avatar_base64")
    val avatarBase64: String?,
    @SerializedName(value = "pin_token_base64", alternate = ["pin_token"])
    var pinTokenBase64: String,
    @SerializedName("code_id")
    val codeId: String,
    @SerializedName("code_url")
    val codeUrl: String,
    @SerializedName("created_at")
    val createdAt: String,
    @SerializedName("receive_message_source")
    val receiveMessageSource: String,
    @SerializedName("has_pin")
    val hasPin: Boolean,
    @SerializedName("tip_key_base64")
    val tipKeyBase64: String,
    @SerializedName("tip_counter")
    val tipCounter: Int,
    @SerializedName("accept_conversation_source")
    val acceptConversationSource: String,
    @SerializedName("accept_search_source")
    val acceptSearchSource: String,
    @SerializedName("has_emergency_contact")
    var hasEmergencyContact: Boolean,
    @SerializedName("has_safe")
    var hasSafe: Boolean,
    @SerializedName("fiat_currency")
    var fiatCurrency: String,
    @SerializedName("transfer_notification_threshold")
    val transferNotificationThreshold: Double = 0.0,
    @SerializedName("transfer_confirmation_threshold")
    val transferConfirmationThreshold: Double = 100.0,
    @SerializedName("features")
    val features: ArrayList<String>? = null,
    @SerializedName("salt_base64")
    var salt: String?,
    @SerializedName("membership")
    val membership: Membership?,
    @SerializedName("system")
    val system: AppVersion?,
    @SerializedName("salt_exported_at")
    val saltExportedAt: String?,
    @SerializedName("level")
    val level: Int?,
)

fun Account.toUser(): User {
    return User(userId, identityNumber, relationship, biography ?: "", fullName, avatarUrl, phone, null, createdAt, null, hasPin, membership = membership)
}
