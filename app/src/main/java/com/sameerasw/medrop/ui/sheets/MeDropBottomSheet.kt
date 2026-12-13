package com.sameerasw.medrop.ui.sheets

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Build
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.sameerasw.medrop.MainActivity
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.services.BackgroundReceiveService
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.services.MeDropHceService
import com.sameerasw.medrop.ui.core.pickers.SegmentedPicker
import com.sameerasw.medrop.ui.core.sheets.EditFieldBottomSheet
import com.sameerasw.medrop.ui.core.sheets.FieldInputType
import com.sameerasw.medrop.ui.core.sheets.MeDropBottomSheetContainer
import com.sameerasw.medrop.ui.core.containers.RoundedCardContainer
import com.sameerasw.medrop.ui.effects.NfcRippleEffect
import com.sameerasw.medrop.ui.theme.Shapes
import com.sameerasw.medrop.utils.BluetoothTransferManager
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.HapticUtil
import com.sameerasw.medrop.utils.MeDropNfcManager
import com.sameerasw.medrop.utils.WifiDirectDiscoveryHelper
import com.sameerasw.medrop.utils.QrCodeGenerator
import com.sameerasw.medrop.viewmodels.MeDropViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TransferMethod {
    NFC,
    QR,
    WIFI_DISCOVERY,
    BLUETOOTH,
    CABLE,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MeDropBottomSheet(
    viewModel: MeDropViewModel,
    initialMode: ShareModeType? = null,
    hasLocalNetworkAccess: Boolean,
    onRequestLocalNetworkAccess: () -> Unit,
    onRequestBackgroundReceiveAccess: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.check(context)
    }

    val settings by viewModel.shareSettings
    val safeSettings = settings ?: EssentialShareSettings()
    val currentSettings by rememberUpdatedState(safeSettings)
    val isImportingFiles by viewModel.isImportingFiles
    val hasFileImportError by viewModel.hasFileImportError
    val activeFiles = safeSettings.activeSelectedFiles()
    val activeLinks = safeSettings.activeSelectedLinks()
    var linkInput by remember { mutableStateOf("") }

    var sheetMode by remember(initialMode, safeSettings.activeMode) {
        mutableStateOf(
            when (initialMode) {
                ShareModeType.RECEIVE -> ShareModeType.RECEIVE
                ShareModeType.SEND -> ShareModeType.SEND
                else -> if (safeSettings.activeMode == ShareModeType.RECEIVE) ShareModeType.RECEIVE else ShareModeType.SEND
            },
        )
    }

    val isScanActive by MeDropHceService.isScanActive.collectAsState()
    val serverUrl by EssentialShareServer.localBaseUrl.collectAsState()
    val wifiDirectState by WifiDirectDiscoveryHelper.state.collectAsState()
    val bluetoothState by BluetoothTransferManager.state.collectAsState()
    val serverPort by EssentialShareServer.serverPort.collectAsState()
    var sheetRippleTrigger by remember { mutableStateOf(0) }
    var avatarCenterOffset by remember { mutableStateOf<Offset?>(null) }
    var receivedBundle by remember { mutableStateOf<ReceivedTransferBundle?>(null) }
    var transferMethod by remember(initialMode) { mutableStateOf(TransferMethod.WIFI_DISCOVERY) }
    val isQrModeActive = transferMethod == TransferMethod.QR
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isEditingTitle by remember { mutableStateOf(false) }
    var bluetoothActive by remember { mutableStateOf(false) }
    var pendingWifiDirectPeer by remember { mutableStateOf<com.sameerasw.medrop.domain.model.DiscoveredPeer?>(null) }
    var directTransferInProgress by remember { mutableStateOf(false) }
    val sentToDirectPeerMessage = stringResource(
        R.string.feat_share_sent_to_peer,
        pendingWifiDirectPeer?.deviceName.orEmpty(),
    )
    var cableTransferUrl by remember { mutableStateOf<String?>(null) }
    var showWifiPermissionRationale by remember { mutableStateOf(false) }
    var showWifiPermissionSettings by remember { mutableStateOf(false) }
    var pendingWifiPermissions by remember { mutableStateOf(emptyArray<String>()) }
    var showBluetoothPermissionRationale by remember { mutableStateOf(false) }
    var showBluetoothPermissionSettings by remember { mutableStateOf(false) }
    var pendingBluetoothPermissions by remember { mutableStateOf(emptyArray<String>()) }

    val discoverabilityLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {}
    val bluetoothEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        bluetoothActive = result.resultCode == Activity.RESULT_OK && BluetoothTransferManager.isBluetoothEnabled()
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (BluetoothTransferManager.hasRequiredPermissions(context)) {
            if (BluetoothTransferManager.isBluetoothAvailable() && !BluetoothTransferManager.isBluetoothEnabled()) {
                bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } else {
                bluetoothActive = true
            }
        } else {
            Toast.makeText(context, R.string.feat_share_bt_permission_required, Toast.LENGTH_LONG).show()
        }
    }
    val wifiDirectPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (WifiDirectDiscoveryHelper.hasRequiredPermissions(context)) {
            EssentialShareServer.ensureStarted(context)
            WifiDirectDiscoveryHelper.start(
                context,
                safeSettings.deviceName,
                EssentialShareServer.serverPort.value,
                sheetMode.name,
            )
        } else {
            Toast.makeText(context, R.string.feat_share_wifi_direct_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    fun requestWifiDirectDiscovery() {
        if (!hasLocalNetworkAccess) {
            onRequestLocalNetworkAccess()
            return
        }
        EssentialShareServer.ensureStarted(context)
        if (!WifiDirectDiscoveryHelper.hasRequiredPermissions(context)) {
            val missingPermissions = WifiDirectDiscoveryHelper.requiredPermissions().filter { permission ->
                ContextCompat.checkSelfPermission(context, permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }.toTypedArray()
            val previouslyRequested = context.getSharedPreferences("permission_requests", android.content.Context.MODE_PRIVATE)
                .getBoolean("wifi_direct_nearby_requested", false)
            when {
                missingPermissions.any { activity?.shouldShowRequestPermissionRationale(it) == true } -> {
                    pendingWifiPermissions = missingPermissions
                    showWifiPermissionRationale = true
                }
                previouslyRequested -> showWifiPermissionSettings = true
                else -> {
                    context.getSharedPreferences("permission_requests", android.content.Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("wifi_direct_nearby_requested", true)
                        .apply()
                    wifiDirectPermissionLauncher.launch(missingPermissions)
                }
            }
        } else {
            WifiDirectDiscoveryHelper.start(context, safeSettings.deviceName, EssentialShareServer.serverPort.value, sheetMode.name)
        }
    }

    fun requestBluetoothPermissions() {
        val missingPermissions = BluetoothTransferManager.requiredPermissions().filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
        if (missingPermissions.isEmpty()) return
        val preferences = context.getSharedPreferences("permission_requests", android.content.Context.MODE_PRIVATE)
        val previouslyRequested = preferences.getBoolean("bluetooth_nearby_requested", false)
        when {
            missingPermissions.any { activity?.shouldShowRequestPermissionRationale(it) == true } -> {
                pendingBluetoothPermissions = missingPermissions
                showBluetoothPermissionRationale = true
            }
            previouslyRequested -> showBluetoothPermissionSettings = true
            else -> {
                preferences.edit().putBoolean("bluetooth_nearby_requested", true).apply()
                bluetoothPermissionLauncher.launch(missingPermissions)
            }
        }
    }

    fun activateBluetooth() {
        if (!BluetoothTransferManager.hasRequiredPermissions(context)) {
            requestBluetoothPermissions()
        } else if (!BluetoothTransferManager.isBluetoothAvailable()) {
            bluetoothActive = false
        } else if (!BluetoothTransferManager.isBluetoothEnabled()) {
            bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            bluetoothActive = true
        }
    }

    fun makeBluetoothDiscoverable() {
        if (!BluetoothTransferManager.hasRequiredPermissions(context)) {
            requestBluetoothPermissions()
        } else if (!BluetoothTransferManager.isBluetoothAvailable()) {
            bluetoothActive = false
        } else if (!BluetoothTransferManager.isBluetoothEnabled()) {
            bluetoothEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            bluetoothActive = true
            discoverabilityLauncher.launch(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(
                    BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,
                    300,
                ),
            )
        }
    }

    DisposableEffect(transferMethod, bluetoothActive, safeSettings.enableReceiving) {
        if (transferMethod == TransferMethod.BLUETOOTH && bluetoothActive) {
            BluetoothTransferManager.start(context, safeSettings.enableReceiving)
        }
        onDispose { BluetoothTransferManager.stop() }
    }

    DisposableEffect(
        transferMethod,
        hasLocalNetworkAccess,
        sheetMode,
        safeSettings.deviceName,
        safeSettings.enableReceiving,
        serverPort,
    ) {
        if (transferMethod == TransferMethod.WIFI_DISCOVERY && hasLocalNetworkAccess &&
            (sheetMode != ShareModeType.RECEIVE || safeSettings.enableReceiving) &&
            WifiDirectDiscoveryHelper.hasRequiredPermissions(context) && serverPort > 0
        ) {
            WifiDirectDiscoveryHelper.start(context, safeSettings.deviceName, serverPort, sheetMode.name)
        }
        onDispose {
            if (BackgroundReceiveService.isReceiveServiceActive() && safeSettings.enableReceiving &&
                WifiDirectDiscoveryHelper.hasRequiredPermissions(context) && serverPort > 0
            ) {
                WifiDirectDiscoveryHelper.start(context, safeSettings.deviceName, serverPort, "RECEIVE")
            } else {
                WifiDirectDiscoveryHelper.stop()
            }
            pendingWifiDirectPeer = null
            directTransferInProgress = false
        }
    }

    // Collect incoming transfers while sheet is visible
    LaunchedEffect(Unit) {
        EssentialShareServer.receivedTransfers.collect { bundle ->
            if (currentSettings.showRipple) {
                sheetRippleTrigger++
                val center = avatarCenterOffset
                val (cx, cy) = if (center != null) center.x to center.y else 500f to 500f
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    NfcRippleEffect.triggerOnView(view, cx, cy)
                }
                MainActivity.triggerLiquidRipple(cx, cy)
            }
            HapticUtil.performHeavyHaptic(view)
            if (bundle.isAlreadySaved) {
                viewModel.recordReceivedBundle(context, bundle)
            }
            receivedBundle = bundle
        }
    }

    LaunchedEffect(Unit) {
        BluetoothTransferManager.incomingTransfers.collect { bundle ->
            HapticUtil.performHeavyHaptic(view)
            if (currentSettings.autoAcceptTransfers) {
                scope.launch {
                    try {
                        val saved = EssentialShareServer.downloadBundleToDevice(context, bundle)
                        if (saved.isAlreadySaved) viewModel.recordReceivedBundle(context, saved)
                        receivedBundle = saved
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        Log.e("MeDropBottomSheet", "Failed to save Bluetooth transfer", error)
                        receivedBundle = bundle
                    }
                }
            } else {
                receivedBundle = bundle
            }
        }
    }

    LaunchedEffect(
        wifiDirectState.isConnected,
        wifiDirectState.connectedPeerAddress,
        pendingWifiDirectPeer,
        sheetMode,
    ) {
        val peer = pendingWifiDirectPeer
            ?: wifiDirectState.connectedPeerAddress?.let { address ->
                wifiDirectState.peers.firstOrNull { it.host.equals(address, ignoreCase = true) }
            }
            ?: return@LaunchedEffect
        if (!wifiDirectState.isConnected || directTransferInProgress) return@LaunchedEffect
        directTransferInProgress = true
        val peerHost = wifiDirectState.groupOwnerHost
        if (peerHost.isNullOrBlank()) {
            Toast.makeText(context, R.string.feat_share_wifi_direct_group_owner, Toast.LENGTH_LONG).show()
            WifiDirectDiscoveryHelper.disconnect()
            pendingWifiDirectPeer = null
            directTransferInProgress = false
            return@LaunchedEffect
        }
        if (wifiDirectState.isGroupOwner) {
            if (sheetMode == ShareModeType.SEND && pendingWifiDirectPeer != null) {
                Toast.makeText(context, R.string.feat_share_wifi_direct_waiting_for_peer, Toast.LENGTH_LONG).show()
            }
            return@LaunchedEffect
        }

        if (sheetMode == ShareModeType.SEND) {
            val sent = EssentialShareServer.sendFilesOverWifiDirect(
                context = context,
                peerHost = peerHost,
                peerPort = peer.port,
                senderName = safeSettings.deviceName,
                files = activeFiles,
                links = activeLinks,
            )
            if (sent) {
                activeFiles.forEach { viewModel.recordSentFile(context, it, peer.deviceName) }
                Toast.makeText(context, sentToDirectPeerMessage, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, R.string.feat_share_wifi_direct_peer_error, Toast.LENGTH_LONG).show()
            }
            WifiDirectDiscoveryHelper.disconnect()
            pendingWifiDirectPeer = null
            directTransferInProgress = false
        } else {
            val peerUrl = "http://$peerHost:${peer.port}"
            val bundle = EssentialShareServer.fetchBundleFromUrl("$peerUrl/manifest.json", peerUrl)
            if (bundle == null) {
                Toast.makeText(context, R.string.feat_share_wifi_direct_peer_error, Toast.LENGTH_LONG).show()
                WifiDirectDiscoveryHelper.disconnect()
                pendingWifiDirectPeer = null
                directTransferInProgress = false
            } else if (safeSettings.autoAcceptTransfers) {
                try {
                    val saved = EssentialShareServer.downloadBundleToDevice(context, bundle)
                    if (saved.isAlreadySaved) viewModel.recordReceivedBundle(context, saved)
                    receivedBundle = saved
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.e("MeDropBottomSheet", "Wi-Fi Direct receive failed", error)
                    receivedBundle = bundle
                }
            } else {
                receivedBundle = bundle
            }
        }
    }

    LaunchedEffect(isScanActive) {
        if (isScanActive && safeSettings.showRipple) {
            sheetRippleTrigger++
            val center = avatarCenterOffset
            val (cx, cy) = if (center != null) {
                center.x to center.y
            } else {
                val loc = IntArray(2)
                view.getLocationInWindow(loc)
                (loc[0] + (view.width / 2f)) to (loc[1] + (view.height / 3f))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                NfcRippleEffect.triggerOnView(view, cx, cy)
            }
            MainActivity.triggerLiquidRipple(cx, cy)
        }
    }

    // Start NFC Broadcast + HTTP server when sheet opens
    LaunchedEffect(sheetMode, safeSettings.enableReceiving, hasLocalNetworkAccess) {
        if (sheetMode == ShareModeType.RECEIVE) {
            if (safeSettings.enableReceiving && hasLocalNetworkAccess) {
                BackgroundReceiveService.start(context)
            } else if (!safeSettings.enableReceiving) {
                BackgroundReceiveService.stop(context)
            }
        }
    }

    val shouldListenForNfc = hasLocalNetworkAccess && safeSettings.enableReceiving &&
        sheetMode == ShareModeType.SEND && activeFiles.isEmpty() && activeLinks.isEmpty()
    val shouldBroadcastNfc = hasLocalNetworkAccess && (
        (sheetMode == ShareModeType.SEND && (activeFiles.isNotEmpty() || activeLinks.isNotEmpty())) ||
            (sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving)
        )

    DisposableEffect(activity, lifecycleOwner, safeSettings, sheetMode, transferMethod, hasLocalNetworkAccess) {
        val broadcastOwner = Any()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch {
                    val effectiveSettings = safeSettings.copy(activeMode = sheetMode)
                    if (activity != null) {
                        if (shouldBroadcastNfc) {
                            MeDropNfcManager.startBroadcast(activity, effectiveSettings, broadcastOwner)
                        }
                        if (shouldListenForNfc) {
                            MeDropNfcManager.enableReaderMode(activity) { bundle ->
                                HapticUtil.performHeavyHaptic(view)
                                receivedBundle = bundle
                            }
                        }
                    } else if (shouldBroadcastNfc) {
                        MeDropNfcManager.startBroadcast(context, effectiveSettings, broadcastOwner)
                    }
                }
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                scope.launch {
                    if (activity != null) {
                        MeDropNfcManager.stopBroadcast(activity, broadcastOwner)
                        MeDropNfcManager.disableReaderMode(activity)
                    } else {
                        MeDropNfcManager.stopBroadcast(context, broadcastOwner)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        scope.launch {
            val effectiveSettings = safeSettings.copy(activeMode = sheetMode)
            if (activity != null) {
                if (shouldBroadcastNfc) {
                    MeDropNfcManager.startBroadcast(activity, effectiveSettings, broadcastOwner)
                }
                if (shouldListenForNfc) {
                    MeDropNfcManager.enableReaderMode(activity) { bundle ->
                        HapticUtil.performHeavyHaptic(view)
                        receivedBundle = bundle
                    }
                }
            } else if (shouldBroadcastNfc) {
                MeDropNfcManager.startBroadcast(context, effectiveSettings, broadcastOwner)
            }
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            scope.launch {
                if (activity != null) {
                    MeDropNfcManager.stopBroadcast(activity, broadcastOwner)
                    MeDropNfcManager.disableReaderMode(activity)
                } else {
                    MeDropNfcManager.stopBroadcast(context, broadcastOwner)
                }
            }
        }
    }

    val window = activity?.window
    val originalBrightness = remember(window) {
        window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }

    val targetBrightness = if (isQrModeActive) 1f else originalBrightness
    val animatedBrightness by animateFloatAsState(
        targetValue = if (targetBrightness < 0f) 0.5f else targetBrightness,
        animationSpec = tween(400, easing = LinearOutSlowInEasing),
        label = "screen_brightness",
    )

    LaunchedEffect(isQrModeActive, animatedBrightness) {
        window?.let { win ->
            val lp = win.attributes
            lp.screenBrightness = if (isQrModeActive) animatedBrightness else originalBrightness
            win.attributes = lp
        }
    }

    DisposableEffect(window) {
        onDispose {
            window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = originalBrightness
                win.attributes = lp
            }
        }
    }

    LaunchedEffect(transferMethod, sheetMode, activeFiles, activeLinks, safeSettings.enableReceiving) {
        if (transferMethod != TransferMethod.CABLE) {
            cableTransferUrl = null
            return@LaunchedEffect
        }
        while (isActive) {
            cableTransferUrl = withContext(Dispatchers.IO) {
                when {
                    sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving ->
                        EssentialShareServer.getReceivePageUrl(preferUsb = true)
                    sheetMode == ShareModeType.SEND && (activeFiles.isNotEmpty() || activeLinks.isNotEmpty()) ->
                        EssentialShareServer.getDownloadPageUrl(preferUsb = true)
                    else -> {
                        EssentialShareServer.refreshLocalUrl(preferUsb = true)
                        null
                    }
                }
            }
            delay(1500)
        }
    }

    val transferUrl = remember(transferMethod, sheetMode, serverUrl, activeFiles, activeLinks, cableTransferUrl) {
        when (transferMethod) {
            TransferMethod.QR -> when {
                sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving ->
                    EssentialShareServer.getPageUrl(ShareModeType.RECEIVE)
                sheetMode == ShareModeType.SEND && (activeFiles.isNotEmpty() || activeLinks.isNotEmpty()) ->
                    EssentialShareServer.getPageUrl(ShareModeType.SEND)
                else -> null
            }
            TransferMethod.CABLE -> cableTransferUrl
            else -> null
        }
    }

    LaunchedEffect(isQrModeActive, transferUrl, sheetMode, activeFiles, activeLinks) {
        qrBitmap = null
        if (isQrModeActive && !transferUrl.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                val generated = QrCodeGenerator.generateQrBitmap(
                    content = transferUrl,
                    size = 1000,
                    foregroundColor = AndroidColor.BLACK,
                    backgroundColor = AndroidColor.WHITE,
                    logo = null,
                )
                withContext(Dispatchers.Main) {
                    qrBitmap = generated
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .systemBarsPadding(),
    ) {
        if (showWifiPermissionRationale) {
            AlertDialog(
                onDismissRequest = { showWifiPermissionRationale = false },
                title = { Text(stringResource(R.string.feat_share_wifi_direct_permission_required)) },
                text = { Text(stringResource(R.string.feat_share_wifi_direct_permission_rationale)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showWifiPermissionRationale = false
                            context.getSharedPreferences("permission_requests", android.content.Context.MODE_PRIVATE)
                                .edit()
                                .putBoolean("wifi_direct_nearby_requested", true)
                                .apply()
                            wifiDirectPermissionLauncher.launch(pendingWifiPermissions)
                        },
                    ) { Text(stringResource(R.string.feat_share_permission_continue)) }
                },
                dismissButton = {
                    TextButton(onClick = { showWifiPermissionRationale = false }) {
                        Text(stringResource(R.string.feat_share_permission_cancel))
                    }
                },
            )
        }
        if (showWifiPermissionSettings) {
            AlertDialog(
                onDismissRequest = { showWifiPermissionSettings = false },
                title = { Text(stringResource(R.string.feat_share_wifi_direct_permission_required)) },
                text = { Text(stringResource(R.string.feat_share_wifi_direct_open_settings)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showWifiPermissionSettings = false
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        },
                    ) { Text(stringResource(R.string.feat_share_wifi_direct_open_app_settings)) }
                },
                dismissButton = {
                    TextButton(onClick = { showWifiPermissionSettings = false }) {
                        Text(stringResource(R.string.feat_share_permission_cancel))
                    }
                },
            )
        }
        if (showBluetoothPermissionRationale) {
            AlertDialog(
                onDismissRequest = { showBluetoothPermissionRationale = false },
                title = { Text(stringResource(R.string.feat_share_bt_permission_required)) },
                text = { Text(stringResource(R.string.feat_share_bt_permission_rationale)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showBluetoothPermissionRationale = false
                            context.getSharedPreferences("permission_requests", android.content.Context.MODE_PRIVATE)
                                .edit()
                                .putBoolean("bluetooth_nearby_requested", true)
                                .apply()
                            bluetoothPermissionLauncher.launch(pendingBluetoothPermissions)
                        },
                    ) { Text(stringResource(R.string.feat_share_permission_continue)) }
                },
                dismissButton = {
                    TextButton(onClick = { showBluetoothPermissionRationale = false }) {
                        Text(stringResource(R.string.feat_share_permission_cancel))
                    }
                },
            )
        }
        if (showBluetoothPermissionSettings) {
            AlertDialog(
                onDismissRequest = { showBluetoothPermissionSettings = false },
                title = { Text(stringResource(R.string.feat_share_bt_permission_required)) },
                text = { Text(stringResource(R.string.feat_share_bt_open_settings)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showBluetoothPermissionSettings = false
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        },
                    ) { Text(stringResource(R.string.feat_share_wifi_direct_open_app_settings)) }
                },
                dismissButton = {
                    TextButton(onClick = { showBluetoothPermissionSettings = false }) {
                        Text(stringResource(R.string.feat_share_permission_cancel))
                    }
                },
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.feat_share_scan_bluetooth),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Switch(
                        checked = transferMethod == TransferMethod.BLUETOOTH && bluetoothActive,
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                transferMethod = TransferMethod.BLUETOOTH
                                activateBluetooth()
                            } else {
                                bluetoothActive = false
                                if (transferMethod == TransferMethod.BLUETOOTH) {
                                    transferMethod = TransferMethod.WIFI_DISCOVERY
                                }
                            }
                        },
                    )
                }
            }

                if (sheetMode == ShareModeType.SEND) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                value = linkInput,
                                onValueChange = { linkInput = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text(stringResource(R.string.feat_share_link_placeholder)) },
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                            as? android.content.ClipboardManager
                                        val pasted = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                                        if (!pasted.isNullOrBlank()) {
                                            val count = viewModel.addLinksFromText(context, pasted)
                                            if (count > 0) linkInput = ""
                                            Toast.makeText(
                                                context,
                                                if (count > 0) R.string.feat_share_link_added else R.string.feat_share_link_not_found,
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                ) { Text(stringResource(R.string.feat_share_paste_link)) }
                                Button(
                                    onClick = {
                                        if (viewModel.addLink(context, linkInput)) {
                                            linkInput = ""
                                        } else {
                                            Toast.makeText(context, R.string.feat_share_invalid_link, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = linkInput.isNotBlank(),
                                ) { Text(stringResource(R.string.feat_share_share_text)) }
                            }
                        }
                        activeLinks.forEach { link ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = link,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                TextButton(onClick = { viewModel.removeLink(context, link) }) {
                                    Text(stringResource(R.string.feat_share_remove_link))
                                }
                            }
                        }
                    }
                }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.feat_share_transfer_method),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                )

                val wifiSelected = transferMethod in setOf(TransferMethod.NFC, TransferMethod.QR, TransferMethod.WIFI_DISCOVERY)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            transferMethod = TransferMethod.WIFI_DISCOVERY
                            requestWifiDirectDiscovery()
                        },
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = if (wifiSelected) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                    ) { Text(stringResource(R.string.feat_share_method_wifi)) }
                    Button(
                        onClick = {
                            transferMethod = TransferMethod.BLUETOOTH
                            activateBluetooth()
                        },
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = if (transferMethod == TransferMethod.BLUETOOTH) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                    ) { Text(stringResource(R.string.feat_share_method_bluetooth)) }
                    Button(
                        onClick = {
                            transferMethod = TransferMethod.CABLE
                            onRequestLocalNetworkAccess()
                        },
                        modifier = Modifier.weight(1f).height(44.dp),
                        colors = if (transferMethod == TransferMethod.CABLE) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                    ) { Text(stringResource(R.string.feat_share_method_cable)) }
                }

                if (wifiSelected) {
                    Text(
                        text = stringResource(R.string.feat_share_searching_nearby_devices_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (transferMethod == TransferMethod.BLUETOOTH) {
                    val bluetoothStatusText = when {
                        !BluetoothTransferManager.isBluetoothAvailable() -> R.string.feat_share_bt_unsupported
                        !BluetoothTransferManager.hasRequiredPermissions(context) -> R.string.feat_share_bt_permission_required
                        !BluetoothTransferManager.isBluetoothEnabled() -> R.string.feat_share_bt_off
                        else -> when (bluetoothState.message) {
                            BluetoothTransferManager.Message.SEARCHING -> R.string.feat_share_bt_searching
                            BluetoothTransferManager.Message.SENDING -> R.string.feat_share_bt_sending
                            BluetoothTransferManager.Message.SENT -> R.string.feat_share_bt_sent
                            BluetoothTransferManager.Message.RECEIVED -> R.string.feat_share_bt_received
                            BluetoothTransferManager.Message.FAILED -> R.string.feat_share_bt_failed
                            else -> 0
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (sheetMode == ShareModeType.RECEIVE && !safeSettings.enableReceiving) {
                            Text(stringResource(R.string.feat_share_receiving_paused_desc), color = MaterialTheme.colorScheme.error)
                        }
                        if (sheetMode == ShareModeType.SEND && activeFiles.isEmpty()) {
                            Text(stringResource(R.string.feat_share_bt_select_files), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (bluetoothStatusText != 0) {
                            Text(
                                text = stringResource(bluetoothStatusText),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (bluetoothState.message == BluetoothTransferManager.Message.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving) {
                            Button(onClick = { makeBluetoothDiscoverable() }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.feat_share_bt_make_visible))
                            }
                        }
                        if (bluetoothState.peers.isEmpty()) {
                            RoundedCardContainer(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (bluetoothState.isDiscovering) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(12.dp))
                                    }
                                    Text(
                                        text = stringResource(
                                            if (bluetoothState.isDiscovering) R.string.feat_share_bt_searching else R.string.feat_share_bt_empty,
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else {
                            bluetoothState.peers.forEach { peer ->
                                RoundedCardContainer(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(
                                                enabled = sheetMode == ShareModeType.SEND && activeFiles.isNotEmpty() && !bluetoothState.isTransferring,
                                            ) {
                                                scope.launch {
                                                    try {
                                                        BluetoothTransferManager.sendFiles(
                                                            context = context,
                                                            peer = peer,
                                                            senderName = safeSettings.deviceName,
                                                            files = activeFiles,
                                                        )
                                                        activeFiles.forEach { viewModel.recordSentFile(context, it, peer.displayName) }
                                                        Toast.makeText(context, R.string.feat_share_bt_sent, Toast.LENGTH_SHORT).show()
                                                    } catch (error: Exception) {
                                                        if (error is CancellationException) throw error
                                                        Log.e("MeDropBottomSheet", "Bluetooth send failed", error)
                                                        Toast.makeText(context, R.string.feat_share_bt_failed, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            }
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.rounded_devices_24),
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(24.dp),
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = peer.displayName,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (sheetMode == ShareModeType.SEND && activeFiles.isNotEmpty()) {
                                            Text(stringResource(R.string.feat_share_bt_send_to_peer, peer.displayName), style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (transferMethod == TransferMethod.QR && transferUrl.isNullOrBlank()) {
                    val qrMessage = when {
                        sheetMode == ShareModeType.RECEIVE && !safeSettings.enableReceiving -> R.string.feat_share_receiving_paused_desc
                        sheetMode == ShareModeType.SEND && activeFiles.isEmpty() && activeLinks.isEmpty() -> R.string.feat_share_qr_select_files
                        else -> R.string.feat_share_connect_wifi_desc
                    }
                    Text(
                        text = stringResource(qrMessage),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                if (transferMethod == TransferMethod.CABLE) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.feat_share_cable_instructions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (transferUrl != null) {
                            Text(stringResource(R.string.feat_share_cable_url_label), style = MaterialTheme.typography.labelLarge)
                            RoundedCardContainer(modifier = Modifier.fillMaxWidth()) {
                                SelectionContainer {
                                    Text(
                                        text = transferUrl,
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        } else {
                            val cableMessage = when {
                                sheetMode == ShareModeType.RECEIVE && !safeSettings.enableReceiving -> R.string.feat_share_receiving_paused_desc
                                sheetMode == ShareModeType.SEND && activeFiles.isEmpty() && activeLinks.isEmpty() -> R.string.feat_share_cable_select_files
                                else -> R.string.feat_share_cable_waiting
                            }
                            Text(stringResource(cableMessage), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    cableTransferUrl = withContext(Dispatchers.IO) {
                                        when {
                                            sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving -> EssentialShareServer.getReceivePageUrl(preferUsb = true)
                                            sheetMode == ShareModeType.SEND && (activeFiles.isNotEmpty() || activeLinks.isNotEmpty()) -> EssentialShareServer.getDownloadPageUrl(preferUsb = true)
                                            else -> {
                                                EssentialShareServer.refreshLocalUrl(preferUsb = true)
                                                null
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.filledTonalButtonColors(),
                        ) { Text(stringResource(R.string.feat_share_cable_refresh)) }
                    }
                }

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
                        textAlign = TextAlign.Center,
                    )
                }

                val hasContent = sheetMode == ShareModeType.RECEIVE ||
                    activeFiles.isNotEmpty() ||
                    activeLinks.isNotEmpty() ||
                    transferMethod == TransferMethod.WIFI_DISCOVERY ||
                    transferMethod == TransferMethod.QR

                if (hasContent) {
                    if (isQrModeActive) {
                        val bitmap = qrBitmap
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = stringResource(R.string.feat_medrop_action_qr),
                                modifier = Modifier
                                    .size(220.dp)
                                    .background(Color.White)
                                    .padding(8.dp),
                                contentScale = ContentScale.Fit,
                            )
                        } else if (transferUrl.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.feat_share_no_wifi),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        } else {
                            LoadingIndicator(modifier = Modifier.size(40.dp))
                        }
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    ) {
                        val headline = if (sheetMode == ShareModeType.RECEIVE) {
                            stringResource(
                                if (safeSettings.enableReceiving) {
                                    R.string.feat_share_ready_to_receive
                                } else {
                                    R.string.feat_share_receiving_paused
                                },
                            )
                        } else {
                            safeSettings.effectiveBundleTitle(
                                fallbackEmpty = if (activeLinks.isNotEmpty()) stringResource(R.string.feat_share_links_ready) else stringResource(R.string.feat_share_no_files),
                                multipleFormat = stringResource(R.string.feat_share_multiple_files_title),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = sheetMode == ShareModeType.SEND) {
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
                                    fontFamily = FontFamily(
                                        Font(
                                            R.font.google_sans_flex,
                                            variationSettings = FontVariation.Settings(
                                                FontVariation.width(150f),
                                                FontVariation.weight(FontWeight.Normal.weight),
                                                FontVariation.Setting("ROND", 100f),
                                            ),
                                        ),
                                    ),
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }

                        val subText = if (sheetMode == ShareModeType.RECEIVE) {
                            stringResource(
                                if (safeSettings.enableReceiving) {
                                    R.string.feat_share_receive_ready_desc
                                } else {
                                    R.string.feat_share_receiving_paused_desc
                                },
                            )
                        } else {
                            stringResource(
                                R.string.feat_share_files_summary,
                                activeFiles.size + activeLinks.size,
                                FileShareUtils.formatFileSize(safeSettings.totalSelectedSize()),
                            )
                        }

                        Text(
                            text = subText,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.basicMarquee(),
                        )
                    }

                    if (isEditingTitle) {
                        val defaultTitle = if (activeFiles.size == 1) activeFiles.first().name else if (activeLinks.size == 1) Uri.parse(activeLinks.first()).host.orEmpty() else ""
                        EditFieldBottomSheet(
                            title = stringResource(R.string.feat_share_rename_bundle),
                            initialValue = safeSettings.customBundleTitle ?: defaultTitle,
                            defaultValue = defaultTitle.ifBlank { null },
                            iconRes = R.drawable.rounded_edit_24,
                            inputType = FieldInputType.TEXT,
                            onSave = { viewModel.setCustomBundleTitle(context, it) },
                            onResetToDefault = { viewModel.setCustomBundleTitle(context, null) },
                            onDismissRequest = { isEditingTitle = false },
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .animateContentSize(animationSpec = tween(300, easing = LinearOutSlowInEasing)),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (sheetMode == ShareModeType.SEND) {
                            activeFiles.forEach { file ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(FileShareUtils.iconForMimeType(file.mimeType, file.name)),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = FileShareUtils.formatFileSize(file.sizeBytes),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (isQrModeActive && !transferUrl.isNullOrBlank()) {
                                Text(
                                    text = transferUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth().basicMarquee(),
                                )
                            }
                        } else {
                            if (isQrModeActive && !transferUrl.isNullOrBlank()) {
                                Text(
                                    text = transferUrl,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.fillMaxWidth().basicMarquee(),
                                )
                            }
                            Text(
                                text = stringResource(R.string.feat_share_save_location_value),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (transferMethod == TransferMethod.WIFI_DISCOVERY && sheetMode != ShareModeType.HISTORY) {
                        val compatiblePeers = wifiDirectState.peers.filter { peer ->
                            if (sheetMode == ShareModeType.SEND) peer.mode.equals("RECEIVE", ignoreCase = true)
                            else peer.mode.equals("SEND", ignoreCase = true)
                        }
                        val canStartTransfer = sheetMode == ShareModeType.RECEIVE && safeSettings.enableReceiving ||
                            sheetMode == ShareModeType.SEND && (activeFiles.isNotEmpty() || activeLinks.isNotEmpty())
                        val peerFailedMessage = stringResource(R.string.feat_share_wifi_direct_peer_error)

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (sheetMode == ShareModeType.RECEIVE) R.string.feat_share_nearby_senders
                                    else R.string.feat_share_nearby_devices,
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                            if (!canStartTransfer) {
                                Text(
                                    text = stringResource(
                                        if (sheetMode == ShareModeType.RECEIVE) R.string.feat_share_receiving_paused_desc
                                        else if (activeLinks.isEmpty()) R.string.feat_share_bt_select_files
                                        else R.string.feat_share_links_ready,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (compatiblePeers.isEmpty()) {
                                RoundedCardContainer(
                                    modifier = Modifier.fillMaxWidth(),
                                    containerColor = MaterialTheme.colorScheme.surfaceBright,
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (wifiDirectState.isDiscovering || wifiDirectState.isConnecting) {
                                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                                Spacer(modifier = Modifier.width(14.dp))
                                            }
                                            val statusRes = when (wifiDirectState.message) {
                                                WifiDirectDiscoveryHelper.Message.PERMISSION_REQUIRED -> R.string.feat_share_wifi_direct_permission_required
                                                WifiDirectDiscoveryHelper.Message.WIFI_OFF -> R.string.feat_share_wifi_direct_turn_on_wifi
                                                WifiDirectDiscoveryHelper.Message.FAILED -> R.string.feat_share_wifi_direct_scan_failed
                                                WifiDirectDiscoveryHelper.Message.CONNECTING -> R.string.feat_share_wifi_direct_connecting
                                                else -> R.string.feat_share_searching_nearby_devices
                                            }
                                            Text(
                                                text = stringResource(statusRes),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.feat_share_searching_nearby_devices_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Button(
                                            onClick = { requestWifiDirectDiscovery() },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.filledTonalButtonColors(),
                                        ) {
                                            Text(stringResource(R.string.feat_share_wifi_direct_scan))
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    compatiblePeers.forEach { peer ->
                                        val canTransfer = canStartTransfer && !wifiDirectState.isConnecting && !wifiDirectState.isConnected
                                        Column(
                                            modifier = Modifier
                                                .width(124.dp)
                                                .clip(RoundedCornerShape(20.dp))
                                                .background(MaterialTheme.colorScheme.surfaceBright)
                                                .clickable(enabled = canTransfer) {
                                                    pendingWifiDirectPeer = peer
                                                    directTransferInProgress = false
                                                    if (!WifiDirectDiscoveryHelper.connect(context, peer)) {
                                                        pendingWifiDirectPeer = null
                                                        Toast.makeText(context, peerFailedMessage, Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 14.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier.size(56.dp).clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (wifiDirectState.isConnecting && pendingWifiDirectPeer?.host == peer.host) {
                                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                                } else {
                                                    Text(
                                                        text = peer.deviceName.take(1).uppercase(),
                                                        style = MaterialTheme.typography.headlineMedium,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    )
                                                }
                                            }
                                            Text(
                                                text = peer.deviceName,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = stringResource(
                                                    if (sheetMode == ShareModeType.RECEIVE) R.string.feat_share_tab_receive
                                                    else R.string.feat_share_tab_send,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (shouldBroadcastNfc || shouldListenForNfc) {
                        NfcBroadcastIndicator(
                            isScanActive = isScanActive,
                            isReceiveMode = sheetMode == ShareModeType.RECEIVE,
                            isReceivePaused = sheetMode == ShareModeType.RECEIVE && !safeSettings.enableReceiving,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        val shapesLeading = ButtonGroupDefaults.connectedLeadingButtonShapes()
                        val shapesTrailing = ButtonGroupDefaults.connectedTrailingButtonShapes()

                        Button(
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                transferMethod = if (isQrModeActive) TransferMethod.WIFI_DISCOVERY else TransferMethod.QR
                                if (!isQrModeActive) onRequestBackgroundReceiveAccess()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = shapesLeading.shape,
                            colors = if (isQrModeActive) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_qr_code_24),
                                contentDescription = stringResource(R.string.feat_medrop_action_qr),
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        Button(
                            onClick = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                onDismissRequest()
                                val intent = Intent(context, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = shapesTrailing.shape,
                            colors = ButtonDefaults.filledTonalButtonColors(),
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.rounded_settings_24),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(vertical = 24.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.rounded_upload_24),
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = stringResource(R.string.feat_share_no_files),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.feat_share_no_files_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    HapticUtil.performVirtualKeyHaptic(view)
                                    sheetMode = ShareModeType.RECEIVE
                                },
                                colors = ButtonDefaults.filledTonalButtonColors(),
                                shape = Shapes.medium,
                            ) {
                                Text(text = stringResource(R.string.feat_share_tab_receive))
                            }
                        }
                    }
                }
            }
        val sendTabLabel = stringResource(R.string.feat_share_tab_send)
        val receiveTabLabel = stringResource(R.string.feat_share_tab_receive)
        val historyTabLabel = stringResource(R.string.feat_share_tab_history)

        SegmentedPicker(
            items = listOf(ShareModeType.SEND, ShareModeType.RECEIVE),
            selectedItem = sheetMode,
            onItemSelected = { selected ->
                sheetMode = selected
            },
            labelProvider = { mode ->
                when (mode) {
                    ShareModeType.SEND -> sendTabLabel
                    ShareModeType.RECEIVE -> receiveTabLabel
                    ShareModeType.HISTORY -> historyTabLabel
                }
            },
            iconProvider = { mode ->
                val iconRes = when (mode) {
                    ShareModeType.SEND -> R.drawable.rounded_upload_24
                    ShareModeType.RECEIVE -> R.drawable.rounded_download_24
                    ShareModeType.HISTORY -> R.drawable.rounded_history_24
                }
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        }
    }

    receivedBundle?.let { bundle ->
        ReceivedContactBottomSheet(
            bundle = bundle,
            onSaved = { saved ->
                viewModel.recordReceivedBundle(context, saved)
            },
            onDismissRequest = { receivedBundle = null },
        )
    }
}

@Composable
private fun NfcBroadcastIndicator(
    isScanActive: Boolean = false,
    isReceiveMode: Boolean = false,
    isReceivePaused: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .animateContentSize(),
    ) {
        Icon(
            painter = painterResource(
                id = if (isReceiveMode) R.drawable.rounded_wifi_24 else R.drawable.rounded_contactless_24,
            ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = when {
                isScanActive -> stringResource(R.string.feat_medrop_scanning)
                isReceivePaused -> stringResource(R.string.feat_share_receiving_paused)
                isReceiveMode -> stringResource(R.string.feat_share_scan_to_upload)
                else -> stringResource(R.string.feat_medrop_hold_near)
            },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
