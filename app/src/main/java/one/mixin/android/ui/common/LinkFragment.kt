package one.mixin.android.ui.common

import android.os.Bundle
import android.view.View
import android.view.View.VISIBLE
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import one.mixin.android.R
import one.mixin.android.db.FloodMessageDao
import one.mixin.android.db.pending.PendingMessageDao
import one.mixin.android.extension.animateHeight
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.isCompactWindow
import one.mixin.android.extension.networkConnected
import one.mixin.android.messenger.PendingMessageCounter
import one.mixin.android.session.CurrentUserScopeManager
import one.mixin.android.session.MissingAccountScopeException
import one.mixin.android.ui.setting.diagnosis.DiagnosisActivity
import one.mixin.android.vo.LinkState
import javax.inject.Inject
import javax.inject.Provider

abstract class LinkFragment : BaseFragment() {
    companion object {
        private const val SYNC_COUNT_SAMPLE_MS = 500L
        private const val SYNC_BANNER_THRESHOLD = 500
    }

    @Inject
    lateinit var linkState: LinkState

    @Inject
    lateinit var floodMessageDaoProvider: Provider<FloodMessageDao>

    @Inject
    lateinit var pendingMessageDaoProvider: Provider<PendingMessageDao>

    @Inject
    lateinit var pendingMessageCounter: PendingMessageCounter

    @Inject
    lateinit var currentUserScopeManager: CurrentUserScopeManager

    private var countCollectJob: Job? = null
    private var barRequested = false
    private var barShown = false
    protected open val showConnectionStatus: Boolean get() = true

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        barRequested = false
        barShown = false
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            presentBar()
        }
        initializePendingCounterIfNeeded()
        linkState.observe(viewLifecycleOwner) { state ->
            check(state)
        }
    }

    override fun onDestroyView() {
        countCollectJob?.cancel()
        countCollectJob = null
        super.onDestroyView()
    }

    private fun initializePendingCounterIfNeeded() {
        val scopeVersion = currentUserScopeManager.getScopeVersion()
        if (pendingMessageCounter.isInitializedForScope(scopeVersion)) return
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (pendingMessageCounter.isInitializedForScope(scopeVersion)) return@launch
                val count =
                    floodMessageDaoProvider.get().countFloodMessagesSync() +
                        pendingMessageDaoProvider.get().countPendingMessagesSync()
                pendingMessageCounter.initialize(scopeVersion, count)
            } catch (_: MissingAccountScopeException) {
            }
        }
    }

    @OptIn(FlowPreview::class)
    @Synchronized
    private fun check(state: Int?) {
        if (LinkState.isOnline(state)) {
            onPendingCountChanged(pendingMessageCounter.countFlow.value)
            if (countCollectJob?.isActive != true) {
                countCollectJob =
                    viewLifecycleOwner.lifecycleScope.launch {
                        viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            pendingMessageCounter.countFlow
                                .sample(SYNC_COUNT_SAMPLE_MS)
                                .distinctUntilChanged()
                                .collect { value ->
                                    onPendingCountChanged(value)
                                }
                        }
                    }
            }
        } else {
            countCollectJob?.cancel()
            countCollectJob = null
            setConnecting()
            showBar()
        }
    }

    private fun onPendingCountChanged(value: Int) {
        if (value > SYNC_BANNER_THRESHOLD) {
            setSyncing()
            showBar()
        } else {
            hiddenBar()
        }
    }

    abstract fun getContentView(): View

    private val _contentView get() = getContentView()
    private val stateLayout: View get() {
        return _contentView.findViewById(R.id.state_layout)
    }
    private val progressBar: View get() {
        return _contentView.findViewById(R.id.progressBar)
    }
    private val stateTv: TextView get() {
        return _contentView.findViewById(R.id.state_tv)
    }

    private fun showBar() {
        barRequested = true
        presentBar()
    }

    private fun hiddenBar() {
        barRequested = false
        presentBar()
    }

    private fun presentBar() {
        val show = barRequested && showConnectionStatus
        val context = stateLayout.context
        if (!context.isCompactWindow()) {
            barShown = show
            if (show) {
                val height = context.dpToPx(26f)
                if (stateLayout.layoutParams.height != height) {
                    stateLayout.updateLayoutParams { this.height = height }
                }
            }
            stateLayout.isVisible = show
            return
        }
        if (show == barShown) return
        val height = context.dpToPx(26f)
        stateLayout.animateHeight(if (show) 0 else height, if (show) height else 0)
        barShown = show
    }

    private fun setConnecting() {
        stateLayout.setBackgroundResource(R.color.colorBlue)
        val networkAvailable = requireContext().networkConnected()
        if (networkAvailable) {
            progressBar.isVisible = true
            stateTv.setText(R.string.Connecting)
        } else {
            progressBar.isVisible = false
            stateTv.setText(R.string.Network_unavailable)
        }
        stateLayout.setOnClickListener {
            DiagnosisActivity.show(requireContext())
        }
    }

    private fun setSyncing() {
        progressBar.visibility = VISIBLE
        stateLayout.setBackgroundResource(R.color.stateGreen)
        stateTv.setText(R.string.Syncing_messages)
        stateLayout.setOnClickListener(null)
    }
}
