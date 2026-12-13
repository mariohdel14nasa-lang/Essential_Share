package com.sameerasw.medrop

import android.content.Intent
import android.content.res.Configuration
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.Gson
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.services.BackgroundReceiveService
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.ui.activities.SettingsActivity
import com.sameerasw.medrop.ui.components.MeDropFloatingToolbar
import com.sameerasw.medrop.ui.components.ToolbarItem
import com.sameerasw.medrop.ui.effects.NfcRippleEffect
import com.sameerasw.medrop.ui.features.MeDropHeaderUI
import com.sameerasw.medrop.ui.features.MeDropModeContentUI
import com.sameerasw.medrop.ui.modifiers.BlurDirection
import com.sameerasw.medrop.ui.modifiers.progressiveBlur
import com.sameerasw.medrop.ui.sheets.ReceivedContactBottomSheet
import com.sameerasw.medrop.ui.theme.MeDropTheme
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.HapticUtil
import com.sameerasw.medrop.utils.MeDropNfcManager
import com.sameerasw.medrop.viewmodels.MeDropViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle =
                SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
            navigationBarStyle =
                SystemBarStyle.auto(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        splashScreen.setOnExitAnimationListener { splashScreenViewProvider ->
            try {
                val splashScreenView = splashScreenViewProvider.view
                val fadeOut =
                    android.animation.ObjectAnimator.ofFloat(splashScreenView, "alpha", 1f, 0f).apply {
                        interpolator = androidx.interpolator.view.animation.FastOutSlowInInterpolator()
                        duration = 400
                    }
                fadeOut.addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        splashScreenViewProvider.remove()
                    }
                })
                fadeOut.start()
            } catch (_: Exception) {
                splashScreenViewProvider.remove()
            }
        }

        val isDarkMode =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        window.setBackgroundDrawableResource(if (isDarkMode) android.R.color.black else R.color.app_window_background)

        setContent {
            val context = LocalContext.current
            val viewModel: MeDropViewModel = viewModel()
            val scope = rememberCoroutineScope()
            val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
            var hasLocalNetworkAccess by remember {
                mutableStateOf(
                    Build.VERSION.SDK_INT < 37 ||
                        ContextCompat.checkSelfPermission(context, localNetworkPermission) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED,
                )
            }
            val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasLocalNetworkAccess = granted
            }
            var hasNotificationPermission by remember {
                mutableStateOf(
                    Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED,
                )
            }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasNotificationPermission = granted
                if (Build.VERSION.SDK_INT >= 37 && !hasLocalNetworkAccess) {
                    localNetworkPermissionLauncher.launch(localNetworkPermission)
                }
            }
            val requestLocalNetworkAccess = {
                if (Build.VERSION.SDK_INT >= 37 && !hasLocalNetworkAccess) {
                    localNetworkPermissionLauncher.launch(localNetworkPermission)
                }
            }
            val requestBackgroundReceiveAccess = {
                if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission) {
                    notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    requestLocalNetworkAccess()
                }
            }

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer =
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            viewModel.check(context)
                            hasLocalNetworkAccess =
                                Build.VERSION.SDK_INT < 37 ||
                                    ContextCompat.checkSelfPermission(context, localNetworkPermission) ==
                                    android.content.pm.PackageManager.PERMISSION_GRANTED
                        }
                    }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            remember(context) { viewModel.check(context) }

            val isPitchBlackThemeEnabled by viewModel.isPitchBlackThemeEnabled
            val isBlurEnabled by viewModel.isBlurEnabled
            val settings by viewModel.shareSettings
            val safeSettings = settings ?: EssentialShareSettings()
            val currentSettings by rememberUpdatedState(safeSettings)

            var receivedBundle by remember { mutableStateOf<ReceivedTransferBundle?>(null) }

            val activity = context as? androidx.activity.ComponentActivity
            val mainView = LocalView.current

            val triggerIncomingFeedback = {
                val loc = IntArray(2)
                mainView.getLocationInWindow(loc)
                val cx = loc[0] + (mainView.width / 2f)
                val cy = loc[1] + (mainView.height / 2f)
                if (currentSettings.showRipple) {
                    triggerLiquidRipple(cx, cy)
                }
                HapticUtil.performHeavyHaptic(mainView)
            }

            val handleIncomingTransfer: (ReceivedTransferBundle) -> Unit = { bundle ->
                triggerIncomingFeedback()
                if (bundle.isAlreadySaved) {
                    viewModel.recordReceivedBundle(context, bundle)
                    receivedBundle = bundle
                } else if (currentSettings.autoAcceptTransfers) {
                    scope.launch {
                        try {
                            val saved = EssentialShareServer.downloadBundleToDevice(context, bundle)
                            if (saved.isAlreadySaved) {
                                viewModel.recordReceivedBundle(context, saved)
                                receivedBundle = saved
                            } else {
                                receivedBundle = bundle
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            Log.e("MainActivity", "Failed to automatically save incoming transfer", error)
                            receivedBundle = bundle
                        }
                    }
                } else {
                    receivedBundle = bundle
                }
            }

            // Collect incoming Wi-Fi / HTTP transfers & sent transfer logs
            LaunchedEffect(Unit) {
                EssentialShareServer.receivedTransfers.collect { bundle ->
                    handleIncomingTransfer(bundle)
                }
            }

            LaunchedEffect(Unit) {
                EssentialShareServer.sentFilesEvents.collect { sentItem ->
                    viewModel.recordSentFile(context, sentItem)
                }
            }

            LaunchedEffect(Unit) {
                EssentialShareServer.pendingReceivedTransfers(context).firstOrNull()?.let { pending ->
                    if (receivedBundle == null) receivedBundle = pending
                }
            }

            // Handle incoming NFC or Share intents
            LaunchedEffect(activity?.intent) {
                activity?.intent?.let { intent ->
                    when (intent.action) {
                        NfcAdapter.ACTION_NDEF_DISCOVERED -> {
                            val rawMsgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
                            } else {
                                @Suppress("DEPRECATION")
                                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
                            }
                            if (rawMsgs != null) {
                                for (raw in rawMsgs) {
                                    val msg = raw as? NdefMessage ?: continue
                                    val parsed = MeDropNfcManager.parseNdefMessage(msg)
                                    if (parsed != null) {
                                        triggerIncomingFeedback()
                                        receivedBundle = parsed
                                        break
                                    }
                                }
                            }
                        }
                        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                            val streamUris = FileShareUtils.extractSharedUris(intent)
                            if (streamUris.isNotEmpty()) {
                                viewModel.addFilesFromUris(context, streamUris)
                            }
                            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                                ?.takeIf { it.isNotBlank() }
                                ?.let { viewModel.addLinksFromText(context, it) }
                            viewModel.setActiveMode(context, ShareModeType.SEND)
                        }
                        BackgroundReceiveService.ACTION_OPEN_RECEIVED -> {
                            intent.getStringExtra(BackgroundReceiveService.EXTRA_TRANSFER_JSON)?.let { json ->
                                runCatching {
                                    Gson().fromJson(json, ReceivedTransferBundle::class.java)
                                }.getOrNull()?.let { bundle ->
                                    receivedBundle = bundle
                                }
                            }
                        }
                        "com.sameerasw.medrop.action.SHARE" -> {
                            val mode = intent.getStringExtra("extra_share_mode")
                                ?.let { runCatching { ShareModeType.valueOf(it) }.getOrNull() }
                                ?: ShareModeType.SEND
                            viewModel.setActiveMode(context, mode)
                        }
                    }
                }
            }

            val activeFiles = safeSettings.activeSelectedFiles()
            val shouldListenForNfc = hasLocalNetworkAccess && safeSettings.enableReceiving &&
                safeSettings.activeMode == ShareModeType.SEND && activeFiles.isEmpty()
            val shouldBroadcastNfc = hasLocalNetworkAccess && (
                (safeSettings.activeMode == ShareModeType.SEND && activeFiles.isNotEmpty()) ||
                    (safeSettings.activeMode == ShareModeType.RECEIVE && safeSettings.enableReceiving)
                )

            // Use reader mode only when this phone is waiting for an incoming NFC transfer.
            DisposableEffect(
                activity,
                lifecycleOwner,
                shouldListenForNfc,
                safeSettings.autoAcceptTransfers,
            ) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        if (activity != null && shouldListenForNfc) {
                            MeDropNfcManager.enableReaderMode(activity) { bundle ->
                                handleIncomingTransfer(bundle)
                            }
                        }
                    } else if (event == Lifecycle.Event.ON_PAUSE) {
                        if (activity != null) {
                            MeDropNfcManager.disableReaderMode(activity)
                        }
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                if (activity != null && shouldListenForNfc) {
                    MeDropNfcManager.enableReaderMode(activity) { bundle ->
                        handleIncomingTransfer(bundle)
                    }
                }
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    if (activity != null) {
                        MeDropNfcManager.disableReaderMode(activity)
                    }
                }
            }

            LaunchedEffect(safeSettings.activeMode, safeSettings.enableReceiving, hasLocalNetworkAccess) {
                if (safeSettings.activeMode == ShareModeType.RECEIVE) {
                    if (safeSettings.enableReceiving && hasLocalNetworkAccess) {
                        BackgroundReceiveService.start(context)
                    } else if (!safeSettings.enableReceiving) {
                        BackgroundReceiveService.stop(context)
                    }
                }
            }

            // Publish the outgoing bundle in Send mode or the upload page in Receive mode.
            DisposableEffect(
                activity,
                activeFiles,
                safeSettings.activeMode,
                safeSettings.enableReceiving,
                safeSettings.enableWebFallback,
                shouldBroadcastNfc,
            ) {
                val broadcastOwner = Any()
                if (activity != null && shouldBroadcastNfc) {
                    scope.launch {
                        MeDropNfcManager.startBroadcast(activity, safeSettings, broadcastOwner)
                    }
                }
                onDispose {
                    if (activity != null) {
                        scope.launch {
                            MeDropNfcManager.stopBroadcast(activity, broadcastOwner)
                        }
                    }
                }
            }

            val view = LocalView.current
            val density = LocalDensity.current

            val minHeaderHeight = 140.dp
            val maxHeaderHeight = 320.dp
            var headerHeight by remember { mutableStateOf(maxHeaderHeight) }

            val entranceProgress = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                entranceProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 500, easing = FastOutSlowInEasing),
                )
            }

            val enabledTabs = remember(safeSettings.receiveTabEnabled, safeSettings.historyTabEnabled) {
                buildList {
                    add(ShareModeType.SEND)
                    if (safeSettings.receiveTabEnabled) add(ShareModeType.RECEIVE)
                    if (safeSettings.historyTabEnabled) add(ShareModeType.HISTORY)
                }
            }

            val initialPageIndex = remember(enabledTabs) {
                val idx = enabledTabs.indexOf(safeSettings.activeMode)
                if (idx >= 0) idx else 0
            }

            val pagerState = rememberPagerState(
                initialPage = initialPageIndex,
                pageCount = { enabledTabs.size },
            )

            LaunchedEffect(enabledTabs, safeSettings.activeMode) {
                val targetIndex = enabledTabs.indexOf(safeSettings.activeMode)
                if (targetIndex >= 0 && targetIndex != pagerState.currentPage && targetIndex < enabledTabs.size) {
                    pagerState.animateScrollToPage(targetIndex)
                }
            }

            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.currentPage }.collect { page ->
                    val mode = enabledTabs.getOrNull(page)
                    if (mode != null && mode != safeSettings.activeMode) {
                        viewModel.setActiveMode(context, mode)
                    }
                }
            }

            val filePickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenMultipleDocuments(),
            ) { uris ->
                if (uris.isNotEmpty()) {
                    viewModel.addFilesFromUris(context, uris)
                }
            }

            val mediaPickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.GetMultipleContents(),
            ) { uris ->
                if (uris.isNotEmpty()) {
                    viewModel.addFilesFromUris(context, uris)
                }
            }

            val onPickFilesClick = {
                filePickerLauncher.launch(arrayOf("*/*"))
            }

            val onPickMediaClick = {
                mediaPickerLauncher.launch("image/*")
            }

            val nestedScrollConnection =
                remember {
                    object : NestedScrollConnection {
                        override fun onPreScroll(
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            val delta = available.y
                            if (delta < 0 && headerHeight > minHeaderHeight) {
                                val oldHeight = headerHeight
                                headerHeight =
                                    with(density) {
                                        (oldHeight.toPx() + delta).toDp()
                                    }.coerceAtLeast(minHeaderHeight)
                                val consumed = oldHeight - headerHeight
                                return Offset(0f, with(density) { -consumed.toPx() })
                            }
                            return Offset.Zero
                        }

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            val delta = available.y
                            if (delta > 0) {
                                val oldHeight = headerHeight
                                headerHeight =
                                    with(density) {
                                        (oldHeight.toPx() + delta).toDp()
                                    }.coerceAtMost(maxHeaderHeight)

                                if (headerHeight == maxHeaderHeight && oldHeight < maxHeaderHeight) {
                                    HapticUtil.performLightHaptic(view)
                                }

                                val produced = headerHeight - oldHeight
                                return Offset(0f, with(density) { produced.toPx() })
                            }
                            return Offset.Zero
                        }
                    }
                }

            val toolbarItems = enabledTabs.mapIndexed { index, mode ->
                when (mode) {
                    ShareModeType.SEND -> ToolbarItem(
                        iconRes = R.drawable.rounded_upload_24,
                        labelRes = R.string.feat_share_tab_send,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(index, animationSpec = tween(300))
                            }
                        },
                    )
                    ShareModeType.RECEIVE -> ToolbarItem(
                        iconRes = R.drawable.rounded_download_24,
                        labelRes = R.string.feat_share_tab_receive,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(index, animationSpec = tween(300))
                            }
                        },
                    )
                    ShareModeType.HISTORY -> ToolbarItem(
                        iconRes = R.drawable.rounded_history_24,
                        labelRes = R.string.feat_share_tab_history,
                        onClick = {
                            scope.launch {
                                pagerState.animateScrollToPage(index, animationSpec = tween(300))
                            }
                        },
                    )
                }
            }

            val activeMode = enabledTabs.getOrNull(pagerState.currentPage) ?: ShareModeType.SEND

            MeDropTheme(pitchBlackTheme = isPitchBlackThemeEnabled) {
                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) { _ ->
                    val statusBarHeightPx =
                        with(density) {
                            WindowInsets.statusBars
                                .asPaddingValues()
                                .calculateTopPadding()
                                .toPx()
                        }

                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .progressiveBlur(
                                    blurRadius = if (isBlurEnabled) 40f else 0f,
                                    height = statusBarHeightPx * 1.15f,
                                    direction = BlurDirection.TOP,
                                ),
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .progressiveBlur(
                                        blurRadius = if (isBlurEnabled) 40f else 0f,
                                        height = with(density) { 150.dp.toPx() },
                                        direction = BlurDirection.BOTTOM,
                                    )
                                    .nestedScroll(nestedScrollConnection)
                                    .verticalScroll(rememberScrollState()),
                        ) {
                            val expansionFraction =
                                ((headerHeight - minHeaderHeight) / (maxHeaderHeight - minHeaderHeight)).coerceIn(0f, 1f)
                            val topSpacerHeight =
                                (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() * (1f - expansionFraction)) -
                                    (24.dp * expansionFraction)
                            Spacer(
                                modifier = Modifier.height(topSpacerHeight.coerceAtLeast((-24).dp)),
                            )

                            MeDropHeaderUI(
                                viewModel = viewModel,
                                headerHeight = headerHeight,
                                activeMode = activeMode,
                                onPickFilesClick = onPickFilesClick,
                                onOpenShareSheetClick = { modeToOpen ->
                                    viewModel.setActiveMode(context, modeToOpen)
                                },
                                entranceProgress = entranceProgress.value,
                                modifier = Modifier.padding(top = (4.dp * (1f - expansionFraction))),
                            )

                            val contentOffsetY = with(density) { (1f - entranceProgress.value) * 300.dp.toPx() }
                            val contentAlpha = entranceProgress.value.coerceIn(0f, 1f)

                            HorizontalPager(
                                state = pagerState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .offset { IntOffset(0, contentOffsetY.toInt()) }
                                    .graphicsLayer { alpha = contentAlpha },
                                verticalAlignment = Alignment.Top,
                            ) { page ->
                                val pageMode = enabledTabs.getOrNull(page) ?: ShareModeType.SEND
                                MeDropModeContentUI(
                                    viewModel = viewModel,
                                    mode = pageMode,
                                    onPickFilesClick = onPickFilesClick,
                                    onPickMediaClick = onPickMediaClick,
                                    onOpenShareSheetClick = { modeToOpen ->
                                        viewModel.setActiveMode(context, modeToOpen)
                                    },
                                    onPeerBundleReceived = { bundle ->
                                        triggerIncomingFeedback()
                                        receivedBundle = bundle
                                    },
                                    onRequestLocalNetworkAccess = requestLocalNetworkAccess,
                                    onRequestBackgroundReceiveAccess = requestBackgroundReceiveAccess,
                                )
                            }

                            Spacer(
                                modifier =
                                    Modifier.height(
                                        WindowInsets.navigationBars
                                            .asPaddingValues()
                                            .calculateBottomPadding() + 150.dp,
                                    ),
                            )
                        }

                        val toolbarOffsetY = with(density) { (1f - entranceProgress.value) * 150.dp.toPx() }
                        val isTileAdded by viewModel.isTileAdded
                        MeDropFloatingToolbar(
                            items = toolbarItems,
                            selectedIndex = pagerState.currentPage.coerceIn(0, (toolbarItems.size - 1).coerceAtLeast(0)),
                            fabIconRes = R.drawable.rounded_settings_24,
                            fabHasBadge = !isTileAdded,
                            fabAction = {
                                HapticUtil.performVirtualKeyHaptic(view)
                                val intent = Intent(context, SettingsActivity::class.java)
                                context.startActivity(intent)
                            },
                            fabContentDescription = stringResource(R.string.action_settings),
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .offset { IntOffset(0, toolbarOffsetY.toInt()) }
                                    .graphicsLayer { alpha = entranceProgress.value }
                                    .zIndex(1f),
                        )
                    }

                    receivedBundle?.let { bundle ->
                        ReceivedContactBottomSheet(
                            bundle = bundle,
                            onSaved = { saved ->
                                viewModel.recordReceivedBundle(context, saved)
                                EssentialShareServer.acknowledgeReceivedTransfer(context, saved.transferId)
                            },
                            onDismissRequest = {
                                EssentialShareServer.acknowledgeReceivedTransfer(context, bundle.transferId)
                                receivedBundle = EssentialShareServer.pendingReceivedTransfers(context).firstOrNull()
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        BackgroundReceiveService.onActivityStarted()
        activeDecorView = window.decorView
    }

    override fun onStop() {
        BackgroundReceiveService.onActivityStopped()
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeDecorView === window.decorView) {
            activeDecorView = null
            activeRippleEffect = null
        }
    }

    companion object {
        private var activeDecorView: android.view.View? = null
        private var activeRippleEffect: NfcRippleEffect? = null

        fun triggerLiquidRipple(cx: Float, cy: Float) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val decor = activeDecorView ?: return
                var ripple = activeRippleEffect
                if (ripple == null) {
                    ripple = NfcRippleEffect(decor)
                    activeRippleEffect = ripple
                }
                ripple.animate(cx, cy)
            }
        }
    }
}
