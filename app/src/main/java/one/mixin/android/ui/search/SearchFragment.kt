package one.mixin.android.ui.search

import android.os.Bundle
import android.os.CancellationSignal
import android.os.Parcelable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.timehop.stickyheadersrecyclerview.StickyRecyclerHeadersAdapter
import com.timehop.stickyheadersrecyclerview.StickyRecyclerHeadersDecoration
import com.timehop.stickyheadersrecyclerview.StickyRecyclerHeadersTouchListener
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import one.mixin.android.Constants.Account.PREF_RECENT_USED_BOTS
import one.mixin.android.R
import one.mixin.android.api.handleMixinResponse
import one.mixin.android.databinding.FragmentSearchBinding
import one.mixin.android.databinding.ItemSearchAppBinding
import one.mixin.android.databinding.ItemSearchHeaderBinding
import one.mixin.android.extension.addFragment
import one.mixin.android.extension.defaultSharedPreferences
import one.mixin.android.extension.deserialize
import one.mixin.android.extension.hideKeyboard
import one.mixin.android.extension.isUUID
import one.mixin.android.extension.isValidMao
import one.mixin.android.extension.launchUntilStop
import one.mixin.android.extension.openAsUrlOrWeb
import one.mixin.android.extension.toast
import one.mixin.android.extension.viewDestroyed
import one.mixin.android.session.Session
import one.mixin.android.ui.common.BaseFragment
import one.mixin.android.util.analytics.AnalyticsTracker
import one.mixin.android.ui.common.UserBottomSheetDialogFragment
import one.mixin.android.ui.common.profile.ProfileBottomSheetDialogFragment
import one.mixin.android.ui.common.showUserBottom
import one.mixin.android.ui.conversation.ConversationActivity
import one.mixin.android.ui.home.MainActivity
import one.mixin.android.ui.wallet.WalletActivity
import one.mixin.android.ui.web.WebActivity
import one.mixin.android.util.ErrorHandler
import one.mixin.android.util.viewBinding
import one.mixin.android.vo.ChatMinimal
import one.mixin.android.vo.Dapp
import one.mixin.android.vo.MaoUser
import one.mixin.android.vo.RecentUsedApp
import one.mixin.android.vo.SearchBot
import one.mixin.android.vo.SearchMessageItem
import one.mixin.android.vo.User
import one.mixin.android.vo.market.Market
import one.mixin.android.vo.safe.TokenItem

@AndroidEntryPoint
class SearchFragment : BaseFragment(R.layout.fragment_search) {
    private val searchViewModel by viewModels<SearchViewModel>()

    private val searchAdapter: SearchAdapter by lazy {
        SearchAdapter().apply {
            // Header bounds are cached by position, stale ones would swallow taps on items
            registerAdapterDataObserver(
                object : RecyclerView.AdapterDataObserver() {
                    override fun onChanged() {
                        decoration.invalidateHeaders()
                    }

                    override fun onItemRangeChanged(positionStart: Int, itemCount: Int) {
                        decoration.invalidateHeaders()
                    }
                },
            )
        }
    }
    private val decoration by lazy {
        StickyRecyclerHeadersDecoration(searchAdapter) { binding.searchRv.isStickyHeaderDrawn(searchAdapter, it) }
    }

    companion object {
        const val TAG = "SearchFragment"
        const val SEARCH_DEBOUNCE = 500L
    }

    private var keyword: String? = null
        set(value) {
            if (field != value) {
                field = value
                bindData()
            }
        }

    fun setQueryText(text: String) {
        if (isAdded && text != keyword) {
            if (text.isNotBlank()) {
                showSearch()
            } else {
                showBots()
            }

            searchAdapter.query = text
            keyword = text
        }
    }

    private var searchJob: Job? = null
    private var searchMaoJob: Job? = null
    private var searchUrlJob: Job? = null
    private var messageSearchJob: Job? = null
    private var refreshAssetsJob: Job? = null
    private var chatSearchJob: Job? = null
    private var searchTipJob: Job? = null
    private lateinit var searchChatPopupMenu: SearchChatPopupMenu

    private fun cancelSearchJobs() {
        searchUrlJob?.cancel()
        searchMaoJob?.cancel()
        refreshAssetsJob?.cancel()
        messageSearchJob?.cancel()
        chatSearchJob?.cancel()
        searchTipJob?.cancel()
        searchJob?.cancel()
        searchAdapter.searchingId = false
    }

    fun cancelSearch() {
        cancelSearchJobs()
        (activity as? MainActivity)?.hideSearchLoading()
    }

    fun resetSearch(reloadRecentApps: Boolean = true) {
        searchAdapter.query = ""
        if (keyword != null) {
            keyword = null
        } else {
            bindData(null)
        }
        if (!viewDestroyed()) {
            showBots()
            if (reloadRecentApps) {
                loadRecentUsedApps()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun bindData(keyword: String? = this@SearchFragment.keyword) {
        cancelSearchJobs()
        if (keyword.isNullOrBlank()) {
            searchAdapter.clear()
            (activity as? MainActivity)?.hideSearchLoading()
            return
        }
        searchJob = fuzzySearch(keyword)
    }

    private val appAdapter = AppAdapter()

    private val binding by viewBinding(FragmentSearchBinding::bind)

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        searchChatPopupMenu =
            SearchChatPopupMenu(requireActivity(), lifecycleScope, searchViewModel) {
                chatSearchJob?.cancel()
                chatSearchJob = fuzzySearchChat(keyword)
            }
        view.setOnClickListener {
            if (keyword.isNullOrBlank()) {
                (requireActivity() as MainActivity).closeSearch()
            }
        }
        binding.searchRv.layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
        binding.searchRv.addItemDecoration(decoration)
        binding.searchRv.adapter = searchAdapter
        binding.searchRv.addOnItemTouchListener(
            StickyRecyclerHeadersTouchListener(binding.searchRv, decoration).apply {
                setOnHeaderClickListener { headerView, position, _, e ->

                    if (ItemSearchHeaderBinding.bind(headerView).searchHeaderMore.x > e.rawX) return@setOnHeaderClickListener

                    searchAdapter.getTypeData(position)?.let {
                        val f =
                            SearchSingleFragment.newInstance(
                                arrayListOf<Parcelable>().apply {
                                    addAll(it)
                                },
                                keyword ?: "",
                            )
                        requireActivity().addFragment(this@SearchFragment, f, SearchSingleFragment.TAG, R.id.container)
                        binding.searchRv.hideKeyboard()
                    }
                }
            },
        )

        binding.appRv.layoutManager = GridLayoutManager(requireContext(), 4)
        appAdapter.appListener =
            object : AppListener {
                override fun onItemClick(app: RecentUsedApp) {
                    (requireActivity() as MainActivity).closeSearch()
                    ConversationActivity.show(requireContext(), null, app.appId)
                }
            }
        binding.appRv.adapter = appAdapter

        if (keyword.isNullOrBlank()) {
            showBots()
        } else {
            showSearch()
        }

        searchAdapter.onItemClickListener =
            object : OnSearchClickListener {
                override fun onTipClick() {
                    binding.searchRv.hideKeyboard()
                    searchTipJob?.cancel()
                    searchAdapter.searchingId = true
                    val query = searchAdapter.query
                    searchTipJob =
                        viewLifecycleOwner.launchUntilStop {
                        try {
                            handleMixinResponse(
                                invokeNetwork = { searchViewModel.search(query) },
                                successBlock = { r ->
                                    r.data?.let { data ->
                                        if (data.userId == Session.getAccountId()) {
                                            ProfileBottomSheetDialogFragment.newInstance().showNow(
                                                parentFragmentManager,
                                                UserBottomSheetDialogFragment.TAG,
                                            )
                                        } else {
                                            searchViewModel.insertUser(user = data)
                                            showUserBottom(parentFragmentManager, data, botEntrySource = AnalyticsTracker.BotSource.SEARCH_MAO_NAME)
                                        }
                                    }
                                },
                                failureBlock = { r ->
                                    if (r.errorCode == ErrorHandler.NOT_FOUND) {
                                        toast(R.string.User_not_found)
                                        true
                                    } else {
                                        false
                                    }
                                },
                            )
                        } finally {
                            searchAdapter.searchingId = false
                        }
                    }
                }

                override fun onUrlClick(url: String) {
                    url.openAsUrlOrWeb(requireContext(), null, parentFragmentManager, lifecycleScope)
                }

                override fun onAssetClick(tokenItem: TokenItem) {
                    activity?.let { WalletActivity.showWithToken(it, tokenItem, WalletActivity.Destination.Transactions) }
                }

                override fun onMarketClick(market: Market) {
                    // Todo
                }

                override fun onDappClick(dapp: Dapp) {
                    // Todo
                }

                override fun onMessageClick(message: SearchMessageItem) {
                    binding.searchRv.hideKeyboard()
                    val f = SearchMessageFragment.newInstance(message, keyword ?: "")
                    requireActivity().addFragment(this@SearchFragment, f, SearchMessageFragment.TAG, R.id.container)
                }

                override fun onChatClick(chatMinimal: ChatMinimal) {
                    binding.searchRv.hideKeyboard()
                    if (chatMinimal.isBot()) {
                        AnalyticsTracker.trackOpenBotConversation(AnalyticsTracker.BotSource.SEARCH_KEY_CONVERSATION, chatMinimal.ownerIdentityNumber)
                    }
                    context?.let { ctx -> ConversationActivity.show(ctx, chatMinimal.conversationId) }
                }

                override fun onUserClick(user: MaoUser) {
                    binding.searchRv.hideKeyboard()
                    if (user.userId == Session.getAccountId()) {
                        ProfileBottomSheetDialogFragment.newInstance().showNow(
                            parentFragmentManager,
                            UserBottomSheetDialogFragment.TAG,
                        )
                        return
                    }
                    context?.let { ctx -> ConversationActivity.show(ctx, null, user.userId) }
                }

                override fun onUserClick(user: User) {
                    binding.searchRv.hideKeyboard()
                    if (user.userId == Session.getAccountId()) {
                        ProfileBottomSheetDialogFragment.newInstance().showNow(
                            parentFragmentManager,
                            UserBottomSheetDialogFragment.TAG,
                        )
                        return
                    }
                    context?.let { ctx -> ConversationActivity.show(ctx, null, user.userId) }
                }

                override fun onMaoAppClick(userId: String) {
                    binding.searchRv.hideKeyboard()
                    lifecycleScope.launch {
                        val app = searchViewModel.findOrSyncApp(userId)
                        if (app != null) {
                            searchViewModel.updateRecentUsedBots(this@SearchFragment.defaultSharedPreferences, app.appId)
                            AnalyticsTracker.trackOpenBotHomePage(AnalyticsTracker.BotSource.SEARCH_MAO_NAME, app.appNumber)
                            WebActivity.show(requireContext(), url = app.homeUri, null, app = app)
                        } else {
                            toast(R.string.Bot_not_found)
                        }
                    }
                }

                override fun onBotClick(bot: SearchBot) {
                    // Todo
                }

                override fun onChatLongClick(
                    chatMinimal: ChatMinimal,
                    anchor: View,
                ): Boolean {
                    binding.searchRv.hideKeyboard()
                    searchChatPopupMenu.showPopupMenu(chatMinimal, anchor)
                    return true
                }
            }
        bindData()
    }

    override fun onResume() {
        super.onResume()
        loadRecentUsedApps()
    }

    private fun loadRecentUsedApps() =
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            val apps =
                withContext(Dispatchers.IO) {
                    var botsList =
                        defaultSharedPreferences.getString(PREF_RECENT_USED_BOTS, null)?.split("=")
                            ?: return@withContext null
                    if (botsList.size == 1 && !botsList[0].isUUID()) {
                        getPreviousVersionBotsList()?.let {
                            botsList = it
                        }
                    }
                    if (botsList.isEmpty()) return@withContext null
                    val result = searchViewModel.findAppsByIds(botsList.take(8))
                    if (result.isEmpty()) return@withContext null
                    result.sortedBy {
                        botsList.indexOf(it.appId)
                    }
                }
            if (apps.isNullOrEmpty()) return@launch

            appAdapter.submitList(apps)
        }

    private fun getPreviousVersionBotsList(): List<String>? {
        defaultSharedPreferences.getString(PREF_RECENT_USED_BOTS, null)?.let { botsString ->
            return botsString.deserialize<Array<String>>()?.toList()
        } ?: return null
    }

    private fun showSearch() {
        if (viewDestroyed()) return
        binding.searchRv.isVisible = true
        binding.appRv.isGone = true
    }

    private fun showBots() {
        if (viewDestroyed()) return
        binding.searchRv.isGone = true
        binding.appRv.isVisible = true
    }

    private suspend fun refreshAssetItems(tokenItems: List<TokenItem>?) {
        if (tokenItems.isNullOrEmpty()) return

        val newItems =
            withContext(Dispatchers.IO) {
                // Only refresh at most 3 assets, not refresh other matching assets when clicking on `more`.
                searchViewModel.queryAssets(tokenItems.take(3).map { it.assetId })
            }
        if (newItems.isEmpty()) return

        val t =
            if (newItems.size == tokenItems.size) {
                newItems
            } else {
                val m = tokenItems.toMutableList()
                m.forEachIndexed { i, a ->
                    newItems.find { it.assetId == a.assetId }?.let {
                        m[i] = it
                    }
                }
                m
            }
        searchAdapter.setAssetData(t.filter { it.primitiveAssetId.isNullOrEmpty() })
    }

    @Suppress("UNCHECKED_CAST")
    private fun fuzzySearch(keyword: String?) =
        lifecycleScope.launch {
            if (viewDestroyed()) return@launch

            (requireActivity() as MainActivity).showSearchLoading()
            searchAdapter.clear()

            val cancellationSignal = CancellationSignal()

            searchUrlJob =
                launch {
                    searchViewModel.fuzzySearchUrl(keyword).let { url ->
                        searchAdapter.setUrlData(url)
                    }
                }

            messageSearchJob =
                launch {
                    (searchViewModel.fuzzySearch<SearchMessageItem>(cancellationSignal, keyword, 10) as? List<SearchMessageItem>)?.let { searchMessageItems ->
                        searchAdapter.setMessageData(searchMessageItems)
                    }
                }

            if (keyword.isValidMao()) {
                searchAdapter.setMaoUser(null)
                searchMaoJob = launch {
                    searchViewModel.searchMaoUser(keyword)?.let { maoUser ->
                        searchAdapter.setMaoUser(maoUser)
                    }
                }
            } else {
                searchAdapter.setMaoUser(null)
            }

            val tokenItems = searchViewModel.fuzzySearch<TokenItem>(cancellationSignal, keyword) as List<TokenItem>?
            refreshAssetsJob =
                launch {
                    refreshAssetItems(tokenItems)
                }

            val users = searchViewModel.fuzzySearch<User>(cancellationSignal, keyword) as List<User>?
            val chatMinimals = searchViewModel.fuzzySearch<ChatMinimal>(cancellationSignal, keyword) as List<ChatMinimal>?
            searchAdapter.setData(tokenItems, users, chatMinimals)

            messageSearchJob?.join()

            (requireActivity() as MainActivity).hideSearchLoading()
        }

    @Suppress("UNCHECKED_CAST")
    private fun fuzzySearchChat(keyword: String?) =
        lifecycleScope.launch {
            if (viewDestroyed() || keyword.isNullOrBlank()) return@launch

            (requireActivity() as MainActivity).showSearchLoading()

            val cancellationSignal = CancellationSignal()
            val chatMinimals = searchViewModel.fuzzySearch<ChatMinimal>(cancellationSignal, keyword) as List<ChatMinimal>?
            searchAdapter.setChatData(chatMinimals)

            (requireActivity() as MainActivity).hideSearchLoading()
        }

    internal class AppAdapter : ListAdapter<RecentUsedApp, AppHolder>(RecentUsedApp.DIFF_CALLBACK) {
        var appListener: AppListener? = null

        override fun onCreateViewHolder(
            parent: ViewGroup,
            viewType: Int,
        ) =
            AppHolder(ItemSearchAppBinding.inflate(LayoutInflater.from(parent.context), parent, false))

        override fun onBindViewHolder(
            holder: AppHolder,
            position: Int,
        ) {
            getItem(position)?.let {
                holder.bind(it, appListener)
            }
        }
    }

    internal class AppHolder(val binding: ItemSearchAppBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(
            app: RecentUsedApp,
            listener: AppListener?,
        ) {
            binding.iconIv.setInfo(app.fullName, app.iconUrl, app.appId)
            binding.nameTv.text = app.fullName
            binding.root.setOnClickListener {
                listener?.onItemClick(app)
            }
        }
    }

    interface AppListener {
        fun onItemClick(app: RecentUsedApp)
    }

    interface OnSearchClickListener {
        fun onUserClick(user: User)

        fun onUserClick(user: MaoUser)

        fun onMaoAppClick(userId: String)

        fun onBotClick(bot: SearchBot)

        fun onChatClick(chatMinimal: ChatMinimal)

        fun onMessageClick(message: SearchMessageItem)

        fun onAssetClick(tokenItem: TokenItem)

        fun onMarketClick(market: Market)

        fun onDappClick(dapp: Dapp)

        fun onTipClick()

        fun onUrlClick(url: String)

        fun onChatLongClick(
            chatMinimal: ChatMinimal,
            anchor: View,
        ): Boolean
    }
}

// Mirrors the decoration's draw rule so cached bounds of headers not drawn in this frame can't take taps
internal fun RecyclerView.isStickyHeaderDrawn(adapter: StickyRecyclerHeadersAdapter<*>, position: Int): Boolean {
    val layoutManager = layoutManager as LinearLayoutManager
    val first = layoutManager.findFirstVisibleItemPosition()
    if (position !in first..layoutManager.findLastVisibleItemPosition()) return false
    val headerId = adapter.getHeaderId(position)
    return headerId >= 0 && (position == first || headerId != adapter.getHeaderId(position - 1))
}
