package one.mixin.android.crypto

import one.mixin.android.extension.toByteArray
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class EncryptedProtocolUnitTest {
    private fun generatePureKotlinEdKeyPair(): EdKeyPair {
        val kp = one.mixin.eddsa.KeyPair.newKeyPair(true)
        return EdKeyPair(kp.publicKey.toByteArray(), kp.privateKey.toByteArray())
    }

    @Test
    fun decryptMessageHandlesSingleAndLargePayloadsWithCopyOfRange() {
        val protocol = EncryptedProtocol()
        val sender = generatePureKotlinEdKeyPair()
        val receiver = generatePureKotlinEdKeyPair()
        val receiverCurvePub = publicKeyToCurve25519(receiver.publicKey)
        val sessionId = UUID.randomUUID().toString()
        val sessionBytes = UUID.fromString(sessionId).toByteArray()

        val payloads =
            listOf(
                ByteArray(0),
                "Hello Mixin 100x!".toByteArray(),
                ByteArray(64 * 1024) { (it * 31).toByte() },
            )

        for (payload in payloads) {
            val ciphertext = protocol.encryptMessage(sender, payload, receiverCurvePub, sessionId)
            val decrypted = protocol.decryptMessage(receiver, sessionBytes, ciphertext)
            assertContentEquals(payload, decrypted)
        }
    }

    @Test
    fun decryptMessageSupportsMultiSessionExtensionAndKeyRotation() {
        val protocol = EncryptedProtocol()
        val sender = generatePureKotlinEdKeyPair()
        val primaryReceiver = generatePureKotlinEdKeyPair()
        val extensionReceiver = generatePureKotlinEdKeyPair()

        val primarySessionId = UUID.randomUUID().toString()
        val extensionSessionId = UUID.randomUUID().toString()
        val payload = "multi-session payload".toByteArray()

        val ciphertext =
            protocol.encryptMessage(
                keyPair = sender,
                plaintext = payload,
                otherPublicKey = publicKeyToCurve25519(primaryReceiver.publicKey),
                otherSessionId = primarySessionId,
                extensionSessionKey = publicKeyToCurve25519(extensionReceiver.publicKey),
                extensionSessionId = extensionSessionId,
            )

        // Decrypt with primary receiver (populates Curve25519 private key cache).
        val primaryPlain = protocol.decryptMessage(primaryReceiver, UUID.fromString(primarySessionId).toByteArray(), ciphertext)
        assertContentEquals(payload, primaryPlain)

        // Decrypt with a different keyPair (extension receiver) verifies cache invalidation on key change.
        val extPlain = protocol.decryptMessage(extensionReceiver, UUID.fromString(extensionSessionId).toByteArray(), ciphertext)
        assertContentEquals(payload, extPlain)

        // Unknown sessionId fails fast.
        assertFailsWith<IllegalArgumentException> {
            protocol.decryptMessage(primaryReceiver, UUID.randomUUID().toByteArray(), ciphertext)
        }
    }
}
