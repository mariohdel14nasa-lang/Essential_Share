package com.sameerasw.medrop.ui.activities

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.services.tiles.MeDropTileService
import com.sameerasw.medrop.ui.components.MadebySameeraswCard
import com.sameerasw.medrop.ui.components.MeDropFloatingToolbar
import com.sameerasw.medrop.ui.components.dialogs.AboutSection
import com.sameerasw.medrop.ui.core.cards.FeatureCard
import com.sameerasw.medrop.ui.core.cards.IconToggleItem
import com.sameerasw.medrop.ui.core.containers.RoundedCardContainer
import com.sameerasw.medrop.ui.core.sheets.EditFieldBottomSheet
import com.sameerasw.medrop.ui.core.sheets.FieldInputType
import com.sameerasw.medrop.ui.core.sheets.MeDropHelpBottomSheet
import com.sameerasw.medrop.ui.modifiers.BlurDirection
import com.sameerasw.medrop.ui.modifiers.progressiveBlur
import com.sameerasw.medrop.ui.theme.MeDropTheme
import com.sameerasw.medrop.viewmodels.MeDropViewModel

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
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

        val isDarkMode =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        window.setBackgroundDrawableResource(if (isDarkMode) android.R.color.black else R.color.app_window_background)

        setContent {
            val context = LocalContext.current
            val viewModel: MeDropViewModel = viewModel()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val observer =
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            viewModel.check(context)
                        }
                    }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            LaunchedEffect(Unit) {
                viewModel.check(context)
            }

            val isPitchBlackThemeEnabled by viewModel.isPitchBlackThemeEnabled
            val isBlurEnabled by viewModel.isBlurEnabled
            val isAllowWhenLocked by viewModel.isAllowWhenLocked
            val settings by viewModel.shareSettings
            val safeSettings = settings ?: EssentialShareSettings()
            val density = LocalDensity.current
            val serverUrl by EssentialShareServer.localBaseUrl.collectAsState()
            val serverPort by EssentialShareServer.serverPort.collectAsState()

            var isEditingDeviceName by remember { mutableStateOf(false) }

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
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Spacer(
                                modifier =
                                    Modifier.height(
                                        WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                                    ),
                            )

                            val isTileAdded by viewModel.isTileAdded
                            FeatureCard(
                                title = stringResource(R.string.feat_medrop_add_tile_title),
                                description = if (isTileAdded) {
                                    stringResource(R.string.feat_medrop_tile_added)
                                } else {
                                    stringResource(R.string.feat_medrop_add_tile_desc)
                                },
                                iconRes = if (isTileAdded) R.drawable.rounded_check_24 else R.drawable.rounded_touch_app_24,
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        val statusBarManager =
                                            context.getSystemService(StatusBarManager::class.java)
                                        statusBarManager?.requestAddTileService(
                                            ComponentName(context, MeDropTileService::class.java),
                                            context.getString(R.string.app_name),
                                            Icon.createWithResource(context, R.drawable.rounded_share_24),
                                            context.mainExecutor,
                                        ) { resultCode ->
                                            if (resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                                                resultCode == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                                            ) {
                                                viewModel.setTileAdded(context, true)
                                            }
                                        }
                                    } else {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.feat_medrop_add_tile_desc),
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                },
                            )

                            FeatureCard(
                                title = stringResource(R.string.feat_share_device_name),
                                description = safeSettings.deviceName,
                                iconRes = R.drawable.rounded_devices_24,
                                onClick = { isEditingDeviceName = true },
                            )

                            Text(
                                text = stringResource(R.string.settings_section_tabs),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp),
                            )

                            RoundedCardContainer {
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_download_24,
                                    title = stringResource(R.string.feat_share_tab_receive),
                                    description = stringResource(R.string.feat_share_tab_receive_desc),
                                    isChecked = safeSettings.receiveTabEnabled,
                                    onCheckedChange = { viewModel.setReceiveTabEnabled(context, it) },
                                )
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_history_24,
                                    title = stringResource(R.string.feat_share_tab_history),
                                    description = stringResource(R.string.feat_share_tab_history_desc),
                                    isChecked = safeSettings.historyTabEnabled,
                                    onCheckedChange = { viewModel.setHistoryTabEnabled(context, it) },
                                )
                            }

                            Text(
                                text = stringResource(R.string.settings_section_general),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp),
                            )

                            RoundedCardContainer {
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_globe_24,
                                    title = stringResource(R.string.feat_medrop_iphone_support),
                                    description = stringResource(R.string.feat_medrop_iphone_support_desc),
                                    isChecked = safeSettings.enableWebFallback,
                                    onCheckedChange = { viewModel.setEnableWebFallback(context, it) },
                                )
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_contactless_24,
                                    title = stringResource(R.string.feat_medrop_enable_receiving),
                                    description = stringResource(R.string.feat_medrop_enable_receiving_desc),
                                    isChecked = safeSettings.enableReceiving,
                                    onCheckedChange = { viewModel.setEnableReceiving(context, it) },
                                )
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_check_24,
                                    title = stringResource(R.string.feat_share_auto_accept),
                                    description = stringResource(R.string.feat_share_auto_accept_desc),
                                    isChecked = safeSettings.autoAcceptTransfers,
                                    onCheckedChange = { viewModel.setAutoAcceptTransfers(context, it) },
                                )
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_lock_24,
                                    title = stringResource(R.string.feat_medrop_allow_when_locked),
                                    description = stringResource(R.string.feat_medrop_allow_when_locked_desc),
                                    isChecked = isAllowWhenLocked,
                                    onCheckedChange = { viewModel.setAllowWhenLocked(context, it) },
                                )
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    IconToggleItem(
                                        iconRes = R.drawable.rounded_blur_on_24,
                                        title = stringResource(R.string.feat_medrop_show_ripple),
                                        isChecked = safeSettings.showRipple,
                                        onCheckedChange = { viewModel.setShowRipple(context, it) },
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.settings_section_appearance),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp),
                            )

                            RoundedCardContainer {
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_palette_24,
                                    title = stringResource(R.string.setting_pitch_black_theme_title),
                                    description = stringResource(R.string.setting_pitch_black_theme_desc),
                                    isChecked = isPitchBlackThemeEnabled,
                                    onCheckedChange = { viewModel.setPitchBlackTheme(context, it) },
                                )
                                IconToggleItem(
                                    iconRes = R.drawable.rounded_blur_on_24,
                                    title = stringResource(R.string.label_use_blur),
                                    description = stringResource(R.string.desc_use_blur),
                                    isChecked = isBlurEnabled,
                                    onCheckedChange = { viewModel.setBlurEnabled(context, it) },
                                )
                            }

                            val isDeveloperModeEnabled by viewModel.isDeveloperModeEnabled

                            if (isDeveloperModeEnabled) {
                                Text(
                                    text = stringResource(R.string.settings_section_developer_options),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 8.dp),
                                )

                                RoundedCardContainer {
                                    IconToggleItem(
                                        iconRes = R.drawable.rounded_wifi_24,
                                        title = stringResource(R.string.feat_share_wifi_endpoint),
                                        description = serverUrl ?: "Port $serverPort (offline)",
                                        showToggle = false,
                                    )
                                }
                            }

                            MadebySameeraswCard()

                            RoundedCardContainer {
                                AboutSection(
                                    onAvatarLongClick = {
                                        val newState = !isDeveloperModeEnabled
                                        viewModel.setDeveloperModeEnabled(context, newState)
                                        Toast.makeText(
                                            context,
                                            if (newState) {
                                                context.getString(R.string.developer_options_enabled_toast)
                                            } else {
                                                context.getString(R.string.developer_options_disabled_toast)
                                            },
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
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

                        var showHelpSheet by remember { mutableStateOf(false) }

                        MeDropFloatingToolbar(
                            title = stringResource(R.string.settings_title),
                            onBackClick = { finish() },
                            onHelpClick = { showHelpSheet = true },
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .zIndex(1f),
                        )

                        if (showHelpSheet) {
                            MeDropHelpBottomSheet(
                                onDismissRequest = { showHelpSheet = false },
                            )
                        }
                    }

                    if (isEditingDeviceName) {
                        val modelDefault = Build.MODEL ?: "Android Device"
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
            }
        }
    }
}
