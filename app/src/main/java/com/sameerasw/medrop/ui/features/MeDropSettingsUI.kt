package com.sameerasw.medrop.ui.features

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Matrix
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.Switch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import coil.compose.AsyncImage
import com.sameerasw.medrop.MainActivity
import com.sameerasw.medrop.R
import com.sameerasw.medrop.ui.theme.XmindVariable
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.domain.model.TransferDirection
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.ui.components.buttons.ListExpandToggleButton
import com.sameerasw.medrop.ui.core.cards.IconToggleItem
import com.sameerasw.medrop.ui.core.containers.RoundedCardContainer
import com.sameerasw.medrop.ui.core.menus.SegmentedDropdownMenu
import com.sameerasw.medrop.ui.core.menus.SegmentedDropdownMenuItem
import com.sameerasw.medrop.ui.core.sheets.EditFieldBottomSheet
import com.sameerasw.medrop.ui.core.sheets.FieldInputType
import com.sameerasw.medrop.ui.effects.NfcRippleEffect
import com.sameerasw.medrop.utils.BluetoothTransferManager
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.HapticUtil
import com.sameerasw.medrop.utils.NsdDiscoveryHelper
import com.sameerasw.medrop.utils.QrCodeGenerator
import com.sameerasw.medrop.viewmodels.MeDropViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MeDropHeaderUI(
    viewModel: MeDropViewModel,
    headerHeight: Dp,
    activeMode: ShareModeType,
    onPickFilesClick: () -> Unit,
    onOpenShareSheetClick: (ShareModeType) -> Unit,
    entranceProgress: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val settings by viewModel.shareSettings
    val safeSettings = settings ?: EssentialShareSettings()
    val activeFiles = safeSettings.activeSelectedFiles()

    val targetPolygon = when (activeMode) {
        ShareModeType.SEND -> MaterialShapes.Cookie12Sided
        ShareModeType.RECEIVE -> MaterialShapes.Pill
        ShareModeType.HISTORY -> MaterialShapes.Cookie4Sided
    }

    val previousPolygon = remember { mutableStateOf(targetPolygon) }
    val currentPolygon = remember { mutableStateOf(targetPolygon) }
    val morphProgress = remember { Animatable(1f) }

    LaunchedEffect(targetPolygon) {
        if (targetPolygon != currentPolygon.value) {
            previousPolygon.value = currentPolygon.value
            currentPolygon.value = targetPolygon
            morphProgress.snapTo(0f)
            morphProgress.animateTo(1f, animationSpec = tween(400, easing = LinearOutSlowInEasing))
        }
    }

    val morph = remember(previousPolygon.value, currentPolygon.value) {
        Morph(previousPolygon.value, currentPolygon.value)
    }

    val animatedShape = remember(morph, morphProgress.value) {
        object : Shape {
            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                val path = morph.toPath(progress = morphProgress.value)
                val matrix = Matrix()
                matrix.setScale(size.width, size.height)
                path.transform(matrix)
                return Outline.Generic(path.asComposePath())
            }
        }
    }

    val firstImageFile = remember(activeFiles) {
        activeFiles.firstOrNull { FileShareUtils.isImageFile(it.mimeType, it.name) }
    }

    var isActionMenuExpanded by remember { mutableStateOf(false) }
    var isEditingTitle by remember { mutableStateOf(false) }
    var isEditingDeviceName by remember { mutableStateOf(false) }

    val expansionFraction = ((headerHeight - 140.dp) / (320.dp - 140.dp)).coerceIn(0f, 1f)
    val textAlpha = (expansionFraction * entranceProgress).coerceIn(0f, 1f)
    val heroScale = 0.65f + (0.35f * entranceProgress)
    val heroAlpha = entranceProgress.coerceIn(0f, 1f)

    var heroCenterOffset by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(headerHeight - 16.dp)
                .graphicsLayer {
                    scaleX = heroScale
                    scaleY = heroScale
                    alpha = heroAlpha
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(animatedShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .onGloballyPositioned { coords ->
                        val pos = coords.positionInWindow()
                        heroCenterOffset = androidx.compose.ui.geometry.Offset(
                            pos.x + (coords.size.width / 2f),
                            pos.y + (coords.size.height / 2f),
                        )
                    }
                    .clickable {
                        HapticUtil.performHeavyHaptic(view)
                        val center = heroCenterOffset
                        if (center != null && safeSettings.showRipple) {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                NfcRippleEffect.triggerOnView(view, center.x, center.y)
                            }
                            MainActivity.triggerLiquidRipple(center.x, center.y)
                        }
                        when (activeMode) {
                            ShareModeType.SEND -> {
                                if (activeFiles.isNotEmpty()) {
                                    onOpenShareSheetClick(ShareModeType.SEND)
                                } else {
                                    onPickFilesClick()
                                }
                            }
                            ShareModeType.RECEIVE -> onOpenShareSheetClick(ShareModeType.RECEIVE)
                            ShareModeType.HISTORY -> Unit
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (activeMode) {
                    ShareModeType.SEND -> {
                        if (firstImageFile != null) {
                            AsyncImage(
                                model = firstImageFile.uriString,
                                contentDescription = firstImageFile.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else if (activeFiles.isNotEmpty()) {
                            val first = activeFiles.first()
                            Icon(
                                painter = painterResource(
                                    FileShareUtils.iconForMimeType(first.mimeType, first.name),
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size((headerHeight - 16.dp) * 0.34f),
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.rounded_upload_24),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size((headerHeight - 16.dp) * 0.34f),
                            )
                        }
                    }
                    ShareModeType.RECEIVE -> {
                        Icon(
                            painter = painterResource(R.drawable.rounded_download_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size((headerHeight - 16.dp) * 0.34f),
                        )
                    }
                    ShareModeType.HISTORY -> {
                        Icon(
                            painter = painterResource(R.drawable.rounded_history_24),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size((headerHeight - 16.dp) * 0.34f),
                        )
                    }
                }
            }

            // Action badge at bottom-right of hero area
            Box(
                modifier = Modifier
                    .size(headerHeight - 16.dp)
                    .graphicsLayer { alpha = textAlpha },
                contentAlignment = Alignment.BottomEnd,
            ) {
                IconButton(
                    onClick = {
                        HapticUtil.performVirtualKeyHaptic(view)
                        isActionMenuExpanded = true
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceBright,
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier
                        .size(44.dp)
                        .offset(x = (-4).dp, y = (-4).dp),
                ) {
                    Icon(
                        painter = painterResource(
                            R.drawable.rounded_edit_24,
                        ),
                        contentDescription = stringResource(R.string.feat_share_more_actions),
                        modifier = Modifier.size(22.dp),
                    )
                }

                SegmentedDropdownMenu(
                    expanded = isActionMenuExpanded,
                    onDismissRequest = { isActionMenuExpanded = false },
                ) {
                    SegmentedDropdownMenuItem(
                        text = { Text(stringResource(R.string.feat_share_add_files)) },
                        onClick = {
                            isActionMenuExpanded = false
                            HapticUtil.performVirtualKeyHaptic(view)
                            onPickFilesClick()
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(R.drawable.rounded_folder_24),
                                contentDescription = null,
                            )
                        },
                    )

                    if (activeMode == ShareModeType.SEND && activeFiles.isNotEmpty()) {
                        SegmentedDropdownMenuItem(
                            text = { Text(stringResource(R.string.feat_share_open_sheet)) },
                            onClick = {
                                isActionMenuExpanded = false
                                HapticUtil.performVirtualKeyHaptic(view)
                                onOpenShareSheetClick(ShareModeType.SEND)
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_qr_code_24),
                                    contentDescription = null,
                                )
                            },
                        )
                        SegmentedDropdownMenuItem(
                            text = { Text(stringResource(R.string.feat_share_rename_bundle)) },
                            onClick = {
                                isActionMenuExpanded = false
                                HapticUtil.performVirtualKeyHaptic(view)
                                isEditingTitle = true
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_edit_24),
                                    contentDescription = null,
                                )
                            },
                        )
                        SegmentedDropdownMenuItem(
                            text = { Text(stringResource(R.string.feat_share_clear_files)) },
                            onClick = {
                                isActionMenuExpanded = false
                                HapticUtil.performVirtualKeyHaptic(view)
                                viewModel.clearSelectedFiles(context)
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_delete_24),
                                    contentDescription = null,
                                )
                            },
                        )
                    } else {
                        SegmentedDropdownMenuItem(
                            text = { Text(stringResource(R.string.feat_share_edit_device_name)) },
                            onClick = {
                                isActionMenuExpanded = false
                                HapticUtil.performVirtualKeyHaptic(view)
                                isEditingDeviceName = true
                            },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_devices_24),
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { alpha = textAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (activeMode) {
                ShareModeType.SEND -> {
                    if (safeSettings.selectedFiles.isNotEmpty()) {
                        val headline = safeSettings.effectiveBundleTitle(
                            fallbackEmpty = stringResource(R.string.feat_share_no_files),
                            multipleFormat = stringResource(R.string.feat_share_multiple_files_title),
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    isEditingTitle = true
                                }
                                .padding(vertical = 4.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = headline,
                                modifier = Modifier.basicMarquee(),
                                style = MaterialTheme.typography.headlineLarge.copy(
                                    fontFamily = XmindVariable,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }

                        val totalSizeText = FileShareUtils.formatFileSize(safeSettings.totalSelectedSize())
                        val subText = stringResource(
                            R.string.feat_share_files_summary,
                            activeFiles.size,
                            totalSizeText,
                        )

                        AnimatedContent(
                            targetState = subText,
                            transitionSpec = {
                                fadeIn(animationSpec = tween(220)).togetherWith(fadeOut(animationSpec = tween(150)))
                            },
                            label = "send_subtitle_transition",
                        ) { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.basicMarquee(),
                            )
                        }
                    }
                }

                ShareModeType.RECEIVE -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                HapticUtil.performVirtualKeyHaptic(view)
                                isEditingDeviceName = true
                            }
                            .padding(vertical = 4.dp, horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = safeSettings.deviceName,
                            modifier = Modifier.basicMarquee(),
                            style = MaterialTheme.typography.headlineLarge.copy(
                                fontFamily = XmindVariable,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                        )
                    }

                    val receiveStatus = if (safeSettings.enableReceiving) {
                        stringResource(R.string.feat_share_receiving_ready_nfc)
                    } else {
                        stringResource(R.string.feat_share_receiving_paused)
                    }

                    AnimatedContent(
                        targetState = receiveStatus,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(220)).togetherWith(fadeOut(animationSpec = tween(150)))
                        },
                        label = "receive_subtitle_transition",
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.basicMarquee(),
                        )
                    }
                }

                ShareModeType.HISTORY -> {
                    Text(
                        text = stringResource(R.string.feat_share_tab_history),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp, horizontal = 8.dp)
                            .basicMarquee(),
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontFamily = XmindVariable,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )

                    val historySub = if (safeSettings.transferHistory.isEmpty()) {
                        stringResource(R.string.feat_share_history_empty_desc)
                    } else {
                        stringResource(R.string.feat_share_history_count, safeSettings.transferHistory.size)
                    }
                    Text(
                        text = historySub,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.basicMarquee(),
                    )
                }
            }
        }
    }

    if (isEditingTitle) {
        val defaultTitle = if (activeFiles.size == 1) activeFiles.first().name else ""
        EditFieldBottomSheet(
            title = stringResource(R.string.feat_share_rename_bundle),
            initialValue = safeSettings.customBundleTitle ?: defaultTitle,
            defaultValue = defaultTitle.ifBlank { null },
            iconRes = R.drawable.rounded_edit_24,
            inputType = FieldInputType.TEXT,
            onSave = { newTitle ->
                viewModel.setCustomBundleTitle(context, newTitle)
            },
            onResetToDefault = {
                viewModel.setCustomBundleTitle(context, null)
            },
            onDismissRequest = { isEditingTitle = false },
        )
    }

    if (isEditingDeviceName) {
        val modelDefault = android.os.Build.MODEL ?: "Android Device"
        EditFieldBottomSheet(
            title = stringResource(R.string.feat_share_edit_device_name),
            initialValue = safeSettings.deviceName,
            defaultValue = modelDefault,
            iconRes = R.drawable.rounded_devices_24,
            inputType = FieldInputType.TEXT,
            onSave = { newName ->
                viewModel.setDeviceName(context, newName)
            },
            onResetToDefault = {
                viewModel.setDeviceName(context, modelDefault)
            },
            onDismissRequest = { isEditingDeviceName = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MeDropModeContentUI(
    viewModel: MeDropViewModel,
    mode: ShareModeType,
    onPickFilesClick: () -> Unit,
    onPickMediaClick: () -> Unit,
    onOpenShareSheetClick: (ShareModeType) -> Unit,
    onPeerBundleReceived: (ReceivedTransferBundle) -> Unit,
    onRequestLocalNetworkAccess: () -> Unit,
    onRequestBackgroundReceiveAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (mode) {
        ShareModeType.SEND -> SendTabContent(
            viewModel = viewModel,
            onPickFilesClick = onPickFilesClick,
            onPickMediaClick = onPickMediaClick,
            onRequestLocalNetworkAccess = onRequestLocalNetworkAccess,
            modifier = modifier,
        )
        ShareModeType.RECEIVE -> ReceiveTabContent(
            viewModel = viewModel,
            onPeerBundleReceived = onPeerBundleReceived,
            onRequestBackgroundReceiveAccess = onRequestBackgroundReceiveAccess,
            modifier = modifier,
        )
        ShareModeType.HISTORY -> HistoryTabContent(
            viewModel = viewModel,
            modifier = modifier,
        )
    }
}

@Composable
private fun SendTabContent(
    viewModel: MeDropViewModel,
    onPickFilesClick: () -> Unit,
    onPickMediaClick: () -> Unit,
    onRequestLocalNetworkAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.shareSettings
    val safeSettings = settings ?: EssentialShareSettings()
    val isImportingFiles by viewModel.isImportingFiles
    val hasFileImportError by viewModel.hasFileImportError
    val files = safeSettings.selectedFiles
    val activeFiles = safeSettings.activeSelectedFiles()
    val activeLinks = safeSettings.activeSelectedLinks()
    var shareText by remember { mutableStateOf("") }
    val peers by NsdDiscoveryHelper.peers.collectAsState()
    val serverUrl by EssentialShareServer.localBaseUrl.collectAsState()
    val receivePeers = remember(peers) { peers.filter { it.mode == "RECEIVE" || it.mode == "SEND" } }

    var isManageMode by remember { mutableStateOf(false) }
    var showSendQr by remember { mutableStateOf(false) }
    var sendQrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val downloadUrl = if ((activeFiles.isNotEmpty() || activeLinks.isNotEmpty()) && !serverUrl.isNullOrBlank()) {
        EssentialShareServer.getPageUrl(ShareModeType.SEND)
    } else {
        null
    }

    LaunchedEffect(showSendQr, downloadUrl) {
        sendQrBitmap = null
        if (showSendQr && !downloadUrl.isNullOrBlank()) {
            sendQrBitmap = withContext(Dispatchers.IO) {
                QrCodeGenerator.generateQrBitmap(
                    content = downloadUrl,
                    size = 640,
                    foregroundColor = android.graphics.Color.BLACK,
                    backgroundColor = android.graphics.Color.WHITE,
                )
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .animateContentSize(animationSpec = spring(stiffness = 500f)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isImportingFiles) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.feat_share_importing_files),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hasFileImportError) {
            Text(
                text = stringResource(R.string.feat_share_import_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.feat_share_add_link_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = shareText,
                    onValueChange = { shareText = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.feat_share_link_placeholder)) },
                )
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as? android.content.ClipboardManager
                        val pasted = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                        if (!pasted.isNullOrBlank()) {
                            val count = viewModel.addLinksFromText(context, pasted)
                            if (count > 0) shareText = ""
                            Toast.makeText(
                                context,
                                if (count > 0) R.string.feat_share_link_added else R.string.feat_share_link_not_found,
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) { Text(stringResource(R.string.feat_share_paste_link)) }
            }
            Button(
                onClick = {
                    if (viewModel.addLink(context, shareText)) {
                        shareText = ""
                    } else {
                        Toast.makeText(context, R.string.feat_share_invalid_link, Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = shareText.isNotBlank(),
            ) {
                Text(stringResource(R.string.feat_share_share_text))
            }
        }

        if (activeLinks.isNotEmpty()) {
            Text(
                text = stringResource(R.string.feat_share_shared_links),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
            RoundedCardContainer {
                activeLinks.forEach { link ->
                    IconToggleItem(
                        iconRes = R.drawable.rounded_share_24,
                        title = link,
                        showToggle = false,
                        trailingIcon = {
                            IconButton(onClick = { viewModel.removeLink(context, link) }) {
                                Icon(
                                    painter = painterResource(R.drawable.rounded_remove_24),
                                    contentDescription = stringResource(R.string.feat_share_remove_link),
                                )
                            }
                        },
                    )
                }
            }
        }

        if (activeFiles.isNotEmpty() || activeLinks.isNotEmpty()) {
            Button(
                onClick = {
                    HapticUtil.performVirtualKeyHaptic(view)
                    if (downloadUrl.isNullOrBlank()) {
                        showSendQr = true
                        onRequestLocalNetworkAccess()
                    } else {
                        showSendQr = !showSendQr
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(painterResource(R.drawable.rounded_qr_code_24), null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.feat_share_show_qr))
            }

            if (showSendQr) {
                sendQrBitmap?.let { bitmap ->
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.feat_share_show_qr),
                        modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
                            .background(androidx.compose.ui.graphics.Color.White).padding(8.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
                if (!downloadUrl.isNullOrBlank()) {
                    Text(
                        downloadUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().basicMarquee(),
                    )
                }
            }
        }

        if (files.isNotEmpty()) {
            Text(
                text = stringResource(R.string.feat_share_section_queue),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )

            RoundedCardContainer(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(animationSpec = spring(stiffness = 500f)),
            ) {
                files.forEach { file ->
                    val sizeLabel = FileShareUtils.formatFileSize(file.sizeBytes)
                    IconToggleItem(
                        iconRes = FileShareUtils.iconForMimeType(file.mimeType, file.name),
                        title = file.name,
                        subtitle = sizeLabel,
                        isChecked = file.isSelected,
                        showToggle = isManageMode,
                        onCheckedChange = { checked ->
                            viewModel.toggleFileSelection(context, file.id, checked)
                        },
                        onClick = if (!isManageMode) {
                            {
                                FileShareUtils.openFileUri(context, file.uriString, file.mimeType)
                            }
                        } else {
                            null
                        },
                        trailingIcon = if (!isManageMode) {
                            {
                                IconButton(
                                    onClick = {
                                        HapticUtil.performVirtualKeyHaptic(view)
                                        viewModel.removeFile(context, file.id)
                                    },
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.rounded_remove_24),
                                        contentDescription = stringResource(R.string.feat_share_remove_file),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else null,
                    )
                }
            }

            ListExpandToggleButton(
                isExpanded = isManageMode,
                onToggle = {
                    HapticUtil.performVirtualKeyHaptic(view)
                    isManageMode = !isManageMode
                },
                expandedText = stringResource(R.string.feat_share_done_managing),
                collapsedText = stringResource(R.string.feat_share_manage_queue),
                collapsedIconRes = R.drawable.rounded_edit_24,
                expandedIconRes = R.drawable.rounded_check_24,
            )

            AnimatedVisibility(
                visible = isManageMode,
                enter = fadeIn(animationSpec = tween(300)) + expandVertically(animationSpec = spring(stiffness = 500f)),
                exit = fadeOut(animationSpec = tween(250)) + shrinkVertically(animationSpec = spring(stiffness = 500f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.feat_share_section_actions),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                    )

                    RoundedCardContainer {
                        IconToggleItem(
                            iconRes = R.drawable.rounded_folder_24,
                            title = stringResource(R.string.feat_share_add_files),
                            subtitle = stringResource(R.string.feat_share_add_files_desc),
                            showToggle = false,
                            onClick = onPickFilesClick,
                        )
                        IconToggleItem(
                            iconRes = R.drawable.rounded_folder_24,
                            title = stringResource(R.string.feat_share_pick_media),
                            subtitle = stringResource(R.string.feat_share_pick_media_desc),
                            showToggle = false,
                            onClick = onPickMediaClick,
                        )
                        val systemSheetChooserTitle = stringResource(R.string.feat_share_system_sheet)
                        IconToggleItem(
                            iconRes = R.drawable.rounded_share_24,
                            title = systemSheetChooserTitle,
                            subtitle = stringResource(R.string.feat_share_system_sheet_desc),
                            showToggle = false,
                            onClick = {
                                FileShareUtils.createShareChooserIntent(
                                    context = context,
                                    files = activeFiles,
                                    chooserTitle = systemSheetChooserTitle,
                                )?.let(context::startActivity)
                            },
                        )
                        IconToggleItem(
                            iconRes = R.drawable.rounded_delete_24,
                            title = stringResource(R.string.feat_share_clear_files),
                            showToggle = false,
                            onClick = {
                                isManageMode = false
                                viewModel.clearSelectedFiles(context)
                            },
                        )
                    }
                }
            }
        } else {
            Text(
                text = stringResource(R.string.feat_share_section_quick_start),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 8.dp),
            )

            RoundedCardContainer {
                IconToggleItem(
                    iconRes = R.drawable.rounded_folder_24,
                    title = stringResource(R.string.feat_share_add_files),
                    subtitle = stringResource(R.string.feat_share_add_files_desc),
                    showToggle = false,
                    onClick = onPickFilesClick,
                )
                IconToggleItem(
                    iconRes = R.drawable.rounded_folder_24,
                    title = stringResource(R.string.feat_share_pick_media),
                    subtitle = stringResource(R.string.feat_share_pick_media_desc),
                    showToggle = false,
                    onClick = onPickMediaClick,
                )
            }
        }

        Text(
            text = stringResource(R.string.feat_share_nearby_devices),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 4.dp),
        )

        if (receivePeers.isEmpty()) {
            RoundedCardContainer {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                IconToggleItem(
                    iconRes = R.drawable.rounded_devices_24,
                    title = stringResource(R.string.feat_share_searching_nearby_devices),
                    subtitle = stringResource(R.string.feat_share_searching_nearby_devices_desc),
                    showToggle = false,
                )
            }
        } else {
            RoundedCardContainer {
                receivePeers.forEach { peer ->
                    val sentToPeerMsg = stringResource(R.string.feat_share_sent_to_peer, peer.deviceName)
                    val peerFailedMsg = stringResource(R.string.feat_share_peer_failed)
                    IconToggleItem(
                        iconRes = R.drawable.rounded_devices_24,
                        title = peer.deviceName,
                        subtitle = if (activeFiles.isNotEmpty()) {
                            stringResource(R.string.feat_share_peer_send_hint)
                        } else {
                            stringResource(R.string.feat_share_peer_select_files_hint)
                        },
                        showToggle = false,
                        onClick = {
                            if (activeFiles.isEmpty()) {
                                onPickFilesClick()
                            } else {
                                scope.launch {
                                    val payload = EssentialShareServer.buildTransferPayload()
                                    if (payload != null) {
                                        val ok = EssentialShareServer.pushBundleToPeer(peer.host, peer.port, payload)
                                        val msg = if (ok) sentToPeerMsg else peerFailedMsg
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        trailingIcon = {
                            Icon(
                                painter = painterResource(
                                    if (activeFiles.isNotEmpty()) R.drawable.rounded_upload_24 else R.drawable.rounded_folder_24,
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().height(160.dp))
    }

}

@Composable
private fun ReceiveTabContent(
    viewModel: MeDropViewModel,
    onPeerBundleReceived: (ReceivedTransferBundle) -> Unit,
    onRequestBackgroundReceiveAccess: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.shareSettings
    val safeSettings = settings ?: EssentialShareSettings()
    val bluetoothState by BluetoothTransferManager.state.collectAsState()
    val isBluetoothScanning = bluetoothState.isDiscovering ||
        bluetoothState.message == BluetoothTransferManager.Message.SEARCHING ||
        bluetoothState.message == BluetoothTransferManager.Message.READY
    val bluetoothEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (BluetoothTransferManager.isBluetoothEnabled() &&
            BluetoothTransferManager.hasRequiredPermissions(context)
        ) {
            BluetoothTransferManager.start(context, safeSettings.enableReceiving)
        }
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        when {
            !BluetoothTransferManager.hasRequiredPermissions(context) -> {
                Toast.makeText(context, R.string.feat_share_bt_permission_required, Toast.LENGTH_LONG).show()
            }
            !BluetoothTransferManager.isBluetoothAvailable() -> {
                Toast.makeText(context, R.string.feat_share_bt_unsupported, Toast.LENGTH_SHORT).show()
            }
            !BluetoothTransferManager.isBluetoothEnabled() -> {
                bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            else -> BluetoothTransferManager.start(context, safeSettings.enableReceiving)
        }
    }
    val serverUrl by EssentialShareServer.localBaseUrl.collectAsState()
    val peers by NsdDiscoveryHelper.peers.collectAsState()
    val sendingPeers = remember(peers) { peers.filter { it.mode == "SEND" && it.fileCount > 0 } }
    val receiveUrl = if (safeSettings.enableReceiving) {
        EssentialShareServer.getPageUrl(ShareModeType.RECEIVE)
    } else {
        null
    }
    var showMoreOptions by remember { mutableStateOf(false) }
    var isEditingDeviceName by remember { mutableStateOf(false) }
    var showReceiveQr by remember { mutableStateOf(false) }
    var receiveQrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    fun setBluetoothScanning(enabled: Boolean) {
        HapticUtil.performVirtualKeyHaptic(view)
        if (!enabled) {
            BluetoothTransferManager.stop()
            return
        }
        if (!BluetoothTransferManager.isBluetoothAvailable()) {
            Toast.makeText(context, R.string.feat_share_bt_unsupported, Toast.LENGTH_SHORT).show()
        } else if (!BluetoothTransferManager.hasRequiredPermissions(context)) {
            bluetoothPermissionLauncher.launch(BluetoothTransferManager.requiredPermissions())
        } else if (!BluetoothTransferManager.isBluetoothEnabled()) {
            bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else if (!BluetoothTransferManager.start(context, safeSettings.enableReceiving)) {
            Toast.makeText(context, R.string.feat_share_bt_failed, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(showReceiveQr, receiveUrl) {
        receiveQrBitmap = null
        if (showReceiveQr && !receiveUrl.isNullOrBlank()) {
            receiveQrBitmap = withContext(Dispatchers.IO) {
                QrCodeGenerator.generateQrBitmap(
                    content = receiveUrl,
                    size = 640,
                    foregroundColor = android.graphics.Color.BLACK,
                    backgroundColor = android.graphics.Color.WHITE,
                )
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .animateContentSize(animationSpec = spring(stiffness = 500f)),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.align(Alignment.CenterHorizontally).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.feat_share_bluetooth_scanning),
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = XmindVariable),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Switch(
                checked = isBluetoothScanning,
                onCheckedChange = ::setBluetoothScanning,
            )
        }

        RoundedCardContainer {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceBright).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconToggleItem(
                    iconRes = R.drawable.rounded_contactless_24,
                    title = stringResource(if (safeSettings.enableReceiving) R.string.feat_share_ready_to_receive else R.string.feat_share_receiving_paused),
                    subtitle = stringResource(R.string.feat_medrop_enable_receiving_desc),
                    isChecked = safeSettings.enableReceiving,
                    onCheckedChange = { viewModel.setEnableReceiving(context, it) },
                )
                Text(
                    text = if (serverUrl.isNullOrBlank()) stringResource(R.string.feat_share_no_wifi) else stringResource(R.string.feat_share_receiving_ready_nfc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Button(
            onClick = {
                HapticUtil.performVirtualKeyHaptic(view)
                if (receiveUrl.isNullOrBlank()) {
                    showReceiveQr = true
                    onRequestBackgroundReceiveAccess()
                } else {
                    showReceiveQr = !showReceiveQr
                    if (showReceiveQr) onRequestBackgroundReceiveAccess()
                }
            },
            enabled = safeSettings.enableReceiving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(painterResource(R.drawable.rounded_qr_code_24), null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.feat_share_show_qr))
        }

        if (showReceiveQr) {
            receiveQrBitmap?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.feat_share_show_qr),
                    modifier = Modifier.size(220.dp).align(Alignment.CenterHorizontally)
                        .background(androidx.compose.ui.graphics.Color.White).padding(8.dp),
                    contentScale = ContentScale.Fit,
                )
            }
            if (!receiveUrl.isNullOrBlank()) {
                Text(receiveUrl, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().basicMarquee())
            }
        }

        Text(stringResource(R.string.feat_share_nearby_senders), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)

        if (sendingPeers.isEmpty()) {
            RoundedCardContainer {
                IconToggleItem(
                    iconRes = R.drawable.rounded_devices_24,
                    title = stringResource(R.string.feat_share_searching_nearby_devices),
                    subtitle = stringResource(R.string.feat_share_searching_nearby_devices_desc),
                    showToggle = false,
                )
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                sendingPeers.forEach { peer ->
                    val peerFailedMsg = stringResource(R.string.feat_share_peer_failed)
                    RoundedCardContainer(
                        modifier = Modifier.width(132.dp).clickable {
                            scope.launch {
                                val bundle = EssentialShareServer.fetchBundleFromUrl("http://" + peer.host + ":" + peer.port)
                                if (bundle != null) onPeerBundleReceived(bundle)
                                else Toast.makeText(context, peerFailedMsg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    ) {
                        Column(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceBright).padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(painterResource(R.drawable.rounded_devices_24), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                            Text(peer.deviceName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                            Text(
                                stringResource(R.string.feat_share_files_summary, peer.fileCount, FileShareUtils.formatFileSize(peer.totalSizeBytes)),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }

        ListExpandToggleButton(
            isExpanded = showMoreOptions,
            onToggle = { HapticUtil.performVirtualKeyHaptic(view); showMoreOptions = !showMoreOptions },
            expandedText = stringResource(R.string.feat_share_hide_receive_options),
            collapsedText = stringResource(R.string.feat_share_receive_options),
        )
        AnimatedVisibility(
            visible = showMoreOptions,
            enter = fadeIn(animationSpec = tween(300)) + expandVertically(animationSpec = spring(stiffness = 500f)),
            exit = fadeOut(animationSpec = tween(250)) + shrinkVertically(animationSpec = spring(stiffness = 500f)),
        ) {
            RoundedCardContainer {
                IconToggleItem(iconRes = R.drawable.rounded_folder_24, title = stringResource(R.string.feat_share_save_location), subtitle = stringResource(R.string.feat_share_save_location_value), showToggle = false)
                IconToggleItem(iconRes = R.drawable.rounded_devices_24, title = stringResource(R.string.feat_share_device_name), subtitle = safeSettings.deviceName, showToggle = false, onClick = { isEditingDeviceName = true })
                IconToggleItem(iconRes = R.drawable.rounded_check_24, title = stringResource(R.string.feat_share_auto_accept), description = stringResource(R.string.feat_share_auto_accept_desc), isChecked = safeSettings.autoAcceptTransfers, onCheckedChange = { viewModel.setAutoAcceptTransfers(context, it) })
                IconToggleItem(iconRes = R.drawable.rounded_globe_24, title = stringResource(R.string.feat_medrop_iphone_support), description = stringResource(R.string.feat_medrop_iphone_support_desc), isChecked = safeSettings.enableWebFallback, onCheckedChange = { viewModel.setEnableWebFallback(context, it) })
            }
        }
        Spacer(Modifier.height(160.dp))
    }

    if (isEditingDeviceName) {
        val modelDefault = android.os.Build.MODEL ?: "Android Device"
        EditFieldBottomSheet(
            title = stringResource(R.string.feat_share_edit_device_name),
            initialValue = safeSettings.deviceName,
            defaultValue = modelDefault,
            iconRes = R.drawable.rounded_devices_24,
            inputType = FieldInputType.TEXT,
            onSave = { viewModel.setDeviceName(context, it) },
            onResetToDefault = { viewModel.setDeviceName(context, modelDefault) },
            onDismissRequest = { isEditingDeviceName = false },
        )
    }
}
@Composable
private fun HistoryTabContent(
    viewModel: MeDropViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val settings by viewModel.shareSettings
    val safeSettings = settings ?: EssentialShareSettings()
    val history = safeSettings.transferHistory
    var showClearHistoryConfirmation by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .animateContentSize(animationSpec = spring(stiffness = 500f)),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (history.isEmpty()) {
            RoundedCardContainer {
                IconToggleItem(
                    iconRes = R.drawable.rounded_history_24,
                    title = stringResource(R.string.feat_share_history_empty),
                    description = stringResource(R.string.feat_share_history_empty_desc),
                    showToggle = false,
                )
            }
        } else {
            RoundedCardContainer {
                history.forEach { record ->
                    val directionPrefix = if (record.direction == TransferDirection.SENT) {
                        stringResource(R.string.feat_share_sent_prefix, record.peerName)
                    } else {
                        stringResource(R.string.feat_share_received_prefix, record.peerName)
                    }
                    val sizeText = FileShareUtils.formatFileSize(record.totalSizeBytes)
                    IconToggleItem(
                        iconRes = FileShareUtils.iconForMimeType(record.mimeType, record.fileName),
                        title = record.fileName,
                        subtitle = "$directionPrefix • $sizeText",
                        showToggle = false,
                        onClick = record.localUriString?.let { uriStr ->
                            {
                                FileShareUtils.openFileUri(context, uriStr, record.mimeType)
                            }
                        },
                        trailingIcon = {
                            Icon(
                                painter = painterResource(
                                    if (record.direction == TransferDirection.SENT) {
                                        R.drawable.rounded_upload_24
                                    } else {
                                        R.drawable.rounded_download_24
                                    },
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                }
            }

            ListExpandToggleButton(
                isExpanded = false,
                onToggle = {
                    HapticUtil.performVirtualKeyHaptic(view)
                    showClearHistoryConfirmation = true
                },
                collapsedText = stringResource(R.string.feat_share_clear_history),
                expandedText = stringResource(R.string.feat_share_clear_history),
                iconRes = R.drawable.rounded_delete_24,
            )
        }

        Box(modifier = Modifier.fillMaxWidth().height(160.dp))
    }

    if (showClearHistoryConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirmation = false },
            title = { Text(stringResource(R.string.feat_share_clear_history_confirm_title)) },
            text = { Text(stringResource(R.string.feat_share_clear_history_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearHistory(context)
                        showClearHistoryConfirmation = false
                    },
                ) {
                    Text(stringResource(R.string.feat_share_clear_history))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirmation = false }) {
                    Text(stringResource(R.string.feat_medrop_action_cancel))
                }
            },
        )
    }
}
