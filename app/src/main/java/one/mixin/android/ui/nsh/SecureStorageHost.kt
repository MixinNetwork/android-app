package one.mixin.android.ui.nsh

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.core.util.writeBytes
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import one.mixin.android.extension.sha256
import org.web3j.utils.Numeric

@Serializable
private class StorageKey(val key: String)

@Serializable
private class StorageEntry(val key: String, val value: String)

internal fun WalletHost.installSecureStorage(context: Context, module: NshModule) {
    handle<StorageKey>("secureStorage.get") { request, session ->
        withContext(Dispatchers.IO) {
            SecureStorage(context, module, session.owner, request.key).get()
        }
    }
    handle<StorageEntry>("secureStorage.set") { request, session ->
        withContext(Dispatchers.IO) {
            SecureStorage(context, module, session.owner, request.key).set(request.value)
        }
        null
    }
    handle<StorageKey>("secureStorage.remove") { request, session ->
        withContext(Dispatchers.IO) {
            SecureStorage(context, module, session.owner, request.key).remove()
        }
        null
    }
}

internal fun storageAlias(module: String, owner: Owner, key: String): String {
    require(key.isNotBlank())
    val scope = "${owner.user}|$module|${owner.wallet}|${owner.address.lowercase()}|$key"
    return "nsh." + Numeric.toHexStringNoPrefix(scope.sha256())
}

private class SecureStorage(context: Context, module: NshModule, owner: Owner, key: String) {
    private val alias = storageAlias(module.bundle, owner, key)
    private val file = AtomicFile(File(context.noBackupFilesDir, alias))
    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) fail("STORAGE_UNAVAILABLE")
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .apply { if (Build.VERSION.SDK_INT >= 28) setUnlockedDeviceRequired(true) }
                    .build(),
            )
            generateKey()
        }
    }

    fun set(value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        require(cipher.iv.size == 12)
        val bytes = value.encodeToByteArray()
        try {
            file.writeBytes(cipher.iv + cipher.doFinal(bytes))
        } finally {
            bytes.fill(0)
        }
    }

    fun get(): String? {
        val bytes = try {
            file.readFully()
        } catch (_: java.io.FileNotFoundException) {
            return null
        }
        require(bytes.size >= 12 + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, 12))
        val value = cipher.doFinal(bytes, 12, bytes.size - 12)
        return try {
            value.decodeToString()
        } finally {
            value.fill(0)
        }
    }

    fun remove() {
        store.deleteEntry(alias)
        file.delete()
    }
}
