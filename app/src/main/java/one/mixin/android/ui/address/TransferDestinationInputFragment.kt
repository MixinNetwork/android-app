package one.mixin.android.ui.address

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.fragment.findNavController
import androidx.navigation.navArgument
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.compose.theme.MixinAppTheme
import one.mixin.android.databinding.FragmentAddressInputBinding
import one.mixin.android.db.web3.vo.Web3TokenItem
import one.mixin.android.db.web3.vo.Web3Wallet
import one.mixin.android.db.web3.vo.buildTransaction
import one.mixin.android.db.web3.vo.isImported
import one.mixin.android.db.web3.vo.isMixinSafe
import one.mixin.android.db.web3.vo.isWatch
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.hideKeyboard
import one.mixin.android.extension.indeterminateProgressDialog
import one.mixin.android.extension.isEthereumOrSolURLString
import one.mixin.android.extension.isExternalTransferUrl
import one.mixin.android.extension.isLightningUrl
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.toast
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshAddressJob
import one.mixin.android.job.SyncOutputJob
import one.mixin.android.pay.ExternalTransfer
import one.mixin.android.pay.parseExternalTransferUri
import one.mixin.android.ui.address.FetchUserAddressFragment.Companion.ARGS_TO_USER
import one.mixin.android.ui.address.page.AddressInputPage
import one.mixin.android.ui.address.page.LabelInputPage
import one.mixin.android.ui.address.page.MemoInputPage
import one.mixin.android.ui.address.page.TransferDestinationInputPage
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.biometric.AddressManageBiometricItem
import one.mixin.android.ui.conversation.link.LinkBottomSheetDialogFragment
import one.mixin.android.ui.home.web3.Web3ViewModel
import one.mixin.android.ui.home.web3.showGasCheckAndBrowserBottomSheetDialogFragment
import one.mixin.android.ui.qr.CaptureActivity
import one.mixin.android.ui.wallet.InputFragment
import one.mixin.android.ui.wallet.TransactionsFragment.Companion.ARGS_ASSET
import one.mixin.android.ui.wallet.TransferContactBottomSheetDialogFragment
import one.mixin.android.ui.wallet.WalletListBottomSheetDialogFragment
import one.mixin.android.ui.wallet.network.NetworkSelectBottomSheetDialogFragment
import one.mixin.android.ui.wallet.transfer.TransferBottomSheetDialogFragment
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.util.decodeICAP
import one.mixin.android.util.getMixinErrorStringByCode
import one.mixin.android.util.isIcapAddress
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.Address
import one.mixin.android.vo.Chain
import one.mixin.android.vo.WithdrawalMemoPossibility
import one.mixin.android.vo.safe.TokenItem
import one.mixin.android.web3.Rpc
import timber.log.Timber
import java.math.BigDecimal
import javax.inject.Inject

@AndroidEntryPoint
class TransferDestinationInputFragment() : BaseFragment(R.layout.fragment_address_input) {
    companion object {
        const val TAG = "TransferDestinationInputFragment"
        const val ARGS_WEB3_TOKEN = "args_web3_token"
        const val ARGS_CHAIN_TOKEN = "args_chain_token"
        const val ARGS_ADDRESS = "args_address"
        const val ARGS_WALLET = "args_wallet"
        private const val ARGS_ADDRESS_BOOK_CHAIN_ID = "args_address_book_chain_id"
        private const val ARGS_ADDRESS_BOOK_WALLET_ID = "args_address_book_wallet_id"
        private const val STATE_ADDRESS_BOOK_TOKEN = "state_address_book_token"

        // walletId limits the switchable networks to the chains of a common wallet, null for the privacy wallet
        fun newInstanceForAddressBook(chainId: String, walletId: String?) = TransferDestinationInputFragment().apply {
            arguments = Bundle().apply {
                putString(ARGS_ADDRESS_BOOK_CHAIN_ID, chainId)
                putString(ARGS_ADDRESS_BOOK_WALLET_ID, walletId)
            }
        }
    }

    private suspend fun handleWeb3ExternalTransfer(url: String) {
        Timber.d("[$TAG] handleWeb3ExternalTransfer url=%s", url)
        val walletId = web3Token?.walletId ?: run {
            toast(R.string.Data_error)
            return
        }
        val (ext, insufficientSymbol) = parseExternalForWeb3(url, walletId)
        if (insufficientSymbol != null) {
            withContext(Dispatchers.Main) {
                val message: String = getString(R.string.insufficient_balance_symbol, insufficientSymbol)
                toast(message)
            }
            return
        }
        if (ext == null) {
            Timber.e("[$TAG] handleWeb3ExternalTransfer parseExternalForWeb3 returned null, url=%s", url)
            toast(R.string.Data_error)
            return
        }
        Timber.d("[$TAG] handleWeb3ExternalTransfer parsed assetId=%s destination=%s amount=%s", ext.assetId, ext.destination, ext.amount)
        val t = web3ViewModel.findAndRefreshWeb3TokenItem(walletId, ext.assetId)
        if (t == null) {
            Timber.e("[$TAG] handleWeb3ExternalTransfer web3 token not found for assetId=%s", ext.assetId)
            toast(R.string.Data_error)
            return
        }
        val c = web3ViewModel.findAndRefreshWeb3TokenItem(walletId, t.chainId)
        if (c == null) {
            Timber.e("[$TAG] handleWeb3ExternalTransfer web3 chain token not found for chainId=%s", t.chainId)
            toast(R.string.Data_error)
            return
        }
        val from = web3ViewModel.getAddressesByChainId(walletId = walletId, c.chainId)?.destination
        if (from == null) {
            Timber.e("[$TAG] handleWeb3ExternalTransfer from address not found for chainId=%s", c.chainId)
            toast(R.string.Data_error)
            return
        }
        val to = ext.destination
        val amount = ext.amount
        if (amount.isNullOrBlank() || amount == "0") {
            navigateToInputFragmentWithBundle(
                Bundle().apply {
                    putString(InputFragment.ARGS_FROM_ADDRESS, from)
                    putString(InputFragment.ARGS_TO_ADDRESS, to)
                    putParcelable(InputFragment.ARGS_WEB3_TOKEN, t)
                    putParcelable(InputFragment.ARGS_WEB3_CHAIN_TOKEN, c)
                    putParcelable(ARGS_WALLET, wallet)
                }
            )
        } else {
            val transaction = t.buildTransaction(rpc, from, to, amount)
            showGasCheckAndBrowserBottomSheetDialogFragment(
                requireActivity(),
                transaction,
                amount = amount,
                token = t,
                chainToken = c,
                toAddress = to,
                onTxhash = { _, _ -> },
                onDismiss = { _ -> }
            )
        }
    }

    private suspend fun parseExternalForWeb3(url: String, walletId: String): Pair<ExternalTransfer?, String?> {
        var insufficientSymbol: String? = null
        val result = parseExternalTransferUri(
            url,
            validateAddress = { assetId, chainId, destination ->
                web3ViewModel.validateExternalAddress(assetId, chainId, destination, null).data
            },
            getFee = { assetId, destination ->
                web3ViewModel.getFees(assetId, destination).data
            },
            findAssetIdByAssetKey = { assetKey ->
                web3ViewModel.findAssetIdByAssetKey(assetKey)
            },
            getAssetPrecisionById = { assetId ->
                web3ViewModel.getAssetPrecisionById(assetId).data
            },
            balanceCheck = { assetId, amount, feeAssetId, feeAmount ->
                if (feeAssetId != null && feeAmount != null) {
                    val feeExtra = web3ViewModel.findAndRefreshWeb3TokenItem(walletId, feeAssetId)
                    val feeBalance = feeExtra?.balance?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                    if (feeBalance < feeAmount) {
                        insufficientSymbol = feeExtra?.symbol
                    }
                }
                val extra = web3ViewModel.findAndRefreshWeb3TokenItem(walletId, assetId)
                val balance = extra?.balance?.toBigDecimalOrNull() ?: BigDecimal.ZERO
                if (balance < amount) {
                    insufficientSymbol = extra?.symbol
                }
            },
            parseLighting = { ln ->
                val r = web3ViewModel.paySuspend(one.mixin.android.api.request.TransferRequest(assetId = one.mixin.android.Constants.ChainId.LIGHTNING_NETWORK_CHAIN_ID, rawPaymentUrl = ln))
                r.data
            }
        )
        return Pair(result, insufficientSymbol)
    }

    private val token: TokenItem? by lazy {
        requireArguments().getParcelableCompat(
            ARGS_ASSET,
            TokenItem::class.java
        )
    }

    private var addressBookChainId by mutableStateOf<String?>(null)
    private var addressBookToken by mutableStateOf<TokenItem?>(null)
    private var addressBookChains by mutableStateOf<List<Chain>>(emptyList())
    private var addressBookWalletChainIds by mutableStateOf<Set<String>?>(null)
    private var addressBookStateLoaded by mutableStateOf(false)
    private val addAddressToken: TokenItem?
        get() = if (addressBookChainId != null) addressBookToken else token

    private val address by lazy {
        requireArguments().getString(ARGS_ADDRESS)
    }

    private val initialWeb3Token by lazy {
        requireArguments().getParcelableCompat(ARGS_WEB3_TOKEN, Web3TokenItem::class.java)
    }

    private val initialChainToken by lazy {
        requireArguments().getParcelableCompat(ARGS_CHAIN_TOKEN, Web3TokenItem::class.java)
    }

    private val wallet by lazy {
        requireArguments().getParcelableCompat(ARGS_WALLET, Web3Wallet::class.java)
    }

    private val web3ViewModel by viewModels<Web3ViewModel>()
    
    private var web3Token by mutableStateOf<Web3TokenItem?>(null)
    private var chainToken by mutableStateOf<Web3TokenItem?>(null)

    // for testing
    private lateinit var resultRegistry: ActivityResultRegistry

    // testing constructor
    @VisibleForTesting(otherwise = VisibleForTesting.NONE)
    constructor(
        testRegistry: ActivityResultRegistry,
    ) : this() {
        resultRegistry = testRegistry
    }

    private val viewModel: AddressViewModel by viewModels()
    private var currentScanType: ScanType? by mutableStateOf(null)
    private var scannedAddress by mutableStateOf("")
    private var scannedMemo by mutableStateOf("")
    private var scannedLabel by mutableStateOf("")
    private var scannedTransferDest by mutableStateOf("")
    private var errorInfo by mutableStateOf<String?>(null)
    private var isLoading by mutableStateOf(false)

    enum class ScanType { ADDRESS, MEMO, LABEL, TRANSFER_DEST }

    lateinit var getScanResult: ActivityResultLauncher<Pair<String, Boolean>>
    private val binding by viewBinding(FragmentAddressInputBinding::bind)

    override fun onAttach(context: Context) {
        super.onAttach(context)
        if (!::resultRegistry.isInitialized) {
            resultRegistry =
                requireActivity().activityResultRegistry
        }

        getScanResult =
            registerForActivityResult(
                CaptureActivity.CaptureContract(),
                resultRegistry,
                ::handleScanResult,
            )
    }

    @Inject
    lateinit var jobManager: MixinJobManager

    @Inject
    lateinit var rpc: Rpc

    enum class TransferDestination {
        Initial,
        Address,
        SendMemo,
        Memo,
        Label
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        addressBookChainId = requireArguments().getString(ARGS_ADDRESS_BOOK_CHAIN_ID)
        addressBookToken = savedInstanceState?.getParcelableCompat(STATE_ADDRESS_BOOK_TOKEN, TokenItem::class.java) ?: addressBookToken
        
        web3Token = initialWeb3Token
        chainToken = initialChainToken
        
        initialWeb3Token?.let { token ->
            lifecycleScope.launch {
                web3ViewModel.observeWeb3Token(token.walletId, token.assetId).collect { updatedToken ->
                    updatedToken?:return@collect
                    web3Token = updatedToken
                }
            }
            lifecycleScope.launch {
                web3ViewModel.observeWeb3Token(token.walletId, token.chainId).collect { updatedChain ->
                    updatedChain?:return@collect
                    chainToken = updatedChain
                }
            }
        }
        
        if (addressBookChainId == null) {
            jobManager.addJobInBackground(SyncOutputJob())
        } else {
            val addressBookWalletId = requireArguments().getString(ARGS_ADDRESS_BOOK_WALLET_ID)
            viewLifecycleOwner.lifecycleScope.launch {
                val initialWalletChainIds = viewModel.walletChainIds(addressBookWalletId)
                val localChains = viewModel.getChains()
                addressBookWalletChainIds = initialWalletChainIds
                addressBookChains = localChains
                addressBookStateLoaded = true
                val localNetworks = addressBookNetworks(localChains, initialWalletChainIds)
                if (localNetworks.isNotEmpty() && localNetworks.none { it.chainId == addressBookChainId }) {
                    addressBookChainId = defaultAddressBookNetwork(emptyList(), localNetworks).chainId
                    addressBookToken = null
                }
                val refreshedState = viewModel.loadAddressBookState(addressBookWalletId)
                addressBookWalletChainIds = refreshedState.walletChainIds
                addressBookChains = refreshedState.chains
                val networks = addressBookNetworks(refreshedState.chains, refreshedState.walletChainIds)
                if (networks.isNotEmpty() && networks.none { it.chainId == addressBookChainId }) {
                    addressBookChainId = defaultAddressBookNetwork(emptyList(), networks).chainId
                    addressBookToken = null
                }
            }
        }
        (token?.chainId ?: web3Token?.chainId)?.let {
            jobManager.addJobInBackground(RefreshAddressJob(it))
        }
        binding.apply {
            compose.setContent {
                MixinAppTheme {
                    val navController = rememberNavController()
                    NavHost(
                        navController = navController,
                        startDestination = if (addressBookChainId != null) {
                            TransferDestination.Address.name
                        } else {
                            "${TransferDestination.Initial.name}?address=false"
                        },
                        enterTransition = {
                            slideIntoContainer(
                                AnimatedContentTransitionScope.SlideDirection.Left,
                                animationSpec = tween(300)
                            )
                        },
                        popEnterTransition = {
                            slideIntoContainer(
                                AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = tween(300)
                            )
                        },
                        exitTransition = {
                            slideOutOfContainer(
                                AnimatedContentTransitionScope.SlideDirection.Left,
                                animationSpec = tween(300)
                            )
                        },
                        popExitTransition = {
                            slideOutOfContainer(
                                AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = tween(300)
                            )
                        }
                    ) {
                        composable(
                            route = TransferDestination.Initial.name
                        ) { backStackEntry ->
                            val addressShown = backStackEntry.arguments?.getBoolean("address") ?: false
                            TransferDestinationInputPage(
                                token = token,
                                web3Token = web3Token,
                                name = if (wallet?.isWatch() == true || wallet?.isImported() == true) wallet?.name else null,
                                addressShown = addressShown,
                                isLoading = isLoading,
                                pop = {
                                    requireActivity().onBackPressedDispatcher.onBackPressed()
                                },
                                onScan = {
                                    startQrScan(ScanType.TRANSFER_DEST)
                                },
                                contentText = scannedTransferDest,
                                toContact = {
                                    requireView().hideKeyboard()
                                    Timber.e("Transfer to contact $token $web3Token")
                                    token?.let { t ->
                                        TransferContactBottomSheetDialogFragment.newInstance()
                                            .apply {
                                                onUserClick = { user ->
                                                    AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.CONTACT)
                                                    navigateToInputFragmentWithBundle(
                                                        Bundle().apply {
                                                            putParcelable(InputFragment.ARGS_TO_USER, user)
                                                            putParcelable(InputFragment.ARGS_TOKEN, t)
                                                        })
                                                }
                                            }
                                            .show(
                                                parentFragmentManager,
                                                TransferContactBottomSheetDialogFragment.TAG
                                            )
                                    }
                                    web3Token?.let { t ->
                                        TransferContactBottomSheetDialogFragment.newInstance()
                                            .apply {
                                                onUserClick = { user ->
                                                    this@TransferDestinationInputFragment.lifecycleScope.launch {
                                                        val fromAddress = web3ViewModel.getAddressesByChainId(t.walletId, t.chainId)?.destination
                                                        if (fromAddress.isNullOrBlank()) {
                                                            toast(R.string.Alert_Not_Support)
                                                            return@launch
                                                        }
                                                        AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.CONTACT)
                                                        val chain = chainToken ?: web3ViewModel.web3TokenItemById(t.walletId, t.chainId)
                                                        if (chain == null) {
                                                            toast(R.string.Alert_Not_Support)
                                                            return@launch
                                                        }
                                                        findNavController().navigate(
                                                            R.id.action_transfer_destination_to_fetch_user_address,
                                                            Bundle().apply {
                                                                putParcelable(ARGS_TO_USER, user)
                                                                putParcelable(FetchUserAddressFragment.ARGS_WEB3_TOKEN, t)
                                                                putString(FetchUserAddressFragment.ARGS_FROM_ADDRESS, fromAddress)
                                                                putParcelable(FetchUserAddressFragment.ARGS_CHAIN_TOKEN, chain)
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                            .show(
                                                parentFragmentManager,
                                                TransferContactBottomSheetDialogFragment.TAG
                                            )
                                    }
                                },
                                toWallet = { fromWalletId ->
                                    requireView().hideKeyboard()
                                    web3Token?.let { tokenToSend ->
                                        this@TransferDestinationInputFragment.lifecycleScope.launch {
                                            val _ = runCatching { web3ViewModel.findAndSyncDepositEntry(tokenToSend) }
                                        }
                                    }
                                    WalletListBottomSheetDialogFragment.newInstance(fromWalletId, web3Token?.chainId ?: token!!.chainId).apply {
                                        setOnWalletClickListener { destinationWallet ->
                                            this@TransferDestinationInputFragment.lifecycleScope.launch(CoroutineExceptionHandler { _, error ->
                                                Timber.e(error)
                                            }) {
                                                AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.WALLET)
                                                when {
                                                    destinationWallet?.isMixinSafe()  == true-> {
                                                        val toAddress = destinationWallet.safeAddress.orEmpty()
                                                        when {
                                                            token != null -> {
                                                                navigateToInputFragmentWithBundle(
                                                                    Bundle().apply {
                                                                        putParcelable(InputFragment.ARGS_TOKEN, token)
                                                                        putString(InputFragment.ARGS_TO_ADDRESS, toAddress)
                                                                        putParcelable(ARGS_WALLET, wallet)
                                                                    })
                                                            }

                                                            web3Token != null -> {
                                                                val tokenToSend = web3Token!!
                                                                val fromAddress = web3ViewModel.getAddressesByChainId(fromWalletId!!, tokenToSend.chainId)
                                                                if (fromAddress == null || fromAddress.destination.isBlank()) {
                                                                    toast(R.string.Alert_Not_Support)
                                                                } else {
                                                                    (chainToken ?: web3ViewModel.web3TokenItemById(tokenToSend.walletId, tokenToSend.chainId))?.let { chain ->
                                                                        navigateToInputFragmentWithBundle(
                                                                            Bundle().apply {
                                                                                putString(InputFragment.ARGS_FROM_ADDRESS, fromAddress.destination)
                                                                                putString(InputFragment.ARGS_TO_ADDRESS, toAddress)
                                                                                putParcelable(InputFragment.ARGS_WEB3_TOKEN, tokenToSend)
                                                                                putParcelable(InputFragment.ARGS_WEB3_CHAIN_TOKEN, chain)
                                                                                putParcelable(ARGS_WALLET, wallet)
                                                                            })
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    web3Token != null -> {
                                                        val tokenToSend = web3Token!!
                                                        val fromAddress = web3ViewModel.getAddressesByChainId(fromWalletId!!, tokenToSend.chainId)
                                                        val toAddress = if (destinationWallet == null) {
                                                            val cachedDestination = web3ViewModel.findDepositEntry(tokenToSend.chainId)?.destination
                                                            if (!cachedDestination.isNullOrBlank()) {
                                                                cachedDestination
                                                            } else {
                                                                val dialog = indeterminateProgressDialog(message = R.string.Please_wait_a_bit).apply {
                                                                    setCancelable(false)
                                                                }
                                                                dialog.show()
                                                                try {
                                                                    web3ViewModel.findAndSyncDepositEntry(tokenToSend)?.destination
                                                                } catch (e: Exception) {
                                                                    Timber.e(e)
                                                                    null
                                                                } finally {
                                                                    dialog.dismiss()
                                                                }
                                                            }
                                                        } else {
                                                            web3ViewModel.getAddressesByChainId(destinationWallet.id, tokenToSend.chainId)?.destination
                                                        }
                                                        if (fromAddress == null || fromAddress.destination.isBlank() || toAddress.isNullOrBlank()) {
                                                            toast(R.string.Alert_Not_Support)
                                                        } else {
                                                            (chainToken ?: web3ViewModel.web3TokenItemById(tokenToSend.walletId, tokenToSend.chainId))?.let { chain ->
                                                                navigateToInputFragmentWithBundle(
                                                                    Bundle().apply {
                                                                        putString(InputFragment.ARGS_FROM_ADDRESS, fromAddress.destination)
                                                                        putString(InputFragment.ARGS_TO_ADDRESS, toAddress)
                                                                        putParcelable(InputFragment.ARGS_WEB3_TOKEN, tokenToSend)
                                                                        putParcelable(InputFragment.ARGS_WEB3_CHAIN_TOKEN, chain)
                                                                        putParcelable(ARGS_WALLET, wallet)
                                                                    })
                                                            }
                                                        }
                                                    }

                                                    token != null -> {
                                                        val toAddress = withContext(Dispatchers.IO) {
                                                            web3ViewModel.getAddressesByChainId(destinationWallet!!.id, token!!.chainId)
                                                        }
                                                        if (toAddress != null) {
                                                            navigateToInputFragmentWithBundle(
                                                                Bundle().apply {
                                                                    putParcelable(InputFragment.ARGS_TOKEN, token)
                                                                    putString(InputFragment.ARGS_TO_ADDRESS, toAddress.destination)
                                                                })
                                                        } else {
                                                            toast(R.string.Alert_Not_Support)
                                                        }
                                                    }

                                                    else -> {}
                                                }
                                            }
                                        }
                                    }.show(parentFragmentManager, WalletListBottomSheetDialogFragment.TAG)

                                },
                                toCashAccount = {
                                    navigateToCashAccount()
                                },
                                toAddAddress = {
                                    AnalyticsTracker.trackAddressBookAddStart()
                                    navController.navigate(TransferDestination.Address.name)
                                },
                                onSend = { address ->
                                    Timber.d("[$TAG] onSend address=%s token=%s web3Token=%s", address, token, web3Token)
                                    errorInfo = null
                                    if (web3Token != null && address.isEthereumOrSolURLString()) {
                                        lifecycleScope.launch {
                                            isLoading = true
                                            try {
                                                handleWeb3ExternalTransfer(address)
                                            } finally {
                                                isLoading = false
                                            }
                                        }
                                    } else if (address.isExternalTransferUrl() || address.isLightningUrl()) {
                                        LinkBottomSheetDialogFragment.newInstance(address).show(
                                            parentFragmentManager,
                                            LinkBottomSheetDialogFragment.TAG
                                        )
                                    } else {
                                        AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.ADDRESS)
                                        val memoEnabled =
                                            token?.withdrawalMemoPossibility == WithdrawalMemoPossibility.POSITIVE || token?.withdrawalMemoPossibility == WithdrawalMemoPossibility.POSSIBLE
                                        if (memoEnabled) {
                                            token?.let { t -> // Only privacy wallet
                                                errorInfo = null
                                                validateAndNavigateToInput(
                                                    assetId = t.assetId,
                                                    chainId = t.chainId,
                                                    destination = address,
                                                    asset = t,
                                                ) {
                                                    navController.navigate("${TransferDestination.SendMemo.name}?address=${address}")
                                                }
                                            }
                                        } else if (web3Token != null) {
                                            lifecycleScope.launch {
                                                Timber.d("[$TAG] onSend web3 normal address=%s", address)
                                                web3Token?.let { token ->
                                                    val fromAddress = web3ViewModel.getAddressesByChainId(token.walletId, token.chainId)?.destination
                                                    if (fromAddress.isNullOrBlank()) {
                                                        toast(R.string.Alert_Not_Support)
                                                    } else {
                                                        val chain = chainToken ?: web3ViewModel.web3TokenItemById(token.walletId, token.chainId) ?: return@launch
                                                        validateAndNavigateToInput(
                                                            assetId = token.assetId,
                                                            chainId = token.chainId,
                                                            destination = address,
                                                            fromAddress = fromAddress,
                                                            web3Token = token,
                                                            chainToken = chain
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            token?.let { t ->
                                                Timber.d("[$TAG] onSend normal token address=%s", address)
                                                validateAndNavigateToInput(
                                                    assetId = t.assetId,
                                                    chainId = t.chainId,
                                                    destination = address,
                                                    asset = t,
                                                )
                                            }
                                        }
                                    }
                                },
                                errorInfo = errorInfo,
                                onAddressClick = ::handleAddressBookClick,
                                onDeleteAddress = { address ->
                                    if (token == null && web3Token != null) {
                                        lifecycleScope.launch {
                                            val t = web3ViewModel.syncAsset(web3Token!!.assetId) ?: return@launch
                                            showDeleteBottomSheet(address, t)
                                        }
                                    } else if (token != null) {
                                        showDeleteBottomSheet(address, token!!)
                                    } else {
                                        toast(R.string.Data_error)
                                    }
                                },
                                onShowAddressBook = {
                                    val chainId = token?.chainId ?: web3Token?.chainId ?: return@TransferDestinationInputPage
                                    AddressSearchBottomSheetDialogFragment.newInstance(chainId).apply {
                                        onAddressClick = ::handleAddressBookClick
                                        onDeleteAddress = { address ->
                                            if (token == null && web3Token != null) {
                                                lifecycleScope.launch {
                                                    val t = web3ViewModel.syncAsset(web3Token!!.assetId) ?: return@launch
                                                    showDeleteBottomSheet(address, t)
                                                }
                                            } else if (token != null) {
                                                showDeleteBottomSheet(address, token!!)
                                            } else {
                                                toast(R.string.Data_error)
                                            }
                                        }
                                        onAddClick = {
                                            AnalyticsTracker.trackAddressBookAddStart()
                                            navController.navigate(TransferDestination.Address.name)
                                        }
                                    }.show(parentFragmentManager, AddressSearchBottomSheetDialogFragment.TAG)
                                }
                            )
                        }
                        composable(TransferDestination.Address.name) {
                            AddressInputPage(
                                token = addAddressToken,
                                web3Token = web3Token,
                                networkChainId = addressBookChainId ?: token?.chainId ?: web3Token?.chainId,
                                networkName = (addressBookChainId ?: token?.chainId ?: web3Token?.chainId)?.let { id ->
                                    addressBookNetworkName(id, addressBookChains.firstOrNull { it.chainId == id })
                                } ?: token?.chainName ?: web3Token?.chainName.orEmpty(),
                                onNetworkClick = if (addressBookChainId == null) null else {
                                    {
                                        if (!isLoading && addressBookStateLoaded) {
                                            requireView().hideKeyboard()
                                            NetworkSelectBottomSheetDialogFragment.newInstance(
                                                ArrayList(addressBookNetworks(addressBookChains, addressBookWalletChainIds)),
                                                addressBookChainId,
                                            ).apply {
                                                onNetworkSelected = { network ->
                                                    if (network.chainId != addressBookChainId) {
                                                        addressBookChainId = network.chainId
                                                        this@TransferDestinationInputFragment.requireArguments().putString(ARGS_ADDRESS_BOOK_CHAIN_ID, network.chainId)
                                                        addressBookToken = null
                                                        scannedAddress = ""
                                                        scannedMemo = ""
                                                        scannedLabel = ""
                                                        errorInfo = null
                                                    }
                                                }
                                            }.show(parentFragmentManager, NetworkSelectBottomSheetDialogFragment.TAG)
                                        }
                                    }
                                },
                                contentText = scannedAddress,
                                errorInfo = errorInfo,
                                isLoading = isLoading,
                                onNext = { address ->
                                    errorInfo = null
                                    requireView().hideKeyboard()
                                    validateAndNavigateToInput(
                                        assetId = addressBookChainId ?: token?.assetId ?: web3Token?.assetId ?: "",
                                        chainId = addressBookChainId ?: token?.chainId ?: web3Token?.chainId ?: "",
                                        destination = address,
                                        asset = addAddressToken,
                                        resolveNativeAsset = addressBookChainId != null,
                                        web3Token = web3Token
                                    ) {
                                        errorInfo = null
                                        if (addAddressToken?.withdrawalMemoPossibility == WithdrawalMemoPossibility.POSITIVE || addAddressToken?.withdrawalMemoPossibility == WithdrawalMemoPossibility.POSSIBLE) {
                                            navController.navigate("${TransferDestination.Memo.name}?address=$address")
                                        } else {
                                            navController.navigate("${TransferDestination.Label.name}?address=$address")
                                        }
                                    }
                                },
                                onScan = { startQrScan(ScanType.ADDRESS) },
                                pop = {
                                    errorInfo = null
                                    if (addressBookChainId != null) {
                                        val fragmentNavController = findNavController()
                                        if (fragmentNavController.previousBackStackEntry == null) {
                                            requireActivity().finish()
                                        } else {
                                            fragmentNavController.popBackStack()
                                        }
                                    } else {
                                        navController.popBackStack()
                                    }
                                }
                            )
                        }

                        composable(
                            route = "${TransferDestination.SendMemo.name}?address={address}",
                            arguments = listOf(navArgument("address") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val address = backStackEntry.arguments?.getString("address") ?: ""
                            MemoInputPage(
                                token = token,
                                web3Token = web3Token,
                                address = address,
                                contentText = scannedMemo,
                                errorInfo = errorInfo,
                                isLoading = isLoading,
                                onNext = { memo ->
                                    errorInfo = null
                                    requireView().hideKeyboard()
                                    AnalyticsTracker.trackAddressBookAddMemo("memo")
                                    validateAndNavigateToInput(
                                        assetId = token?.assetId ?: web3Token?.assetId ?: "",
                                        chainId = token?.chainId ?: web3Token?.chainId ?: "",
                                        destination = address,
                                        asset = token,
                                        web3Token = web3Token,
                                        tag = memo
                                    )
                                },
                                onScan = { startQrScan(ScanType.MEMO) },
                                pop = {
                                    errorInfo = null
                                    navController.popBackStack()
                                }
                            )
                        }

                        composable(
                            route = "${TransferDestination.Memo.name}?address={address}",
                            arguments = listOf(navArgument("address") { type = NavType.StringType })
                        ) { backStackEntry ->
                            val address = backStackEntry.arguments?.getString("address") ?: ""
                            MemoInputPage(
                                token = addAddressToken,
                                web3Token = web3Token,
                                address = address,
                                networkName = (addressBookChainId ?: token?.chainId ?: web3Token?.chainId)?.let { id ->
                                    addressBookNetworkName(id, addressBookChains.firstOrNull { it.chainId == id })
                                } ?: addAddressToken?.chainName ?: web3Token?.chainName.orEmpty(),
                                networkIconUrl = addAddressToken?.chainIconUrl ?: web3Token?.chainIcon,
                                contentText = scannedMemo,
                                errorInfo = errorInfo,
                                isLoading = isLoading,
                                onNext = { memo ->
                                    errorInfo = null
                                    AnalyticsTracker.trackAddressBookAddMemo("memo")
                                    validateAndNavigateToInput(
                                        assetId = addAddressToken?.assetId ?: web3Token?.assetId ?: "",
                                        chainId = addAddressToken?.chainId ?: web3Token?.chainId ?: "",
                                        destination = address,
                                        asset = addAddressToken,
                                        web3Token = web3Token,
                                        tag = memo
                                    ) {
                                        navController.navigate("${TransferDestination.Label.name}?address=${address}&memo=${memo}")
                                    }
                                },
                                onScan = { startQrScan(ScanType.MEMO) },
                                pop = {
                                    errorInfo = null
                                    navController.popBackStack()
                                }
                            )
                        }

                        composable(
                            route = "${TransferDestination.Label.name}?address={address}&memo={memo}",
                            arguments = listOf(
                                navArgument("address") { type = NavType.StringType },
                                navArgument("memo") {
                                    type = NavType.StringType
                                    nullable = true
                                }
                            )
                        ) { backStackEntry ->
                            val address = backStackEntry.arguments?.getString("address") ?: ""
                            val memo = backStackEntry.arguments?.getString("memo")
                            LabelInputPage(
                                token = addAddressToken,
                                web3Token = web3Token,
                                networkName = (addressBookChainId ?: token?.chainId ?: web3Token?.chainId)?.let { id ->
                                    addressBookNetworkName(id, addressBookChains.firstOrNull { it.chainId == id })
                                } ?: addAddressToken?.chainName ?: web3Token?.chainName.orEmpty(),
                                networkIconUrl = addAddressToken?.chainIconUrl ?: web3Token?.chainIcon,
                                address = address,
                                memo = memo,
                                contentText = scannedLabel,
                                onScan = { startQrScan(ScanType.LABEL) },
                                onComplete = { label ->
                                    errorInfo = null
                                    AnalyticsTracker.trackAddressBookAddLabel()
                                    if (addAddressToken == null && web3Token != null) {
                                        this@TransferDestinationInputFragment.lifecycleScope.launch {
                                            val t = web3ViewModel.syncAsset(web3Token!!.assetId) ?: return@launch
                                            handleLabelComplete(t, address, memo, label, navController)
                                        }
                                    } else if (addAddressToken != null) {
                                        handleLabelComplete(addAddressToken!!, address, memo, label, navController)
                                    } else {
                                        toast(R.string.Data_error)
                                    }
                                },
                                pop = {
                                    errorInfo = null
                                    navController.popBackStack()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelable(STATE_ADDRESS_BOOK_TOKEN, addressBookToken)
        super.onSaveInstanceState(outState)
    }

    private fun startQrScan(scanType: ScanType) {
        currentScanType = scanType
        when (currentScanType) {
            ScanType.ADDRESS -> scannedTransferDest = ""
            ScanType.MEMO -> scannedMemo = ""
            ScanType.LABEL -> scannedLabel = ""
            ScanType.TRANSFER_DEST -> scannedTransferDest = ""
            null -> Unit
        }
        handleClick()
    }

    private fun handleScanResult(data: Intent?, isAddr: Boolean = true) {
        if (data == null) return
        data.getStringExtra(CaptureActivity.ARGS_FOR_SCAN_RESULT)?.let { result ->
            Timber.d("[$TAG] handleScanResult result=%s currentScanType=%s", result, currentScanType)
            if (web3Token != null && result.isEthereumOrSolURLString()) {
                lifecycleScope.launch {
                    isLoading = true
                    try {
                        handleWeb3ExternalTransfer(result)
                    } finally {
                        isLoading = false
                    }
                }
                return@let
            }
            if (result.isLightningUrl() || result.isExternalTransferUrl()) {
                LinkBottomSheetDialogFragment.newInstance(result).show(
                    parentFragmentManager,
                    LinkBottomSheetDialogFragment.TAG
                )
                return@let
            }
            when (currentScanType) {
                ScanType.ADDRESS -> {
                    scannedAddress = if (isIcapAddress(result)) {
                        decodeICAP(result)
                    } else {
                        result
                    }
                }

                ScanType.MEMO -> scannedMemo = result
                ScanType.LABEL -> scannedLabel = result
                ScanType.TRANSFER_DEST -> scannedTransferDest = result
                null -> Unit
            }
        }
        currentScanType = null
    }

    private fun handleClick() {
        RxPermissions(requireActivity())
            .request(Manifest.permission.CAMERA)
            .autoDispose(stopScope)
            .subscribe { granted ->
                if (granted) {
                    getScanResult.launch(
                        Pair(
                            CaptureActivity.ARGS_FOR_SCAN_RESULT,
                            true
                        )
                    )
                } else {
                    context?.openPermissionSetting()
                }
            }
    }

    private fun validateAndNavigateToInput(
        assetId: String,
        chainId: String,
        destination: String,
        tag: String? = null,
        fromAddress: String? = null,
        web3Token: Web3TokenItem? = null,
        chainToken: Web3TokenItem? = null,
        asset: TokenItem? = null,
        resolveNativeAsset: Boolean = false,
        callback: (() -> Unit)? = null,
    ) {
        requireView().hideKeyboard()
        viewLifecycleOwner.lifecycleScope.launch {
            isLoading = true
            try {
                if (resolveNativeAsset) {
                    addressBookToken = withContext(Dispatchers.IO) {
                        viewModel.findOrSyncAsset(chainId)
                    }
                    if (addressBookToken == null) {
                        errorInfo = getString(R.string.Data_error)
                        return@launch
                    }
                }
                if (assetId.isNotEmpty() && destination.isNotEmpty()) {
                    val response = viewModel.validateExternalAddress(assetId, chainId, destination, tag)
                    val des = response.data?.destination
                    val tag = if(response.data?.tag.isNullOrEmpty().not()) response.data?.tag else null
                    if (response.isSuccess) {
                        errorInfo = null
                        when {
                            callback != null -> {
                                callback.invoke()
                            }

                            asset != null && destination.isNotEmpty() && tag != null -> {
                                navigateToInputFragmentWithBundle(Bundle().apply {
                                    putParcelable(InputFragment.ARGS_TOKEN, asset)
                                    putString(InputFragment.ARGS_TO_ADDRESS, des)
                                    putString(InputFragment.ARGS_TO_ADDRESS_TAG, tag)
                                })
                            }

                            asset != null && destination.isNotEmpty() -> {
                                navigateToInputFragmentWithBundle(Bundle().apply {
                                    putParcelable(InputFragment.ARGS_TOKEN, asset)
                                    putString(InputFragment.ARGS_TO_ADDRESS, des)
                                })
                            }

                            fromAddress != null && destination.isNotEmpty() && web3Token != null && chainToken != null -> {
                                navigateToInputFragmentWithBundle(Bundle().apply {
                                    putString(InputFragment.ARGS_FROM_ADDRESS, fromAddress)
                                    putString(InputFragment.ARGS_TO_ADDRESS, des)
                                    putParcelable(InputFragment.ARGS_WEB3_TOKEN, web3Token)
                                    putParcelable(InputFragment.ARGS_WEB3_CHAIN_TOKEN, chainToken)
                                })
                            }
                        }
                    } else {
                        errorInfo = requireContext().getMixinErrorStringByCode(response.errorCode, response.errorDescription)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorInfo = ErrorHandler.getErrorMessage(e)
            } finally {
                isLoading = false
            }
        }
    }

    private fun navigateToCashAccount() {
        requireView().hideKeyboard()
        lifecycleScope.launch(CoroutineExceptionHandler { _, error ->
            Timber.e(error)
        }) {
            val cashAccount = viewModel.findCashAccount()
            val tokenToSend = token
            if (tokenToSend == null) {
                toast(R.string.Alert_Not_Support)
                return@launch
            }
            if (cashAccount == null) {
                openCashHome()
                return@launch
            }

            AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.CASH_ACCOUNT)
            navigateToInputFragmentWithBundle(Bundle().apply {
                putParcelable(InputFragment.ARGS_TOKEN, tokenToSend)
                putCashAccountArgs(cashAccount.balance, cashAccount.minAmount, cashAccount.rewardApy)
            })
        }
    }

    private fun openCashHome() {
        lifecycleScope.launch(CoroutineExceptionHandler { _, error ->
            Timber.e(error)
        }) {
            val app = web3ViewModel.findOrSyncApp(Constants.MIXIN_CASH_USER_ID)
            val url = app?.homeUri.takeUnless { it.isNullOrBlank() } ?: Constants.API.CASH_HOME_URL
            WebActivity.show(requireActivity(), url = url, app = app, conversationId = null)
        }
    }

    private fun Bundle.putCashAccountArgs(
        balance: String,
        minAmount: String,
        rewardApy: String?,
    ) {
        putBoolean(InputFragment.ARGS_CASH_ACCOUNT_TRANSFER, true)
        putString(InputFragment.ARGS_CASH_BALANCE, balance)
        putString(InputFragment.ARGS_CASH_MIN_AMOUNT, minAmount)
        putString(InputFragment.ARGS_CASH_REWARD_APY, rewardApy)
    }

    private fun handleAddressBookClick(address: Address) {
        view?.hideKeyboard()
        AnalyticsTracker.trackAssetSendRecipient(AnalyticsTracker.AssetSendRecipientType.ADDRESS_BOOK)
        val selectedWeb3Token = web3Token
        if (selectedWeb3Token != null) {
            lifecycleScope.launch {
                val fromAddress = web3ViewModel.getAddressesByChainId(
                    selectedWeb3Token.walletId,
                    selectedWeb3Token.chainId,
                )?.destination
                if (fromAddress.isNullOrBlank()) {
                    toast(R.string.Alert_Not_Support)
                } else {
                    (chainToken ?: web3ViewModel.web3TokenItemById(
                        selectedWeb3Token.walletId,
                        selectedWeb3Token.chainId,
                    ))?.let { chain ->
                        navigateToInputFragmentWithBundle(Bundle().apply {
                            putString(InputFragment.ARGS_FROM_ADDRESS, fromAddress)
                            putString(InputFragment.ARGS_TO_ADDRESS, address.destination)
                            putString(InputFragment.ARGS_TO_ADDRESS_TAG, address.tag)
                            putParcelable(InputFragment.ARGS_WEB3_TOKEN, selectedWeb3Token)
                            putParcelable(InputFragment.ARGS_WEB3_CHAIN_TOKEN, chain)
                            putParcelable(ARGS_WALLET, wallet)
                        })
                    }
                }
            }
        } else if (token != null) {
            navigateToInputFragmentWithBundle(Bundle().apply {
                putParcelable(InputFragment.ARGS_TOKEN, token)
                putString(InputFragment.ARGS_TO_ADDRESS, address.destination)
                putString(InputFragment.ARGS_TO_ADDRESS_TAG, address.tag)
            })
        }
    }

    private fun navigateToInputFragmentWithBundle(bundle: Bundle) {
        findNavController().navigate(R.id.action_transfer_destination_to_input, bundle)
    }

    private fun handleLabelComplete(
        asset: TokenItem,
        address: String,
        memo: String?,
        label: String,
        navController: NavHostController,
    ) {
        val bottomSheet = TransferBottomSheetDialogFragment.newInstance(
            AddressManageBiometricItem(
                asset = asset,
                label = label,
                addressId = null,
                destination = address,
                tag = memo ?: "",
                type = TransferBottomSheetDialogFragment.ADD,
            ),
        )
        AnalyticsTracker.trackAddressBookAddPreview()
        bottomSheet.showNow(
            parentFragmentManager,
            TransferBottomSheetDialogFragment.TAG
        )
        scannedMemo = ""
        scannedLabel = ""
        scannedAddress = ""
        bottomSheet.setCallback(
            object : TransferBottomSheetDialogFragment.Callback() {
                override fun onDismiss(success: Boolean) {
                    if (success) {
                        if (addressBookChainId != null) {
                            val fragmentNavController = findNavController()
                            if (fragmentNavController.previousBackStackEntry == null) {
                                requireActivity().finish()
                            } else {
                                fragmentNavController.popBackStack()
                            }
                        } else {
                            navController.popBackStack(
                                TransferDestination.Initial.name,
                                inclusive = false
                            )
                        }
                    }
                }
            },
        )
    }

    private fun showDeleteBottomSheet(
        address: Address,
        asset: TokenItem,
    ): TransferBottomSheetDialogFragment {
        val bottomSheet =
            TransferBottomSheetDialogFragment.newInstance(
                AddressManageBiometricItem(
                    asset = asset,
                    addressId = address.addressId,
                    label = address.label,
                    tag = address.tag,
                    destination = address.destination,
                    type = TransferBottomSheetDialogFragment.DELETE,
                ),
            ).apply {
                setCallback(object : TransferBottomSheetDialogFragment.Callback() {
                    override fun onDismiss(success: Boolean) {

                    }
                })
            }
        bottomSheet.showNow(parentFragmentManager, TransferBottomSheetDialogFragment.TAG)
        return bottomSheet
    }
}
