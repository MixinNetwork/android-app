package one.mixin.android.ui.conversation.holder

import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.isVisible
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.MapStyleOptions
import one.mixin.android.Constants.Colors.SELECT_COLOR
import one.mixin.android.MixinApplication
import one.mixin.android.R
import one.mixin.android.databinding.ItemChatLocationBinding
import one.mixin.android.extension.dp
import one.mixin.android.extension.dpToPx
import one.mixin.android.extension.maxItemWidth
import one.mixin.android.extension.round
import one.mixin.android.extension.roundTopOrBottom
import one.mixin.android.ui.conversation.adapter.MessageAdapter
import one.mixin.android.ui.conversation.holder.base.BaseViewHolder
import one.mixin.android.ui.conversation.holder.base.Terminable
import one.mixin.android.ui.conversation.location.MixinLatLng
import one.mixin.android.ui.conversation.location.MixinMapView
import one.mixin.android.ui.conversation.location.useOpenStreetMap
import one.mixin.android.vo.MessageItem
import one.mixin.android.vo.isSecret
import one.mixin.android.websocket.LocationPayload
import one.mixin.android.websocket.toLocationData
import one.mixin.android.widget.bubble.BubbleCorners
import one.mixin.android.widget.bubble.BubblePadding
import one.mixin.android.widget.bubble.ChatBubbleStyle
import one.mixin.android.widget.bubble.TimeStyle
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView

class LocationHolder constructor(val binding: ItemChatLocationBinding) :
    BaseViewHolder(binding.root),
    OnMapReadyCallback,
    Terminable {
        private val dp16 = itemView.context.dpToPx(16f)
        private val bubbleRadius = 16.dp.toFloat()

        private var mixinMapView: MixinMapView
        private var onResumeCalled = false
        private var isMapOnly = false

        private val dp36 by lazy {
            36.dp
        }

        private val dp4 by lazy {
            MixinApplication.appContext.dpToPx(4f).toFloat()
        }

        private val useMapbox = useOpenStreetMap()

        init {
            binding.chatName.setMaxWidth(itemView.context.maxItemWidth() - dp16)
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
            lp.horizontalBias = if (isMe) 1f else 0f
            setBubbleBackground(
                view = binding.chatLayout,
                isMe = isMe,
                isLast = isLast,
                padding = BubblePadding.COMPACT,
                useBrandFill = isMe,
            )
            val mapLp = binding.locationMapContainer.layoutParams as ViewGroup.MarginLayoutParams
            mapLp.marginStart = 0
            mapLp.marginEnd = 0
            binding.locationMapContainer.layoutParams = mapLp
            binding.locationBottom.background = null
            if (isMapOnly) {
                binding.locationMapContainer.round(bubbleRadius)
                binding.locationBottom.setPaddingRelative(dp8, dp8, dp8, dp8)
            } else {
                binding.locationMapContainer.roundTopOrBottom(bubbleRadius, top = true, bottom = false)
                binding.locationBottom.setPaddingRelative(dp12, dp8, dp12, 6.dp)
            }
            (binding.chatTime.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = 0
        }

        private var onItemListener: MessageAdapter.OnItemListener? = null

        private var location: LocationPayload? = null

        fun bind(
            messageItem: MessageItem,
            isLast: Boolean,
            isFirst: Boolean = false,
            hasSelect: Boolean,
            isSelect: Boolean,
            isRepresentative: Boolean,
            onItemListener: MessageAdapter.OnItemListener,
        ) {
            super.bind(messageItem)
            this.onItemListener = onItemListener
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
            isMapOnly = location?.name == null && location?.address == null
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
            if (hasSelect && isSelect) {
                itemView.setBackgroundColor(SELECT_COLOR)
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
            }

            itemView.setOnLongClickListener {
                if (!hasSelect) {
                    onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    true
                }
            }
            itemView.setOnClickListener {
                if (hasSelect) {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onLocationClick(messageItem)
                }
            }
            binding.locationLayout.setOnClickListener {
                if (hasSelect) {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onLocationClick(messageItem)
                }
            }
            binding.chatContentLayout.setOnClickListener {
                if (hasSelect) {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onLocationClick(messageItem)
                }
            }
            binding.locationLayout.setOnLongClickListener {
                if (!hasSelect) {
                    onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    true
                }
            }
            binding.chatContentLayout.setOnLongClickListener {
                if (!hasSelect) {
                    onItemListener.onLongClick(messageItem, absoluteAdapterPosition)
                } else {
                    onItemListener.onSelect(!isSelect, messageItem, absoluteAdapterPosition)
                    true
                }
            }
            val isMe = meId == messageItem.userId
            ChatBubbleStyle.applyPrimaryTextColor(binding.locationTitle, onBrand = isMe)
            ChatBubbleStyle.applySecondaryTextColor(binding.locationSubTitle, onBrand = isMe)

            binding.chatTime.load(
                isMe,
                messageItem.createdAt,
                messageItem.status,
                messageItem.isPin ?: false,
                isRepresentative = isRepresentative,
                isSecret = messageItem.isSecret(),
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

            chatJumpLayout(binding.chatJump, isMe, messageItem.expireIn, messageItem.expireAt, R.id.chat_layout)
            chatLayout(isMe, isLast)
        }
    }
