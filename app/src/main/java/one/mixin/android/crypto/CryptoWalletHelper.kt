@file:Suppress("DEPRECATION")

package one.mixin.android.crypto

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import blockchain.Blockchain
import one.mixin.android.Constants
import one.mixin.android.Constants.Tip.ENCRYPTED_WEB3_KEY
import one.mixin.android.extension.base64RawURLDecode
import one.mixin.android.extension.base64RawURLEncode
import one.mixin.android.extension.putString
import one.mixin.android.extension.remove
import one.mixin.android.tip.bip44.Bip44Path
import one.mixin.android.tip.tipPrivToPrivateKey
import one.mixin.android.util.decodeBase58
import one.mixin.android.util.encodeToBase58String
import one.mixin.android.util.reportException
import one.mixin.android.vo.WalletCategory
import one.mixin.android.web3.js.Web3Signer
import org.bitcoinj.base.BitcoinNetwork
import org.bitcoinj.crypto.DumpedPrivateKey
import org.bitcoinj.crypto.ECKey
import org.bitcoinj.crypto.MnemonicCode
import org.bitcoinj.params.MainNetParams
import org.sol4k.Base58
import org.sol4k.Keypair.Companion.fromSecretKey
import org.web3j.utils.Numeric
import timber.log.Timber
import java.security.MessageDigest

object CryptoWalletHelper {

    enum class MissingUtxoAddress {
        BITCOIN,
        PEARL,
        LITECOIN,
        TRON,
    }

    private fun getSecureStorage(context: Context): SharedPreferences? {
        return runCatching {
            EncryptedSharedPreferences.create(
                context,
                ENCRYPTED_WEB3_KEY,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.onFailure {
            Timber.e(it, "Failed to open web3 secure storage")
            reportException(it)
        }.getOrNull()
    }

    private val secureStorageLock = Any()
    private var secureStorage: SharedPreferences? = null

    private fun secureStorage(context: Context): SharedPreferences? = synchronized(secureStorageLock) {
        secureStorage ?: getSecureStorage(context).also {
            secureStorage = it
        }
    }

    fun hasPrivateKey(context: Context, walletId: String): Boolean {
        return secureStorage(context)?.contains(walletId) ?: false
    }

    fun extractIndexFromPath(path: String): Int? {
        return try {
            when {
                // Ethereum path: m/44'/60'/0'/0/{index}
                path.startsWith("m/44'/60'/") -> {
                    path.removePrefix("m/44'/60'/0'/0/").toIntOrNull()
                }
                path.startsWith("m/44'/195'/0'/0/") -> {
                    path.removePrefix("m/44'/195'/0'/0/").toIntOrNull()?.takeIf { it >= 0 }
                }
                // Solana path: m/44'/501'/{index}'/0'
                path.startsWith("m/44'/501'/") -> {
                    path.removePrefix("m/44'/501'/")
                        .removeSuffix("'/0'")
                        .toIntOrNull()
                }
                // Bitcoin SegWit path: m/84'/0'/0'/0/{index}
                path.startsWith("m/84'/0'/") -> {
                    path.removePrefix("m/84'/0'/0'/0/").toIntOrNull()?.takeIf { it >= 0 }
                }
                // Litecoin SegWit path: m/84'/2'/0'/0/{index}
                path.startsWith("m/84'/2'/") -> {
                    UtxoChainConfig.forChain(Constants.ChainId.Litecoin).extractAddressIndex(path)
                }
                path.startsWith("m/86'/808276'/") -> {
                    path.removePrefix("m/86'/808276'/0'/0/").toIntOrNull()
                }
                else -> null
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to extract index from path: $path")
            null
        }
    }

    fun extractIndexFromPaths(paths: Iterable<String?>): Int? {
        for (path in paths) {
            if (path.isNullOrBlank()) continue
            extractIndexFromPath(path)?.let { return it }
        }
        return null
    }

    fun hasMissingUtxoAddress(
        chainIds: Collection<String>,
    ): Boolean = Constants.Web3UtxoChainIds.any { it !in chainIds } || Constants.ChainId.TRON_CHAIN_ID !in chainIds

    fun missingUtxoAddress(
        chainIds: Collection<String>,
    ): MissingUtxoAddress? = when {
        Constants.ChainId.PEARL_CHAIN_ID !in chainIds -> MissingUtxoAddress.PEARL
        Constants.ChainId.BITCOIN_CHAIN_ID !in chainIds -> MissingUtxoAddress.BITCOIN
        Constants.ChainId.Litecoin !in chainIds -> MissingUtxoAddress.LITECOIN
        Constants.ChainId.TRON_CHAIN_ID !in chainIds -> MissingUtxoAddress.TRON
        else -> null
    }

    fun mnemonicToBitcoinSegwitWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        try {
            val path: String = Bip44Path.bitcoinSegwitPathString(index)
            val privateKeyBytes: ByteArray = UtxoKeyGenerator.getPrivateKeyFromMnemonic(
                mnemonic = mnemonic,
                chainId = Constants.ChainId.BITCOIN_CHAIN_ID,
                passphrase = passphrase,
                index = index,
            )
            val address: String = UtxoKeyGenerator.privateKeyToAddress(
                privateKey = privateKeyBytes,
                chainId = Constants.ChainId.BITCOIN_CHAIN_ID,
            )
            return CryptoWallet(
                mnemonic = mnemonic,
                privateKey = Numeric.toHexString(privateKeyBytes),
                address = address,
                path = path,
            )
        } catch (e: Exception) {
            throw RuntimeException("Bitcoin SegWit wallet generation failed: ${e.message}", e)
        }
    }

    fun mnemonicToPearlWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        try {
            val path = Bip44Path.pearlPathString(index)
            val privateKeyBytes = UtxoKeyGenerator.getPrivateKeyFromMnemonic(
                mnemonic = mnemonic,
                chainId = Constants.ChainId.PEARL_CHAIN_ID,
                passphrase = passphrase,
                index = index,
            )
            val address = UtxoKeyGenerator.mnemonicToAddress(
                mnemonic = mnemonic,
                chainId = Constants.ChainId.PEARL_CHAIN_ID,
                passphrase = passphrase,
                index = index,
            )
            return CryptoWallet(
                mnemonic = mnemonic,
                privateKey = Numeric.toHexString(privateKeyBytes),
                address = address,
                path = path,
            )
        } catch (e: Exception) {
            throw RuntimeException("Pearl wallet generation failed: ${e.message}", e)
        }
    }

    fun mnemonicToLitecoinWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        try {
            val path = Bip44Path.litecoinSegwitPathString(index)
            val privateKeyBytes = UtxoKeyGenerator.getPrivateKeyFromMnemonic(
                mnemonic = mnemonic,
                chainId = Constants.ChainId.Litecoin,
                passphrase = passphrase,
                index = index,
            )
            return CryptoWallet(
                mnemonic = mnemonic,
                privateKey = Numeric.toHexString(privateKeyBytes),
                address = UtxoKeyGenerator.privateKeyToAddress(privateKeyBytes, Constants.ChainId.Litecoin),
                path = path,
            )
        } catch (e: Exception) {
            throw RuntimeException("Litecoin SegWit wallet generation failed: ${e.message}", e)
        }
    }

    fun mnemonicToTronWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        val path = Bip44Path.tronPathString(index)
        val privateKey = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
        val address = TronKeyGenerator.privateKeyToAddress(privateKey)
        // The Go mnemonic API only supports an empty passphrase.
        val addressFromGo = if (passphrase.isEmpty()) {
            Blockchain.generateTronAddressFromMnemonic(mnemonic, path)
        } else {
            Blockchain.generateTronAddressFromPrivateKey(Numeric.toHexString(privateKey))
        }
        check(address == addressFromGo) { "Tron address mismatch: $addressFromGo != $address" }
        return CryptoWallet(
            mnemonic = mnemonic,
            privateKey = Numeric.toHexString(privateKey),
            address = address,
            path = path,
        )
    }

    fun mnemonicToEthereumWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        try {
            val path = Bip44Path.ethereumPathString(index)
            val privateKey = EthKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
                ?: throw IllegalArgumentException("Private key generation failed")
            val address = EthKeyGenerator.privateKeyToAddress(privateKey)
            val addressFromGo = Blockchain.generateEvmAddressFromMnemonic(mnemonic, path)
            check(addressFromGo.equals(address, ignoreCase = true)) { "Ethereum address mismatch: $addressFromGo != $address" }
            return CryptoWallet(
                mnemonic = mnemonic,
                privateKey = Numeric.toHexString(privateKey),
                address = address,
                path = path
            )
        } catch (e: Exception) {
            throw RuntimeException("Ethereum wallet generation failed: ${e.message}", e)
        }
    }

    fun mnemonicToSolanaWallet(mnemonic: String, passphrase: String = "", index: Int = 0): CryptoWallet {
        try {
            val path = Bip44Path.solanaPathString(index)
            val privateKey = SolanaKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
            val keyPair = newKeyPairFromSeed(privateKey)
            val address = keyPair.publicKey.encodeToBase58String()
            val addressFromGo = Blockchain.generateSolanaAddressFromMnemonic(mnemonic, path)
            check(addressFromGo == address) { "Solana address mismatch: $addressFromGo != $address" }

            return CryptoWallet(
                mnemonic = mnemonic,
                privateKey = Numeric.toHexString(privateKey),
                address = address,
                path = path
            )
        } catch (e: Exception) {
            throw RuntimeException("Solana wallet generation failed: ${e.message}", e)
        }
    }

    fun privateKeyToAddress(privateKey: String, chainId: String): String {
        return when (chainId) {
            Constants.ChainId.SOLANA_CHAIN_ID -> {
                val privateKeyBytes: ByteArray = Base58.decode(privateKey)
                val keyPair = fromSecretKey(privateKeyBytes)
                keyPair.publicKey.toBase58()
            }

            Constants.ChainId.BITCOIN_CHAIN_ID,
            Constants.ChainId.PEARL_CHAIN_ID,
            Constants.ChainId.Litecoin -> {
                UtxoKeyGenerator.privateKeyToAddress(privateKey, chainId)
            }

            Constants.ChainId.TRON_CHAIN_ID -> {
                TronKeyGenerator.privateKeyToAddress(TronKeyGenerator.parsePrivateKey(privateKey))
            }

            in Constants.Web3EvmChainIds -> {
                val privateKeyBytes: ByteArray = Numeric.hexStringToByteArray(privateKey)
                EthKeyGenerator.privateKeyToAddress(privateKeyBytes)
            }

            else -> {
                throw IllegalArgumentException("Unsupported chainId: $chainId")
            }
        }
    }

    fun mnemonicToAddress(
        mnemonic: String,
        chainId: String,
        passphrase: String = "",
        index: Int = 0
    ): String {
        return when (chainId) {
            Constants.ChainId.SOLANA_CHAIN_ID -> {
                val privateKey: ByteArray = SolanaKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
                newKeyPairFromSeed(privateKey).publicKey.encodeToBase58String()
            }
            Constants.ChainId.BITCOIN_CHAIN_ID,
            Constants.ChainId.PEARL_CHAIN_ID,
            Constants.ChainId.Litecoin -> {
                UtxoKeyGenerator.mnemonicToAddress(mnemonic, chainId, passphrase, index)
            }
            Constants.ChainId.TRON_CHAIN_ID -> {
                val privateKey = TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
                TronKeyGenerator.privateKeyToAddress(privateKey)
            }
            in Constants.Web3EvmChainIds -> {
                val privateKey: ByteArray =
                    EthKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, passphrase, index)
                        ?: throw IllegalArgumentException("Private key generation failed")
                EthKeyGenerator.privateKeyToAddress(privateKey)
            }
            else -> {
                throw IllegalArgumentException("Unsupported chainId: $chainId")
            }
        }
    }

    fun mnemonicToImportedPrivateKey(
        mnemonic: String,
        chainId: String,
        index: Int,
    ): String =
        when (chainId) {
            Constants.ChainId.SOLANA_CHAIN_ID -> {
                val privateKey = Numeric.hexStringToByteArray(
                    mnemonicToSolanaWallet(mnemonic, index = index).privateKey,
                )
                fromSecretKey(privateKey).secret.encodeToBase58String()
            }
            Constants.ChainId.BITCOIN_CHAIN_ID -> {
                val privateKey = Numeric.hexStringToByteArray(
                    mnemonicToBitcoinSegwitWallet(mnemonic, index = index).privateKey,
                )
                ECKey.fromPrivate(privateKey, true).getPrivateKeyEncoded(BitcoinNetwork.MAINNET).toBase58()
            }
            Constants.ChainId.PEARL_CHAIN_ID -> {
                val privateKey = Numeric.hexStringToByteArray(
                    mnemonicToPearlWallet(mnemonic, index = index).privateKey,
                )
                ECKey.fromPrivate(privateKey, true).getPrivateKeyEncoded(BitcoinNetwork.MAINNET).toBase58()
            }
            Constants.ChainId.Litecoin -> {
                val privateKey = Numeric.hexStringToByteArray(
                    mnemonicToLitecoinWallet(mnemonic, index = index).privateKey,
                )
                UtxoChainConfig.forChain(Constants.ChainId.Litecoin).wif.encode(privateKey)
            }
            Constants.ChainId.TRON_CHAIN_ID -> mnemonicToTronWallet(mnemonic, index = index).privateKey
            in Constants.Web3EvmChainIds -> mnemonicToEthereumWallet(mnemonic, index = index).privateKey
            else -> throw IllegalArgumentException("Unsupported chainId: $chainId")
        }

    fun encryptPrivateKeyWithSpendKey(spendKey: ByteArray, privateKey: String): String {
        val sha256Digest = MessageDigest.getInstance("SHA-256")
        val aesKeyBytes = sha256Digest.digest(spendKey)
        val privateKeyBytes = privateKey.toByteArray()
        return aesGcmEncrypt(privateKeyBytes, aesKeyBytes).base64RawURLEncode()
    }

    fun encryptMnemonicWithSpendKey(spendKey: ByteArray, mnemonicWords: List<String>): String {
        val sha256Digest = MessageDigest.getInstance("SHA-256")
        val aesKeyBytes = sha256Digest.digest(spendKey)
        val originalEntropy = toEntropy(mnemonicWords)
        return aesGcmEncrypt(originalEntropy, aesKeyBytes).base64RawURLEncode()
    }

    fun saveMnemonicWithSpendKey(
        context: Context,
        spendKey: ByteArray,
        walletId: String,
        mnemonicWords: List<String>,
    ): Boolean {
        return try {
            val encryptedString = encryptMnemonicWithSpendKey(spendKey, mnemonicWords)
            saveWeb3PrivateKey(context, walletId, encryptedString)
            hasPrivateKey(context, walletId)
        } catch (e: Exception) {
            Timber.e(e, "Failed to save web3 mnemonic")
            false
        }
    }

    fun savePrivateKeyWithSpendKey(
        context: Context,
        spendKey: ByteArray,
        walletId: String,
        privateKey: String,
    ): Boolean {
        return try {
            val encryptedString = encryptPrivateKeyWithSpendKey(spendKey, privateKey)
            saveWeb3PrivateKey(context, walletId, encryptedString)
            hasPrivateKey(context, walletId)
        } catch (e: Exception) {
            Timber.e(e, "Failed to save web3 private key")
            false
        }
    }

    fun decryptMnemonicWithSpendKey(
        spendKey: ByteArray,
        base64EncryptedData: String
    ): List<String> {
        val sha256Digest = MessageDigest.getInstance("SHA-256")
        val aesKeyBytes = sha256Digest.digest(spendKey)
        val decodedEncryptedData = base64EncryptedData.base64RawURLDecode()
        val decryptedEntropy = aesGcmDecrypt(decodedEncryptedData, aesKeyBytes)
        return MnemonicCode.INSTANCE.toMnemonic(decryptedEntropy)
    }

    fun getWeb3Mnemonic(context: Context, spendKey: ByteArray, walletId: String): String? {
        return try {
            val encryptedPrefs = secureStorage(context)
            val encryptedString = encryptedPrefs?.getString(walletId, null) ?: return null
            decryptMnemonicWithSpendKey(spendKey, encryptedString).joinToString(" ")
        } catch (e: Exception) {
            Timber.e(e, "Failed to decrypt mnemonic for walletId: $walletId")
            null
        }
    }

    fun getWeb3PrivateKey(
        context: Context,
        spendKey: ByteArray,
        walletId: String,
        chainId: String
    ): ByteArray? {
        return try {
            val encryptedPrefs = secureStorage(context)
            val encryptedString = encryptedPrefs?.getString(walletId, null) ?: return null
            val sha256Digest = MessageDigest.getInstance("SHA-256")
            val aesKeyBytes = sha256Digest.digest(spendKey)
            val encryptedBytes = encryptedString.base64RawURLDecode()
            val privateKeyStr = String(aesGcmDecrypt(encryptedBytes, aesKeyBytes))
            when (chainId) {
                Constants.ChainId.SOLANA_CHAIN_ID -> {
                    privateKeyStr.decodeBase58()
                }
                Constants.ChainId.BITCOIN_CHAIN_ID,
                Constants.ChainId.PEARL_CHAIN_ID -> {
                    if (isBitcoinWifPrivateKey(privateKeyStr)) {
                        DumpedPrivateKey.fromBase58(BitcoinNetwork.MAINNET, privateKeyStr).key.privKeyBytes
                    } else {
                        Numeric.hexStringToByteArray(privateKeyStr)
                    }
                }
                Constants.ChainId.Litecoin -> {
                    UtxoKeyGenerator.parseLitecoinPrivateKey(privateKeyStr)
                }
                Constants.ChainId.TRON_CHAIN_ID -> {
                    TronKeyGenerator.parsePrivateKey(privateKeyStr)
                }
                in Constants.Web3EvmChainIds -> {
                    Numeric.hexStringToByteArray(privateKeyStr)
                }
                else -> {
                    throw IllegalArgumentException("Unsupported chainId: $chainId")
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to decrypt private key for walletId: $walletId")
            null
        }
    }

    private fun isBitcoinWifPrivateKey(privateKey: String): Boolean {
        return try {
            DumpedPrivateKey.fromBase58(BitcoinNetwork.MAINNET, privateKey)
            true
        } catch (e: Exception) {
            false
        }
    }

    fun getWeb3PrivateKey(context: Context, spendKey: ByteArray, chainId: String): ByteArray? {
        return try {
            val currentWalletId = Web3Signer.currentWalletId
            val currentCategory = Web3Signer.currentWalletCategory

            when {
                currentCategory == WalletCategory.CLASSIC.value || currentWalletId.isEmpty() -> {
                    val derivationIndex = extractIndexFromPath(Web3Signer.path) ?: 0
                    Timber.d("currentWalletId: ${Web3Signer.currentWalletId}, currentWalletCategory: ${Web3Signer.currentWalletCategory}, evmAddress: ${Web3Signer.evmAddress}, solanaAddress: ${Web3Signer.solanaAddress} derivationIndex: $derivationIndex")
                    val mnemonic = currentWalletId.takeIf { it.isNotEmpty() }?.let {
                        getWeb3Mnemonic(context, spendKey, it)
                    }
                    if (mnemonic != null) {
                        getMnemonicPrivateKey(mnemonic, chainId, derivationIndex)
                    } else {
                        tipPrivToPrivateKey(spendKey, chainId, derivationIndex)
                    }
                }

                currentCategory == WalletCategory.IMPORTED_PRIVATE_KEY.value -> {
                    getWeb3PrivateKey(context, spendKey, currentWalletId, chainId)
                }

                else -> { // Mnemonic-derived wallet
                    val mnemonic = getWeb3Mnemonic(context, spendKey, currentWalletId)
                        ?: return null
                    val derivationIndex = requireNotNull(extractIndexFromPath(Web3Signer.path))
                    getMnemonicPrivateKey(mnemonic, chainId, derivationIndex)
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to get web3 private key for chainId: $chainId")
            null
        }
    }

    internal fun getMnemonicPrivateKey(
        mnemonic: String,
        chainId: String,
        derivationIndex: Int,
    ): ByteArray? =
        when (chainId) {
            Constants.ChainId.SOLANA_CHAIN_ID -> {
                SolanaKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = derivationIndex)
            }
            Constants.ChainId.BITCOIN_CHAIN_ID,
            Constants.ChainId.PEARL_CHAIN_ID,
            Constants.ChainId.Litecoin -> {
                UtxoKeyGenerator.getPrivateKeyFromMnemonic(
                    mnemonic = mnemonic,
                    chainId = chainId,
                    index = derivationIndex,
                )
            }
            Constants.ChainId.TRON_CHAIN_ID -> {
                TronKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = derivationIndex)
            }
            in Constants.Web3EvmChainIds -> {
                EthKeyGenerator.getPrivateKeyFromMnemonic(mnemonic, index = derivationIndex)
            }
            else -> throw IllegalArgumentException("Unsupported chainId: $chainId")
        }

    fun saveWeb3PrivateKey(context: Context, walletId: String, encryptedString: String) {
        secureStorage(context)?.putString(walletId, encryptedString)
    }

    fun removePrivate(context: Context, walletId: String) {
        secureStorage(context)?.remove(walletId)
    }

    @Suppress("DEPRECATION")
    fun clear(context: Context) {
        synchronized(secureStorageLock) {
            secureStorage?.edit()?.clear()?.commit()
            secureStorage = null
            context.deleteSharedPreferences(ENCRYPTED_WEB3_KEY)
        }
    }

}
