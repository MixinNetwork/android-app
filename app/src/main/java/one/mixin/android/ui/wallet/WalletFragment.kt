package one.mixin.android.ui.wallet

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.View.VISIBLE
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.gson.GsonBuilder
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import io.reactivex.android.schedulers.AndroidSchedulers
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import one.mixin.android.Constants
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.crypto.PrivacyPreference.getPrefPinInterval
import one.mixin.android.crypto.PrivacyPreference.putPrefPinInterval
import one.mixin.android.databinding.FragmentWalletBinding
import one.mixin.android.databinding.ViewClassicWalletBottomBinding
import one.mixin.android.databinding.ViewImportWalletBottomBinding
import one.mixin.android.databinding.ViewPrivacyWalletBottomBinding
import one.mixin.android.event.WalletOperationType
import one.mixin.android.event.WalletRefreshedEvent
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.indeterminateProgressDialog
import one.mixin.android.extension.isCompactWindow
import one.mixin.android.extension.openAsUrlOrWeb
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.putBoolean
import one.mixin.android.extension.putString
import one.mixin.android.extension.supportsS
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.job.MixinJobManager
import one.mixin.android.job.RefreshSafeAccountsJob
import one.mixin.android.job.RefreshSingleWalletJob
import one.mixin.android.session.Session
import one.mixin.android.ui.address.AddressBookBottomSheetDialogFragment
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.LoginVerifyBottomSheetDialogFragment
import one.mixin.android.ui.common.VerifyBottomSheetDialogFragment
import one.mixin.android.ui.common.editDialog
import one.mixin.android.ui.common.showOnTask
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.ui.setting.member.MixinMemberUpgradeBottomSheetDialogFragment
import one.mixin.android.ui.wallet.components.AssetDashboardScreen
import one.mixin.android.ui.wallet.components.WalletDestination
import one.mixin.android.ui.wallet.components.WalletDestinationTypeAdapter
import one.mixin.android.ui.wallet.components.resolveWalletDestination
import one.mixin.android.ui.wallet.components.signerTarget
import one.mixin.android.ui.wallet.components.walletDestinationFromJson
import one.mixin.android.ui.wallet.components.walletDestinationToJson
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.ui.web.reloadWebViewInClips
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.WalletCategory
import one.mixin.android.vo.generateConversationId
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.widget.BottomSheet
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import kotlin.math.hypot

@AndroidEntryPoint
class WalletFragment : BaseFragment(R.layout.fragment_wallet) {
    companion object {
        const val TAG = "WalletFragment"
        private const val ARG_WALLET_DESTINATION = "wallet_destination"
        private const val STATE_WALLET_DESTINATION = "state_wallet_destination"

        fun newInstance(walletDestination: WalletDestination? = null): WalletFragment = WalletFragment().apply {
            arguments = Bundle().apply {
                walletDestination?.let { destination ->
                    putString(ARG_WALLET_DESTINATION, walletDestinationToJson(destination))
                }
            }
        }
    }

    @Inject
    lateinit var jobManager: MixinJobManager

    private var selectedWalletDestination: WalletDestination? = null
        set(value) {
            if (value != field && value != null) {
                field = value
                if (isAdded && _binding != null) {
                    syncWalletChildTarget(value)
                    updateUi(value)
                }
                saveSelectedWalletDestination(value)
            }
            Timber.e("Selected wallet destination: $value")
        }

    private fun syncWalletChildTarget(destination: WalletDestination) {
        when (destination) {
            is WalletDestination.Classic -> {
                classicWalletFragment.walletId = destination.walletId
            }
            is WalletDestination.Import -> {
                classicWalletFragment.walletId = destination.walletId
            }
            is WalletDestination.Watch -> {
                classicWalletFragment.walletId = destination.walletId
            }
            is WalletDestination.Safe -> {
                classicWalletFragment.walletId = destination.walletId
            }
            is WalletDestination.Privacy -> {
                // No action needed for Privacy wallet
            }
        }
    }

    private fun saveSelectedWalletDestination(destination: WalletDestination) {
        val json = walletDestinationToJson(destination)
        defaultSharedPreferences.putString(Constants.Account.PREF_USED_WALLET, json)
        arguments?.putString(ARG_WALLET_DESTINATION, json)
    }

    private val gson = GsonBuilder()
        .registerTypeHierarchyAdapter(WalletDestination::class.java, WalletDestinationTypeAdapter())
        .create()

    private var _binding: FragmentWalletBinding? = null
    private val binding get() = requireNotNull(_binding)
    private val walletViewModel by viewModels<WalletViewModel>()
    private val walletSignerMutex = Mutex()
    private val walletSignerSelectionVersion = AtomicLong()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentWalletBinding.inflate(inflater, container, false)
        return binding.root
    }

    private val classicWalletFragment by lazy {
        childFragmentManager.findFragmentByTag(WalletHomeClassicFragment.TAG) as? WalletHomeClassicFragment
            ?: WalletHomeClassicFragment.newInstance()
    }
    private val privacyWalletFragment by lazy {
        childFragmentManager.findFragmentByTag(WalletHomePrivacyFragment.TAG) as? WalletHomePrivacyFragment
            ?: WalletHomePrivacyFragment.newInstance()
    }
    private val addedWalletChildren = mutableSetOf<Fragment>()

    private fun isWalletChildAdded(fragment: Fragment) = fragment.isAdded || fragment in addedWalletChildren

    private fun showWalletChild(
        show: Fragment,
        showTag: String,
        hide: Fragment,
    ) {
        val tx = childFragmentManager.beginTransaction()
        if (isWalletChildAdded(show)) {
            tx.show(show)
        } else {
            tx.add(R.id.wallet_container, show, showTag)
            addedWalletChildren.add(show)
        }
        tx.setMaxLifecycle(show, Lifecycle.State.RESUMED)
        if (requireContext().isCompactWindow() && !isWalletChildAdded(hide)) {
            tx.add(R.id.wallet_container, hide, if (hide === classicWalletFragment) WalletHomeClassicFragment.TAG else WalletHomePrivacyFragment.TAG)
            addedWalletChildren.add(hide)
        }
        if (isWalletChildAdded(hide)) {
            tx.hide(hide)
            tx.setMaxLifecycle(hide, if (requireContext().isCompactWindow()) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
        }
        tx.commit()
    }

    @SuppressLint("NotifyDataSetChanged")
    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        Timber.e("onViewCreated called in WalletFragment")

        val resolvedWalletDestination = resolveWalletDestination(
            hasSavedState = savedInstanceState != null,
            currentDestination = selectedWalletDestination,
            savedDestinationJson = savedInstanceState?.getString(STATE_WALLET_DESTINATION),
            persistedDestinationJson = defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null),
            argumentDestinationJson = arguments?.getString(ARG_WALLET_DESTINATION),
        )

        if (requireContext().isCompactWindow()) {
            val tx = childFragmentManager.beginTransaction()
            for ((fragment, tag) in listOf(classicWalletFragment to WalletHomeClassicFragment.TAG, privacyWalletFragment to WalletHomePrivacyFragment.TAG)) {
                if (!isWalletChildAdded(fragment)) {
                    tx.add(R.id.wallet_container, fragment, tag).hide(fragment)
                    addedWalletChildren.add(fragment)
                }
                tx.setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
            }
            tx.commit()
        }

        applyWalletDestination(
            destination = resolvedWalletDestination,
            refresh = false,
            forceUpdateUi = true,
        )

        binding.apply {
            badge.isVisible = defaultSharedPreferences.getBoolean(Constants.Account.PREF_HAS_USED_WALLET_LIST, true)

            moreIb.setOnClickListener {
                when (selectedWalletDestination) {
                    is WalletDestination.Privacy -> showPrivacyBottom()
                    is WalletDestination.Import -> showImportBottom()
                    is WalletDestination.Watch -> showImportBottom()
                    is WalletDestination.Classic -> showClassicBottom()
                    is WalletDestination.Safe -> showClassicBottom()
                    null -> showPrivacyBottom() // Default
                }
            }
            scanIb.setOnClickListener {
                RxPermissions(requireActivity()).request(Manifest.permission.CAMERA)
                    .autoDispose(stopScope).subscribe { granted ->
                        if (granted) {
                            (requireActivity() as? MainActivity)?.showCapture(true)
                        } else {
                            context?.openPermissionSetting()
                        }
                    }
            }
            searchIb.setOnClickListener {
                when (selectedWalletDestination) {
                    is WalletDestination.Privacy -> {
                        WalletActivity.show(requireActivity(), WalletActivity.Destination.Search)
                    }
                    is WalletDestination.Import -> {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Import) {
                            WalletActivity.show(
                                requireActivity(),
                                WalletActivity.Destination.SearchWeb3(dest.walletId)
                            )
                        }
                    }
                    is WalletDestination.Watch -> {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Watch) {
                            WalletActivity.show(
                                requireActivity(),
                                WalletActivity.Destination.SearchWeb3(dest.walletId)
                            )
                        }
                    }
                    is WalletDestination.Safe -> {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Safe) {
                            WalletActivity.show(
                                requireActivity(),
                                WalletActivity.Destination.SearchWeb3(dest.walletId)
                            )
                        }
                    }
                    is WalletDestination.Classic -> {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Classic) {
                            WalletActivity.show(
                                requireActivity(),
                                WalletActivity.Destination.SearchWeb3(dest.walletId)
                            )
                        }
                    }
                    null -> WalletActivity.show(
                        requireActivity(),
                        WalletActivity.Destination.Search
                    ) // Default
                }
            }
            compose.setContent {
                AssetDashboardScreen(
                    onWalletCardClick = ::handleWalletCardClick,
                    onAddWalletClick = ::handleAddWalletClick,
                    onAddressBookClick = {
                        val walletId = when (val destination = selectedWalletDestination) {
                            is WalletDestination.Classic -> destination.walletId
                            is WalletDestination.Import -> destination.walletId
                            is WalletDestination.Watch -> destination.walletId
                            is WalletDestination.Safe -> destination.walletId
                            WalletDestination.Privacy, null -> null
                        }
                        AddressBookBottomSheetDialogFragment.newInstance(walletId).show(parentFragmentManager, AddressBookBottomSheetDialogFragment.TAG)
                    },
                ) {
                    MixinMemberUpgradeBottomSheetDialogFragment.newInstance().showNow(parentFragmentManager, MixinMemberUpgradeBottomSheetDialogFragment.TAG)
                }
            }

            titleRl.setOnClickListener {
                badge.isVisible = false
                defaultSharedPreferences.putBoolean(Constants.Account.PREF_HAS_USED_WALLET_LIST, false)
                if (compose.isVisible.not()) {
                    compose.visibility = VISIBLE
                    val centerX = titleTv.x.toInt() + titleTv.width / 2
                    val centerY = titleTv.y.toInt() + titleTv.height / 2
                    val startRadius = 0
                    val endRadius = hypot(
                        binding.root.width.toDouble(),
                        binding.root.height.toDouble()
                    ).toInt()

                    val anim = ViewAnimationUtils.createCircularReveal(
                        compose,
                        centerX,
                        centerY,
                        startRadius.toFloat(),
                        endRadius.toFloat()
                    )
                    anim.duration = 300

                    anim.addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            super.onAnimationEnd(animation)
                        }
                    })

                    anim.start()
                }
            }
        }

        walletViewModel.hasAssetsWithValue().observe(viewLifecycleOwner) {
            migrateEnable = it
        }
        checkPin()
        RxBus.listen(WalletRefreshedEvent::class.java)
            .observeOn(AndroidSchedulers.mainThread())
            .autoDispose(destroyScope)
            .subscribe { event ->
                if (event.type != WalletOperationType.RENAME) return@subscribe
                when (val currentDestination = selectedWalletDestination) {
                    is WalletDestination.Classic -> {
                        if (currentDestination.walletId == event.walletId) {
                            updateUi(currentDestination)
                        }
                    }

                    is WalletDestination.Import -> {
                        if (currentDestination.walletId == event.walletId) {
                            updateUi(currentDestination)
                        }
                    }

                    is WalletDestination.Watch -> {
                        if (currentDestination.walletId == event.walletId) {
                            updateUi(currentDestination)
                        }
                    }

                    else -> {
                        // Do nothing for Privacy wallet or null destination
                    }
                }
            }
    }

    private fun updateUi(destination: WalletDestination) {
        Timber.e("updateUi called with destination: $destination")
        when (destination) {
            is WalletDestination.Privacy -> {
                showWalletChild(privacyWalletFragment, WalletHomePrivacyFragment.TAG, classicWalletFragment)
                binding.titleTv.setText(R.string.Privacy_Wallet)
                binding.tailIcon.setImageResource(R.drawable.ic_wallet_privacy)
                binding.tailIcon.isVisible = true
            }
            is WalletDestination.Classic -> {
                showWalletChild(classicWalletFragment, WalletHomeClassicFragment.TAG, privacyWalletFragment)
                binding.titleTv.setText(R.string.Common_Wallet)
                binding.tailIcon.isVisible = false
                lifecycleScope.launch {
                    val wallet = walletViewModel.findWalletById(destination.walletId)
                    if (viewDestroyed() || selectedWalletDestination != destination) return@launch
                    wallet?.let {
                        binding.titleTv.text = it.name.ifBlank { getString(R.string.Common_Wallet) }
                        binding.titleRl.requestLayout()
                    } ?: run {
                        binding.titleTv.setText(R.string.Common_Wallet)
                    }
                }
            }
            is WalletDestination.Watch -> {
                showWalletChild(classicWalletFragment, WalletHomeClassicFragment.TAG, privacyWalletFragment)
                binding.titleTv.setText(R.string.Watch_Wallet)
                binding.tailIcon.isVisible = false
                lifecycleScope.launch {
                    val wallet = walletViewModel.findWalletById(destination.walletId)
                    if (viewDestroyed() || selectedWalletDestination != destination) return@launch
                    wallet?.let {
                        binding.tailIcon.setImageResource(R.drawable.ic_wallet_watch)
                        binding.tailIcon.isVisible = it.hasLocalPrivateKey.not()
                        binding.titleTv.text = it.name.ifBlank { getString(R.string.Watch_Wallet) }
                        binding.titleRl.requestLayout()
                    } ?: run {
                        binding.titleTv.setText(R.string.Watch_Wallet)
                        binding.tailIcon.isVisible = false
                    }
                }
            }
            is WalletDestination.Import -> {
                showWalletChild(classicWalletFragment, WalletHomeClassicFragment.TAG, privacyWalletFragment)
                binding.titleTv.setText(R.string.Common_Wallet)
                binding.tailIcon.isVisible = false
                lifecycleScope.launch {
                    val wallet = walletViewModel.findWalletById(destination.walletId)
                    if (viewDestroyed() || selectedWalletDestination != destination) return@launch
                    wallet?.let {
                        binding.tailIcon.isVisible = it.hasLocalPrivateKey.not()
                        binding.tailIcon.isVisible = false
                        binding.titleTv.text = it.name.ifBlank { getString(R.string.Common_Wallet) }
                        binding.titleRl.requestLayout()
                    } ?: run {
                        binding.titleTv.setText(R.string.Common_Wallet)
                        binding.tailIcon.isVisible = false
                    }
                }
            }
            is WalletDestination.Safe -> {
                showWalletChild(classicWalletFragment, WalletHomeClassicFragment.TAG, privacyWalletFragment)
                binding.titleTv.setText(R.string.Common_Wallet)
                binding.tailIcon.setImageResource(R.drawable.ic_wallet_safe)
                binding.tailIcon.isVisible = true
                lifecycleScope.launch {
                    val wallet = walletViewModel.findWalletById(destination.walletId)
                    if (viewDestroyed() || selectedWalletDestination != destination) return@launch
                    wallet?.let {
                        binding.titleTv.text = it.name.ifBlank { getString(R.string.Common_Wallet) }
                        binding.titleRl.requestLayout()
                    } ?: run {
                        binding.titleTv.setText(R.string.Common_Wallet)
                    }
                }
            }
        }
    }

    private var migrateEnable = false

    private fun handleAddWalletClick() {
        AddWalletBottomSheetDialogFragment.show(this)
    }

    private fun handleWalletCardClick(destination: WalletDestination) {
        if (destination is WalletDestination.Safe) {
            destination.url?.openAsUrlOrWeb(requireActivity(), null, parentFragmentManager, lifecycleScope)
            return
        }
        selectWalletDestination(destination)
        closeMenu()
    }

    fun selectWalletDestination(destination: WalletDestination) {
        applyWalletDestination(destination, refresh = true)
    }

    private fun applyWalletDestination(
        destination: WalletDestination,
        refresh: Boolean,
        forceUpdateUi: Boolean = false,
    ) {
        val changed = destination != selectedWalletDestination
        selectedWalletDestination = destination
        if (!changed && forceUpdateUi && isAdded && _binding != null) {
            syncWalletChildTarget(destination)
            updateUi(destination)
        }
        if (_binding != null) {
            synchronizeWalletSigner(destination)
            if (refresh) {
                update()
            }
        }
    }

    private fun synchronizeWalletSigner(destination: WalletDestination) {
        val selectionVersion = walletSignerSelectionVersion.incrementAndGet()
        val target = destination.signerTarget() ?: return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val addresses = walletViewModel.getAddresses(target.walletId)
            walletSignerMutex.withLock {
                if (selectionVersion != walletSignerSelectionVersion.get()) return@withLock
                Web3Signer.setWallet(target.walletId, target.category) { queryWalletId ->
                    if (queryWalletId == target.walletId) addresses else emptyList()
                }
            }
            if (selectionVersion == walletSignerSelectionVersion.get()) {
                withContext(Dispatchers.Main) {
                    if (!viewDestroyed()) {
                        reloadWebViewInClips()
                    }
                }
            }
        }
    }

    private fun clearWalletSigner() {
        val selectionVersion = walletSignerSelectionVersion.incrementAndGet()
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            walletSignerMutex.withLock {
                if (selectionVersion != walletSignerSelectionVersion.get()) return@withLock
                Web3Signer.setWallet("", WalletCategory.CLASSIC.value) { emptyList() }
            }
            if (selectionVersion == walletSignerSelectionVersion.get()) {
                withContext(Dispatchers.Main) {
                    if (!viewDestroyed()) {
                        reloadWebViewInClips()
                    }
                }
            }
        }
    }

    fun update() {
        when (val destination = selectedWalletDestination) {
            is WalletDestination.Privacy -> {
                privacyWalletFragment.update()
            }

            is WalletDestination.Classic -> {
                jobManager.addJobInBackground(RefreshSingleWalletJob(destination.walletId))
            }

            is WalletDestination.Import -> {
                jobManager.addJobInBackground(RefreshSingleWalletJob(destination.walletId))
            }

            is WalletDestination.Watch -> {
                jobManager.addJobInBackground(RefreshSingleWalletJob(destination.walletId))
            }

            else -> Unit
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (requireContext().isCompactWindow()) {
            if (hidden) privacyWalletFragment.stopUpdate() else update()
        }
        if (shouldRefreshWalletHomeBannersAfterHiddenChanged(hidden)) {
            refreshWalletHomeBanners()
        }
    }

    private fun refreshWalletHomeBanners() {
        when (selectedWalletDestination) {
            is WalletDestination.Privacy -> {
                if (privacyWalletFragment.isAdded) privacyWalletFragment.refreshWalletHomeBanners()
            }
            is WalletDestination.Classic,
            is WalletDestination.Import,
            is WalletDestination.Watch,
            is WalletDestination.Safe -> {
                if (classicWalletFragment.isAdded) classicWalletFragment.refreshWalletHomeBanners()
            }
            null -> Unit
        }
    }

    override fun onResume() {
        super.onResume()
        val persisted = defaultSharedPreferences.getString(Constants.Account.PREF_USED_WALLET, null)
            ?.let(::walletDestinationFromJson)
        if (persisted != null && persisted != selectedWalletDestination) {
            applyWalletDestination(persisted, refresh = false)
        }
        jobManager.addJobInBackground(RefreshSafeAccountsJob())
        if (privacyWalletFragment.isVisible) privacyWalletFragment.update()
        if (classicWalletFragment.isVisible) classicWalletFragment.update()
    }

    private fun closeMenu() {
        val centerX = binding.titleTv.x.toInt() + binding.titleTv.width / 2
        val centerY = binding.titleTv.y.toInt() + binding.titleTv.height / 2
        val endRadius = hypot(
            binding.root.width.toDouble(),
            binding.root.height.toDouble()
        ).toInt()

        val closeAnim = ViewAnimationUtils.createCircularReveal(
            binding.compose,
            centerX,
            centerY,
            endRadius.toFloat(),
            0f
        )
        closeAnim.duration = 300
        closeAnim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                super.onAnimationEnd(animation)
                binding.compose.isVisible = false
            }
        })
        closeAnim.start()
    }

    override fun onBackPressed(): Boolean {
        return false
    }

    private var _importBottomBinding: ViewImportWalletBottomBinding? = null
    private val importBottomBinding get() = requireNotNull(_importBottomBinding)
    @SuppressLint("InflateParams")
    private fun showImportBottom() {
        val builder = BottomSheet.Builder(requireActivity())
        if (_importBottomBinding == null) {
            _importBottomBinding = ViewImportWalletBottomBinding.bind(
                View.inflate(
                    ContextThemeWrapper(
                        requireActivity(),
                        R.style.Custom
                    ), R.layout.view_import_wallet_bottom, null
                )
            )
        }
        builder.setCustomView(importBottomBinding.root)
        val bottomSheet = builder.create()
        importBottomBinding.title.text = binding.titleTv.text.toString()

        val dest = selectedWalletDestination
        importBottomBinding.privateKey.isVisible = dest is WalletDestination.Import && dest.category != WalletCategory.WATCH_ADDRESS.value
        importBottomBinding.mnemonicPhrase.isVisible = dest is WalletDestination.Import && dest.category == WalletCategory.IMPORTED_MNEMONIC.value
        importBottomBinding.rename.isVisible = dest is WalletDestination.Import || dest is WalletDestination.Watch
        if (dest is WalletDestination.Import) {
            lifecycleScope.launch {
                val wallet = walletViewModel.findWalletById(dest.walletId)
                val hasPrivateKey = wallet?.hasLocalPrivateKey == true
                importBottomBinding.privateKey.isVisible = hasPrivateKey
                importBottomBinding.mnemonicPhrase.isVisible = hasPrivateKey && wallet.category == WalletCategory.IMPORTED_MNEMONIC.value
            }
            importBottomBinding.privateKey.setOnClickListener {
                ChainSelectionBottomSheetDialogFragment.newInstance(dest.walletId).apply {
                    callback = { chainItem ->
                        WalletSecurityActivity.show(requireActivity(), WalletSecurityActivity.Mode.VIEW_PRIVATE_KEY, chainItem.chainId, dest.walletId)
                    }
                }.show(parentFragmentManager, ChainSelectionBottomSheetDialogFragment.TAG)
                bottomSheet.dismiss()
            }
        }
        importBottomBinding.hide.setOnClickListener {
            val dest = selectedWalletDestination
            if (dest is WalletDestination.Import) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.Web3Hidden(dest.walletId))
            } else if (dest is WalletDestination.Watch) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.Web3Hidden(dest.walletId))
            }
            bottomSheet.dismiss()
        }
        importBottomBinding.transactionsTv.setOnClickListener {
            val dest = selectedWalletDestination
            if (dest is WalletDestination.Import) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.AllWeb3Transactions(dest.walletId))
            } else if (dest is WalletDestination.Watch) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.AllWeb3Transactions(dest.walletId))
            }
            bottomSheet.dismiss()
        }

        importBottomBinding.mnemonicPhrase.setOnClickListener {
            WalletSecurityActivity.show(
                requireActivity(), WalletSecurityActivity.Mode.VIEW_MNEMONIC, walletId = if (dest is WalletDestination.Import) {
                    dest.walletId
                } else {
                    null
                }
            )
            bottomSheet.dismiss()
        }
        importBottomBinding.delete.setOnClickListener {
            VerifyBottomSheetDialogFragment.newInstance(
                getString(R.string.delete_wallet_title),
                disableBiometric = true,
                isHintRed = true,
                subtitle = getString(
                    if (dest is WalletDestination.Import) R.string.delete_common_wallet_description
                    else R.string.delete_watch_wallet_description,
                ),
            ).apply {
                disableToast = true
            }.setOnPinSuccess { _ ->
                deleteWallet()
            }.showNow(parentFragmentManager, VerifyBottomSheetDialogFragment.TAG)
            bottomSheet.dismiss()
        }
        importBottomBinding.rename.setOnClickListener {
            editDialog {
                titleText = this@WalletFragment.getString(R.string.rename_wallet)
                editText = binding.titleTv.text.toString()
                maxTextCount = 32
                allowEmpty = false
                rightAction = { newName ->
                    this@WalletFragment.lifecycleScope.launch {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Import) {
                            walletViewModel.renameWallet(dest.walletId, newName)
                            updateUi(dest)
                        } else if (dest is WalletDestination.Watch) {
                            walletViewModel.renameWallet(dest.walletId, newName)
                            updateUi(dest)
                        }
                    }
                }
            }
            bottomSheet.dismiss()
        }
        bottomSheet.show()
    }

    private fun deleteWallet() {
        val dialog = indeterminateProgressDialog(R.string.Please_wait_a_bit).apply {
            setCancelable(false)
        }
        dialog.show()
        lifecycleScope.launch(CoroutineExceptionHandler { _, error ->
            dialog.dismiss()
            Timber.e(error)
        }) {
            val dest = selectedWalletDestination
            val deletedSignerWallet = dest is WalletDestination.Import
            val walletDeleted = when (dest) {
                is WalletDestination.Import -> {
                    walletViewModel.deleteWallet(dest.walletId)
                    true
                }
                is WalletDestination.Watch -> {
                    walletViewModel.deleteWallet(dest.walletId)
                    true
                }
                else -> false
            }
            dialog.dismiss()
            if (walletDeleted) {
                val classicWalletId = walletViewModel.getClassicWalletId()
                if (classicWalletId == null) {
                    selectWalletDestination(WalletDestination.Privacy)
                    if (deletedSignerWallet) {
                        clearWalletSigner()
                    }
                } else {
                    selectWalletDestination(WalletDestination.Classic(classicWalletId))
                }
            }
        }
    }

    private var _privacyBottomBinding: ViewPrivacyWalletBottomBinding? = null
    private val privacyBottomBinding get() = requireNotNull(_privacyBottomBinding)

    @SuppressLint("InflateParams")
    private fun showPrivacyBottom() {
        val builder = BottomSheet.Builder(requireActivity())
        if (_privacyBottomBinding == null) {
            _privacyBottomBinding = ViewPrivacyWalletBottomBinding.bind(
                View.inflate(
                    ContextThemeWrapper(
                        requireActivity(),
                        R.style.Custom
                    ), R.layout.view_privacy_wallet_bottom, null
                )
            )
        }
        builder.setCustomView(privacyBottomBinding.root)
        val bottomSheet = builder.create()
        privacyBottomBinding.migrate.isVisible = migrateEnable
        privacyBottomBinding.hide.setOnClickListener {
            WalletActivity.show(requireActivity(), WalletActivity.Destination.Hidden)
            bottomSheet.dismiss()
        }
        privacyBottomBinding.transactionsTv.setOnClickListener {
            WalletActivity.show(requireActivity(), WalletActivity.Destination.AllTransactions)
            bottomSheet.dismiss()
        }
        privacyBottomBinding.migrate.setOnClickListener {
            lifecycleScope.launch click@{
                val bot = walletViewModel.findBondBotUrl() ?: return@click
                WebActivity.show(requireContext(), url = bot.homeUri, generateConversationId(bot.appId, Session.getAccountId()!!), app = bot)
            }
            bottomSheet.dismiss()
        }

        bottomSheet.show()
    }

    private var _classicBottomBinding: ViewClassicWalletBottomBinding? = null
    private val classicBottomBinding get() = requireNotNull(_classicBottomBinding)

    @SuppressLint("InflateParams")
    private fun showClassicBottom() {
        val builder = BottomSheet.Builder(requireActivity())
        if (_classicBottomBinding == null) {
            _classicBottomBinding = ViewClassicWalletBottomBinding.bind(
                View.inflate(
                    ContextThemeWrapper(
                        requireActivity(),
                        R.style.Custom
                    ), R.layout.view_classic_wallet_bottom, null
                )
            )
        }
        builder.setCustomView(classicBottomBinding.root)
        val bottomSheet = builder.create()
        classicBottomBinding.hide.setOnClickListener {
            val dest = selectedWalletDestination
            if (dest is WalletDestination.Classic) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.Web3Hidden(dest.walletId))
            }
            bottomSheet.dismiss()
        }
        classicBottomBinding.transactionsTv.setOnClickListener {
            val dest = selectedWalletDestination
            if (dest is WalletDestination.Classic) {
                WalletActivity.show(requireActivity(), WalletActivity.Destination.AllWeb3Transactions(dest.walletId))
            }
            bottomSheet.dismiss()
        }
        classicBottomBinding.rename.setOnClickListener {
            editDialog {
                titleText = this@WalletFragment.getString(R.string.rename_wallet)
                editText = binding.titleTv.text.toString()
                maxTextCount = 32
                allowEmpty = false
                rightAction = { newName ->
                    this@WalletFragment.lifecycleScope.launch {
                        val dest = selectedWalletDestination
                        if (dest is WalletDestination.Classic) {
                            walletViewModel.renameWallet(dest.walletId, newName)
                            updateUi(dest)
                        }
                    }
                }
            }
            bottomSheet.dismiss()
        }
        bottomSheet.show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        selectedWalletDestination?.let { destination ->
            outState.putString(STATE_WALLET_DESTINATION, walletDestinationToJson(destination))
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        addedWalletChildren.clear()
        _binding = null
        _privacyBottomBinding = null
        _classicBottomBinding = null
    }

    private fun checkPin() {
        if (activity is MainActivity && parentFragmentManager.findFragmentByTag(LoginVerifyBottomSheetDialogFragment.TAG) != null) {
            return
        }
        val cur = System.currentTimeMillis()
        val last = defaultSharedPreferences.getLong(Constants.Account.PREF_PIN_CHECK, 0)
        var interval = getPrefPinInterval(requireContext(), 0)
        val account = Session.getAccount()
        if (account != null && account.hasPin && last == 0L) {
            interval = Constants.INTERVAL_24_HOURS
            putPrefPinInterval(requireContext(), Constants.INTERVAL_24_HOURS)
        }
        if (cur - last > interval) {
            val pinCheckDialog =
                PinCheckDialogFragment.newInstance().apply {
                    supportsS({
                        setDialogCallback { showed ->
                            if (this@WalletFragment.viewDestroyed()) return@setDialogCallback

                            binding.root.setRenderEffect(
                                if (showed) {
                                    RenderEffect.createBlurEffect(25f, 25f, Shader.TileMode.MIRROR)
                                } else {
                                    null
                                },
                            )
                        }
                    })
                }
            pinCheckDialog.showOnTask(parentFragmentManager, PinCheckDialogFragment.TAG)
        }
    }

}
