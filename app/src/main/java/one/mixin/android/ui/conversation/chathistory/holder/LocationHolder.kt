package one.mixin.android.ui.conversation.chathistory.holder

import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.MapStyleOptions
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatLocationBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.maxItemWidth
import one.mixin.android.extension.round
import one.mixin.android.session.Session
import one.mixin.android.ui.conversation.chathistory.ChatHistoryAdapter
import one.mixin.android.ui.conversation.location.MixinLatLng
import one.mixin.android.ui.conversation.location.MixinMapView
import one.mixin.android.ui.conversation.location.useOpenStreetMap
import one.mixin.android.vo.ChatHistoryMessageItem
import one.mixin.android.vo.MessageStatus
import one.mixin.android.websocket.LocationPayload
import one.mixin.android.websocket.toLocationData
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView

class LocationHolder constructor(val binding: ItemChatLocationBinding) :
    BaseViewHolder(binding.root),
    OnMapReadyCallback {
        private val dp16 = itemView.context.dpToPx(16f)

        private var mixinMapView: MixinMapView
        private var onResumeCalled = false

        private val dp36 by lazy {
            36.dp
        }

        private val dp4 by lazy {
            MixinApplication.appContext.dpToPx(4f).toFloat()
        }

        private val useMapbox = useOpenStreetMap()

        init {
            binding.chatName.setMaxWidth(itemView.context.maxItemWidth() - dp16)
            binding.locationLayout.round(6.dp)
            var osmMapView: MapView? = null
            if (useMapbox) {
                val stub = binding.mapboxStub
                osmMapView = stub.inflate() as MapView

                osmMapView.apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(false)
                    isHorizontalMapRepetitionEnabled = false
                    isVerticalMapRepetitionEnabled = false

                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    setMultiTouchControls(false)
                    setHasTransientState(false)

                    overlayManager.overlays().removeIf { it is org.osmdroid.views.overlay.compass.CompassOverlay }

                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                }
            }
            mixinMapView = MixinMapView(binding.root.context, binding.googleMap, osmMapView)
            mixinMapView.onCreate(null)
            if (useMapbox) {
                initOsm(osmMapView)
            } else {
                binding.googleMap.getMapAsync(this)
            }
        }

        override fun onMapReady(googleMap: GoogleMap) {
            MapsInitializer.initialize(MixinApplication.appContext)
            mixinMapView.googleMap = googleMap
            if (isNightMode) {
                val style = MapStyleOptions.loadRawResourceStyle(MixinApplication.appContext, R.raw.mapstyle_night)
                googleMap.setMapStyle(style)
            }
            with(googleMap) {
                uiSettings.isZoomGesturesEnabled = false
                uiSettings.isScrollGesturesEnabled = false
                uiSettings.isScrollGesturesEnabledDuringRotateOrZoom = false
            }
            if (onResumeCalled) {
                mixinMapView.onResume()
            }
            setMapLocation()
        }

        private fun initOsm(osmMapView: MapView?) {
            val mapController = osmMapView?.controller ?: return

            mixinMapView.osmMapController = mapController
            osmMapView.setMultiTouchControls(false)
            osmMapView.isHorizontalMapRepetitionEnabled = false
            osmMapView.isVerticalMapRepetitionEnabled = false
            if (onResumeCalled) {
                mixinMapView.onResume()
            }
            setMapLocation()
        }

        private fun setMapLocation() {
            if (useMapbox) {
                if (mixinMapView.osmMapController == null) return
            } else {
                if (mixinMapView.googleMap == null) return
            }
            if (itemView.tag == location.hashCode()) return

            itemView.tag = location.hashCode()
            onResumeCalled = true
            mixinMapView.clear()
            mixinMapView.onResume()
            location?.let { data ->
                val position = MixinLatLng(data.latitude, data.longitude)
                if (!useMapbox) {
                    mixinMapView.googleMap?.mapType = GoogleMap.MAP_TYPE_NORMAL
                }
                mixinMapView.addMarker(position)
                mixinMapView.moveCamera(position)
            }
        }

        override fun chatLayout(
            isMe: Boolean,
            isLast: Boolean,
            isBlink: Boolean,
        ) {
            super.chatLayout(isMe, isLast, isBlink)
            val lp = (binding.chatLayout.layoutParams as ConstraintLayout.LayoutParams)
            if (isMe) {
                lp.horizontalBias = 1f
                if (isLast) {
                    setItemBackgroundResource(
                        binding.chatLayout,
                        R.drawable.chat_bubble_reply_me_last,
                        R.drawable.chat_bubble_reply_me_last_night,
                    )
                } else {
                    setItemBackgroundResource(
                        binding.chatLayout,
                        R.drawable.chat_bubble_reply_me,
                        R.drawable.chat_bubble_reply_me_night,
                    )
                }
                (binding.chatTime.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = 0
            } else {
                lp.horizontalBias = 0f
                if (isLast) {
                    setItemBackgroundResource(
                        binding.chatLayout,
                        R.drawable.chat_bubble_reply_other_last,
                        R.drawable.chat_bubble_reply_other_last_night,
                    )
                } else {
                    setItemBackgroundResource(
                        binding.chatLayout,
                        R.drawable.chat_bubble_reply_other,
                        R.drawable.chat_bubble_reply_other_night,
                    )
                }
                (binding.chatTime.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp3
            }
            ChatBubbleStyle.applyBubbleColor(binding.chatLayout, isMe)
        }

        private var location: LocationPayload? = null

        fun bind(
            messageItem: ChatHistoryMessageItem,
            isLast: Boolean,
            isFirst: Boolean = false,
            onItemListener: ChatHistoryAdapter.OnItemListener,
        ) {
            super.bind(messageItem)
            location = toLocationData(messageItem.content)
            if (location?.name == null) {
                binding.locationSubTitle.isVisible = false
                binding.locationTitle.visibility = View.INVISIBLE
            } else {
                binding.locationSubTitle.isVisible = true
                binding.locationTitle.isVisible = true
                binding.locationTitle.text = location?.name
                binding.locationSubTitle.text = location?.address
            }
            val isMapOnly = location?.name == null && location?.address == null
            if (isMapOnly) {
                (binding.locationBottom.layoutParams as ViewGroup.MarginLayoutParams).topMargin = -dp36
                binding.chatTime.setBackgroundResource(R.drawable.bg_bubble_shadow)
                binding.chatTime.translationY = dp4
            } else {
                (binding.locationBottom.layoutParams as ViewGroup.MarginLayoutParams).topMargin = 0
                binding.chatTime.setBackgroundResource(0)
                binding.chatTime.translationY = 0f
            }
            setMapLocation()

            val isMe = messageItem.userId == Session.getAccountId()
            ChatBubbleStyle.applyPrimaryTextColor(binding.locationTitle, onBrand = isMe)
            ChatBubbleStyle.applySecondaryTextColor(binding.locationSubTitle, onBrand = isMe)

            binding.chatTime.load(
                isMe,
                messageItem.createdAt,
                MessageStatus.DELIVERED.name,
                false,
                isRepresentative = false,
                isSecret = false,
                style = when {
                    isMapOnly -> TimeStyle.ON_MEDIA
                    isMe -> TimeStyle.ON_BRAND
                    else -> TimeStyle.DEFAULT
                },
            )

            if (isFirst && !isMe) {
                binding.chatName.visibility = View.VISIBLE
                binding.chatName.setMessageName(messageItem)
                binding.chatName.setTextColor(getColorById(messageItem.userId))
                binding.chatName.setOnClickListener { onItemListener.onUserClick(messageItem.userId) }
            } else {
                binding.chatName.visibility = View.GONE
            }

            chatLayout(isMe, isLast)
            itemView.setOnClickListener {
                onItemListener.onLocationClick(messageItem)
            }
            if (messageItem.transcriptId == null) {
                binding.root.setOnLongClickListener {
                    onItemListener.onMenu(binding.chatJump, messageItem)
                    true
                }
                binding.chatLayout.setOnLongClickListener {
                    onItemListener.onMenu(binding.chatJump, messageItem)
                    true
                }
                chatJumpLayout(binding.chatJump, isMe, messageItem.messageId, R.id.chat_layout, onItemListener)
            }
        }
    }
