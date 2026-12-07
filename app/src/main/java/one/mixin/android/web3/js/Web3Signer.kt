package one.mixin.android.web3.js

import android.content.SharedPreferences
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.Constants.ChainId.BITCOIN_CHAIN_ID
import one.mixin.android.Constants.ChainId.SOLANA_CHAIN_ID
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.response.web3.EthGaslessTxPayload
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.db.property.PropertyHelper
import one.mixin.android.db.web3.vo.WalletItem
import one.mixin.android.db.web3.vo.Web3Address
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.isNativeEvmAsset
import one.mixin.android.db.web3.vo.isWalletConnectSigningEligible
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.hexStringToByteArray
import one.mixin.android.extension.putString
import one.mixin.android.extension.toHex
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WCChangeEvent
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.TipGas
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.tip.wc.internal.WalletConnectAddresses
import one.mixin.android.tip.wc.internal.evmChainList
import one.mixin.android.tip.wc.internal.toWalletConnectAddresses
import one.mixin.android.ui.wallet.components.walletDestinationForWallet
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.decodeBase58
import one.mixin.android.util.encodeToBase58String
import one.mixin.android.vo.WalletCategory
import one.mixin.android.web3.Web3Exception
import one.mixin.android.web3.hashEip712Message
import one.mixin.android.web3.eip712SigningChain
import org.bitcoinj.base.Coin
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionWitness
import org.bitcoinj.crypto.ECKey
import org.bitcoinj.crypto.TransactionSignature
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.sol4k.Keypair
import org.sol4kt.SignInAccount
import org.sol4kt.SignInInput
import org.sol4kt.SignInOutput
import org.sol4kt.VersionedTransactionCompat
import org.sol4kt.exception.MaliciousInstructionException
import org.web3j.crypto.Credentials
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.Sign
import org.web3j.crypto.TransactionEncoder
import org.web3j.protocol.core.Response
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigInteger
import java.nio.ByteBuffer
import org.sol4k.Constants as ConstantsSolana

internal fun findChainByHexReference(hex: String?): Chain? =
    listOf(
        Chain.Ethereum,
        Chain.Base,
        Chain.Arbitrum,
        Chain.Optimism,
        Chain.Avalanche,
        Chain.Polygon,
        Chain.BinanceSmartChain,
        Chain.HyperEVM,
        Chain.XLayer,
        Chain.Robinhood,
        Chain.Arc,
        Chain.Solana,
    ).firstOrNull { it.hexReference == hex }

// The EVM chain a dapp is on after a Solana request: Solana is not an EVM
// chain, so return to the last EVM chain the dapp used instead of Ethereum,
// which would fail typed data signed for that chain.
internal fun evmChainAfter(current: Chain, lastEvm: Chain?): Chain =
    when {
        evmChainList.contains(current) -> current
        lastEvm != null && evmChainList.contains(lastEvm) -> lastEvm
        else -> Chain.Ethereum
    }

object Web3Signer {
    sealed class JsSignerNetwork(val name: String) {
        data object Ethereum : JsSignerNetwork("ethereum")

        data object Solana : JsSignerNetwork("solana")

        data object Pearl : JsSignerNetwork("pearl")
        data object Litecoin : JsSignerNetwork("litecoin")
    }

    private const val TAG = "Web3Signer"
    private val walletSelectionMutex = Mutex()

    private fun sharedPrefsOrNull(): SharedPreferences? =
        runCatching { MixinApplication.appContext.defaultSharedPreferences }.getOrNull()

    private object Keys {
        const val ADDRESS = "signer_address"
        const val EVM_ADDRESS = "signer_evm_address"
        const val SOLANA_ADDRESS = "signer_solana_address"
        const val BTC_ADDRESS = "signer_btc_address"
        const val PEARL_ADDRESS = "signer_pearl_address"
        const val LITECOIN_ADDRESS = "signer_litecoin_address"
        const val PATH = "signer_path"
        const val CURRENT_WALLET_CATEGORY = "signer_current_wallet_category"
        const val HAS_LOCAL_PRIVATE_KEY = "signer_has_local_private_key"
        const val CLASSIC_WALLET_ID = "signer_classic_wallet_id"
        const val SELECTED_WEB3_WALLET_ID = "selected_web3_wallet_id"
        const val CURRENT_CHAIN = "signer_current_chain"
        const val LAST_EVM_CHAIN = "signer_last_evm_chain"
    }

    var address: String = ""
        private set
    var evmAddress: String = ""
        private set
    var solanaAddress: String = ""
        private set
    var btcAddress: String = ""
        private set
    var pearlAddress: String = ""
        private set
    var litecoinAddress: String = ""
        private set
    var path: String = ""
        private set
    var currentWalletId: String = ""
        private set
    var currentWalletCategory: String = ""
        private set
    var hasLocalPrivateKey: Boolean = false
        private set
    var classicWalletId: String = ""
        private set
    var currentChain: Chain = Chain.Ethereum
        private set

    val isSigningEligible: Boolean
        get() = currentWalletId.isNotBlank() && isWalletConnectSigningEligible(currentWalletCategory, hasLocalPrivateKey)

    fun currentWalletConnectAddresses(): WalletConnectAddresses =
        if (isSigningEligible) {
            WalletConnectAddresses(evmAddress, solanaAddress, btcAddress)
        } else {
            WalletConnectAddresses("", "", "")
        }

    // Kept while currentChain is Solana, so useEvm() can return to it.
    private var lastEvmChain: Chain = Chain.Ethereum

    // now only ETH and SOL
    var currentNetwork = JsSignerNetwork.Ethereum.name
        private set

    init {
        load()
    }

    private fun load() {
        val sp = sharedPrefsOrNull()
        address = sp?.getString(Keys.ADDRESS, "") ?: ""
        evmAddress = sp?.getString(Keys.EVM_ADDRESS, "") ?: ""
        solanaAddress = sp?.getString(Keys.SOLANA_ADDRESS, "") ?: ""
        btcAddress = sp?.getString(Keys.BTC_ADDRESS, "") ?: ""
        pearlAddress = sp?.getString(Keys.PEARL_ADDRESS, "") ?: ""
        litecoinAddress = sp?.getString(Keys.LITECOIN_ADDRESS, "") ?: ""
        path = sp?.getString(Keys.PATH, "") ?: ""
        currentWalletId = sp?.getString(Keys.SELECTED_WEB3_WALLET_ID, "") ?: ""
        currentWalletCategory = sp?.getString(Keys.CURRENT_WALLET_CATEGORY, WalletCategory.CLASSIC.value)
            ?: WalletCategory.CLASSIC.value
        hasLocalPrivateKey = sp?.let { prefs ->
            if (prefs.contains(Keys.HAS_LOCAL_PRIVATE_KEY)) {
                prefs.getBoolean(Keys.HAS_LOCAL_PRIVATE_KEY, false)
            } else {
                currentWalletId.isNotBlank() && currentWalletCategory == WalletCategory.CLASSIC.value
            }
        } ?: false
        classicWalletId = sp?.getString(Keys.CLASSIC_WALLET_ID, "") ?: ""
        currentChain = findChainByHexReference(sp?.getString(Keys.CURRENT_CHAIN, Chain.Ethereum.hexReference))
            ?: Chain.Ethereum
        lastEvmChain = evmChainAfter(currentChain, findChainByHexReference(sp?.getString(Keys.LAST_EVM_CHAIN, null)))
        currentNetwork = if (currentChain == Chain.Solana) JsSignerNetwork.Solana.name else JsSignerNetwork.Ethereum.name
    }

    private fun persist() {
        val sp = sharedPrefsOrNull() ?: return
        sp.putString(Keys.ADDRESS, address)
        sp.putString(Keys.EVM_ADDRESS, evmAddress)
        sp.putString(Keys.SOLANA_ADDRESS, solanaAddress)
        sp.putString(Keys.BTC_ADDRESS, btcAddress)
        sp.putString(Keys.PEARL_ADDRESS, pearlAddress)
        sp.putString(Keys.LITECOIN_ADDRESS, litecoinAddress)
        sp.putString(Keys.PATH, path)
        sp.putString(Keys.SELECTED_WEB3_WALLET_ID, currentWalletId)
        sp.putString(Keys.CURRENT_WALLET_CATEGORY, currentWalletCategory)
        sp.edit().putBoolean(Keys.HAS_LOCAL_PRIVATE_KEY, hasLocalPrivateKey).apply()
        sp.putString(Keys.CLASSIC_WALLET_ID, classicWalletId)
        sp.putString(Keys.CURRENT_CHAIN, currentChain.hexReference)
        if (evmChainList.contains(currentChain)) lastEvmChain = currentChain
        sp.putString(Keys.LAST_EVM_CHAIN, lastEvmChain.hexReference)
    }

    fun updateAddress(
        network: String,
        address: String,
    ) {
        when (network) {
            JsSignerNetwork.Solana.name -> solanaAddress = address
            JsSignerNetwork.Pearl.name -> pearlAddress = address
            JsSignerNetwork.Litecoin.name -> litecoinAddress = address
            else -> evmAddress = address
        }
        persist()
    }

    fun addressByChainId(chainId: String?): String? =
        when (chainId) {
            SOLANA_CHAIN_ID -> solanaAddress
            BITCOIN_CHAIN_ID -> btcAddress
            Constants.ChainId.PEARL_CHAIN_ID -> pearlAddress
            Constants.ChainId.Litecoin -> litecoinAddress
            in Constants.Web3EvmChainIds -> evmAddress
            else -> null
        }

    fun useEvm(chain: Chain = evmChainAfter(currentChain, lastEvmChain)) {
        address = evmAddress
        currentChain = chain
        currentNetwork = JsSignerNetwork.Ethereum.name
        persist()
    }

    fun useSolana() {
        address = solanaAddress
        currentChain = Chain.Solana
        currentNetwork = JsSignerNetwork.Solana.name
        persist()
    }

    suspend fun init(classicQuery: () -> String?, queryAddress: (String) -> List<Web3Address>, queryWallet: (String) -> WalletItem?) =
        walletSelectionMutex.withLock {
            classicWalletId = PropertyHelper.findValueByKey(Keys.CLASSIC_WALLET_ID, classicQuery() ?: "")
            currentWalletId = PropertyHelper.findValueByKey(
                Keys.SELECTED_WEB3_WALLET_ID,
                classicWalletId
            )
            val wallet = currentWalletId.takeIf { it.isNotBlank() }?.let { queryWallet(it) }
            currentWalletCategory = wallet?.category
                ?: PropertyHelper.findValueByKey(Keys.CURRENT_WALLET_CATEGORY, WalletCategory.CLASSIC.value)
            hasLocalPrivateKey = currentWalletId.isNotBlank() && isWalletConnectSigningEligible(
                currentWalletCategory,
                wallet?.hasLocalPrivateKey ?: false,
            )
            updateAddressesAndPaths(currentWalletId, queryAddress)
            persist()
        }

    suspend fun setWallet(walletId: String, category: String, queryAddress: (String) -> List<Web3Address>) {
        setWallet(
            walletId = walletId,
            category = category,
            hasLocalPrivateKey = resolveDefaultHasLocalPrivateKey(walletId, category),
            queryAddress = queryAddress,
        )
    }

    suspend fun setWallet(
        walletId: String,
        category: String,
        hasLocalPrivateKey: Boolean,
        queryAddress: (String) -> List<Web3Address>,
    ) {
        walletSelectionMutex.withLock {
            setWalletLocked(walletId, category, hasLocalPrivateKey, queryAddress, persistToStorage = true)
        }
    }

    suspend fun currentWalletIdSnapshot(): String = walletSelectionMutex.withLock { currentWalletId }

    internal suspend fun selectDappWallet(wallet: WalletItem, addresses: List<Web3Address>, preferences: SharedPreferences) {
        walletSelectionMutex.withLock {
            if (currentWalletId != wallet.id || currentWalletCategory != wallet.category || !isSigningEligible ||
                currentWalletConnectAddresses() != addresses.toWalletConnectAddresses()
            ) {
                setWalletLocked(wallet.id, wallet.category, wallet.hasLocalPrivateKey, { addresses }, persistToStorage = true)
            }
            val destination = walletDestinationToJson(walletDestinationForWallet(wallet.id, wallet.category))
            if (preferences.getString(Constants.Account.PREF_USED_WALLET, null) != destination) {
                preferences.putString(Constants.Account.PREF_USED_WALLET, destination)
                RxBus.publish(WCChangeEvent(selectedWalletId = wallet.id))
            }
        }
    }

    suspend fun <T> withSigningWallet(walletId: String, action: () -> T): T =
        walletSelectionMutex.withLock {
            check(currentWalletId == walletId && WalletConnect.checkCurrentSigningWallet() is SigningWalletPrecheck.Eligible) {
                "The signing wallet changed or can no longer sign"
            }
            action()
        }

    suspend fun setWalletIfCurrent(
        expectedWalletId: String,
        walletId: String,
        category: String,
        queryAddress: (String) -> List<Web3Address>,
    ): Boolean =
        setWalletIfCurrent(
            expectedWalletId = expectedWalletId,
            walletId = walletId,
            category = category,
            hasLocalPrivateKey = resolveDefaultHasLocalPrivateKey(walletId, category),
            queryAddress = queryAddress,
        )

    suspend fun setWalletIfCurrent(
        expectedWalletId: String,
        walletId: String,
        category: String,
        hasLocalPrivateKey: Boolean,
        queryAddress: (String) -> List<Web3Address>,
    ): Boolean {
        return walletSelectionMutex.withLock {
            if (currentWalletId != expectedWalletId) return@withLock false
            setWalletLocked(walletId, category, hasLocalPrivateKey, queryAddress, persistToStorage = true)
            true
        }
    }

    internal suspend fun applyWalletForTest(
        walletId: String,
        category: String,
        hasLocalPrivateKey: Boolean,
        addresses: List<Web3Address>,
    ) {
        walletSelectionMutex.withLock {
            setWalletLocked(
                walletId = walletId,
                category = category,
                hasLocalPrivateKey = hasLocalPrivateKey,
                queryAddress = { queryWalletId -> if (queryWalletId == walletId) addresses else emptyList() },
                persistToStorage = false,
            )
        }
    }

    private fun resolveDefaultHasLocalPrivateKey(
        walletId: String,
        category: String,
    ): Boolean {
        if (walletId.isBlank()) return false
        return when (category) {
            WalletCategory.CLASSIC.value -> true
            WalletCategory.IMPORTED_MNEMONIC.value,
            WalletCategory.IMPORTED_PRIVATE_KEY.value ->
                runCatching { CryptoWalletHelper.hasPrivateKey(MixinApplication.appContext, walletId) }.getOrDefault(false)
            else -> false
        }
    }

    private suspend fun setWalletLocked(
        walletId: String,
        category: String,
        hasLocalPrivateKey: Boolean,
        queryAddress: (String) -> List<Web3Address>,
        persistToStorage: Boolean,
    ) {
        if (persistToStorage) {
            PropertyHelper.updateKeyValue(Keys.SELECTED_WEB3_WALLET_ID, walletId)
            PropertyHelper.updateKeyValue(Keys.CURRENT_WALLET_CATEGORY, category)
        }
        currentWalletId = walletId
        currentWalletCategory = category
        this.hasLocalPrivateKey = walletId.isNotBlank() && isWalletConnectSigningEligible(category, hasLocalPrivateKey)
        updateAddressesAndPaths(walletId, queryAddress)
        if (persistToStorage) {
            persist()
        }
    }

    private fun updateAddressesAndPaths(
        walletId: String,
        queryAddress: (String) -> List<Web3Address>,
    ) {
        if (walletId.isNotBlank() && isSigningEligible) {
            val addresses = queryAddress(walletId)
            path = addresses.firstOrNull {
                it.chainId in Constants.Web3ChainIds ||
                    it.chainId == SOLANA_CHAIN_ID ||
                    it.chainId in Constants.Web3UtxoChainIds
            }?.path ?: ""
            evmAddress =
                addresses.firstOrNull { it.chainId in Constants.Web3ChainIds }?.destination
                    ?: ""
            solanaAddress =
                addresses.firstOrNull { it.chainId == SOLANA_CHAIN_ID }?.destination
                    ?: ""
            btcAddress = addresses.firstOrNull { it.chainId == BITCOIN_CHAIN_ID }?.destination ?: ""
            pearlAddress = addresses.firstOrNull { it.chainId == Constants.ChainId.PEARL_CHAIN_ID }?.destination ?: ""
            litecoinAddress = addresses.firstOrNull { it.chainId == Constants.ChainId.Litecoin }?.destination ?: ""
            address = if (currentChain == Chain.Solana) solanaAddress else evmAddress
        } else {
            evmAddress = ""
            solanaAddress = ""
            btcAddress = ""
            pearlAddress = ""
            litecoinAddress = ""
            address = ""
            path = ""
        }
    }

    fun switchChain(switchChain: SwitchChain): Result<String> {
        currentNetwork = JsSignerNetwork.Ethereum.name
        return when (switchChain.chainId) {
            Chain.Ethereum.hexReference -> {
                currentChain = Chain.Ethereum
                persist()
                Result.success(Chain.Ethereum.name)
            }
            Chain.Base.hexReference -> {
                currentChain = Chain.Base
                persist()
                Result.success(Chain.Base.name)
            }
            Chain.Arbitrum.hexReference -> {
                currentChain = Chain.Arbitrum
                persist()
                Result.success(Chain.Arbitrum.name)
            }
            Chain.Optimism.hexReference -> {
                currentChain = Chain.Optimism
                persist()
                Result.success(Chain.Optimism.name)
            }
            Chain.Avalanche.hexReference -> {
                currentChain = Chain.Avalanche
                persist()
                Result.success(Chain.Avalanche.name)
            }
            Chain.Polygon.hexReference -> {
                currentChain = Chain.Polygon
                persist()
                Result.success(Chain.Polygon.name)
            }
            Chain.BinanceSmartChain.hexReference -> {
                currentChain = Chain.BinanceSmartChain
                persist()
                Result.success(Chain.BinanceSmartChain.name)
            }
            Chain.HyperEVM.hexReference -> {
                currentChain = Chain.HyperEVM
                persist()
                Result.success(Chain.HyperEVM.name)
            }
            Chain.XLayer.hexReference -> {
                currentChain = Chain.XLayer
                persist()
                Result.success(Chain.XLayer.name)
            }
            Chain.Robinhood.hexReference -> {
                currentChain = Chain.Robinhood
                persist()
                Result.success(Chain.Robinhood.name)
            }
            Chain.Arc.hexReference -> {
                currentChain = Chain.Arc
                persist()
                Result.success(Chain.Arc.name)
            }
            Chain.Solana.hexReference -> {
                currentChain = Chain.Solana
                currentNetwork = JsSignerNetwork.Solana.name
                persist()
                Result.success(Chain.Solana.name)
            }
            else -> {
                Result.failure(IllegalArgumentException("No support"))
            }
        }
    }

    suspend fun ethSignTransaction(
        priv: ByteArray,
        transaction: WCEthereumTransaction,
        tipGas: TipGas,
        chain: Chain?,
        getNonce: suspend (String) -> BigInteger,
    ): Pair<String, String> {
        val value = transaction.value ?: "0x0"
        val keyPair = ECKeyPair.create(priv)
        val credential = Credentials.create(keyPair)
        val nonce = transaction.nonce?.toBigIntegerOrNull() ?: getNonce(credential.address)
        val v = Numeric.decodeQuantity(value)

        val maxPriorityFeePerGas = tipGas.maxPriorityFeePerGas
        val maxFeePerGas = tipGas.selectMaxFeePerGas(transaction.maxFeePerGas?.let { Numeric.decodeQuantity(it) } ?: BigInteger.ZERO)
        val gasLimit = tipGas.gasLimit
        if (BuildConfig.DEBUG) {
            Timber.d(
                "$TAG dapp gas: ${transaction.gas?.let { Numeric.decodeQuantity(it) }} gasLimit: ${transaction.gasLimit?.let { Numeric.decodeQuantity(it) }} maxFeePerGas: ${transaction.maxFeePerGas?.let { Numeric.decodeQuantity(it) }} maxPriorityFeePerGas: ${
                    transaction.maxPriorityFeePerGas?.let {
                        Numeric.decodeQuantity(it)
                    }
                } ",
            )
            Timber.d("$TAG nonce: $nonce, value $v wei, gasLimit: $gasLimit maxFeePerGas: $maxFeePerGas maxPriorityFeePerGas: $maxPriorityFeePerGas")
        }
        val rawTransaction =
            RawTransaction.createTransaction(
                (chain ?: currentChain).chainReference.toLong(),
                nonce,
                gasLimit,
                transaction.to,
                v,
                transaction.data ?: "",
                maxPriorityFeePerGas,
                maxFeePerGas,
            )
        val signedMessage = TransactionEncoder.signMessage(rawTransaction, (chain ?: currentChain).chainReference.toLong(), credential)
        val hexMessage = Numeric.toHexString(signedMessage)
        if (BuildConfig.DEBUG) Timber.d("$TAG signTransaction $hexMessage")
        return Pair(hexMessage, credential.address)
    }

    suspend fun ethPreviewTransaction(
        address: String,
        transaction: WCEthereumTransaction,
        tipGas: TipGas,
        chain: Chain?,
        getNonce: suspend (String) -> BigInteger,
    ): String {
        val value = transaction.value ?: "0x0"
        val nonce = transaction.nonce?.toBigIntegerOrNull() ?: getNonce(address)
        val v = Numeric.decodeQuantity(value)

        val maxPriorityFeePerGas = tipGas.maxPriorityFeePerGas
        val maxFeePerGas = tipGas.selectMaxFeePerGas(transaction.maxFeePerGas?.let { Numeric.decodeQuantity(it) } ?: BigInteger.ZERO)
        val gasLimit = tipGas.gasLimit

        val rawTransaction =
            RawTransaction.createTransaction(
                (chain ?: currentChain).chainReference.toLong(),
                nonce,
                gasLimit,
                transaction.to,
                v,
                transaction.data ?: "",
                maxPriorityFeePerGas,
                maxFeePerGas,
            )
        return Numeric.toHexString(TransactionEncoder.encode(rawTransaction))
    }

    fun signMessage(
        priv: ByteArray,
        message: String,
        type: Int,
        chain: Chain = currentChain,
    ): String {
        return if (chain == Chain.Solana && type != JsSignMessage.TYPE_TYPED_MESSAGE) {
            signSolanaMessage(priv, message)
        } else {
            signEthMessage(priv, message, type, chain)
        }
    }

    fun signEthMessage(
        priv: ByteArray,
        message: String,
        type: Int,
        chain: Chain = currentChain,
    ): String {
        val keyPair = ECKeyPair.create(priv)
        val signature =
            when (type) {
                JsSignMessage.TYPE_GASLESS_TRANSFER ->
                    Sign.signMessage(Numeric.hexStringToByteArray(message), keyPair, false)
                JsSignMessage.TYPE_TYPED_MESSAGE -> {
                    eip712SigningChain(message, chain, MixinApplication.appContext.getString(R.string.eip712_invalid_chain_id))
                    Sign.signMessage(hashEip712Message(message), keyPair, false)
                }
                else -> Sign.signPrefixedMessage(Numeric.hexStringToByteArray(message), keyPair)
            }
        val b = ByteArray(65)
        System.arraycopy(signature.r, 0, b, 0, 32)
        System.arraycopy(signature.s, 0, b, 32, 32)
        System.arraycopy(signature.v, 0, b, 64, 1)
        return Numeric.toHexString(b)
    }

    fun signBTCTransaction(priv: ByteArray, rawHex: String, amountSats: Long): String {
        val key: ECKey = ECKey.fromPrivate(priv, true)
        val rawTxBytes: ByteArray = rawHex.hexStringToByteArray()
        val transaction: Transaction = Transaction.read(ByteBuffer.wrap(rawTxBytes))
        if (transaction.inputs.isEmpty()) {
            throw IllegalArgumentException("Empty transaction inputs")
        }
        transaction.inputs.forEachIndexed { inputIndex: Int, input: TransactionInput ->
            val value: Coin = Coin.valueOf(amountSats)
            if (value.isZero) {
                throw IllegalArgumentException("Invalid utxo amount on input $inputIndex")
            }
            val scriptCode: Script = ScriptBuilder.createP2PKHOutputScript(key)
            val signature: TransactionSignature = transaction.calculateWitnessSignature(
                inputIndex,
                key,
                scriptCode,
                value,
                Transaction.SigHash.ALL,
                false,
            )
            val witness = TransactionWitness.of(
                signature.encodeToBitcoin(),
                key.pubKey,
            )
            val newInput = input.withScriptBytes(byteArrayOf()).withWitness(witness)
            transaction.inputs[inputIndex] = newInput
        }
        return transaction.serialize().toHex()
    }

    fun signSolanaMessage(
        secret: ByteArray,
        message: String,
    ): String {
        val m =
            try {
                message.decodeBase58()
            } catch (e: Exception) {
                message.removePrefix("0x").hexStringToByteArray()
            }
        return signSolanaMessage(secret, m)
    }

    fun signSolanaMessage(
        secret: ByteArray,
        message: ByteArray,
    ): String {
        val keyPair = Keypair.fromSecretKey(secret)
        val sig = keyPair.sign(message)
        return sig.toHex()
    }

    suspend fun signSolanaTransaction(
        priv: ByteArray,
        tx: VersionedTransactionCompat,
        getBlockhash: suspend () -> String,
    ): VersionedTransactionCompat {
        val holder = Keypair.fromSecretKey(priv)
        // use latest blockhash should not break other signatures
        if (!tx.isV1 && tx.onlyOneSigner() &&
            (tx.message.recentBlockhash.isBlank() ||
                    tx.message.recentBlockhash == holder.publicKey.toBase58())) { // inner transfer use address as temp blockhash
            tx.message.recentBlockhash = getBlockhash()
        }
        tx.sign(holder)
        return tx
    }

    fun solanaSignIn(
        priv: ByteArray,
        signInInput: SignInInput,
    ): String {
        val signInMessage = signInInput.toMessage().toByteArray()
        val holder = Keypair.fromSecretKey(priv)
        val sig = holder.sign(signInMessage)
        val signInOutput =
            SignInOutput(
                account = SignInAccount(holder.publicKey.toBase58()),
                signedMessage = signInMessage.encodeToBase58String(),
                signature = sig.encodeToBase58String(),
            )
        return GsonHelper.customGson.toJson(signInOutput).toHex()
    }

    fun signEvmGaslessTransfer(
        priv: ByteArray,
        payload: EthGaslessTxPayload,
        fromAddress: String,
        token: Web3TokenItem,
        amount: String,
        recipient: String,
        feeToken: Web3TokenItem?,
        feeAmount: String,
    ): Pair<String, String?> {
        val (userOperationDigest, authorizationDigest) = try {
            val chain = requireNotNull(evmChainList.firstOrNull { it.assetId == token.chainId })
            requireNotNull(feeToken)
            require(feeToken.chainId == token.chainId)
            fun units(value: String, asset: Web3TokenItem): BigInteger {
                val precision = if (asset.isNativeEvmAsset()) 18 else asset.precision
                require(precision in 0..255)
                val units = value.toBigDecimal().movePointRight(precision).stripTrailingZeros()
                require(units.scale() <= 0)
                return units.toBigIntegerExact()
            }
            GaslessEvmValidator.validate(
                payload,
                fromAddress,
                chain.chainReference.toBigInteger(),
                token.assetKey.takeUnless { token.isNativeEvmAsset() },
                units(amount, token),
                recipient,
                feeToken.assetKey.takeUnless { feeToken.isNativeEvmAsset() },
                units(feeAmount, feeToken),
            )
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException(MixinApplication.appContext.getString(R.string.invalid_gasless_transaction), e)
        } catch (e: ArithmeticException) {
            throw IllegalArgumentException(MixinApplication.appContext.getString(R.string.invalid_gasless_transaction), e)
        }
        val userOpSignature = signEthMessage(priv, userOperationDigest, JsSignMessage.TYPE_GASLESS_TRANSFER)
        val authorizationSignature = authorizationDigest?.let {
            signEthMessage(priv, it, JsSignMessage.TYPE_GASLESS_TRANSFER)
        }
        return userOpSignature to authorizationSignature
    }

    private fun throwError(
        error: Response.Error,
        msgAction: ((String) -> Unit)? = null,
    ) {
        val msg = "error code: ${error.code}, message: ${error.message}"
        Timber.d("${WalletConnect.TAG} error $msg")
        msgAction?.invoke(msg)
        throw Web3Exception(error.code, error.message)
    }

}

fun VersionedTransactionCompat.throwIfAnyMaliciousInstruction() {
    val accounts = message.accounts
    for (i in message.instructions) {
        val program = accounts[i.programIdIndex]
        if (program != ConstantsSolana.TOKEN_PROGRAM_ID) {
            continue
        }
        val d = Buffer()
        d.write(i.data)
        val instruction = d.readByte().toInt()
        // instructionSetAuthority
        if (instruction == 6) {
            throw MaliciousInstructionException(MixinApplication.get().getString(R.string.malicious_instruction_token_set_authority))
        }
    }
}
