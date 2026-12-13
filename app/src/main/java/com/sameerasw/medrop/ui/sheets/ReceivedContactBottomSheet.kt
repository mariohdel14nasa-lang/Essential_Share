package com.sameerasw.medrop.ui.sheets

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.ui.core.cards.IconToggleItem
import com.sameerasw.medrop.ui.core.containers.RoundedCardContainer
import com.sameerasw.medrop.ui.core.sheets.MeDropBottomSheetContainer
import com.sameerasw.medrop.ui.effects.NfcRippleEffect
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.HapticUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReceivedContactBottomSheet(
    bundle: ReceivedTransferBundle,
    onSaved: (ReceivedTransferBundle) -> Unit = {},
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var currentBundle by remember(bundle) { mutableStateOf(bundle) }
    val receivedLinks = currentBundle.links.orEmpty()
    val hasOnlyLinks = currentBundle.files.isEmpty() && receivedLinks.isNotEmpty()
    var isDownloading by remember { mutableStateOf(false) }
    var downloadFailed by remember(bundle) { mutableStateOf(false) }
    var downloadProgressText by remember { mutableStateOf<String?>(null) }

    val avatarScale = remember { Animatable(0.4f) }
    val contentAlpha = remember { Animatable(0f) }
    var sheetRippleTrigger by remember { mutableStateOf(0) }
    var avatarCenterOffset by remember { mutableStateOf<Offset?>(null) }

    fun openSharedLink(link: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (error: Exception) {
            Log.w("ReceivedContactBottomSheet", "Could not open received link", error)
            Toast.makeText(context, R.string.feat_share_open_link_failed, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        avatarScale.animateTo(
            targetValue = 1f,
            animationSpec = tween(500, easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)),
        )
        contentAlpha.animateTo(
            targetValue = 1f,
            animationSpec = tween(400, easing = FastOutSlowInEasing),
        )
        delay(100)
        sheetRippleTrigger++
        val center = avatarCenterOffset
        val cx: Float
        val cy: Float
        if (center != null) {
            cx = center.x
            cy = center.y
        } else {
            val loc = IntArray(2)
            view.getLocationInWindow(loc)
            cx = loc[0] + (view.width / 2f)
            cy = loc[1] + (view.height / 3f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            NfcRippleEffect.triggerOnView(view, cx, cy)
        }
    }

    MeDropBottomSheetContainer(
        onDismissRequest = onDismissRequest,
        rippleTrigger = sheetRippleTrigger,
        rippleOrigin = avatarCenterOffset ?: Offset.Zero,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .scale(avatarScale.value),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val firstFile = currentBundle.files.firstOrNull()
                val heroIcon = if (firstFile != null && currentBundle.files.size == 1) {
                    FileShareUtils.iconForMimeType(firstFile.mimeType, firstFile.name)
                } else {
                    R.drawable.rounded_download_24
                }

                Box(
                    modifier = Modifier
                        .size(116.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .onGloballyPositioned { coords ->
                            val pos = coords.positionInWindow()
                            avatarCenterOffset = Offset(
                                pos.x + (coords.size.width / 2f),
                                pos.y + (coords.size.height / 2f),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(heroIcon),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(52.dp),
                    )
                }

                Text(
                    text = if (hasOnlyLinks) {
                        stringResource(R.string.feat_share_received_links_title, receivedLinks.size)
                    } else {
                        currentBundle.primaryTitle
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                val senderInfo = stringResource(R.string.feat_share_received_prefix, currentBundle.senderName)
                val subInfo = if (hasOnlyLinks) {
                    "$senderInfo • ${stringResource(R.string.feat_share_received_links_summary, receivedLinks.size)}"
                } else {
                    listOf(senderInfo, FileShareUtils.formatFileSize(currentBundle.totalSizeBytes)).joinToString(" • ")
                }

                Text(
                    text = subInfo,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(),
                )
            }

            if (currentBundle.files.isNotEmpty()) {
                RoundedCardContainer {
                    currentBundle.files.forEach { file ->
                        val sizeText = FileShareUtils.formatFileSize(file.sizeBytes)
                        IconToggleItem(
                            iconRes = FileShareUtils.iconForMimeType(file.mimeType, file.name),
                            title = file.name,
                            description = if (!file.savedUriString.isNullOrBlank()) {
                                "$sizeText • ${stringResource(R.string.feat_share_saved_badge)}"
                            } else {
                                "$sizeText • ${file.mimeType}"
                            },
                            showToggle = false,
                            onClick = {
                                HapticUtil.performUIHaptic(view)
                                file.savedUriString?.let { uri ->
                                    FileShareUtils.openFileUri(context, uri, file.mimeType)
                                }
                            },
                        )
                    }
                }
            }

            if (receivedLinks.isNotEmpty()) {
                RoundedCardContainer {
                    receivedLinks.forEach { link ->
                        IconToggleItem(
                            iconRes = R.drawable.rounded_share_24,
                            title = link,
                            description = stringResource(R.string.feat_share_link_host),
                            showToggle = false,
                            onClick = {
                                HapticUtil.performUIHaptic(view)
                                openSharedLink(link)
                            },
                        )
                    }
                }
            }

            val filesSavedToast = stringResource(R.string.feat_share_files_saved_toast)
            val downloadFailedToast = stringResource(R.string.feat_share_download_failed)
            if (downloadFailed) {
                Text(
                    text = downloadFailedToast,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            Button(
                enabled = !isDownloading,
                onClick = {
                    if (isDownloading) return@Button
                    HapticUtil.performHeavyHaptic(view)

                    if (hasOnlyLinks) {
                        openSharedLink(receivedLinks.first())
                        onDismissRequest()
                    } else if (currentBundle.isAlreadySaved) {
                        val firstSaved = currentBundle.files.firstOrNull { !it.savedUriString.isNullOrBlank() }
                        if (firstSaved?.savedUriString != null) {
                            FileShareUtils.openFileUri(context, firstSaved.savedUriString, firstSaved.mimeType)
                        }
                        onDismissRequest()
                    } else {
                        downloadFailed = false
                        isDownloading = true
                        scope.launch {
                            try {
                                val saved = EssentialShareServer.downloadBundleToDevice(
                                    context = context,
                                    bundle = currentBundle,
                                    onProgress = { done, total ->
                                        downloadProgressText = "$done / $total"
                                    },
                                )
                                currentBundle = saved
                                if (saved.isAlreadySaved) {
                                    onSaved(saved)
                                    Toast.makeText(
                                        context,
                                        filesSavedToast,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                } else {
                                    downloadFailed = true
                                }
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                Log.e("ReceivedContactBottomSheet", "Failed to save received transfer", error)
                                downloadFailed = true
                            } finally {
                                isDownloading = false
                                downloadProgressText = null
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (isDownloading) {
                        LoadingIndicator(
                            modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = downloadProgressText?.let {
                                stringResource(R.string.feat_share_downloading_progress, it)
                            } ?: stringResource(R.string.feat_share_downloading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    } else {
                        Icon(
                            painter = painterResource(
                                id = when {
                                    hasOnlyLinks -> R.drawable.rounded_share_24
                                    currentBundle.isAlreadySaved -> R.drawable.rounded_folder_24
                                    else -> R.drawable.rounded_download_24
                                },
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = when {
                                hasOnlyLinks -> stringResource(R.string.feat_share_open_link)
                                currentBundle.isAlreadySaved -> stringResource(R.string.feat_share_open_file)
                                else -> stringResource(R.string.feat_share_save_to_downloads)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
