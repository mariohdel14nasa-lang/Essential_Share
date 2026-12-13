package com.sameerasw.medrop.services.island

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.IslandAction
import com.sameerasw.island.sdk.IslandActionType
import com.sameerasw.island.sdk.IslandCellPayload
import com.sameerasw.island.sdk.IslandExpandedPayload
import com.sameerasw.island.sdk.IslandInteractionsPayload
import com.sameerasw.island.sdk.IslandItemPayload
import com.sameerasw.island.sdk.IslandLinePayload
import com.sameerasw.island.sdk.IslandPayload
import com.sameerasw.island.sdk.IslandTone
import com.sameerasw.medrop.R
import com.sameerasw.medrop.data.repository.MeDropRepository
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.utils.FileShareUtils
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

object EssentialShareIslandBridge {
    const val ITEM_KEY_TRANSFER = "essential_share.transfer"
    const val BRIEF_KEY_STATUS = "essential_share.brief"

    const val ICON_SEND = "es_send"
    const val ICON_RECEIVE = "es_receive"
    const val ICON_SHARE = "es_share"
    const val ICON_WIFI = "es_wifi"

    private val gson = Gson()

    private val _stateVersion = MutableStateFlow(0L)
    val stateVersion = _stateVersion.asStateFlow()

    private val _incomingPeekEvents = MutableSharedFlow<ReceivedTransferBundle>(extraBufferCapacity = 8)
    val incomingPeekEvents = _incomingPeekEvents.asSharedFlow()

    fun notifyStateChanged() {
        _stateVersion.value = _stateVersion.value + 1L
    }

    fun notifyIncomingTransfer(bundle: ReceivedTransferBundle) {
        _incomingPeekEvents.tryEmit(bundle)
        notifyStateChanged()
    }

    fun loadSettings(context: Context): EssentialShareSettings {
        val json = MeDropRepository(context).getShareSettingsJson() ?: return EssentialShareSettings()
        return try {
            gson.fromJson(json, EssentialShareSettings::class.java) ?: EssentialShareSettings()
        } catch (_: Exception) {
            EssentialShareSettings()
        }
    }

    fun saveSettings(context: Context, settings: EssentialShareSettings) {
        MeDropRepository(context).setShareSettingsJson(gson.toJson(settings))
        notifyStateChanged()
    }

    fun buildPayload(
        context: Context,
        settings: EssentialShareSettings,
        serverUrl: String?,
        peerCount: Int,
        latestReceived: ReceivedTransferBundle? = null,
    ): IslandPayload {
        val activeFiles = settings.activeSelectedFiles()
        val totalSize = FileShareUtils.formatFileSize(settings.totalSelectedSize())

        val compactText: String
        val compactIconId: String
        val lineStart: String
        val lineEnd: String
        val tone: String
        var priorityOverride: Int? = null

        when {
            latestReceived != null -> {
                compactIconId = ICON_RECEIVE
                compactText = latestReceived.primaryTitle.take(32)
                lineStart = context.getString(R.string.feat_share_received_title).take(120)
                lineEnd = "${latestReceived.primaryTitle} • ${FileShareUtils.formatFileSize(latestReceived.totalSizeBytes)}".take(120)
                tone = IslandTone.ACCENT
                priorityOverride = 20
            }
            activeFiles.isNotEmpty() -> {
                compactIconId = ICON_SEND
                compactText = context.getString(R.string.feat_share_multiple_files_title, activeFiles.size).take(32)
                val title = settings.effectiveBundleTitle(
                    fallbackEmpty = context.getString(R.string.app_name),
                    multipleFormat = context.getString(R.string.feat_share_multiple_files_title),
                )
                lineStart = title.take(120)
                lineEnd = "$totalSize • ${serverUrl ?: "NFC & Wi-Fi"}".take(120)
                tone = IslandTone.ACCENT
            }
            settings.enableReceiving -> {
                compactIconId = ICON_RECEIVE
                compactText = context.getString(R.string.feat_share_tab_receive).take(32)
                lineStart = context.getString(R.string.app_name).take(120)
                lineEnd = (serverUrl ?: context.getString(R.string.feat_share_receiving_ready_nfc)).take(120)
                tone = IslandTone.ACCENT
            }
            else -> {
                compactIconId = ICON_SHARE
                compactText = context.getString(R.string.feat_share_tab_send).take(32)
                lineStart = context.getString(R.string.app_name).take(120)
                lineEnd = context.getString(R.string.feat_share_tile_ready).take(120)
                tone = IslandTone.NONE
            }
        }

        val item = IslandItemPayload(
            key = ITEM_KEY_TRANSFER,
            compact = listOf(
                IslandCellPayload(
                    key = "$ITEM_KEY_TRANSFER.icon",
                    iconId = compactIconId,
                    tone = tone,
                ),
                IslandCellPayload(
                    key = "$ITEM_KEY_TRANSFER.label",
                    text = compactText,
                    tone = IslandTone.NONE,
                ),
            ),
            priority = 58,
            priorityOverride = priorityOverride,
            line = IslandLinePayload(
                start = lineStart,
                end = lineEnd,
                iconId = compactIconId,
                tone = tone,
            ),
            expanded = IslandExpandedPayload(heightDp = 240),
            interactions = IslandInteractionsPayload(
                onTap = IslandAction(IslandActionType.EXPAND_ITEM, ITEM_KEY_TRANSFER),
                onLongPress = IslandAction(IslandActionType.OPEN_APP),
                onExpandedTap = IslandAction(IslandActionType.OPEN_APP),
            ),
        )

        val briefSubtitle = when {
            activeFiles.isNotEmpty() -> context.getString(
                R.string.feat_share_files_summary,
                activeFiles.size,
                totalSize,
            )
            peerCount > 0 -> "${settings.deviceName} • $peerCount nearby"
            !serverUrl.isNullOrBlank() -> serverUrl
            else -> context.getString(R.string.feat_share_tile_ready)
        }.take(120)

        val briefCard = BriefCardPayload(
            key = BRIEF_KEY_STATUS,
            title = context.getString(R.string.app_name).take(32),
            subtitle = briefSubtitle,
            iconId = compactIconId,
            tone = tone,
            trailingIconId = if (!serverUrl.isNullOrBlank()) ICON_WIFI else null,
            trailingText = if (activeFiles.isNotEmpty()) totalSize.take(32) else null,
            trailingTone = IslandTone.ACCENT,
            pageHeightDp = 240,
        )

        return IslandPayload(
            items = listOf(item),
            briefCards = listOf(briefCard),
        )
    }

    fun buildAssets(context: Context): Map<String, Bitmap> {
        val map = mutableMapOf<String, Bitmap>()
        renderIconBitmap(context, R.drawable.rounded_upload_24)?.let { map[ICON_SEND] = it }
        renderIconBitmap(context, R.drawable.rounded_download_24)?.let { map[ICON_RECEIVE] = it }
        renderIconBitmap(context, R.drawable.rounded_share_24)?.let { map[ICON_SHARE] = it }
        renderIconBitmap(context, R.drawable.rounded_wifi_24)?.let { map[ICON_WIFI] = it }
        return map
    }

    private fun renderIconBitmap(context: Context, drawableRes: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, drawableRes)?.mutate() ?: return null
        drawable.setTint(android.graphics.Color.WHITE)
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
