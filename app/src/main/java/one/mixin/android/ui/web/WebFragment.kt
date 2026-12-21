@file:Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")

package one.mixin.android.ui.web

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.Intent.ACTION_VIEW
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.view.ContextMenu
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewClient.ERROR_CONNECT
import android.webkit.WebViewClient.ERROR_HOST_LOOKUP
import android.webkit.WebViewClient.ERROR_IO
import android.webkit.WebViewClient.ERROR_TIMEOUT
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.app.ShareCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.drawToBitmap
import androidx.core.view.get
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.uber.autodispose.autoDispose
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.BuildConfig
import one.mixin.android.Constants
import one.mixin.android.Constants.Account.PREF_RECENT_SEARCH
import one.mixin.android.Constants.Mixin_Conversation_ID_HEADER
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.RxBus
import one.mixin.android.api.response.AuthorizationResponse
import one.mixin.android.crypto.CryptoWalletHelper
import one.mixin.android.databinding.FragmentWebBinding
import one.mixin.android.databinding.ViewWebBottomMenuBinding
import one.mixin.android.db.property.PropertyHelper.findValueByKey
import one.mixin.android.event.SearchEvent
import one.mixin.android.extension.REQUEST_CAMERA
import one.mixin.android.extension.alert
import one.mixin.android.extension.checkInlinePermissions
import one.mixin.android.extension.colorFromAttribute
import one.mixin.android.extension.copy
import one.mixin.android.extension.copyFromInputStream
import one.mixin.android.extension.createImageTemp
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.getClipboardManager
import one.mixin.android.extension.getOtherPath
import one.mixin.android.extension.getParcelableCompat
import one.mixin.android.extension.getPublicPicturePath
import one.mixin.android.extension.getSafeAreaInsetsBottom
import one.mixin.android.extension.indeterminateProgressDialog
import one.mixin.android.extension.isDarkColor
import one.mixin.android.extension.isExternalTransferUrl
import one.mixin.android.extension.isLightningUrl
import one.mixin.android.extension.isMixinUrl
import one.mixin.android.extension.isNightMode
import one.mixin.android.extension.isSupportBotPage
import one.mixin.android.extension.isUUID
import one.mixin.android.extension.isWebUrl
import one.mixin.android.extension.loadImage
import one.mixin.android.extension.matchResourcePattern
import one.mixin.android.extension.openAsUrl
import one.mixin.android.extension.openAsUrlOrQrScan
import one.mixin.android.extension.openCamera
import one.mixin.android.extension.openInBrowser
import one.mixin.android.extension.openPermissionSetting
import one.mixin.android.extension.openUrl
import one.mixin.android.extension.putString
import one.mixin.android.extension.showPipPermissionNotification
import one.mixin.android.extension.toOpenInBrowserUrlOrNull
import one.mixin.android.extension.toUri
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.session.Session
import one.mixin.android.session.Session.getBotSignature
import one.mixin.android.tip.Tip
import one.mixin.android.tip.TipSignSpec
import one.mixin.android.tip.wc.SigningWalletPrecheck
import one.mixin.android.tip.wc.WCError
import one.mixin.android.tip.wc.WalletConnect
import one.mixin.android.tip.wc.WalletConnectTIP
import one.mixin.android.tip.wc.internal.Chain
import one.mixin.android.tip.wc.internal.WCEthereumTransaction
import one.mixin.android.tip.wc.internal.evmChainList
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.ui.common.BottomSheetViewModel
import one.mixin.android.ui.common.VerifyBottomSheetDialogFragment
import one.mixin.android.ui.common.biometric.BiometricBottomSheetDialogFragment
import one.mixin.android.ui.common.info.createMenuLayout
import one.mixin.android.ui.common.info.menu
import one.mixin.android.ui.common.info.menuList
import one.mixin.android.ui.common.profile.ProfileBottomSheetDialogFragment
import one.mixin.android.ui.common.showUserBottom
import one.mixin.android.ui.conversation.ConversationActivity
import one.mixin.android.ui.conversation.web.PermissionBottomSheetDialogFragment
import one.mixin.android.ui.conversation.web.PermissionBottomSheetDialogFragment.Companion.PERMISSION_AUDIO
import one.mixin.android.ui.conversation.web.PermissionBottomSheetDialogFragment.Companion.PERMISSION_VIDEO
import one.mixin.android.ui.forward.ForwardActivity
import one.mixin.android.ui.landing.LandingActivity
import one.mixin.android.ui.home.web3.showGasCheckAndBrowserBottomSheetDialogFragment
import one.mixin.android.ui.player.MusicActivity
import one.mixin.android.ui.player.MusicService
import one.mixin.android.ui.player.MusicService.Companion.MUSIC_PLAYLIST
import one.mixin.android.ui.player.collapse as collapsePlayer
import one.mixin.android.ui.qr.QRCodeProcessor
import one.mixin.android.ui.setting.SettingActivity
import one.mixin.android.ui.setting.SettingActivity.Companion.ARGS_SUCCESS
import one.mixin.android.ui.tip.wc.WalletConnectActivity
import one.mixin.android.ui.tip.wc.sessionproposal.PeerUI
import one.mixin.android.ui.tip.wc.showWalletConnectBottomSheetDialogFragment
import one.mixin.android.ui.url.UrlInterpreterActivity
import one.mixin.android.util.GsonHelper
import one.mixin.android.util.SystemUIManager
import one.mixin.android.util.getCountry
import one.mixin.android.util.getLanguage
import one.mixin.android.util.isFollowSystem
import one.mixin.android.util.reportException
import one.mixin.android.util.image.withDiskCacheFile
import one.mixin.android.util.rxpermission.RxPermissions
import one.mixin.android.vo.App
import one.mixin.android.vo.AppCap
import one.mixin.android.vo.AppCardData
import one.mixin.android.vo.ForwardAction
import one.mixin.android.vo.ForwardMessage
import one.mixin.android.vo.RecentSearch
import one.mixin.android.vo.RecentSearchType
import one.mixin.android.vo.ShareCategory
import one.mixin.android.web3.convertWcLink
import one.mixin.android.web3.js.DAppMethod
import one.mixin.android.web3.js.InjectedWalletSession
import one.mixin.android.web3.js.JsInjectorClient
import one.mixin.android.web3.js.JsSignMessage
import one.mixin.android.web3.js.SolanaTxSource
import one.mixin.android.web3.js.SwitchChain
import one.mixin.android.web3.js.Web3Signer
import one.mixin.android.web3.js.WalletErrorCode
import one.mixin.android.widget.BottomSheet
import one.mixin.android.widget.FailLoadView
import one.mixin.android.widget.MixinWebView
import one.mixin.android.widget.SuspiciousLinkView
import one.mixin.android.widget.WebControlView
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class WebFragment : BaseFragment() {
    companion object {
        const val TAG = "WebFragment"
        private const val FILE_CHOOSER = 0x01
        private const val CONTEXT_MENU_ID_SCAN_IMAGE = 0x11
        private const val CONTEXT_MENU_ID_SAVE_IMAGE = 0x12
        private const val CONTEXT_MENU_ID_COPY_LINK = 0x13
        const val URL = "url"
        const val CONVERSATION_ID = "conversation_id"
        const val ARGS_APP = "args_app"
        const val ARGS_APP_CARD = "args_app_card"
        const val ARGS_INDEX = "args_index"
        const val ARGS_SHAREABLE = "args_shareable"
        const val ARGS_SAVE_NAME = "args_save_name"
        const val ARGS_INJECTABLE = "args_injectable"
        const val ARGS_FIXED_TITLE = "args_fixed_title"
        const val themeColorScript =
            """
            (function() {
                var metas = document.getElementsByTagName('meta');
                for (var i = 0; i < metas.length; i++) {
                    if (metas[i].getAttribute('name') === 'theme-color' && metas[i].hasAttribute('content')) {
                        return metas[i].getAttribute('content');
                    }
                }
                return '';
            }) ();
            """

        fun newInstance(
            bundle: Bundle,
        ) = WebFragment().apply {
            arguments = bundle
        }
    }

    private val bottomViewModel by viewModels<BottomSheetViewModel>()
    private val url: String by lazy {
        arguments?.getString(URL).orEmpty()
    }
    private val conversationId: String? by lazy {
        arguments?.getString(CONVERSATION_ID)
    }
    private var app: App? = null
    private var supportPage = false
    private val appCard: AppCardData? by lazy {
        arguments?.getParcelableCompat(ARGS_APP_CARD, AppCardData::class.java)
    }
    private val shareable: Boolean by lazy {
        arguments?.getBoolean(ARGS_SHAREABLE, true) ?: true
    }

    private val injectable: Boolean by lazy {
        arguments?.getBoolean(ARGS_INJECTABLE, true) ?: true
    }
    private val fixedTitle: String? by lazy {
        arguments?.getString(ARGS_FIXED_TITLE)
    }

    private var currentUrl: String? = null
    private var currentTitle: String? = null
    private var isFinished: Boolean = false
    private val processor = QRCodeProcessor()
    private var webAppInterface: WebAppInterface? = null
    private var index: Int = -1

    fun resetIndex(removedIndex: Int) {
        when {
            this.index == removedIndex -> {
                this.index = -1
                arguments?.putInt(ARGS_INDEX, this.index)
            }
            this.index > removedIndex -> {
                this.index -= 1
                arguments?.putInt(ARGS_INDEX, this.index)
            }
        }
    }

    @Inject
    lateinit var tip: Tip

    private lateinit var getPermissionResult: ActivityResultLauncher<Pair<App, AuthorizationResponse>>

    override fun onCreateContextMenu(
        menu: ContextMenu,
        v: View,
        menuInfo: ContextMenu.ContextMenuInfo?,
    ) {
        super.onCreateContextMenu(menu, v, menuInfo)
        webView.hitTestResult.let {
            when (it.type) {
                WebView.HitTestResult.IMAGE_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    menu.add(0, CONTEXT_MENU_ID_SCAN_IMAGE, 0, R.string.Extract_QR_Code)
                    menu[0].setOnMenuItemClickListener { menu ->
                        onContextItemSelected(menu)
                        return@setOnMenuItemClickListener true
                    }
                    menu.add(0, CONTEXT_MENU_ID_SAVE_IMAGE, 1, R.string.Save_image)
                    menu[1].setOnMenuItemClickListener { menu ->
                        onContextItemSelected(menu)
                        return@setOnMenuItemClickListener true
                    }
                }
                WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.ANCHOR_TYPE -> {
                    menu.add(0, CONTEXT_MENU_ID_COPY_LINK, 0, R.string.Copy_link)
                    menu[0].setOnMenuItemClickListener { _ ->
                        requireContext().getClipboardManager().setPrimaryClip(
                            ClipData.newPlainText(
                                null,
                                it.extra,
                            ),
                        )
                        toast(R.string.copied_to_clipboard)
                        return@setOnMenuItemClickListener true
                    }
                }
                else -> Timber.d("App does not yet handle target type: ${it.type}")
            }
        }
    }

    override fun onBackPressed(): Boolean {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    override fun onContextItemSelected(item: MenuItem): Boolean {
        webView.hitTestResult.let {
            val url = it.extra
            if (item.itemId == CONTEXT_MENU_ID_SCAN_IMAGE) {
                lifecycleScope.launch {
                    try {
                        val result =
                            withContext(Dispatchers.IO) {
                                val loader = requireContext().imageLoader
                                val request = ImageRequest.Builder(requireContext()).data(url).build()
                                loader.execute(request)
                            }

                        if (isDetached) return@launch
                        if (result !is SuccessResult) return@launch
                        val bitmap = result.image.toBitmap()
                        processor.detect(
                            lifecycleScope,
                            bitmap,
                            onSuccess = { result ->
                                result.openAsUrlOrQrScan(
                                    requireActivity(),
                                    parentFragmentManager,
                                    lifecycleScope,
                                )
                            },
                            onFailure = {
                                if (isAdded) toast(R.string.can_not_recognize_qr_code)
                            },
                        )
                    } catch (e: Exception) {
                        if (isAdded) toast(R.string.can_not_recognize_qr_code)
                    }
                }
                return true
            } else if (item.itemId == CONTEXT_MENU_ID_SAVE_IMAGE) {
                saveImageFromUrl(url)
            }
        }
        return super.onContextItemSelected(item)
    }

    private lateinit var pickMedia: ActivityResultLauncher<PickVisualMediaRequest>

    override fun onAttach(context: Context) {
        super.onAttach(context)
        getPermissionResult = registerForActivityResult(SettingActivity.PermissionContract(), requireActivity().activityResultRegistry, ::callbackPermission)
        pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia(), requireActivity().activityResultRegistry, ::callbackPicker)
    }

    var uploadMessage: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        index = arguments?.getInt(ARGS_INDEX, -1) ?: -1
    }

    private var _binding: FragmentWebBinding? = null
    private val binding get() = requireNotNull(_binding)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentWebBinding.inflate(layoutInflater, container, false)
        return binding.root
    }

    private lateinit var contentView: ViewGroup
    private lateinit var webView: MixinWebView

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        if (url.isBlank()) {
            val webActivity = activity as? WebActivity
            if (webActivity != null) {
                webActivity.handleInvalidWebFragment(this)
            } else {
                parentFragmentManager.beginTransaction()
                    .remove(this)
                    .commitAllowingStateLoss()
                if (parentFragmentManager.fragments.none { it != this }) {
                    activity?.finish()
                }
            }
            return
        }
        if (activity is LandingActivity) {
            applySafeTopPadding(view)
        }
        contentView = binding.containerView
        webView =
            if (index >= 0 && index < clips.size) {
                clips[index].let { clip ->
                    binding.titleTv.text = clip.name
                    clip.icon?.let { icon ->
                        this.icon = icon
                        binding.iconIv.isVisible = true
                        binding.iconIv.setImageBitmap(icon)
                    }
                    isFinished = clip.isFinished
                    clip.webView ?: MixinWebView(MixinApplication.get().contextWrapper)
                }
            } else {
                MixinWebView(MixinApplication.get().contextWrapper)
            }
        if (webView.parent != null) {
            (webView.parent as? ViewGroup)?.removeView(webView)
        }
        binding.webLl.addView(webView, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        binding.webControl.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = requireContext().dpToPx(6f)
        }
        if (!injectable) {
            binding.titleVa.displayedChild = 1
            binding.webControl.isVisible = false
            binding.webClose.isVisible = true
        } else {
            binding.titleVa.displayedChild = 0
            binding.webControl.isVisible = true
            binding.webClose.isVisible = false
        }
        registerForContextMenu(webView)

        WebView.setWebContentsDebuggingEnabled(
            defaultSharedPreferences.getBoolean(
                Constants.Debug.WEB_DEBUG,
                false,
            ),
        )

        app = arguments?.getParcelableCompat(ARGS_APP, App::class.java)
        supportPage = isSupportBotPage(app?.appId, url)
        if (supportPage) {
            showSupportHeader()
        }

        initView()

        val card = appCard
        if (card != null) {
            checkAppCard(card)
        } else {
            loadWebView()
        }
    }

    private fun applySafeTopPadding(rootView: View) {
        val originalPaddingTop: Int = rootView.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { v: View, insets: WindowInsetsCompat ->
            val topInset: Int = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            v.setPadding(v.paddingLeft, originalPaddingTop + topInset, v.paddingRight, v.paddingBottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootView)
    }

    private fun checkAppCard(appCard: AppCardData) =
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            if (appCard.appId != null) {
                app = bottomViewModel.getAppAndCheckUser(appCard.appId, appCard.updatedAt)
                if (url.matchResourcePattern(app?.resourcePatterns)) {
                    controlSuspiciousView(false)
                    loadWebView()
                } else {
                    controlSuspiciousView(true)
                }
            } else {
                loadWebView()
            }
        }

    private fun controlSuspiciousView(show: Boolean) {
        _binding?.apply {
            suspiciousLinkView.isVisible = show
            if (show) {
                pb.isVisible = false
            }
        }
    }

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var originalSystemUiVisibility = 0
    private var originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    @SuppressLint("SetJavaScriptEnabled")
    private fun initView() {
        activity?.window?.let { window->
            SystemUIManager.lightUI(window , requireContext().isNightMode().not())
        }
        binding.suspiciousLinkView.listener =
            object : SuspiciousLinkView.SuspiciousListener {
                override fun onBackClick() {
                    requireActivity().finish()
                }

                override fun onContinueClick() {
                    loadWebView()
                    controlSuspiciousView(false)
                }
            }
        binding.failLoadView.contactTv.isInvisible = app == null
        binding.failLoadView.listener =
            object : FailLoadView.FailLoadListener {
                override fun onReloadClick() {
                    refresh()
                }

                override fun onContactClick() {
                    app?.let { app ->
                        lifecycleScope.launch {
                            val user = bottomViewModel.refreshUser(app.creatorId)
                            if (user != null) {
                                if (app.creatorId == Session.getAccountId()) {
                                    ProfileBottomSheetDialogFragment.newInstance()
                                        .showNow(parentFragmentManager, ProfileBottomSheetDialogFragment.TAG)
                                    return@launch
                                }

                                ConversationActivity.show(requireContext(), recipientId = app.creatorId)
                                this@WebFragment.requireActivity().finish()
                            }
                        }
                    }
                }
            }

        binding.webControl.callback =
            object : WebControlView.Callback {
                override fun onMoreClick() {
                    showBottomSheet()
                }

                override fun onCloseClick() {
                    requireActivity().finish()
                }
            }
        binding.webClose.setOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        webView.settings.textZoom = 100
        webView.settings.mixedContentMode =
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.userAgentString =
            webView.settings.userAgentString + " Mixin/" + BuildConfig.VERSION_NAME + " GOOGLE_PAY_SUPPORTED"
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
            WebSettingsCompat.setPaymentRequestEnabled(webView.settings, true)
        }

        webView.webViewClient =
            WebViewClientImpl(
                object : WebViewClientImpl.OnPageFinishedListener {
                    override fun onPageFinished() {
                        reloadTheme()
                    }
                },
                conversationId,
                MixinApplication.appContext,
                this,
                this.parentFragmentManager,
                requireActivity().activityResultRegistry,
                injectable,
                lifecycleScope,
                { url ->
                    currentUrl = url
                    isFinished = true
                },
                { title, url ->
                    currentUrl = url
                    currentTitle = title
                },
                { errorCode, _, failingUrl ->
                    currentUrl = failingUrl
                    if (errorCode == ERROR_HOST_LOOKUP ||
                        errorCode == ERROR_CONNECT ||
                        errorCode == ERROR_IO ||
                        errorCode == ERROR_TIMEOUT
                    ) {
                        _binding?.apply {
                            val descriptionRes =
                                if (isBot()) {
                                    R.string.web_bot_cannot_reached_desc
                                } else {
                                    R.string.web_cannot_reached_desc
                                }
                            failLoadView.webFailDescription.text =
                                getString(
                                    descriptionRes,
                                    webLoadErrorTarget(app, failingUrl),
                                )
                            failLoadView.isVisible = true
                        }
                    }
                },
            )

        webView.webChromeClient =
            object : WebChromeClient() {
                override fun onShowCustomView(
                    view: View,
                    requestedOrientation: Int,
                    callback: CustomViewCallback?,
                ) {
                    onShowCustomView(view, callback)
                }

                override fun onShowCustomView(
                    view: View,
                    callback: CustomViewCallback?,
                ) {
                    if (customView != null || !isAdded) {
                        customViewCallback?.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    originalSystemUiVisibility = requireActivity().window.decorView.systemUiVisibility
                    originalOrientation = requireActivity().requestedOrientation

                    binding.customViewContainer.addView(view)
                    binding.customViewContainer.isVisible = true
                    binding.webLl.isVisible = false
                    binding.webControl.isVisible = false

                    requireActivity().window.decorView.systemUiVisibility =
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_IMMERSIVE
                    requireActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }

                override fun onHideCustomView() {
                    if (customView == null) {
                        return
                    }
                    _binding?.apply {
                        customViewContainer.isVisible = false
                        webLl.isVisible = true
                        webControl.isVisible = !webClose.isVisible && !supportPage
                        customViewContainer.removeView(customView)
                    }

                    customView = null

                    requireActivity().window.decorView.systemUiVisibility = originalSystemUiVisibility
                    requireActivity().requestedOrientation = originalOrientation

                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                }

                override fun onReceivedTitle(
                    view: WebView?,
                    title: String?,
                ) {
                    super.onReceivedTitle(view, title)
                    if (!isBot()) {
                        _binding?.titleTv?.text = fixedTitle ?: title
                        if (once) {
                            once = false
                            val saveName = arguments?.getBoolean(ARGS_SAVE_NAME, false) ?: false
                            if (saveName) {
                                saveName(title, url)
                            }
                        }
                    }
                }

                private var once: Boolean = true

                private fun saveName(name: String?, url: String) {
                    val sp = requireContext().defaultSharedPreferences
                    val str = sp.getString(PREF_RECENT_SEARCH, null)
                    val searches = if (str.isNullOrBlank()) mutableListOf()
                    else GsonHelper.customGson.fromJson(str, Array<RecentSearch>::class.java)?.toMutableList() ?: mutableListOf()
                    val recent = RecentSearch(RecentSearchType.LINK, title = name, subTitle = url)
                    searches.remove(recent)
                    searches.add(0, recent)
                    sp.putString(PREF_RECENT_SEARCH, GsonHelper.customGson.toJson(searches.take(4)))
                    RxBus.publish(SearchEvent())
                }

                override fun onReceivedIcon(
                    view: WebView?,
                    icon: Bitmap?,
                ) {
                    super.onReceivedIcon(view, icon)
                    if (!isBot() && fixedTitle == null) {
                        icon?.let {
                            _binding?.apply {
                                iconIv.isVisible = true
                                iconIv.setImageBitmap(it)
                            }
                            this@WebFragment.icon = it
                        }
                    }
                }

                private var lastGrantedUri: String? = null

                override fun onPermissionRequest(request: PermissionRequest?) {
                    request?.let {
                        val permission = mutableListOf<String>()
                        for (code in request.resources) {
                            if (code == PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                                permission.add(Manifest.permission.RECORD_AUDIO)
                            } else if (code == PermissionRequest.RESOURCE_VIDEO_CAPTURE) {
                                permission.add(Manifest.permission.CAMERA)
                            }
                            if (code != PermissionRequest.RESOURCE_VIDEO_CAPTURE && code != PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                                request.deny()
                                lastGrantedUri = null
                                return@let
                            }
                        }
                        if (lastGrantedUri == request.origin.toString()) {
                            request.grant(request.resources)
                            return@let
                        }

                        PermissionBottomSheetDialogFragment.request(
                            binding.titleTv.text.toString(),
                            app?.name,
                            app?.appNumber,
                            *permission.map {
                                if (it == Manifest.permission.RECORD_AUDIO) {
                                    PERMISSION_AUDIO
                                } else {
                                    PERMISSION_VIDEO
                                }
                            }.toIntArray(),
                        )
                            .setCancelAction {
                                lastGrantedUri = null
                                request.deny()
                            }.setGrantedAction {
                                RxPermissions(requireActivity())
                                    .request(*permission.toTypedArray())
                                    .autoDispose(stopScope)
                                    .subscribe(
                                        { granted ->
                                            if (granted) {
                                                lastGrantedUri = request.origin.toString()
                                                request.grant(request.resources)
                                            } else {
                                                lastGrantedUri = null
                                                context?.openPermissionSetting()
                                            }
                                        },
                                        {
                                            lastGrantedUri = null
                                        },
                                    )
                            }.show(parentFragmentManager, PermissionBottomSheetDialogFragment.TAG)
                    }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    if (viewDestroyed()) return false
                    uploadMessage?.onReceiveValue(null)
                    uploadMessage = filePathCallback
                    val intent: Intent? = fileChooserParams?.createIntent()
                    if (fileChooserParams?.isCaptureEnabled == true) {
                        if (intent?.type == "video/*") {
                            PermissionBottomSheetDialogFragment.requestVideo(
                                binding.titleTv.text.toString(),
                                app?.name,
                                app?.appNumber,
                            )
                                .setCancelAction {
                                    uploadMessage?.onReceiveValue(null)
                                    uploadMessage = null
                                }
                                .setGrantedAction {
                                    RxPermissions(requireActivity())
                                        .request(Manifest.permission.CAMERA)
                                        .autoDispose(stopScope)
                                        .subscribe(
                                            { granted ->
                                                if (granted) {
                                                    startActivityForResult(
                                                        Intent(MediaStore.ACTION_VIDEO_CAPTURE),
                                                        FILE_CHOOSER,
                                                    )
                                                } else {
                                                    context?.openPermissionSetting()
                                                }
                                            },
                                            {
                                            },
                                        )
                                }.show(parentFragmentManager, PermissionBottomSheetDialogFragment.TAG)
                            return true
                        } else if (intent?.type == "image/*") {
                            PermissionBottomSheetDialogFragment.requestCamera(
                                binding.titleTv.text.toString(),
                                app?.appNumber,
                                app?.iconUrl,
                            )
                                .setCancelAction {
                                    uploadMessage?.onReceiveValue(null)
                                    uploadMessage = null
                                }.setGrantedAction {
                                    RxPermissions(requireActivity())
                                        .request(Manifest.permission.CAMERA)
                                        .autoDispose(stopScope)
                                        .subscribe(
                                            { granted ->
                                                if (granted) {
                                                    openCamera(getImageUri())
                                                } else {
                                                    context?.openPermissionSetting()
                                                }
                                            },
                                            {
                                            },
                                        )
                                }.show(parentFragmentManager, PermissionBottomSheetDialogFragment.TAG)
                            return true
                        }
                    }
                    pickMedia.launch(
                        when (intent?.type) {
                            "image/*" -> {
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            }
                            "video/*" -> {
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            }
                            else -> {
                                PickVisualMediaRequest()
                            }
                        },
                    )
                    return true
                }

                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?,
                ) {
                    PermissionBottomSheetDialogFragment.requestLocation(
                        binding.titleTv.text.toString(),
                        app?.appNumber,
                        app?.iconUrl,
                    )
                        .setCancelAction {
                            callback?.invoke(origin, false, false)
                        }.setGrantedAction {
                            RxPermissions(requireActivity())
                                .request(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                                .autoDispose(stopScope)
                                .subscribe { granted ->
                                    if (granted) {
                                        callback?.invoke(origin, true, false)
                                    } else {
                                        requireContext().openPermissionSetting()
                                    }
                                }
                        }.show(parentFragmentManager, PermissionBottomSheetDialogFragment.TAG)
                }
            }

        webView.setDownloadListener { url, _, _, _, _ ->
            try {
                startActivity(
                    Intent(ACTION_VIEW).apply {
                        data = url.toUri()
                    },
                )
            } catch (ignored: ActivityNotFoundException) {
            }
        }
    }

    @Override
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?,
    ) {
        if (resultCode == Activity.RESULT_OK && requestCode == REQUEST_CAMERA) {
            imageUri?.let {
                uploadMessage?.onReceiveValue(arrayOf(it))
                imageUri = null
            }
            uploadMessage = null
        } else if (requestCode == FILE_CHOOSER && resultCode == Activity.RESULT_OK) {
            val dataString = data?.dataString
            if (dataString != null) {
                callbackPicker(Uri.parse(dataString))
            } else {
                callbackPicker(null)
            }
        } else {
            uploadMessage?.onReceiveValue(null)
            uploadMessage = null
        }
    }

    private fun showSupportHeader() {
        binding.containerView.setBackgroundResource(R.drawable.bg_upper_round)
        binding.titleVa.background = null
        binding.titleVa.displayedChild = 2
        binding.webControl.isVisible = false
        binding.webClose.isVisible = false
        binding.supportTitle.setSubTitle(getString(R.string.mixin_support), getString(R.string.real_people_real_support))
        binding.supportTitle.rightIv.setOnClickListener { requireActivity().finish() }
    }

    private fun loadWebView() {
        _binding?.let { binding ->
            binding.pb.isVisible = false
            var immersive = false
            app?.capabilities?.let {
                if (it.contains(AppCap.IMMERSIVE.name)) {
                    immersive = true
                }
            }
            app?.name?.let { binding.titleTv.text = it }
            fixedTitle?.let {
                binding.titleTv.text = it
                binding.iconIv.isVisible = false
                binding.webControl.hideMore()
            }
            if (fixedTitle == null) app?.iconUrl?.let {
                binding.iconIv.isVisible = true
                binding.iconIv.loadImage(it)
                binding.titleTv.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    marginStart = requireContext().dpToPx(10f)
                }
            }
            binding.titleVa.isGone = immersive && !supportPage

            val pageView = webView
            pageView.onTipRequest = ::handleTipRequest
            webAppInterface =
                WebAppInterface(
                    MixinApplication.appContext,
                    conversationId,
                    immersive,
                    reloadThemeAction = { reloadTheme() },
                    playlistAction = { showPlaylist(it) },
                    closeAction = {
                        lifecycleScope.launch {
                            closeSelf()
                        }
                    },
                    getTipAddressAction = { chainId, callback ->
                        pageView.onTipRequest?.invoke(chainId, null, callback)
                    },
                    tipSignAction = { chainId, message, callback ->
                        pageView.onTipRequest?.invoke(chainId, message, callback)
                    },
                    getAssetAction = { ids, callback ->
                        getAssets(ids, callback)
                    },
                    signBotSignature = { appId, reloadPublicKey, metho, path, body, callbackFunction ->
                        botSign(appId, reloadPublicKey, metho, path, body, callbackFunction)
                    },
                    openInBrowserAction = { url ->
                        openInBrowser(url)
                    },
                    verifyPinAction = { callback ->
                        verifyPin(callback)
                    },
                )
            webAppInterface?.let { webView.addJavascriptInterface(it, "MixinContext") }
            pageView.onWalletMessage =
                Web3Interface(
                    scope = viewLifecycleOwner.lifecycleScope,
                    currentSession = { pageView.walletSession },
                    selectWallet = bottomViewModel::selectDappWallet,
                    onWalletActionSuccessful = { e ->
                        webView.evaluateJavascript(e, Timber::d)
                    },
                    onWalletActionError = { network, id, code, message ->
                        webView.evaluateJavascript(walletErrorScript(network, id, code, message)) {}
                    },
                    onBrowserSign = { message, onReviewDismissed ->
                        val session = webView.walletSession
                        if (!viewDestroyed()) {
                            showGasCheckAndBrowserBottomSheetDialogFragment(
                                requireActivity(),
                                message,
                                currentUrl = currentUrl,
                                currentTitle = currentTitle,
                                onReject = {
                                    if (!viewDestroyed() && webView.walletSession === session) {
                                        webView.evaluateJavascript(
                                            walletErrorScript(
                                                message.network,
                                                message.callbackId,
                                                WalletErrorCode.USER_REJECTED_REQUEST,
                                                "User rejected the request",
                                            ),
                                        ) {}
                                    }
                                },
                                onDone = { callback ->
                                    lifecycleScope.launch {
                                        if (!viewDestroyed() && webView.walletSession === session && callback != null) {
                                            webView.evaluateJavascript(callback) {}
                                        }
                                    }
                                },
                                onDismiss = { signed ->
                                    if (!viewDestroyed()) onReviewDismissed(signed)
                                },
                            )
                        }
                    },
                    onEmptyAddress = { network ->
                        toast(getString(R.string.not_support_network, network))
                    },
                    onSigningWalletBlocked = { precheck ->
                        lifecycleScope.launch {
                            if (viewDestroyed()) return@launch
                            WalletConnectActivity.show(
                                requireActivity(),
                                WCError(precheck.toException(requireContext())),
                            )
                        }
                    },
                )::postMessage
            val extraHeaders = HashMap<String, String>()
            conversationId?.let {
                extraHeaders[Mixin_Conversation_ID_HEADER] = it
            }
            if (isFinished) {
                if (index >= 0) {
                    refreshByLuminance(requireContext().isNightMode(), clips[index].titleColor)
                }
                return
            } else if (webView.url != null) {
                webView.reload()
                return
            }
            webView.loadUrl(url, extraHeaders)
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
                WebSettingsCompat.setWebAuthenticationSupport(
                    webView.settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP,
                )
                Log.e(
                    "WebFragment",
                    "getWebAuthenticationSupport result: " + WebSettingsCompat.getWebAuthenticationSupport(
                        webView.settings
                    ),
                )
            } else {
                Log.e("WebFragment", "WebView does not support passkeys.")
            }
        }
    }

    private fun openInBrowser(url: String): Boolean {
        if (viewDestroyed()) return false
        val browserUrl = url.toOpenInBrowserUrlOrNull() ?: return false
        val context = context ?: return false
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch
            context.openInBrowser(
                browserUrl,
                Bundle().apply {
                    putString("Mixin", BuildConfig.VERSION_NAME)
                },
            )
        }
        return true
    }

    private fun closeSelf() {
        if (viewDestroyed()) return
        requireActivity().finish()
    }

    private fun showPlaylist(playlist: Array<String>) {
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            if (!checkFloatingPermission()) return@launch

            MusicService.playUrls(requireContext(), playlist)
            if (checkFloatingPermission()) {
                collapsePlayer(MUSIC_PLAYLIST)
            } else {
                requireActivity().showPipPermissionNotification(
                    MusicActivity::class.java,
                    getString(R.string.web_floating_permission),
                )
            }
        }
    }

    private fun reloadTheme() {
        if (viewDestroyed()) return

        lifecycleScope.launch {
            webView.evaluateJavascript(themeColorScript) {
                setStatusBarColor(it)
            }
        }
    }

    private fun handleTipRequest(chainId: String, message: String?, callbackFunction: String) {
        if (!isValidJavaScriptCallback(callbackFunction) || !WalletConnect.isEnabled()) return
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch
            val session = webView.walletSession
            fun respond(value: String) {
                if (!viewDestroyed() && webView.walletSession === session) {
                    webView.evaluateJavascript("$callbackFunction(${JSONObject.quote(value)})") {}
                }
            }
            if (!chainId.isUUID()) {
                respond("")
                return@launch
            }
            val walletId = session.wallet?.walletId ?: Web3Signer.currentWalletIdSnapshot()
            val precheck = bottomViewModel.selectDappWallet(walletId)
            if (viewDestroyed() || webView.walletSession !== session) return@launch
            if (precheck is SigningWalletPrecheck.Blocked) {
                respond("")
                WalletConnectActivity.show(requireActivity(), WCError(precheck.toException(requireContext())))
                return@launch
            }
            val eligible = precheck as SigningWalletPrecheck.Eligible
            val request = WalletConnectTIP(walletId, getPeerUI(eligible.addresses.evm), message)
            showWalletConnectBottomSheetDialogFragment(
                tip,
                requireActivity(),
                if (message == null) WalletConnect.RequestType.SessionProposal else WalletConnect.RequestType.SessionRequest,
                WalletConnect.Version.TIP,
                topic = null,
                tipRequest = request,
                onReject = { respond("") },
                callback = { spendKey ->
                    val value = try {
                        Web3Signer.withSigningWallet(walletId) {
                            val priv = requireNotNull(CryptoWalletHelper.getWeb3PrivateKey(requireContext(), spendKey, chainId))
                            if (message == null) CryptoWalletHelper.privateKeyToAddress(priv, chainId)
                            else TipSignSpec.Ecdsa.Secp256k1.sign(priv, message.toByteArray())
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.d(e, "TIP wallet request failed")
                        ""
                    }
                    withContext(Dispatchers.Main) {
                        if (!viewDestroyed() && webView.walletSession === session) {
                            if (value.isNotEmpty() && (session.wallet == null || session.wallet?.walletId == walletId)) {
                                session.bind(eligible)
                                respond(value)
                            } else {
                                respond("")
                            }
                        }
                    }
                },
            )
        }
    }


    private fun getAssets(
        ids: Array<String>,
        callbackFunction: String,
    ) {
        if (!isValidJavaScriptCallback(callbackFunction)) return
        if (viewDestroyed()) return

        lifecycleScope.launch {
            if (app == null) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }

            val sameHost =
                try {
                    Uri.parse(webView.url).host == Uri.parse(app?.homeUri ?: "").host
                } catch (e: Exception) {
                    false
                }
            if (!sameHost) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }
            val isValid = ids.isEmpty() || ids.all { it.isUUID() }
            if (!isValid) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }
            val appId = app!!.appId
            val isVerified = isVerifiedBot(appId)
            val auth = if (isVerified) null else bottomViewModel.getAuthorizationByAppId(appId)
            val result =
                if (isVerified || auth?.scopes?.contains("ASSETS:READ") == true) {
                    val tokens =
                        if (ids.isEmpty()) {
                            bottomViewModel.tokenEntry()
                        } else {
                            bottomViewModel.tokenEntry(ids)
                        }
                    GsonHelper.customGson.toJson(tokens)
                } else {
                    "[]"
                }
            webView.evaluateJavascript("$callbackFunction(${JSONObject.quote(result)})") {}
        }
    }

    private fun botSign(appId: String, reloadPublicKey: Boolean, method: String, path: String, body: String, callbackFunction: String) {
        if (!isValidJavaScriptCallback(callbackFunction)) return
        if (viewDestroyed()) return

        if (appId != app?.appId) {
            webView.evaluateJavascript("$callbackFunction('[]')") {}
            return
        }
        lifecycleScope.launch {
            val app = bottomViewModel.findAndSync(appId)
            if (app == null) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }
            if (!isVerifiedBot(appId)) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }
            if (webView.url?.matchResourcePattern(app.resourcePatterns) != true) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                bottomViewModel.refreshUser(appId, true)
                return@launch
            }
            val publicKey = bottomViewModel.getBotPublicKey(appId, defaultSharedPreferences, reloadPublicKey)
            if (publicKey.isNullOrBlank()) {
                webView.evaluateJavascript("$callbackFunction('[]')") {}
                return@launch
            }
            val (ts, signature) = getBotSignature(publicKey, method, path, body)
            webView.evaluateJavascript("$callbackFunction(${JSONObject.quote(ts.toString())}, ${JSONObject.quote(signature)})") {}
        }
    }

    private fun verifyPin(callbackFunction: String) {
        if (!isValidJavaScriptCallback(callbackFunction)) return
        if (viewDestroyed()) return

        lifecycleScope.launch {
            if (viewDestroyed()) return@launch
            val currentAppId = app?.appId
            if (currentAppId.isNullOrBlank() || !isVerifiedBot(currentAppId)) {
                webView.evaluateJavascript("$callbackFunction(false)") {}
                return@launch
            }

            VerifyBottomSheetDialogFragment.newInstance().apply {
                setOnResult { success ->
                    lifecycleScope.launch {
                        webView.evaluateJavascript("$callbackFunction($success)") {}
                    }
                }
            }.showNow(parentFragmentManager, VerifyBottomSheetDialogFragment.TAG)
        }
    }

    private suspend fun isVerifiedBot(appId: String): Boolean {
        return bottomViewModel.findUserByAppId(appId)?.isVerified == true ||
            findValueByKey(Constants.Debug.botSignDebugAppKey(appId), false)
    }

    private fun getPeerUI(account: String): PeerUI {
        val a = app
        return if (a != null) {
            PeerUI(
                uri = a.homeUri,
                name = a.name,
                icon = a.iconUrl,
                desc = a.description,
                account = account,
            )
        } else {
            PeerUI(
                uri = webView.url ?: url,
                name = webView.title ?: "",
                icon = "",
                desc = "",
                account = account,
            )
        }
    }

    private var imageUri: Uri? = null

    private fun getImageUri(): Uri {
        if (imageUri == null) {
            imageUri = Uri.fromFile(requireContext().getOtherPath().createImageTemp())
        }
        return imageUri!!
    }

    private fun isBot() = app != null

    private var hold = false
    private var icon: Bitmap? = null

    private fun generateWebClip(): WebClip? {
        val currentUrl = webView.url ?: url
        if (currentUrl.isBlank()) return null
        val v = webView
        if (v.height <= 0) return null
        val screenshot = createBitmap(v.width, v.height, Bitmap.Config.RGB_565)
        val c = Canvas(screenshot)
        c.translate((-v.scrollX).toFloat(), (-v.scrollY).toFloat())
        v.draw(c)

        webAppInterface?.reloadThemeAction = null
        webAppInterface?.playlistAction = null
        webAppInterface = null
        webView.removeJavascriptInterface("MixinContext")
        webView.removeJavascriptInterface("mixin")
        webView.webChromeClient = null
        webView.webViewClient = object : WebViewClient() {}

        return WebClip(
            currentUrl,
            app,
            titleColor,
            app?.name ?: binding.titleTv.text.toString(),
            screenshot,
            icon,
            conversationId,
            appCard?.shareable ?: shareable,
            webView,
            isFinished,
        )
    }

    var titleColor: Int = Color.WHITE

    override fun onDestroyView() {
        if (::webView.isInitialized) {
            webView.onWalletMessage = null
            webView.onTipRequest = null
            webView.stopLoading()
            when {
                hold -> {
                    generateWebClip()?.let { webClip ->
                        holdClip(webClip)
                    }
                }

                index < 0 -> {
                    webView.destroy()
                    webView.webViewClient = object : WebViewClient() {}
                    webView.webChromeClient = null
                }

                else -> {
                    generateWebClip()?.let { webClip ->
                        updateClip(index, webClip)
                    }
                }
            }
            unregisterForContextMenu(webView)
            binding.webLl.removeView(webView)
        }
        progressDialog?.dismiss()
        permissionAlert?.dismiss()
        processor.close()
        if (customView != null) {
            requireActivity().window.decorView.systemUiVisibility = originalSystemUiVisibility
            requireActivity().requestedOrientation = originalOrientation
        }
        super.onDestroyView()
        _binding = null
    }

    private fun showBottomSheet() {
        if (viewDestroyed()) return
        val builder = BottomSheet.Builder(requireActivity())
        val view =
            View.inflate(
                ContextThemeWrapper(requireActivity(), R.style.Custom),
                R.layout.view_web_bottom_menu,
                null,
            )
        val viewBinding = ViewWebBottomMenuBinding.bind(view)
        if (isBot()) {
            app?.let { app ->
                viewBinding.avatar.loadImage(app.iconUrl)
                viewBinding.nameTv.setTextOnly(app.name)
                viewBinding.descTv.text = app.appNumber
                lifecycleScope.launch {
                    bottomViewModel.findUserByAppId(app.appId)?.let { user ->
                        viewBinding.nameTv.setVerifiedName(app.name, user.isVerified == true)
                    }
                }
            }
            viewBinding.avatar.isVisible = true
        } else {
            viewBinding.nameTv.setTextOnly(binding.titleTv.text.toString())
            viewBinding.descTv.text = webView.url
            viewBinding.avatar.isVisible = false
        }
        builder.setCustomView(view)
        val bottomSheet = builder.create()
        viewBinding.closeIv.setOnClickListener { bottomSheet.dismiss() }
        val shareMenu =
            menu {
                title = getString(if (isBot()) R.string.About else R.string.Share)
                icon = if (isBot()) R.drawable.ic_setting_about else R.drawable.ic_web_share
                action = {
                    if (isBot()) {
                        openBot()
                    } else {
                        activity?.let {
                            ShareCompat.IntentBuilder
                                .from(it)
                                .setType("text/plain")
                                .setChooserTitle(webView.title)
                                .setText(webView.url)
                                .startChooser()
                            bottomSheet.dismiss()
                        }
                    }
                    bottomSheet.dismiss()
                }
            }
        val forwardMenu =
            menu {
                title = getString(R.string.Forward)
                icon = R.drawable.ic_web_forward
                action = {
                    if (appCard?.shareable == false || !shareable) {
                        toast(R.string.app_card_shareable_false)
                    } else {
                        val currentUrl = webView.url ?: url
                        if (isBot()) {
                            app?.appId?.let { id ->
                                lifecycleScope.launch {
                                    val app = bottomViewModel.getAppAndCheckUser(id, app?.updatedAt)
                                    if (app !== null && currentUrl.matchResourcePattern(app.resourcePatterns)) {
                                        var webTitle = webView.title
                                        if (webTitle.isNullOrBlank()) {
                                            webTitle = app.name
                                        }
                                        val appCardData =
                                            AppCardData(
                                                app.appId,
                                                app.iconUrl,
                                                "",
                                                null,
                                                webTitle,
                                                app.name,
                                                currentUrl,
                                                app.updatedAt,
                                                null,
                                            )
                                        ForwardActivity.show(
                                            requireContext(),
                                            arrayListOf(
                                                ForwardMessage(
                                                    ShareCategory.AppCard,
                                                    GsonHelper.customGson.toJson(appCardData),
                                                ),
                                            ),
                                            ForwardAction.App.Resultless(),
                                        )
                                    } else {
                                        ForwardActivity.show(requireContext(), currentUrl)
                                    }
                                }
                            }
                        } else {
                            ForwardActivity.show(requireContext(), currentUrl)
                        }
                        bottomSheet.dismiss()
                    }
                }
            }
        val refreshMenu =
            menu {
                title = getString(R.string.Refresh)
                icon = R.drawable.ic_web_refresh
                action = {
                    refresh()
                    bottomSheet.dismiss()
                }
            }
        val openMenu =
            menu {
                title = getString(R.string.Open_in_browser)
                icon = R.drawable.ic_web_browser
                action = {
                    (webView.url ?: currentUrl)?.let {
                        context?.openUrl(it)
                    }
                    bottomSheet.dismiss()
                }
            }
        val scanMenu =
            menu {
                title = getString(R.string.Scan_QR_Code)
                icon = R.drawable.ic_bot_category_scan
                action = {
                    tryScanQRCode()
                    bottomSheet.dismiss()
                }
            }
        val copyMenu =
            menu {
                title = getString(R.string.Copy_link)
                icon = R.drawable.ic_content_copy
                action = {
                    requireContext().getClipboardManager()
                        .setPrimaryClip(ClipData.newPlainText(null, url))
                    toast(R.string.copied_to_clipboard)
                    bottomSheet.dismiss()
                }
            }
        val isHold = isHold()
        val floatingMenu =
            menu {
                title =
                    if (isHold) {
                        getString(R.string.Cancel_Floating)
                    } else {
                        getString(R.string.Floating)
                    }
                icon =
                    if (isHold) {
                        R.drawable.ic_web_floating_cancel
                    } else {
                        R.drawable.ic_web_floating
                    }
                action = {
                    if (isHold) {
                        releaseClip(index)
                        index = -1
                        bottomSheet.dismiss()
                    } else {
                        if (clips.size >= 6) {
                            toast(R.string.web_full)
                            bottomSheet.dismiss()
                        } else if (checkFloatingPermission()) {
                            hold = true
                            bottomSheet.fakeDismiss(false) {
                                requireActivity().finish()
                            }
                        }
                    }
                }
            }
        val viewAuthMenu =
            menu {
                title = getString(R.string.View_Authorization)
                icon = R.drawable.ic_web_floating
                action = {
                    val app = requireNotNull(app)
                    lifecycleScope.launch {
                        bottomSheet.dismiss()
                        val pb =
                            indeterminateProgressDialog(message = R.string.Please_wait_a_bit).apply {
                                setCancelable(false)
                            }
                        val auth = bottomViewModel.getAuthorizationByAppId(app.appId)
                        if (auth == null) {
                            toast(R.string.bot_not_auth_yet)
                            pb.dismiss()
                            return@launch
                        }
                        pb.dismiss()
                        getPermissionResult.launch(Pair(app, auth))
                    }
                }
            }
        val list =
            if (isBot()) {
                menuList {
                    menuGroup {
                        menu(forwardMenu)
                        menu(floatingMenu)
                        menu(refreshMenu)
                    }
                    menuGroup {
                        menu(shareMenu)
                        menu(viewAuthMenu)
                    }
                }
            } else {
                menuList {
                    menuGroup {
                        menu(forwardMenu)
                        menu(shareMenu)
                        menu(floatingMenu)
                        menu(refreshMenu)
                    }
                    menuGroup {
                        menu(scanMenu)
                        menu(copyMenu)
                        menu(openMenu)
                    }
                }
            }
        list.createMenuLayout(requireContext()).let { layout ->
            viewBinding.root.addView(layout)
            val safeBottomHeight = layout.getSafeAreaInsetsBottom()
            layout.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = safeBottomHeight

            }
        }
        bottomSheet.show()
    }

    private fun callbackPermission(data: Intent?) {
        val success = data?.getBooleanExtra(ARGS_SUCCESS, false) ?: false
        if (!success) return

        webView.loadUrl("javascript:localStorage.clear()")
    }

    private fun callbackPicker(uri: Uri?) {
        if (uri != null) {
            uploadMessage?.onReceiveValue(arrayOf(uri))
            uploadMessage = null
        } else {
            uploadMessage?.onReceiveValue(null)
            uploadMessage = null
        }
    }

    private var permissionAlert: AlertDialog? = null

    private fun checkFloatingPermission() =
        requireContext().checkInlinePermissions {
            if (permissionAlert != null && permissionAlert!!.isShowing) return@checkInlinePermissions

            permissionAlert =
                AlertDialog.Builder(requireContext())
                    .setTitle(R.string.app_name)
                    .setMessage(R.string.web_floating_permission)
                    .setPositiveButton(R.string.Settings) { dialog, _ ->
                        try {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${requireContext().packageName}"),
                                ),
                            )
                        } catch (e: Exception) {
                            Timber.e(e)
                        }
                        dialog.dismiss()
                    }.show()
        }

    private fun isHold(): Boolean {
        return index >= 0
    }

    private fun refresh() {
        webView.clearCache(true)
        webView.reload()
        _binding?.failLoadView?.isVisible = false
    }

    private fun openBot() =
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            if (app?.appId != null) {
                val u = bottomViewModel.suspendFindUserById(app?.appId!!)
                if (u != null) {
                    showUserBottom(parentFragmentManager, u, conversationId)
                }
            }
        }

    private var progressDialog: Dialog? = null

    private fun tryScanQRCode() {
        progressDialog =
            indeterminateProgressDialog(message = R.string.Please_wait_a_bit).apply {
                show()
            }
        val bitmap = webView.drawToBitmap()
        processor.detect(
            lifecycleScope,
            bitmap,
            onSuccess = { result ->
                result.openAsUrlOrQrScan(
                    requireActivity(),
                    parentFragmentManager,
                    lifecycleScope,
                )
                progressDialog?.dismiss()
            },
            onFailure = {
                toast(R.string.can_not_recognize_qr_code)
                progressDialog?.dismiss()
            },
        )
    }

    private fun saveImageFromUrl(url: String?) {
        if (viewDestroyed()) return

        fun afterGranted() {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val outFile =
                        requireContext().getPublicPicturePath()
                            .createImageTemp(noMedia = false)
                    val encodingPrefix = "base64,"
                    val prefixIndex = url?.indexOf(encodingPrefix)
                    if (url != null && prefixIndex != null && prefixIndex != -1) {
                        val dataStartIndex = prefixIndex + encodingPrefix.length
                        val imageData =
                            Base64.decode(url.substring(dataStartIndex), Base64.DEFAULT)
                        outFile.copyFromInputStream(ByteArrayInputStream(imageData))
                    } else {
                        if (url == null) return@launch
                        val loader = requireContext().imageLoader
                        val request = ImageRequest.Builder(requireContext()).data(url).build()
                        val result = loader.execute(request)
                        if (result !is SuccessResult) return@launch
                        loader.withDiskCacheFile(result) { cachedFile ->
                            cachedFile.copy(outFile)
                        } ?: return@launch
                    }
                    MediaScannerConnection.scanFile(
                        requireContext(),
                        arrayOf(outFile.toString()),
                        null,
                        null,
                    )
                    withContext(Dispatchers.Main) {
                        if (isAdded) {
                            toast(
                                getString(
                                    R.string.Save_to,
                                    outFile.absolutePath,
                                ),
                            )
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { if (isAdded) toast(R.string.Save_failure) }
                }
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            RxPermissions(requireActivity())
                .request(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                .autoDispose(stopScope)
                .subscribe { granted ->
                    if (granted) {
                        afterGranted()
                    } else {
                        context?.openPermissionSetting()
                    }
                }
        } else {
            afterGranted()
        }
    }

    private fun setStatusBarColor(content: String) {
        try {
            if (content.isEmpty() || content == "\"\"") {
                return
            }
            val color = content.replace("\"", "")
            val c = color.toColorInt()
            val dark = isDarkColor(c)
            refreshByLuminance(dark, c)
        } catch (e: Exception) {
            Timber.e("setStatusBarColor error: ${e.stackTraceToString()} ${content.ifBlank { "" }}")
            context?.let {
                refreshByLuminance(it.isNightMode(), it.colorFromAttribute(R.attr.icon_white))
            }
        }
    }

    private fun refreshByLuminance(
        dark: Boolean,
        color: Int,
    ) {
        if (viewDestroyed() || supportPage) return

        requireActivity().window?.let {
            it.decorView.findViewById<ViewGroup>(R.id.container).setBackgroundColor(color)
            SystemUIManager.setAppearanceLightStatusBars(it, !dark)
        }
        titleColor = color
        binding.titleTv.setTextColor(if (dark) Color.WHITE else Color.BLACK)
        binding.supportTitleTv.setTextColor(if (dark) Color.WHITE else Color.BLACK)
        binding.titleVa.setBackgroundColor(color)
        binding.webControl.mode = dark
    }

    @Suppress("DEPRECATION")
    class WebViewClientImpl(
        private val onPageFinishedListener: OnPageFinishedListener,
        val conversationId: String?,
        private val context: Context,
        private val fragment: Fragment,
        private val fragmentManager: FragmentManager,
        private val registry: ActivityResultRegistry,
        private val inject: Boolean = true,
        private val scope: CoroutineScope,
        private val onFinished: (url: String?) -> Unit,
        private val onWebpageLoaded: (title: String?, url: String?) -> Unit,
        private val onReceivedError: (request: Int?, description: String?, failingUrl: String?) -> Unit,
    ) : WebViewClient() {
        private var redirect = false
        private var loadingError = false
        private val jsInjectorClient by lazy {
            JsInjectorClient()
        }

        private fun closeWebContainer() {
            fragment.activity?.finish()
        }

        override fun onPageStarted(
            view: WebView?,
            url: String?,
            favicon: Bitmap?,
        ) {
            super.onPageStarted(view, url, favicon)
            view ?: return
            view.clearCache(true)
            Timber.e("onPageStarted ${Web3Signer.currentChain.name}")
            // Inject on every page start, including pages reached through
            // shouldOverrideUrlLoading (which sets `redirect`), e.g. a link
            // tapped in the page; each navigation starts a fresh JS context.
            (view as? MixinWebView)?.startWalletPage(url)
            if (inject) {
                val walletView = view as MixinWebView
                view.evaluateJavascript(jsInjectorClient.loadProviderJs(view.context), null)
                view.evaluateJavascript(jsInjectorClient.initJs(view.context, walletView.walletSession.wallet?.addresses?.evm.orEmpty()), null)
            }
            redirect = false
        }

        override fun onPageFinished(
            view: WebView?,
            url: String?,
        ) {
            super.onPageFinished(view, url)
            if (!redirect && !loadingError) {
                onWebpageLoaded.invoke(view?.title, url)
            }
            onPageFinishedListener.onPageFinished()
            onFinished(url)
            redirect = false
            loadingError = false
        }

        override fun onReceivedError(
            view: WebView?,
            errorCode: Int,
            description: String?,
            failingUrl: String?,
        ) {
            super.onReceivedError(view, errorCode, description, failingUrl)
            onReceivedError(errorCode, description, failingUrl)
            loadingError = true
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
        ) {
            error?.let { e ->
                reportException(Exception("$e ${view?.url}"))
            }
            fragment.alert(context.getString(R.string.ssl_cert_invalid))
                .setNegativeButton(R.string.OK) { dialog, _ ->
                    handler?.cancel()
                    dialog.dismiss()
                }.show()
        }

        override fun onPageCommitVisible(
            view: WebView?,
            url: String?,
        ) {
            super.onPageCommitVisible(view, url)
            onPageFinishedListener.onPageFinished()
        }

        private var lastHandleUrl: Pair<String, Long>? = null

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?,
        ): Boolean {
            redirect = true
            if (view == null || request == null) {
                return super.shouldOverrideUrlLoading(view, request)
            }
            val url = request.url.toString()

            if (url.startsWith(Constants.Scheme.WALLET_CONNECT_PREFIX, true) ||
                url.startsWith(Constants.Scheme.MIXIN_WC) ||
                url.startsWith(Constants.Scheme.HTTPS_MIXIN_WC)
            ) {
                val wcUrl = convertWcLink(url)
                if (wcUrl != null) {
                    // handle wallet connect url
                    UrlInterpreterActivity.show(view.context, wcUrl)
                }
                // ignore wallet connect data url
                return true
            }

            if (url.isMixinUrl() || url.isExternalTransferUrl() || url.isLightningUrl()) {
                if (url == lastHandleUrl?.first && System.currentTimeMillis() - (lastHandleUrl?.second ?: 0) <= 1000L) {
                    return true
                }
                lastHandleUrl = Pair<String, Long>(url, System.currentTimeMillis())
                val host = view.url?.run { Uri.parse(this).host }
                url.openAsUrl(
                    context,
                    fragmentManager,
                    scope,
                    host = host,
                    currentConversation = conversationId,
                ) {}
                return true
            }
            val extraHeaders = HashMap<String, String>()
            conversationId?.let {
                extraHeaders[Mixin_Conversation_ID_HEADER] = it
            }
            if (url.isWebUrl()) {
                view.loadUrl(url, extraHeaders)
                return true
            } else {
                try {
                    val context = view.context
                    val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    try {
                        if (!intent.prepareForExternalWebLaunch(context)) {
                            throw ActivityNotFoundException()
                        }
                        context.startActivity(intent)
                        if (request.isForMainFrame) {
                            closeWebContainer()
                        }
                    } catch (e: ActivityNotFoundException) {
                        val fallbackUrl = intent.extras?.getString("browser_fallback_url")
                        if (fallbackUrl != null && isFallbackUrlValid(fallbackUrl)) {
                            view.loadUrl(fallbackUrl, extraHeaders)
                        } else {
                            throw e
                        }
                    }
                } catch (e: Exception) {
                    if (e is ActivityNotFoundException) {
                        // do nothing
                    } else {
                        view.loadUrl(url, extraHeaders)
                    }
                }
            }
            return true
        }

        private fun isFallbackUrlValid(fallbackUrl: String): Boolean {
            try {
                val anyCaseScheme = URI(fallbackUrl).scheme
                val scheme = anyCaseScheme?.lowercase(Locale.US)
                if ("http" == scheme || "https" == scheme) {
                    return true
                } else {
                    Timber.w("Fallback URI uses unsupported scheme: $scheme. Try http or https.")
                }
            } catch (e: URISyntaxException) {
                Timber.w("URISyntaxException parsing fallback URI")
            }
            return false
        }

        interface OnPageFinishedListener {
            fun onPageFinished()
        }
    }

    private fun walletErrorScript(
        network: String,
        id: Long,
        code: Int,
        message: String,
    ): String =
        "mixinwallet.$network.sendError($id, {code: $code, message: ${JSONObject.quote(message)}});"

    internal class Web3Interface(
        private val scope: CoroutineScope,
        private val currentSession: () -> InjectedWalletSession,
        private val selectWallet: suspend (String) -> SigningWalletPrecheck,
        private val onWalletActionSuccessful: (String) -> Unit,
        private val onWalletActionError: (String, Long, Int, String) -> Unit,
        private val onBrowserSign: (JsSignMessage, (Boolean) -> Unit) -> Unit,
        private val onEmptyAddress: (String) -> Unit,
        private val onSigningWalletBlocked: (SigningWalletPrecheck.Blocked) -> Unit = {},
    ) {
        fun postMessage(json: String) {
            val session = currentSession()
            scope.launch {
                if (session !== currentSession()) return@launch
                val obj = runCatching { JSONObject(json) }.getOrNull() ?: return@launch
                val id = obj.optLong("id")
                val network = obj.optString("network")
                val solana = network == Web3Signer.JsSignerNetwork.Solana.name
                if (!solana && network != Web3Signer.JsSignerNetwork.Ethereum.name) return@launch
                try {
                    val method = DAppMethod.fromValue(obj.getString("name"))
                    val walletId = session.wallet?.walletId ?: Web3Signer.currentWalletIdSnapshot()
                    val precheck = if (session.wallet == null && method == DAppMethod.SWITCHETHEREUMCHAIN) {
                        WalletConnect.checkCurrentSigningWallet()
                    } else {
                        selectWallet(walletId)
                    }
                    if (session !== currentSession()) return@launch
                    if (precheck is SigningWalletPrecheck.Blocked) {
                        onWalletActionError(network, id, WalletErrorCode.UNAUTHORIZED, precheck.localizedMessage(MixinApplication.appContext))
                        onSigningWalletBlocked(precheck)
                        return@launch
                    }
                    val wallet = precheck as SigningWalletPrecheck.Eligible
                    if (wallet.walletId != walletId || (session.wallet != null && session.wallet?.walletId != walletId)) {
                        onWalletActionError(network, id, WalletErrorCode.UNAUTHORIZED, "The signing wallet changed")
                        return@launch
                    }
                    val chain = if (solana) Chain.Solana else evmChainList.firstOrNull { it.hexReference == obj.optString("chainId") }
                    if (chain == null) {
                        onWalletActionError(network, id, WalletErrorCode.UNRECOGNIZED_CHAIN, "Unrecognized EVM chain")
                        return@launch
                    }
                    val address = if (solana) wallet.addresses.solana else wallet.addresses.evm
                    if (address.isBlank()) {
                        onEmptyAddress(network)
                        onWalletActionError(network, id, WalletErrorCode.UNAUTHORIZED, "No account is available for $network")
                        return@launch
                    }
                    Web3Signer.withSigningWallet(walletId) {
                        if (session === currentSession()) {
                            if (solana) Web3Signer.useSolana() else Web3Signer.useEvm(chain)
                            handleRequest(method, obj, id, network, chain, session, wallet, address)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Invalid wallet request")
                    val code = if (e is IllegalStateException) WalletErrorCode.UNAUTHORIZED else WalletErrorCode.INVALID_PARAMS
                    onWalletActionError(network, id, code, e.message ?: "Invalid request")
                }
            }
        }

        private fun handleRequest(
            method: DAppMethod,
            obj: JSONObject,
            id: Long,
            network: String,
            chain: Chain,
            session: InjectedWalletSession,
            wallet: SigningWalletPrecheck.Eligible,
            address: String,
        ) {
            val params = obj.optJSONObject("object")
            fun sign(type: Int, data: String? = null, transaction: WCEthereumTransaction? = null, broadcast: Boolean = false) {
                val message = JsSignMessage(
                    id, type, wcEthereumTransaction = transaction, data = data, solanaTxSource = SolanaTxSource.Web,
                    broadcast = broadcast, evmChainId = chain.hexReference, walletId = wallet.walletId,
                )
                onBrowserSign(message) { signed ->
                    if (signed && session === currentSession() && session.wallet == null) session.bind(wallet)
                }
            }
            when (method) {
                DAppMethod.REQUESTACCOUNTS -> {
                    session.bind(wallet)
                    if (network == Web3Signer.JsSignerNetwork.Ethereum.name) {
                        onWalletActionSuccessful("mixinwallet.$network.setAddress(${JSONObject.quote(address)});")
                    }
                    onWalletActionSuccessful("mixinwallet.$network.sendResponse($id, [${JSONObject.quote(address)}]);")
                }
                DAppMethod.SWITCHETHEREUMCHAIN -> {
                    val switchChain = GsonHelper.customGson.fromJson(requireNotNull(params).toString(), SwitchChain::class.java)
                    val target = evmChainList.firstOrNull { it.hexReference == switchChain.chainId }
                    if (target == null || chain == Chain.Solana) {
                        onWalletActionError(network, id, WalletErrorCode.UNRECOGNIZED_CHAIN, "Unrecognized EVM chain")
                        return
                    }
                    Web3Signer.useEvm(target)
                    onWalletActionSuccessful(
                        "mixinwallet.$network.setConfig({ethereum: {chainId: '${target.hexReference}', rpcUrl: ${JSONObject.quote(target.rpcUrl)}}});",
                    )
                    onWalletActionSuccessful("mixinwallet.$network.emitChainChanged('${target.hexReference}');")
                    onWalletActionSuccessful("mixinwallet.$network.sendResponse($id, null);")
                }
                DAppMethod.SIGNMESSAGE, DAppMethod.SIGNPERSONALMESSAGE, DAppMethod.SIGNTYPEDMESSAGE -> {
                    val message = requireNotNull(params)
                    require(chain != Chain.Solana || method == DAppMethod.SIGNMESSAGE) { "Unsupported method for Solana" }
                    if (chain != Chain.Solana) {
                        val from = if (method == DAppMethod.SIGNMESSAGE) message.optString("address", address) else message.getString("address")
                        require(from.equals(address, true)) { "Signing address does not match the selected account" }
                    }
                    when (method) {
                        DAppMethod.SIGNPERSONALMESSAGE -> sign(JsSignMessage.TYPE_PERSONAL_MESSAGE, message.getString("data"))
                        DAppMethod.SIGNTYPEDMESSAGE -> sign(JsSignMessage.TYPE_TYPED_MESSAGE, message.getString("raw"))
                        else -> sign(JsSignMessage.TYPE_MESSAGE, message.getString("data"))
                    }
                }
                DAppMethod.SIGNTRANSACTION -> {
                    val tx = requireNotNull(params)
                    val from = tx.getString("from")
                    require(chain != Chain.Solana && from.equals(address, true)) { "Transaction sender does not match the selected account" }
                    fun optional(key: String) = if (tx.isNull(key)) null else tx.getString(key)
                    sign(
                        JsSignMessage.TYPE_TRANSACTION,
                        transaction = WCEthereumTransaction(
                            from = from,
                            to = tx.getString("to"),
                            nonce = null,
                            gasPrice = null,
                            maxFeePerGas = optional("maxFeePerGas"),
                            maxPriorityFeePerGas = optional("maxPriorityFeePerGas"),
                            gas = optional("gas"),
                            gasLimit = null,
                            value = tx.optString("value", "0x0"),
                            data = optional("data"),
                        ),
                    )
                }
                DAppMethod.SIGNRAWTRANSACTION -> {
                    require(chain == Chain.Solana) { "Unsupported transaction for $network" }
                    val tx = requireNotNull(params)
                    sign(JsSignMessage.TYPE_RAW_TRANSACTION, tx.getString("raw"), broadcast = tx.optBoolean("broadcast", false))
                }
                DAppMethod.SINGIN -> {
                    require(chain == Chain.Solana) { "Unsupported sign-in for $network" }
                    sign(JsSignMessage.TYPE_SIGN_IN, requireNotNull(params).getJSONObject("data").toString())
                }
                DAppMethod.REQUESTPERMISSIONS -> onWalletActionError(network, id, WalletErrorCode.UNSUPPORTED_METHOD, "wallet_requestPermissions is not supported")
                else -> onWalletActionError(network, id, WalletErrorCode.UNSUPPORTED_METHOD, "Unsupported wallet method: ${obj.getString("name")}")
            }
        }
    }

    class WebAppInterface(
        val context: Context,
        val conversationId: String?,
        val immersive: Boolean,
        var reloadThemeAction: (() -> Unit)? = null,
        var playlistAction: ((Array<String>) -> Unit)? = null,
        var closeAction: (() -> Unit)? = null,
        var getTipAddressAction: ((String, String) -> Unit)? = null,
        var tipSignAction: ((String, String, String) -> Unit)? = null,
        var getAssetAction: ((Array<String>, String) -> Unit)? = null,
        var signBotSignature: ((String, Boolean, String, String, String, String) -> Unit)? = null,
        var openInBrowserAction: ((String) -> Boolean)? = null,
        var verifyPinAction: ((String) -> Unit)? = null,
    ) {
        @JavascriptInterface
        fun showToast(toast: String) {
            Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
        }

        @JavascriptInterface
        fun getContext(): String? =
            Gson().toJson(
                MixinContext(
                    conversationId,
                    immersive,
                    appearance =
                        if (context.isNightMode()) {
                            "dark"
                        } else {
                            "light"
                        },
                ),
            )

        @JavascriptInterface
        fun reloadTheme() {
            reloadThemeAction?.invoke()
        }

        @JavascriptInterface
        fun getAssets(
            list: Array<String>,
            callbackFunction: String,
        ) {
            getAssetAction?.invoke(list, callbackFunction)
        }

        @JavascriptInterface
        fun playlist(list: Array<String>) {
            playlistAction?.invoke(list)
        }

        @JavascriptInterface
        fun close() {
            closeAction?.invoke()
        }

        @JavascriptInterface
        fun openInBrowser(url: String): Boolean {
            return openInBrowserAction?.invoke(url) ?: false
        }

        @JavascriptInterface
        fun verifyPin(callbackFunction: String) {
            verifyPinAction?.invoke(callbackFunction)
        }

        @JavascriptInterface
        fun getTipAddress(
            chainId: String,
            callbackFunction: String,
        ) {
            getTipAddressAction?.invoke(chainId, callbackFunction)
        }

        @JavascriptInterface
        fun tipSign(
            chainId: String,
            message: String,
            callbackFunction: String,
        ) {
            tipSignAction?.invoke(chainId, message, callbackFunction)
        }

        @JavascriptInterface
        fun signBotSignature(
            messageBody: Array<String>,
        ) {
            if (messageBody.isEmpty()) {
                return
            }
            val appId = messageBody[0]
            val reloadPublicKey = messageBody[1]
            val method = messageBody[2]
            val path = messageBody[3]
            val body = messageBody[4]
            val callbackFunction = messageBody[5]
            signBotSignature?.invoke(appId, reloadPublicKey.toBoolean(), method, path, body, callbackFunction)
        }
    }

    class MixinContext(
        @SerializedName("conversation_id")
        val conversationId: String?,
        @SerializedName("immersive")
        val immersive: Boolean,
        @SerializedName("app_version")
        val appVersion: String = BuildConfig.VERSION_NAME,
        @SerializedName("appearance")
        val appearance: String,
        @SerializedName("platform")
        val platform: String = "Android",
        @SerializedName("currency")
        val currency: String = Session.getFiatCurrency(),
        @SerializedName("locale")
        val locale: String = getLocale(),
    ) {
        companion object {
            private fun getLocale(): String {
                if (isFollowSystem()) {
                    val locale = MixinApplication.get().resources.configuration.locales.get(0) ?: Locale.getDefault()
                    return "${locale.language}-${locale.country}"
                } else {
                    return "${getLanguage()}-${getCountry()}"
                }
            }
        }
    }
}
