package one.mixin.android.crypto

import blockchain.Blockchain
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.HDKeyDerivation
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.web3j.utils.Numeric

// Unit tests cannot load the Go library. This derives the address that key generation checks itself against with bitcoinj.
@Implements(Blockchain::class)
class ShadowBlockchain {
    companion object {
        @JvmStatic
        @Implementation
        fun __staticInitializer__() = Unit

        @JvmStatic
        @Implementation
        fun generateEthereumAddress(seed: String, path: String): String {
            val master = HDKeyDerivation.createMasterPrivateKey(Numeric.hexStringToByteArray(seed))
            val key = path.removePrefix("m/").split("/").fold(master) { parent, part ->
                HDKeyDerivation.deriveChildKey(parent, ChildNumber(part.removeSuffix("'").toInt(), part.endsWith("'")))
            }
            return EthKeyGenerator.privateKeyToAddress(key.privKeyBytes)
        }
    }
}
