package one.mixin.android.tip.wc

import com.github.salomonbrys.kotson.fromJson
import com.github.salomonbrys.kotson.registerTypeAdapter
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.reown.android.Core
import com.reown.android.CoreClient
import com.reown.android.internal.common.exception.CannotFindSequenceForTopic
import com.reown.android.internal.common.exception.GenericException
import com.reown.android.relay.ConnectionType
import com.reown.walletkit.client.Wallet
import com.reown.walletkit.client.WalletKit
import one.mixin.android.BuildConfig
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.response.web3.WalletOutput
import one.mixin.android.extension.hexStringToByteArray
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.Method
import one.mixin.android.tip.wc.internal.WCEthereumSignMessage
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.tip.wc.internal.WalletConnectException
import one.mixin.android.tip.wc.internal.WalletConnectAddresses
import one.mixin.android.tip.wc.internal.WcInstruction
import one.mixin.android.tip.wc.internal.WcInstructionDeserializer
import one.mixin.android.tip.wc.internal.WcBitcoinAccountAddress
import one.mixin.android.tip.wc.internal.WcBitcoinFeeEstimate
import one.mixin.android.tip.wc.internal.WcBitcoinGetAccountAddresses
import one.mixin.android.tip.wc.internal.WcBitcoinSendTransfer
import one.mixin.android.tip.wc.internal.WcBitcoinSignMessage
import one.mixin.android.tip.wc.internal.WcBitcoinSignature
import one.mixin.android.tip.wc.internal.WcBitcoinSignedTransfer
import one.mixin.android.tip.wc.internal.WcSignature
import one.mixin.android.tip.wc.internal.WcSolanaMessage
import one.mixin.android.tip.wc.internal.WcSolanaTransaction
import one.mixin.android.tip.wc.internal.buildUpdatedNamespaces
import one.mixin.android.tip.wc.internal.ethTransactionSerializer
import one.mixin.android.tip.wc.internal.getSupportedNamespaces
import one.mixin.android.tip.wc.internal.supportChainList
import one.mixin.android.tip.wc.internal.evmChainList
import one.mixin.android.tip.wc.internal.isSupportedMethodForChain
import one.mixin.android.util.decodeBase58
import one.mixin.android.util.encodeToBase58String
import one.mixin.android.extension.toHex
import one.mixin.android.util.reportException
import one.mixin.android.web3.send.BtcTransactionBuilder
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.js.throwIfAnyMaliciousInstruction
import one.mixin.android.web3.eip712SigningChain
import org.bitcoinj.base.BitcoinNetwork
import org.bitcoinj.base.Coin
import org.bitcoinj.base.ScriptType
import org.bitcoinj.core.Transaction
import org.bitcoinj.core.TransactionInput
import org.bitcoinj.core.TransactionWitness
import org.bitcoinj.crypto.ECKey
import org.bitcoinj.script.Script
import org.bitcoinj.script.ScriptBuilder
import org.sol4k.Keypair
import org.sol4kt.VersionedTransactionCompat
import org.web3j.crypto.Credentials
import org.web3j.crypto.ECKeyPair
import org.web3j.crypto.RawTransaction
import org.web3j.crypto.TransactionEncoder
import org.web3j.utils.Numeric
import timber.log.Timber
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal data class WalletConnectInitResult(
    val isInitialized: Boolean,
    val error: Throwable? = null,
)

internal fun notInitializedException(
    action: String,
    initError: Throwable?,
): WalletConnectException {
    val detail = initError?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "not initialized"
    return WalletConnectException(0, "WalletConnect $action unavailable ($detail)")
}

internal fun initWalletConnectSdk(
    initCore: (onError: (Throwable) -> Unit) -> Unit,
    initWalletKit: (onSuccess: () -> Unit, onError: (Throwable) -> Unit) -> Unit,
    setDelegates: () -> Unit,
    onReportError: (String, Throwable) -> Unit,
    onWalletKitError: (Throwable) -> Unit,
    onAsyncWalletKitError: (Throwable) -> Unit = {},
    isIgnoredCoreError: (Throwable) -> Boolean = { it is GenericException },
): WalletConnectInitResult {
    val initThread = Thread.currentThread()
    var coreInitializing = true
    var coreInitError: Throwable? = null
    try {
        initCore { err ->
            if (isIgnoredCoreError(err)) return@initCore
            if (coreInitializing && Thread.currentThread() === initThread) {
                coreInitError = err
            }
            onReportError("${WalletConnectV2.TAG} CoreClient init error", err)
        }
    } catch (t: Throwable) {
        coreInitError = t
        onReportError("${WalletConnectV2.TAG} CoreClient init error", t)
    } finally {
        coreInitializing = false
    }

    if (coreInitError != null) {
        return WalletConnectInitResult(isInitialized = false, error = coreInitError)
    }

    var walletKitInitializing = true
    var walletKitReady = false
    var walletKitError: Throwable? = null
    try {
        initWalletKit(
            {
                walletKitReady = true
            },
            { err ->
                walletKitReady = false
                walletKitError = err
                onReportError("${WalletConnectV2.TAG} WalletKit init error", err)
                if (!walletKitInitializing) {
                    onAsyncWalletKitError(err)
                }
                onWalletKitError(err)
            },
        )
    } catch (t: Throwable) {
        walletKitReady = false
        walletKitError = t
        onReportError("${WalletConnectV2.TAG} WalletKit init error", t)
    } finally {
        walletKitInitializing = false
    }

    if (!walletKitReady) {
        return WalletConnectInitResult(
            isInitialized = false,
            error = walletKitError ?: IllegalStateException("${WalletConnectV2.TAG} WalletKit initialization failed"),
        )
    }

    return try {
        setDelegates()
        WalletConnectInitResult(isInitialized = true)
    } catch (t: Throwable) {
        onReportError("${WalletConnectV2.TAG} setDelegate error", t)
        WalletConnectInitResult(isInitialized = false, error = t)
    }
}

internal fun pairWithGuard(
    uri: String,
    isInitialized: Boolean,
    initError: Throwable?,
    onConnectEvent: () -> Unit,
    doPair: (onSuccess: () -> Unit, onError: (Throwable) -> Unit) -> Unit,
    onReportError: (String, Throwable) -> Unit,
    onPairError: (WalletConnectException) -> Unit,
) {
    if (!isInitialized) {
        val error = notInitializedException("pair", initError)
        onReportError("${WalletConnectV2.TAG} pair skipped", error)
        onPairError(error)
        return
    }
    onConnectEvent()
    try {
        doPair(
            {
                Timber.d("${WalletConnectV2.TAG} pair success")
            },
            { err ->
                Timber.d("${WalletConnectV2.TAG} pair $uri, error: $err")
                onPairError(WalletConnectException(0, "$err\nurl: $uri"))
            },
        )
    } catch (e: Exception) {
        onReportError("${WalletConnectV2.TAG} pair error", e)
        onPairError(WalletConnectException(0, "$e\nurl: $uri"))
    }
}

object WalletConnectV2 : WalletConnect() {
    const val TAG = "WalletConnectV2"

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Volatile
    private var initError: Throwable? = null

    private const val CHAIN_TYPE_ETH: String = "eth"
    private const val CHAIN_TYPE_POLYGON: String = "polygon"
    private const val CHAIN_TYPE_BSC: String = "bsc"
    private const val CHAIN_TYPE_SOLANA: String = "solana"
    private const val CHAIN_TYPE_BTC: String = "btc"

    private val gson =
        GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(ethTransactionSerializer)
            .registerTypeAdapter(WcInstruction::class.java, WcInstructionDeserializer())
            .create()

    init {
        val appMetaData =
            Core.Model.AppMetaData(
                name = "Mixin",
                url = "https://messenger.mixin.one",
                description = "An open source cryptocurrency wallet with Signal messaging.",
                icons = listOf("https://messenger.mixin.one/img/favicon.svg"),
                redirect = null,
            )
        val coreDelegate =
            object : CoreClient.CoreDelegate {
                override fun onPairingState(pairingState: Core.Model.PairingState) {
                    Timber.d("$TAG onPairingState $pairingState")
                }
            }

        val walletDelegate =
            object : WalletKit.WalletDelegate {
                override val onSessionAuthenticate: ((Wallet.Model.SessionAuthenticate, Wallet.Model.VerifyContext) -> Unit)?
                    get() = super.onSessionAuthenticate

                override fun onConnectionStateChange(state: Wallet.Model.ConnectionState) {
                    Timber.d("$TAG onConnectionStateChange $state")
                }

                override fun onError(error: Wallet.Model.Error) {
                    Timber.d("$TAG onError $error")
                    // RxBus.publish(WCErrorEvent(WCError(error.throwable)))
                }

                override fun onProposalExpired(proposal: Wallet.Model.ExpiredProposal) {
                    Timber.d("$TAG onProposalExpired")
                }

                override fun onRequestExpired(request: Wallet.Model.ExpiredRequest) {
                    Timber.d("$TAG onRequestExpired")
                }

                override fun onSessionDelete(sessionDelete: Wallet.Model.SessionDelete) {
                    Timber.d("$TAG onSessionDelete $sessionDelete")
                    if (sessionDelete is Wallet.Model.SessionDelete.Success) {
                        RxBus.publish(WCSessionDeleteEvent(sessionDelete.topic))
                    }
                }

                override fun onSessionExtend(session: Wallet.Model.Session) {
                    Timber.d("$TAG onSessionExtend $session")
                }

                override fun onSessionProposal(
                    sessionProposal: Wallet.Model.SessionProposal,
                    verifyContext: Wallet.Model.VerifyContext,
                ) {
                    Timber.d("$TAG onSessionProposal $sessionProposal $verifyContext")
                    val supportedWalletChains =
                        getSupportedNamespaces(currentWalletConnectAddresses())
                            .values
                            .flatMap { it.chains ?: emptyList() }
                            .toSet()
                    val namespaces =
                        (sessionProposal.requiredNamespaces.values + sessionProposal.optionalNamespaces.values)
                            .filter { proposal -> proposal.chains != null }
                    val hasSupportChain =
                        namespaces.any { proposal ->
                            proposal.chains!!.any { chain ->
                                supportedWalletChains.contains(chain)
                            }
                        }

                    val namespace = sessionProposal.getNamespaceProposal()
                    if (namespace == null) {
                        RxBus.publish(
                            WCErrorEvent(
                                WCError(
                                    IllegalArgumentException(
                                        "Empty namespace",
                                    ),
                                ),
                            ),
                        )
                        return
                    }
                    val requireChain =
                        supportChainList.firstOrNull { chain ->
                            namespace.chains?.any { chainId -> chain.supportsWalletConnectChainId(chainId) } == true
                        }
                    val chainType =
                        when {
                            requireChain is Chain.Solana -> CHAIN_TYPE_SOLANA
                            requireChain is Chain.Bitcoin -> CHAIN_TYPE_BTC
                            requireChain is Chain.BinanceSmartChain -> CHAIN_TYPE_BSC
                            requireChain is Chain.Polygon -> CHAIN_TYPE_POLYGON
                            else -> CHAIN_TYPE_ETH
                        }

                    if (hasSupportChain) {
                        RxBus.publish(WCEvent.V2(Version.V2, RequestType.SessionProposal, sessionProposal.pairingTopic, chainType))
                    } else {
                        val notSupportChainIds =
                            namespaces.flatMap { proposal ->
                                proposal.chains!!.filter { chain ->
                                    !supportedWalletChains.contains(chain)
                                }
                            }.toSet().joinToString()
                        RxBus.publish(
                            WCErrorEvent(
                                WCError(
                                    IllegalArgumentException(
                                        MixinApplication.appContext.getString(R.string.not_support_network, notSupportChainIds),
                                    ),
                                ),
                            ),
                        )
                    }
                }

                override fun onSessionRequest(
                    sessionRequest: Wallet.Model.SessionRequest,
                    verifyContext: Wallet.Model.VerifyContext,
                ) {
                    Timber.d("$TAG onSessionRequest summary topic=${sessionRequest.topic} requestId=${sessionRequest.request.id} method=${sessionRequest.request.method} chainId=${sessionRequest.chainId}")
                    Timber.d("$TAG onSessionRequest $sessionRequest")
                    RxBus.publish(WCEvent.V2(Version.V2, RequestType.SessionRequest, sessionRequest.topic))
                }

                override fun onSessionSettleResponse(settleSessionResponse: Wallet.Model.SettledSessionResponse) {
                    Timber.d("$TAG onSessionSettleResponse $settleSessionResponse")
                }

                override fun onSessionUpdateResponse(sessionUpdateResponse: Wallet.Model.SessionUpdateResponse) {
                    Timber.d("$TAG onSessionUpdateResponse $sessionUpdateResponse")
                }
            }

        val initResult =
            initWalletConnectSdk(
                initCore = { onError ->
                    CoreClient.initialize(
                        application = MixinApplication.get(),
                        projectId = BuildConfig.WC_PROJECT_ID,
                        metaData = appMetaData,
                        connectionType = ConnectionType.AUTOMATIC,
                        onError = { error ->
                            Timber.d("$TAG CoreClient init error: $error")
                            onError(error.throwable)
                        },
                    )
                },
                initWalletKit = { onSuccess, onError ->
                    val initParams = Wallet.Params.Init(core = CoreClient)
                    WalletKit.initialize(
                        params = initParams,
                        onSuccess = onSuccess,
                        onError = { error ->
                            Timber.d("$TAG Web3Wallet init error: $error")
                            onError(error.throwable)
                        },
                    )
                },
                setDelegates = {
                    CoreClient.setDelegate(coreDelegate)
                    WalletKit.setWalletDelegate(walletDelegate)
                },
                onReportError = ::reportError,
                onWalletKitError = { err ->
                    RxBus.publish(WCErrorEvent(WCError(err)))
                },
                onAsyncWalletKitError = { err ->
                    isInitialized = false
                    initError = err
                },
            )
        if (initError == null) {
            isInitialized = initResult.isInitialized
            initError = initResult.error
        }
    }

    private fun reportError(
        msg: String,
        t: Throwable,
    ) {
        Timber.e(t, msg)
        reportException(msg, t)
        reportException(t)
    }

    fun pair(uri: String) {
        pairWithGuard(
            uri = uri,
            isInitialized = isInitialized,
            initError = initError,
            onConnectEvent = {
                RxBus.publish(WCEvent.V2(Version.V2, RequestType.Connect, ""))
            },
            doPair = { onSuccess, onError ->
                val pairParams = Wallet.Params.Pair(uri)
                WalletKit.pair(
                    pairParams,
                    onSuccess = { onSuccess() },
                    onError = { error -> onError(error.throwable) },
                )
            },
            onReportError = ::reportError,
            onPairError = { error ->
                RxBus.publish(WCErrorEvent(WCError(error)))
            },
        )
    }

    fun approveSession(
        topic: String,
    ) {
        if (!isInitialized) {
            Timber.e(initError, "$TAG approveSession skipped")
            throw notInitializedException("approveSession", initError)
        }
        val sessionProposal = getSessionProposal(topic)
        if (sessionProposal == null) {
            Timber.e("$TAG approveSession sessionProposal is null")
            return
        }
        val supportedNamespaces = getSupportedNamespaces(currentWalletConnectAddresses())
        if (supportedNamespaces.isEmpty()) {
            Timber.e("$TAG approveSession wallet has no supported address")
            return
        }
        Timber.e("$TAG supportedNamespaces $supportedNamespaces")
        val sessionNamespaces = WalletKit.generateApprovedNamespaces(sessionProposal, supportedNamespaces)
        Timber.d("$TAG approveSession $sessionNamespaces")
        val approveParams: Wallet.Params.SessionApprove =
            Wallet.Params.SessionApprove(
                sessionProposal.proposerPublicKey,
                sessionNamespaces,
            )

        waitActionCheckError { latch ->
            var errMsg: String? = null
            WalletKit.approveSession(approveParams, onSuccess = {
                latch.countDown()
            }, onError = { error ->
                errMsg = "$TAG approveSession error: $error"
                Timber.d(errMsg)
                latch.countDown()
            })
            errMsg
        }
    }

    fun rejectSession(topic: String) {
        if (!isInitialized) return
        val sessionProposal = getSessionProposal(topic)
        if (sessionProposal == null) {
            Timber.e("$TAG rejectSession sessionProposal is null")
            return
        }
        rejectSession(sessionProposal)
    }

    fun rejectSession(sessionProposal: Wallet.Model.SessionProposal) {
        if (!isInitialized) {
            Timber.e(initError, "$TAG rejectSession skipped")
            return
        }
        val rejectParams: Wallet.Params.SessionReject =
            Wallet.Params.SessionReject(
                sessionProposal.proposerPublicKey,
                "Reject session",
            )
        try {
            WalletKit.rejectSession(rejectParams) { error ->
                Timber.d("$TAG rejectSession error: $error")
                RxBus.publish(WCErrorEvent(WCError(error.throwable)))
            }
        } catch (e: IllegalStateException) {
            Timber.e(e, "$TAG rejectSession error")
            RxBus.publish(WCErrorEvent(WCError(WalletConnectException(0, e.toString()))))
        }
    }

    fun parseSessionRequest(
        localAddress: String,
        request: Wallet.Model.SessionRequest,
    ): WCSignData.V2SignData<*>? {
        if (!isSupportedMethodForChain(request.request.method, request.chainId)) {
            Timber.e("$TAG ${request.request.method} parseSessionRequest not supported method ${request.request.method} for chain ${request.chainId}")
            return null
        }
        val signData =
            when (request.request.method) {
                Method.ETHSign.name -> {
                    val array = JsonParser.parseString(request.request.params).asJsonArray
                    val address = array[0].toString().trim('"')
                    val data = array[1].toString().trim('"')
                    if (BuildConfig.DEBUG) Timber.d("$TAG eth sign: $data")
                    if (localAddress.isNotBlank() && !address.equals(localAddress, true)) {
                        throw IllegalArgumentException("Address unequal")
                    }
                    WCSignData.V2SignData(request.request.id, WCEthereumSignMessage(listOf(address, data), WCEthereumSignMessage.WCSignType.MESSAGE), request)
                }

                Method.ETHPersonalSign.name -> {
                    val array = JsonParser.parseString(request.request.params).asJsonArray
                    val data = array[0].toString().trim('"')
                    val address = array[1].toString().trim('"')
                    if (BuildConfig.DEBUG) Timber.d("$TAG personal sign: $data")
                    if (localAddress.isNotBlank() && !address.equals(localAddress, true)) {
                        throw IllegalArgumentException("Address unequal")
                    }
                    WCSignData.V2SignData(request.request.id, WCEthereumSignMessage(listOf(data, address), WCEthereumSignMessage.WCSignType.PERSONAL_MESSAGE), request)
                }

                Method.ETHSignTypedData.name, Method.ETHSignTypedDataV4.name -> {
                    val array = JsonParser.parseString(request.request.params).asJsonArray
                    val address = array[0].toString().trim('"')
                    val data = if (array[1].isJsonPrimitive && array[1].asJsonPrimitive.isString) array[1].asString else array[1].toString()
                    eip712SigningChain(data, null, MixinApplication.appContext.getString(R.string.eip712_invalid_chain_id))
                    if (BuildConfig.DEBUG) Timber.d("$TAG sign typed data: $data")
                    if (localAddress.isNotBlank() && !address.equals(localAddress, true)) {
                        throw IllegalArgumentException("Address unequal")
                    }
                    WCSignData.V2SignData(request.request.id, WCEthereumSignMessage(listOf(address, data), WCEthereumSignMessage.WCSignType.TYPED_MESSAGE), request)
                }
                Method.ETHSignTransaction.name -> {
                    val transaction = gson.fromJson<List<WCEthereumTransaction>>(request.request.params).firstOrNull()
                    if (transaction == null) {
                        Timber.e("$TAG parseSessionRequest ETHSignTransaction transaction is null")
                        return null
                    }
                    if (localAddress.isNotBlank() && !transaction.from.equals(localAddress, true)) {
                        throw IllegalArgumentException("Address unequal")
                    }
                    WCSignData.V2SignData(request.request.id, transaction, request)
                }
                Method.ETHSendTransaction.name -> {
                    val transaction = gson.fromJson<List<WCEthereumTransaction>>(request.request.params).firstOrNull()
                    if (transaction == null) {
                        Timber.e("$TAG parseSessionRequest ETHSendTransaction transaction is null")
                        return null
                    }
                    if (localAddress.isNotBlank() && !transaction.from.equals(localAddress, true)) {
                        throw IllegalArgumentException("Address unequal")
                    }
                    WCSignData.V2SignData(request.request.id, transaction, request)
                }
                Method.SolanaSignTransaction.name -> {
                    val transaction = gson.fromJson<WcSolanaTransaction>(request.request.params)
                    val tx = VersionedTransactionCompat.from(transaction.transaction)
                    WCSignData.V2SignData(request.request.id, tx, request, solanaFee = tx.calcFee(localAddress))
                }
                Method.SolanaSignMessage.name -> {
                    val message = gson.fromJson<WcSolanaMessage>(request.request.params)
                    WCSignData.V2SignData(request.request.id, message, request)
                }
                Method.BtcGetAccountAddresses.name -> {
                    val message = gson.fromJson<WcBitcoinGetAccountAddresses>(request.request.params)
                    validateBitcoinAccount(message.account, localAddress)
                    WCSignData.V2SignData(request.request.id, message, request)
                }
                Method.BtcSendTransfer.name -> {
                    val transfer = gson.fromJson<WcBitcoinSendTransfer>(request.request.params)
                    validateBitcoinAccount(transfer.account, localAddress)
                    transfer.changeAddress?.takeIf { it.isNotBlank() }?.let { validateBitcoinAccount(it, localAddress) }
                    if (!transfer.memo.isNullOrBlank()) {
                        throw IllegalArgumentException("Bitcoin transfer memo is not supported")
                    }
                    transfer.amountBtc()
                    WCSignData.V2SignData(request.request.id, transfer, request)
                }
                Method.BtcSignMessage.name -> {
                    val message = gson.fromJson<WcBitcoinSignMessage>(request.request.params)
                    validateBitcoinAccount(message.account, localAddress)
                    message.address?.let { validateBitcoinAccount(it, localAddress) }
                    WCSignData.V2SignData(request.request.id, message, request)
                }
                else -> {
                    Timber.e("$TAG ${request.request.method} parseSessionRequest not supported method ${request.request.method}")
                    null
                }
            }
        return signData
    }

    suspend fun approveRequest(
        priv: ByteArray,
        chain: Chain,
        topic: String,
        signData: WCSignData.V2SignData<*>,
        getBlockhash: suspend () -> String,
        getNonce: suspend (String) -> BigInteger,
        getBitcoinOutputs: suspend (String) -> List<WalletOutput> = { emptyList() },
        estimateBitcoinFee: suspend (String) -> WcBitcoinFeeEstimate? = { null },
    ): Any? {
        val sessionRequest = getSessionRequest(topic)
        if (sessionRequest == null) {
            Timber.e("$TAG approveRequest sessionRequest is null")
            return null
        }

        val signMessage = signData.signMessage
        if (signMessage is WCEthereumSignMessage) {
            @Suppress("UNCHECKED_CAST")
            ethSignMessage(priv, sessionRequest, signData as WCSignData.V2SignData<WCEthereumSignMessage>)
        } else if (signMessage is WCEthereumTransaction) {
            @Suppress("UNCHECKED_CAST")
            signData as WCSignData.V2SignData<WCEthereumTransaction>
            when (signData.sessionRequest.request.method) {
                Method.ETHSignTransaction.name -> {
                    return ethSignTransaction(priv, chain, sessionRequest, signData, true, getNonce)
                }
                Method.ETHSendTransaction.name -> {
                    return ethSignTransaction(priv, chain, sessionRequest, signData, false, getNonce)
                }
            }
        } else if (signMessage is VersionedTransactionCompat) {
            require(signData.sessionRequest.request.method == Method.SolanaSignTransaction.name) {
                "Unsupported Solana transaction method"
            }
            val holder = Keypair.fromSecretKey(priv)
            // use latest blockhash should not break other signatures
            if (!signMessage.isV1 && signMessage.signatures.size <= 1) {
                signMessage.message.recentBlockhash = getBlockhash()
            }
            signMessage.throwIfAnyMaliciousInstruction(holder.publicKey.toBase58())
            signMessage.sign(holder)
            return signMessage
        } else if (signMessage is WcSolanaMessage) {
            val holder = Keypair.fromSecretKey(priv)
            val message = signMessage.message.decodeBase58()
            val sig = holder.sign(message).encodeToBase58String()
            val wcSig = WcSignature(signMessage.pubkey, sig)
            approveRequestInternal(gson.toJson(wcSig), sessionRequest)
            return null
        } else if (signMessage is WcBitcoinGetAccountAddresses) {
            approveBitcoinAddresses(signMessage, sessionRequest)
        } else if (signMessage is WcBitcoinSendTransfer) {
            return buildSignedBitcoinTransfer(priv, signMessage, getBitcoinOutputs, estimateBitcoinFee)
        } else if (signMessage is WcBitcoinSignMessage) {
            approveBitcoinMessage(priv, signMessage, sessionRequest)
        }
        return null
    }

    fun rejectRequest(
        message: String? = null,
        topic: String,
    ) {
        if (!isInitialized) return
        val request = getSessionRequest(topic)
        if (request == null) {
            Timber.e("$TAG rejectRequest sessionRequest is null")
            return
        }
        rejectRequest(message, request)
    }

    fun rejectRequest(
        message: String? = null,
        request: Wallet.Model.SessionRequest,
    ) {
        if (!isInitialized) {
            Timber.e(initError, "$TAG rejectRequest skipped")
            return
        }
        val result =
            Wallet.Params.SessionRequestResponse(
                sessionTopic = request.topic,
                jsonRpcResponse =
                    Wallet.Model.JsonRpcResponse.JsonRpcError(
                        id = request.request.id,
                        code = 500,
                        message = message ?: "Mixin Wallet Error",
                    ),
            )
        try {
            WalletKit.respondSessionRequest(result) { error ->
                Timber.d("$TAG rejectSessionRequest error: $error")
                if (error.throwable !is CannotFindSequenceForTopic) {
                    RxBus.publish(WCErrorEvent(WCError(error.throwable)))
                }
            }
        } catch (e: IllegalStateException) {
            Timber.e(e, "$TAG rejectRequest error")
            RxBus.publish(WCErrorEvent(WCError(WalletConnectException(0, e.toString()))))
        }
    }

    fun getListOfActiveSessions(): List<Wallet.Model.Session> {
        if (!isInitialized) return emptyList()
        return try {
            WalletKit.getListOfActiveSessions()
        } catch (e: IllegalStateException) {
            Timber.d("$TAG getListOfActiveSessions ${e.stackTraceToString()}")
            emptyList()
        }
    }

    fun getSessionProposal(topic: String): Wallet.Model.SessionProposal? {
        Timber.d("$TAG getSessionProposal topic: $topic")
        if (!isInitialized) return null
        return try {
            WalletKit.getSessionProposals().find { sp ->
                sp.pairingTopic == topic
            }
        } catch (e: IllegalStateException) {
            Timber.d("$TAG getSessionProposal ${e.stackTraceToString()}")
            null
        }
    }

    fun getSessionRequest(topic: String): Wallet.Model.SessionRequest? {
        if (!isInitialized) return null
        return try {
            val requests = WalletKit.getPendingListOfSessionRequests(topic)
            val request = requests.firstOrNull()
            Timber.d("$TAG getSessionRequest topic=$topic pending=${requests.size} requestId=${request?.request?.id} method=${request?.request?.method} chainId=${request?.chainId}")
            request
        } catch (e: IllegalStateException) {
            Timber.d("$TAG getSessionRequest ${e.stackTraceToString()}")
            null
        }
    }

    fun disconnect(topic: String) {
        if (!isInitialized) {
            Timber.e(initError, "$TAG disconnect skipped")
            return
        }
        try {
            WalletKit.disconnectSession(
                Wallet.Params.SessionDisconnect(topic),
                onSuccess = {
                    Timber.d("$TAG disconnect success")
                },
            ) { error ->
                Timber.d("$TAG disconnect error $error")
                if (error.throwable !is CannotFindSequenceForTopic) {
                    RxBus.publish(WCErrorEvent(WCError(error.throwable)))
                }
            }
        } catch (e: IllegalStateException) {
            Timber.e(e, "$TAG disconnect error")
            RxBus.publish(WCErrorEvent(WCError(WalletConnectException(0, e.toString()))))
        }
    }

    fun switchAccount(addresses: WalletConnectAddresses = currentWalletConnectAddresses()) {
        if (!isInitialized) return
        val sessions = getListOfActiveSessions()
        if (sessions.isEmpty()) {
            Timber.e("$TAG switchAccount session not found for topic")
            return
        }
        sessions.forEach { session ->
            val newNamespaces = buildUpdatedNamespaces(session.namespaces, addresses)
            if (newNamespaces == null) {
                Timber.w("$TAG switchAccount: empty namespaces or missing connected chain address, disconnecting ${session.topic}")
                disconnect(session.topic)
                return@forEach
            }

            val updateParams = Wallet.Params.SessionUpdate(
                sessionTopic = session.topic,
                namespaces = newNamespaces,
            )

            try {
                waitActionCheckError { latch ->
                    var errMsg: String? = null
                    WalletKit.updateSession(updateParams, onSuccess = {
                        Timber.d("$TAG session updated successfully")
                        latch.countDown()
                    }, onError = { error ->
                        errMsg = "$TAG session update error: $error"
                        Timber.e(errMsg)
                        latch.countDown()
                    })
                    errMsg
                }
            } catch (e: IllegalStateException) {
                Timber.e(e, "$TAG switchAccount error")
            }
        }
    }

    fun approveRequestInternal(
        result: String,
        sessionRequest: Wallet.Model.SessionRequest,
    ) {
        if (!isInitialized) {
            Timber.e(initError, "$TAG approveRequestInternal skipped")
            throw notInitializedException("approveRequest", initError)
        }
        Timber.d("$TAG approveRequest start topic=${sessionRequest.topic} requestId=${sessionRequest.request.id} method=${sessionRequest.request.method} chainId=${sessionRequest.chainId} resultLength=${result.length}")
        Timber.d("$TAG approve request $result")
        val response =
            Wallet.Params.SessionRequestResponse(
                sessionTopic = sessionRequest.topic,
                jsonRpcResponse =
                    Wallet.Model.JsonRpcResponse.JsonRpcResult(
                        sessionRequest.request.id,
                        result,
                    ),
            )

        waitActionCheckError { latch ->
            var errMsg: String? = null
            WalletKit.respondSessionRequest(response, {
                Timber.d("$TAG approveRequest success topic=${sessionRequest.topic} requestId=${sessionRequest.request.id}")
                latch.countDown()
            }) { error ->
                errMsg = "$TAG approveSessionRequest error: $error"
                Timber.d(errMsg)
                latch.countDown()
            }
            errMsg
        }
    }


    private fun ethSignMessage(
        priv: ByteArray,
        sessionRequest: Wallet.Model.SessionRequest,
        signData: WCSignData.V2SignData<WCEthereumSignMessage>,
    ) {
        approveRequestInternal(signMessage(priv, signData.signMessage, checkChain = true), sessionRequest)
    }

    private suspend fun ethSignTransaction(
        priv: ByteArray,
        chain: Chain,
        sessionRequest: Wallet.Model.SessionRequest,
        signData: WCSignData.V2SignData<WCEthereumTransaction>,
        approve: Boolean,
        getNonce: suspend (String) -> BigInteger,
    ): String {
        val transaction = signData.signMessage
        val value = transaction.value ?: "0x0"

        val keyPair = ECKeyPair.create(priv)
        val credential = Credentials.create(keyPair)
        val nonce = transaction.nonce?.toBigIntegerOrNull() ?: getNonce(credential.address)
        val v = Numeric.decodeQuantity(value)
        val tipGas = signData.tipGas
        if (tipGas == null) {
            Timber.e("$TAG ethSignTransaction tipGas is null")
            throw IllegalArgumentException("TipGas is null")
        }

        val maxPriorityFeePerGas = tipGas.maxPriorityFeePerGas
        val maxFeePerGas = tipGas.selectMaxFeePerGas(transaction.maxFeePerGas?.let { Numeric.decodeQuantity(it) } ?: BigInteger.ZERO)
        val gasLimit = tipGas.gasLimit
        if (BuildConfig.DEBUG) {
            Timber.d("$TAG dapp gas: ${transaction.gas?.let { Numeric.decodeQuantity(it) }} gasLimit: ${transaction.gasLimit?.let { Numeric.decodeQuantity(it) }} maxFeePerGas: ${transaction.maxFeePerGas?.let { Numeric.decodeQuantity(it) }} maxPriorityFeePerGas: ${transaction.maxPriorityFeePerGas?.let { Numeric.decodeQuantity(it) }} ")
            Timber.d("$TAG nonce: $nonce, value $v wei, gasLimit: $gasLimit maxFeePerGas: $maxFeePerGas maxPriorityFeePerGas: $maxPriorityFeePerGas")
        }
        val rawTransaction =
            RawTransaction.createTransaction(
                chain.chainReference.toLong(),
                nonce,
                gasLimit,
                transaction.to,
                v,
                transaction.data ?: "",
                maxPriorityFeePerGas,
                maxFeePerGas,
            )
        val signedMessage = TransactionEncoder.signMessage(rawTransaction, chain.chainReference.toLong(), credential)
        val hexMessage = Numeric.toHexString(signedMessage)
        if (BuildConfig.DEBUG) Timber.d("$TAG signTransaction $hexMessage")
        if (approve) {
            approveRequestInternal(hexMessage, sessionRequest)
        }
        return hexMessage
    }

    private fun approveBitcoinAddresses(
        request: WcBitcoinGetAccountAddresses,
        sessionRequest: Wallet.Model.SessionRequest,
    ) {
        val address = request.account
        val result =
            listOf(
                WcBitcoinAccountAddress(
                    address = address,
                    intention = request.intentions?.firstOrNull() ?: "payment",
                ),
            )
        approveRequestInternal(gson.toJson(result), sessionRequest)
    }

    private suspend fun buildSignedBitcoinTransfer(
        priv: ByteArray,
        request: WcBitcoinSendTransfer,
        getBitcoinOutputs: suspend (String) -> List<WalletOutput>,
        estimateBitcoinFee: suspend (String) -> WcBitcoinFeeEstimate?,
    ): WcBitcoinSignedTransfer {
        val key = ECKey.fromPrivate(priv, true)
        val fromAddress = key.toAddress(ScriptType.P2WPKH, BitcoinNetwork.MAINNET).toString()
        validateBitcoinAccount(request.account, fromAddress)
        request.changeAddress?.takeIf { it.isNotBlank() }?.let { validateBitcoinAccount(it, fromAddress) }
        if (!request.memo.isNullOrBlank()) {
            throw IllegalArgumentException("Bitcoin transfer memo is not supported")
        }

        val localUtxos = getBitcoinOutputs(fromAddress)
        if (localUtxos.isEmpty()) {
            throw IllegalArgumentException("Empty Bitcoin UTXO")
        }
        val amountBtc = request.amountBtc()
        val initial =
            BtcTransactionBuilder.buildSendTransaction(
                fromAddress = fromAddress,
                toAddress = request.recipientAddress,
                amountBtc = amountBtc,
                localUtxos = localUtxos,
                feeRate = BigDecimal.ONE,
            )
        val estimate = estimateBitcoinFee(initial.rawHex)
        val feeRate = estimate?.feeRate ?: BigDecimal.ONE
        val built =
            BtcTransactionBuilder.buildSendTransaction(
                fromAddress = fromAddress,
                toAddress = request.recipientAddress,
                amountBtc = amountBtc,
                localUtxos = localUtxos,
                feeRate = feeRate,
                minFeeBtc = estimate?.minFee?.toBigDecimalOrNull(),
            )
        val signed = signBitcoinTransaction(built.rawHex, key, localUtxos)
        return WcBitcoinSignedTransfer(
            rawTx = signed.rawTx,
            fromAddress = fromAddress,
            recipientAddress = request.recipientAddress,
            consumedOutputIds = signed.consumedOutputIds,
            feeRate = feeRate,
        )
    }

    private data class SignedBitcoinTransaction(
        val rawTx: String,
        val consumedOutputIds: List<String>,
    )

    private fun signBitcoinTransaction(
        unsignedRawHex: String,
        signingKey: ECKey,
        localUtxos: List<WalletOutput>,
    ): SignedBitcoinTransaction {
        val transaction = Transaction.read(ByteBuffer.wrap(unsignedRawHex.hexStringToByteArray()))
        val utxoMap = localUtxos.associateBy { utxo -> "${utxo.transactionHash}:${utxo.outputIndex}" }
        val scriptCode: Script = ScriptBuilder.createP2PKHOutputScript(signingKey)
        val consumedOutputIds = mutableListOf<String>()
        val inputCount = transaction.inputs.size
        for (inputIndex in 0 until inputCount) {
            val input: TransactionInput = transaction.getInput(inputIndex.toLong())
            val prevHash = input.outpoint.hash().toString()
            val prevIndex = input.outpoint.index()
            val utxoKey = "$prevHash:$prevIndex"
            val utxo = utxoMap[utxoKey] ?: throw IllegalArgumentException("Missing utxo for input[$inputIndex] $utxoKey")
            consumedOutputIds.add(utxo.outputId)
            val utxoAmount = Coin.parseCoin(utxo.amount)
            if (utxoAmount.isZero) {
                throw IllegalArgumentException("Invalid utxo amount on input[$inputIndex]")
            }
            val signature =
                transaction.calculateWitnessSignature(
                    inputIndex,
                    signingKey,
                    scriptCode,
                    utxoAmount,
                    Transaction.SigHash.ALL,
                    false,
                )
            val witness = TransactionWitness.of(signature.encodeToBitcoin(), signingKey.pubKey)
            val newInput = input.withScriptBytes(byteArrayOf()).withWitness(witness)
            transaction.replaceInput(inputIndex, newInput)
        }
        return SignedBitcoinTransaction(
            rawTx = transaction.serialize().toHex(),
            consumedOutputIds = consumedOutputIds,
        )
    }

    private fun approveBitcoinMessage(
        priv: ByteArray,
        request: WcBitcoinSignMessage,
        sessionRequest: Wallet.Model.SessionRequest,
    ) {
        if (request.protocol != null && request.protocol != "ecdsa") {
            throw IllegalArgumentException("Unsupported Bitcoin signature protocol ${request.protocol}")
        }
        val key = ECKey.fromPrivate(priv, true)
        val address = key.toAddress(ScriptType.P2WPKH, BitcoinNetwork.MAINNET).toString()
        val requestedAddress = request.address ?: request.account
        validateBitcoinAccount(requestedAddress, address)
        val signature = Base64.getDecoder().decode(key.signMessage(request.message, ScriptType.P2WPKH)).toHex()
        approveRequestInternal(gson.toJson(WcBitcoinSignature(address, signature)), sessionRequest)
    }

    private fun validateBitcoinAccount(
        requested: String,
        localAddress: String,
    ) {
        if (localAddress.isNotBlank() && requested != localAddress) {
            throw IllegalArgumentException("Address unequal")
        }
    }

    fun approveSolanaTransaction(
        signature: String,
        sessionRequest: Wallet.Model.SessionRequest,
    ) {
        val wcSig = WcSignature("", signature)
        approveRequestInternal(gson.toJson(wcSig), sessionRequest)
    }

    suspend fun getPaymentOptions(paymentLink: String): Wallet.Model.PaymentOptionsResponse {
        if (!isInitialized) {
            throw notInitializedException("getPaymentOptions", initError)
        }
        val evmAddress = Web3Signer.evmAddress
        val accounts = evmChainList.map { chain -> "${chain.chainId}:$evmAddress" }
        return WalletKit.Pay.getPaymentOptions(paymentLink = paymentLink, accounts = accounts).getOrThrow()
    }

    suspend fun getRequiredPaymentActions(paymentId: String, optionId: String): List<Wallet.Model.WalletRpcAction> {
        if (!isInitialized) {
            throw notInitializedException("getRequiredPaymentActions", initError)
        }
        val actions = WalletKit.Pay.getRequiredPaymentActions(
            Wallet.Params.RequiredPaymentActions(paymentId = paymentId, optionId = optionId)
        ).getOrThrow()
        return actions.filterIsInstance<Wallet.Model.RequiredAction.WalletRpc>().map { it.action }
    }

    fun signPaymentAction(priv: ByteArray, action: Wallet.Model.WalletRpcAction): String {
        val array = JsonParser.parseString(action.params).asJsonArray
        return when (action.method) {
            Method.ETHSignTypedDataV4.name, Method.ETHSignTypedData.name -> {
                val data = array[1].asString
                signMessage(priv, WCEthereumSignMessage(listOf("", data), WCEthereumSignMessage.WCSignType.TYPED_MESSAGE))
            }
            Method.ETHPersonalSign.name -> {
                val data = array[0].asString
                signMessage(priv, WCEthereumSignMessage(listOf(data, ""), WCEthereumSignMessage.WCSignType.PERSONAL_MESSAGE))
            }
            Method.ETHSign.name -> {
                val data = array[1].asString
                signMessage(priv, WCEthereumSignMessage(listOf("", data), WCEthereumSignMessage.WCSignType.MESSAGE))
            }
            else -> throw IllegalArgumentException("Unsupported pay action method: ${action.method}")
        }
    }

    suspend fun confirmPayment(paymentId: String, optionId: String, signatures: List<String>) {
        if (!isInitialized) {
            throw notInitializedException("confirmPayment", initError)
        }
        val _ = WalletKit.Pay.confirmPayment(
            Wallet.Params.ConfirmPayment(
                paymentId = paymentId,
                optionId = optionId,
                signatures = signatures,
            )
        ).getOrThrow()
    }

    private fun waitActionCheckError(action: (CountDownLatch) -> String?) {
        val latch = CountDownLatch(1)
        val errMsg = action.invoke(latch)
        try {
            latch.await(30, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw WalletConnectException(0, e.toString())
        }
        errMsg?.let { throw WalletConnectException(0, it) }
    }

    fun Wallet.Model.SessionProposal.getNamespaceProposal(): Wallet.Model.Namespace.Proposal? =
        this.requiredNamespaces["solana"] ?: this.optionalNamespaces["solana"] ?: this.requiredNamespaces.values.firstOrNull() ?: this.optionalNamespaces.values.firstOrNull()

    fun Wallet.Model.SessionProposal.getProposalChainIds(): Set<String> =
        (this.requiredNamespaces.values + this.optionalNamespaces.values)
            .flatMap { it.chains ?: emptyList() }
            .toSet()

    private fun currentWalletConnectAddresses(): WalletConnectAddresses =
        WalletConnectAddresses(
            evm = Web3Signer.evmAddress,
            solana = Web3Signer.solanaAddress,
            bitcoin = Web3Signer.btcAddress,
        )
}
