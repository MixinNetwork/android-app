package one.mixin.android.ui.home.web3

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.Keys
import org.web3j.utils.Numeric

private fun String.sha256() = MessageDigest.getInstance("SHA-256").digest(toByteArray())

internal class PerpsKeys(context: Context, owner: Owner, network: String) {
    private val alias = "perps." + Numeric.toHexStringNoPrefix(
        "${owner.user}|${owner.wallet}|$network|${owner.address.lowercase()}".sha256(),
    )
    private val file = AtomicFile(File(context.noBackupFilesDir, alias))
    private val store get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) fail("NEEDS_ENABLE")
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

    fun save(address: String, privateKey: String): Fields {
        require(address.matches(evmAddress) && privateKey.matches(Regex("0x[0-9a-fA-F]{64}")))
        val bytes = Numeric.hexStringToByteArray(privateKey)
        try {
            val scalar = Numeric.toBigInt(bytes)
            require(scalar.signum() > 0 && scalar < SECNamedCurves.getByName("secp256k1").n)
            require(("0x" + Keys.getAddress(ECKeyPair.create(bytes))).equals(address, true))
            encrypt(address, bytes)
            return mapOf("stored" to true)
        } finally {
            bytes.fill(0)
        }
    }

    private fun encrypt(address: String, secret: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        require(cipher.iv.size == 12)
        cipher.updateAAD(address.toByteArray())
        val sealed = address.toByteArray() + cipher.iv + cipher.doFinal(secret)
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun address(): String? = try {
        file.readFully().also { require(it.size == 102) }.decodeToString(0, 42)
    } catch (_: java.io.FileNotFoundException) {
        null
    }

    fun load(): Fields {
        val bytes = try {
            file.readFully()
        } catch (_: java.io.FileNotFoundException) {
            return mapOf("address" to null, "privateKey" to null)
        }
        require(bytes.size == 102)
        val expected = bytes.decodeToString(0, 42)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 42, 12))
        cipher.updateAAD(expected.toByteArray())
        val secret = cipher.doFinal(bytes, 54, 48)
        try {
            return mapOf("address" to expected, "privateKey" to Numeric.toHexString(secret))
        } finally {
            secret.fill(0)
        }
    }

    fun clear() {
        store.deleteEntry(alias)
        file.delete()
    }
}
