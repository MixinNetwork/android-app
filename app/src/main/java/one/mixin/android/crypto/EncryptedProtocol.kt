package one.mixin.android.crypto

import one.mixin.android.extension.leByteArrayToInt
import one.mixin.android.extension.toByteArray
import one.mixin.android.extension.toLeByteArray
import java.util.UUID

class EncryptedProtocol {
    private val keyCacheLock = Any()
    private var cachedEdPrivateKey: ByteArray? = null
    private var cachedCurvePrivateKey: ByteArray? = null

    private fun getCurve25519PrivateKey(edPrivateKey: ByteArray): ByteArray {
        synchronized(keyCacheLock) {
            val cachedEd = cachedEdPrivateKey
            val cachedCurve = cachedCurvePrivateKey
            if (cachedEd != null && cachedCurve != null && cachedEd.contentEquals(edPrivateKey)) {
                return cachedCurve
            }
            val derived = privateKeyToCurve25519(edPrivateKey)
            cachedEdPrivateKey = edPrivateKey.copyOf()
            cachedCurvePrivateKey = derived
            return derived
        }
    }

    fun encryptMessage(
        keyPair: EdKeyPair,
        plaintext: ByteArray,
        otherPublicKey: ByteArray,
        otherSessionId: String,
        extensionSessionKey: ByteArray? = null,
        extensionSessionId: String? = null,
    ): ByteArray {
        val aesGcmKey = generateRandomBytes()
        val encryptedMessageData = aesGcmEncrypt(plaintext, aesGcmKey)
        val messageKey = encryptCipherMessageKey(keyPair.privateKey, otherPublicKey, aesGcmKey)
        val messageKeyWithSession = UUID.fromString(otherSessionId).toByteArray().plus(messageKey)
        val senderPublicKey = publicKeyToCurve25519(keyPair.publicKey)
        val version = byteArrayOf(0x01)

        // TODO Should try the encryptCipherMessageKey exception
        return if (extensionSessionId != null && extensionSessionKey != null && extensionSessionKey.isNotEmpty() && extensionSessionKey.size == 32) {
            version.plus(toLeByteArray(2.toUInt())).plus(senderPublicKey).let {
                val emergencyMessageKey =
                    encryptCipherMessageKey(keyPair.privateKey, extensionSessionKey, aesGcmKey)
                it.plus(UUID.fromString(extensionSessionId).toByteArray().plus(emergencyMessageKey))
            }.plus(messageKeyWithSession).plus(encryptedMessageData)
        } else {
            version.plus(toLeByteArray(1.toUInt())).plus(senderPublicKey)
                .plus(messageKeyWithSession)
                .plus(encryptedMessageData)
        }
    }

    private fun encryptCipherMessageKey(
        privateKey: ByteArray,
        publicKey: ByteArray,
        aesGcmKey: ByteArray,
    ): ByteArray {
        val private = getCurve25519PrivateKey(privateKey)
        val sharedSecret = calculateAgreement(publicKey, private)
        return aesEncrypt(sharedSecret, aesGcmKey)
    }

    private fun decryptCipherMessageKey(
        privateKey: ByteArray,
        publicKey: ByteArray,
        iv: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        val private = getCurve25519PrivateKey(privateKey)
        val sharedSecret = calculateAgreement(publicKey, private)
        return aesDecrypt(sharedSecret, iv, ciphertext)
    }

    fun decryptMessage(
        keyPair: EdKeyPair,
        sessionId: ByteArray,
        ciphertext: ByteArray,
    ): ByteArray {
        val sessionSize = leByteArrayToInt(ciphertext.copyOfRange(1, 3)).toInt()
        val senderPublicKey = ciphertext.copyOfRange(3, 35)
        var keyOffset = -1
        for (i in 0 until sessionSize) {
            val offset = i * 64
            if (regionEquals(ciphertext, 35 + offset, sessionId)) {
                keyOffset = 51 + offset
            }
        }
        require(keyOffset >= 0) { "Session key not found in encrypted message" }
        val iv = ciphertext.copyOfRange(keyOffset, keyOffset + 16)
        val content = ciphertext.copyOfRange(keyOffset + 16, keyOffset + 48)
        val message = ciphertext.copyOfRange(35 + 64 * sessionSize, ciphertext.size)
        val decodedMessageKey = decryptCipherMessageKey(keyPair.privateKey, senderPublicKey, iv, content)

        return aesGcmDecrypt(message, decodedMessageKey)
    }

    private fun regionEquals(
        source: ByteArray,
        sourceOffset: Int,
        target: ByteArray,
    ): Boolean {
        if (target.size != 16 || sourceOffset + 16 > source.size) return false
        for (i in 0 until 16) {
            if (source[sourceOffset + i] != target[i]) return false
        }
        return true
    }
}
