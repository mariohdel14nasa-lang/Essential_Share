package com.sameerasw.medrop.services.island

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sameerasw.island.sdk.HostInfo
import com.sameerasw.island.sdk.IslandHostHandle
import com.sameerasw.island.sdk.IslandSurfaceKey
import com.sameerasw.island.sdk.compose.ComposeIslandProviderService
import com.sameerasw.island.sdk.compose.islandSnapshot
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.MainActivity
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.NsdDiscoveryHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EssentialShareIslandService : ComposeIslandProviderService() {

    private var serviceScope: CoroutineScope? = null
    private var publishJob: Job? = null
    private var latestReceivedBundle by mutableStateOf<ReceivedTransferBundle?>(null)
    private var cachedAssets: Map<String, android.graphics.Bitmap> = emptyMap()

    override fun onCreate() {
        super.onCreate()
        cachedAssets = EssentialShareIslandBridge.buildAssets(this)
    }

    override fun onAttached(host: IslandHostHandle, info: HostInfo) {
        if (cachedAssets.isEmpty()) {
            cachedAssets = EssentialShareIslandBridge.buildAssets(this)
        }
        val settings = EssentialShareIslandBridge.loadSettings(this)
        EssentialShareServer.updateSharedState(
            context = this,
            files = settings.activeSelectedFiles(),
            deviceName = settings.deviceName,
            allowReceiving = settings.enableReceiving,
        )

        publishCurrentState(host)
        startObservingState(host)
    }

    override fun onHostDetached() {
        super.onHostDetached()
        publishJob?.cancel()
        publishJob = null
        serviceScope?.cancel()
        serviceScope = null
    }

    override fun onDestroy() {
        publishJob?.cancel()
        serviceScope?.cancel()
        super.onDestroy()
    }

    override fun onAction(itemKey: String, actionId: String) {
        when (actionId) {
            "open_sheet" -> openShareSheet()
            "toggle_receive" -> toggleReceiving()
            "clear_queue" -> clearQueue()
        }
    }

    override fun hasExpandedContent(itemKey: String): Boolean {
        return itemKey == EssentialShareIslandBridge.ITEM_KEY_TRANSFER ||
            itemKey == IslandSurfaceKey.brief(EssentialShareIslandBridge.BRIEF_KEY_STATUS)
    }

    @Composable
    override fun ExpandedContent(itemKey: String) {
        val info = hostInfoState.value
        val density = LocalDensity.current
        val corner = with(density) { (info?.cornerPx ?: 0).toDp() }
        val cameraClearance = with(density) { (info?.cameraClearancePx ?: 0).toDp() }
        val sidePad = with(density) { (info?.expandedPaddingPx ?: 0).toDp() }.coerceAtLeast(16.dp)
        val accentColor = remember(info?.accent) {
            info?.let { Color(it.accent) } ?: Color(0xFFB7C4FF)
        }

        val stateTick by EssentialShareIslandBridge.stateVersion.collectAsState()
        val serverUrl by EssentialShareServer.localBaseUrl.collectAsState()
        val peers by NsdDiscoveryHelper.peers.collectAsState()

        val settings = remember(stateTick) {
            EssentialShareIslandBridge.loadSettings(this)
        }
        val activeFiles = settings.activeSelectedFiles()

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                .onSizeChanged { host?.resize(itemKey, it.height) }
                .islandSnapshot { host?.snapshot(itemKey, it) }
                .clip(RoundedCornerShape(corner))
                .background(Color.Black)
                .clickable { host?.openApp(itemKey) },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = sidePad)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Spacer(modifier = Modifier.height(cameraClearance))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(
                                if (activeFiles.isNotEmpty()) R.drawable.rounded_upload_24 else R.drawable.rounded_download_24,
                            ),
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        val headerTitle = when {
                            latestReceivedBundle != null -> latestReceivedBundle!!.primaryTitle
                            activeFiles.isNotEmpty() -> settings.effectiveBundleTitle(
                                fallbackEmpty = stringResource(R.string.app_name),
                                multipleFormat = stringResource(R.string.feat_share_multiple_files_title),
                            )
                            else -> stringResource(R.string.app_name)
                        }
                        val headerSub = when {
                            latestReceivedBundle != null -> stringResource(
                                R.string.feat_share_received_prefix,
                                latestReceivedBundle!!.senderName,
                            )
                            activeFiles.isNotEmpty() -> stringResource(
                                R.string.feat_share_files_summary,
                                activeFiles.size,
                                FileShareUtils.formatFileSize(settings.totalSelectedSize()),
                            )
                            !serverUrl.isNullOrBlank() -> serverUrl!!
                            else -> stringResource(R.string.feat_share_receiving_ready_nfc)
                        }

                        Text(
                            text = headerTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = headerSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (peers.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "${peers.size} Wi-Fi",
                                style = MaterialTheme.typography.labelSmall,
                                color = accentColor,
                            )
                        }
                    }
                }

                if (activeFiles.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        activeFiles.take(3).forEach { file ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    painter = painterResource(FileShareUtils.iconForMimeType(file.mimeType, file.name)),
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = FileShareUtils.formatFileSize(file.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.65f),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            openShareSheet()
                            host?.collapse(itemKey)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = Color.Black,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_qr_code_24),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.feat_share_tab_send),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }

                    Button(
                        onClick = { toggleReceiving() },
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (settings.enableReceiving) {
                                Color.White.copy(alpha = 0.16f)
                            } else {
                                Color.White.copy(alpha = 0.08f)
                            },
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_download_24),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.feat_share_tab_receive),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }

                    if (activeFiles.isNotEmpty()) {
                        Button(
                            onClick = { clearQueue() },
                            modifier = Modifier.height(40.dp),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.12f),
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.rounded_delete_24),
                                contentDescription = stringResource(R.string.feat_share_clear_files),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun startObservingState(host: IslandHostHandle) {
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope

        scope.launch {
            combine(
                EssentialShareIslandBridge.stateVersion,
                EssentialShareServer.localBaseUrl,
                NsdDiscoveryHelper.peers,
            ) { tick, url, peers ->
                Triple(tick, url, peers.size)
            }.collect {
                schedulePublish(host)
            }
        }

        scope.launch {
            EssentialShareIslandBridge.incomingPeekEvents.collect { bundle ->
                latestReceivedBundle = bundle
                publishCurrentState(host)
                try {
                    host.peek(EssentialShareIslandBridge.ITEM_KEY_TRANSFER, durationMs = 5000L)
                } catch (_: Exception) {}
                delay(8000L)
                latestReceivedBundle = null
                publishCurrentState(host)
            }
        }
    }

    private fun schedulePublish(host: IslandHostHandle) {
        publishJob?.cancel()
        publishJob = serviceScope?.launch {
            delay(150L)
            publishCurrentState(host)
        }
    }

    private fun publishCurrentState(host: IslandHostHandle) {
        val settings = EssentialShareIslandBridge.loadSettings(this)
        val payload = EssentialShareIslandBridge.buildPayload(
            context = this,
            settings = settings,
            serverUrl = EssentialShareServer.localBaseUrl.value,
            peerCount = NsdDiscoveryHelper.peers.value.size,
            latestReceived = latestReceivedBundle,
        )
        try {
            host.publish(payload, cachedAssets)
        } catch (_: Exception) {}
    }

    private fun openShareSheet() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }

    private fun toggleReceiving() {
        val settings = EssentialShareIslandBridge.loadSettings(this)
        val updated = settings.copy(enableReceiving = !settings.enableReceiving)
        EssentialShareIslandBridge.saveSettings(this, updated)
        EssentialShareServer.updateSharedState(
            context = this,
            files = updated.activeSelectedFiles(),
            deviceName = updated.deviceName,
            allowReceiving = updated.enableReceiving,
        )
    }

    private fun clearQueue() {
        val settings = EssentialShareIslandBridge.loadSettings(this)
        val updated = settings.copy(selectedFiles = emptyList(), customBundleTitle = null)
        EssentialShareIslandBridge.saveSettings(this, updated)
        EssentialShareServer.updateSharedState(
            context = this,
            files = emptyList(),
            deviceName = updated.deviceName,
            allowReceiving = updated.enableReceiving,
        )
    }
}
