package one.mixin.android.util

import android.graphics.Bitmap
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import one.mixin.android.Constants
import one.mixin.android.crypto.Base64
import one.mixin.android.extension.base64Encode
import one.mixin.android.extension.decodeBitmapFromBase64
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.WalletDestinationTypeAdapter
import one.mixin.android.vo.Plan
import one.mixin.android.vo.WithdrawalMemoPossibility
import one.mixin.android.vo.safe.Token
import java.lang.reflect.Type

object GsonHelper {
    val customGson: Gson =
        GsonBuilder()
            .registerTypeAdapterFactory(TokenLevelDefaultTypeAdapterFactory())
            .registerTypeHierarchyAdapter(ByteArray::class.java, ByteArrayToBase64TypeAdapter())
            .registerTypeHierarchyAdapter(Bitmap::class.java, BitmapToBase64TypeAdapter())
            .registerTypeHierarchyAdapter(WithdrawalMemoPossibility::class.java, WithdrawalMemoPossibilityAdapter())
            .registerTypeHierarchyAdapter(Plan::class.java, PlanAdapter())
            .registerTypeHierarchyAdapter(WalletDestination::class.java, WalletDestinationTypeAdapter())
            .create()

    private class TokenLevelDefaultTypeAdapterFactory : TypeAdapterFactory {
        override fun <T : Any> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
            if (type.rawType != Token::class.java) return null
            val delegate = gson.getDelegateAdapter(this, type)
            val elementAdapter = gson.getAdapter(JsonElement::class.java)
            return object : TypeAdapter<T>() {
                override fun write(out: JsonWriter, value: T) {
                    delegate.write(out, value)
                }

                override fun read(reader: JsonReader): T {
                    val element = elementAdapter.read(reader)
                    if (!element.isJsonObject) return delegate.fromJsonTree(element)
                    val obj = element.asJsonObject
                    val levelElement = obj.get("level")
                    val token = delegate.fromJsonTree(obj) as Token
                    val normalized =
                        if (levelElement == null || levelElement.isJsonNull) {
                            token.copy(level = Constants.AssetLevel.UNKNOWN)
                        } else {
                            token
                        }
                    @Suppress("UNCHECKED_CAST")
                    return normalized as T
                }
            }
        }
    }

    private class BitmapToBase64TypeAdapter : JsonSerializer<Bitmap>, JsonDeserializer<Bitmap> {
        override fun serialize(
            src: Bitmap,
            typeOfSrc: Type,
            context: JsonSerializationContext,
        ): JsonElement {
            return JsonPrimitive(src.base64Encode(Bitmap.CompressFormat.PNG))
        }

        override fun deserialize(
            json: JsonElement,
            typeOfT: Type,
            context: JsonDeserializationContext,
        ): Bitmap {
            return decodeBitmapFromBase64(json.asString)
        }
    }

    class PlanAdapter : JsonDeserializer<Plan?> {
        override fun deserialize(
            json: JsonElement?,
            typeOfT: Type?,
            context: JsonDeserializationContext?,
        ): Plan? {
            return when (json?.asString) {
                Plan.None.value -> Plan.None
                Plan.ELITE.value -> Plan.ELITE
                Plan.ADVANCE.value -> Plan.ADVANCE
                Plan.PROSPERITY.value -> Plan.PROSPERITY
                else -> null
            }
        }
    }

    class WithdrawalMemoPossibilityAdapter : JsonDeserializer<WithdrawalMemoPossibility?> {
        override fun deserialize(
            json: JsonElement?,
            typeOfT: Type?,
            context: JsonDeserializationContext?,
        ): WithdrawalMemoPossibility? {
            return when (json?.asString) {
                WithdrawalMemoPossibility.NEGATIVE.value -> WithdrawalMemoPossibility.NEGATIVE
                WithdrawalMemoPossibility.POSSIBLE.value -> WithdrawalMemoPossibility.POSSIBLE
                WithdrawalMemoPossibility.POSITIVE.value -> WithdrawalMemoPossibility.POSITIVE
                else -> null
            }
        }
    }


    private class ByteArrayToBase64TypeAdapter :
        JsonSerializer<ByteArray>,
        JsonDeserializer<ByteArray> {
        override fun deserialize(
            json: JsonElement,
            typeOfT: Type,
            context: JsonDeserializationContext,
        ): ByteArray {
            return Base64.decode(json.asString)
        }

        override fun serialize(
            src: ByteArray,
            typeOfSrc: Type,
            context: JsonSerializationContext,
        ): JsonElement {
            return JsonPrimitive(src.base64Encode())
        }
    }

    // Removed LimitOrderStatus adapter; limit order state is handled as string mapping now.
}
