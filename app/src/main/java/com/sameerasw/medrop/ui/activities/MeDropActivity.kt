package com.sameerasw.medrop.ui.activities

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.services.BackgroundReceiveService
import com.sameerasw.medrop.ui.sheets.MeDropBottomSheet
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.ui.theme.MeDropTheme
import com.sameerasw.medrop.viewmodels.MeDropViewModel

class MeDropActivity : ComponentActivity() {
    override fun onStart() {
        super.onStart()
        BackgroundReceiveService.onActivityStarted()
    }

    override fun onStop() {
        BackgroundReceiveService.onActivityStopped()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )

        setContent {
            val mainViewModel: MeDropViewModel = viewModel()
            val isPitchBlackThemeEnabled by mainViewModel.isPitchBlackThemeEnabled
            val context = LocalContext.current
            val localNetworkPermission = "android.permission.ACCESS_LOCAL_NETWORK"
            val hasLocalNetworkAccess = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(
                    Build.VERSION.SDK_INT < 37 ||
                        ContextCompat.checkSelfPermission(context, localNetworkPermission) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED,
                )
            }
            val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasLocalNetworkAccess.value = granted
            }
            val requestLocalNetworkAccess = {
                if (Build.VERSION.SDK_INT >= 37 && !hasLocalNetworkAccess.value) {
                    localNetworkPermissionLauncher.launch(localNetworkPermission)
                }
            }
            val hasNotificationPermission = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(
                    Build.VERSION.SDK_INT < 33 ||
                        ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED,
                )
            }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasNotificationPermission.value = granted
                requestLocalNetworkAccess()
            }
            val requestBackgroundReceiveAccess = {
                if (Build.VERSION.SDK_INT >= 33 && !hasNotificationPermission.value) {
                    notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    requestLocalNetworkAccess()
                }
            }

            val initialModeStr = intent?.getStringExtra("extra_share_mode")
            val initialMode = initialModeStr?.let {
                try {
                    ShareModeType.valueOf(it)
                } catch (_: Exception) {
                    null
                }
            }

            LaunchedEffect(intent) {
                mainViewModel.check(context)
                val incomingIntent = intent
                if (incomingIntent != null) {
                    if (incomingIntent.action == Intent.ACTION_SEND ||
                        incomingIntent.action == Intent.ACTION_SEND_MULTIPLE
                    ) {
                        val streamUris = FileShareUtils.extractSharedUris(incomingIntent)
                        if (streamUris.isNotEmpty()) {
                            mainViewModel.addFilesFromUris(context, streamUris, replaceExisting = true)
                        }
                        incomingIntent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                            ?.takeIf { it.isNotBlank() }
                            ?.let { mainViewModel.addLinksFromText(context, it) }
                    }
                }
                if (initialMode != null) {
                    mainViewModel.setActiveMode(context, initialMode)
                }
            }

            MeDropTheme(pitchBlackTheme = isPitchBlackThemeEnabled) {
                MeDropBottomSheet(
                    viewModel = mainViewModel,
                    initialMode = initialMode,
                    hasLocalNetworkAccess = hasLocalNetworkAccess.value,
                    onRequestLocalNetworkAccess = requestLocalNetworkAccess,
                    onRequestBackgroundReceiveAccess = requestBackgroundReceiveAccess,
                    onDismissRequest = { finish() },
                )
            }
        }
    }
}
