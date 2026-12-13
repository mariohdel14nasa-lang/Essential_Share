package com.sameerasw.medrop.viewmodels

import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.sameerasw.medrop.data.repository.MeDropRepository
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.domain.model.SharedFileItem
import com.sameerasw.medrop.domain.model.TransferDirection
import com.sameerasw.medrop.domain.model.TransferRecord
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.utils.DynamicShortcutManager
import com.sameerasw.medrop.utils.FileShareUtils
import com.sameerasw.medrop.utils.NsdDiscoveryHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

class MeDropViewModel : ViewModel() {
    private val gson = Gson()
    private val fileOperationMutex = Mutex()

    val shareSettings = mutableStateOf<EssentialShareSettings?>(null)
    val isImportingFiles = mutableStateOf(false)
    val hasFileImportError = mutableStateOf(false)
    val isAllowWhenLocked = mutableStateOf(true)
    val isPitchBlackThemeEnabled = mutableStateOf(false)
    val isBlurEnabled = mutableStateOf(true)
    val isDeveloperModeEnabled = mutableStateOf(false)
    val isTileAdded = mutableStateOf(false)
    val serverBaseUrl = mutableStateOf<String?>(null)

    fun check(context: Context) {
        val repo = MeDropRepository(context)
        isPitchBlackThemeEnabled.value = repo.isPitchBlackThemeEnabled()
        isBlurEnabled.value = repo.isBlurEnabled()
        isDeveloperModeEnabled.value = repo.isDeveloperModeEnabled()
        updateTileState(context)
        loadSettings(context)
    }

    fun updateTileState(context: Context) {
        var added = false
        try {
            val tilesString = Settings.Secure.getString(context.contentResolver, "sysui_qs_tiles") ?: ""
            val packageName = context.packageName
            if (tilesString.contains("$packageName/.services.tiles.MeDropTileService") ||
                tilesString.contains(packageName)
            ) {
                added = true
                MeDropRepository(context).setTileAdded(true)
            }
        } catch (_: Exception) {}

        if (!added) {
            added = MeDropRepository(context).isTileAdded()
        }
        isTileAdded.value = added
    }

    fun setTileAdded(context: Context, added: Boolean) {
        MeDropRepository(context).setTileAdded(added)
        isTileAdded.value = added
    }

    fun setPitchBlackTheme(context: Context, enabled: Boolean) {
        MeDropRepository(context).setPitchBlackThemeEnabled(enabled)
        isPitchBlackThemeEnabled.value = enabled
    }

    fun setBlurEnabled(context: Context, enabled: Boolean) {
        MeDropRepository(context).setBlurEnabled(enabled)
        isBlurEnabled.value = enabled
    }

    fun setDeveloperModeEnabled(context: Context, enabled: Boolean) {
        MeDropRepository(context).setDeveloperModeEnabled(enabled)
        isDeveloperModeEnabled.value = enabled
    }

    fun loadSettings(context: Context) {
        val repo = MeDropRepository(context)
        val json = repo.getShareSettingsJson()
        val parsed = if (json != null) {
            try {
                gson.fromJson(json, EssentialShareSettings::class.java) ?: EssentialShareSettings()
            } catch (_: Exception) {
                EssentialShareSettings()
            }
        } else {
            EssentialShareSettings()
        }
        shareSettings.value = parsed
        isAllowWhenLocked.value = repo.isAllowWhenLocked()
        syncServices(context, parsed)
        scheduleImportedFileCleanup(context)
    }

    fun saveSettings(context: Context, settings: EssentialShareSettings) {
        shareSettings.value = settings
        val json = gson.toJson(settings)
        MeDropRepository(context).setShareSettingsJson(json)
        syncServices(context, settings)
        scheduleImportedFileCleanup(context)
    }

    private fun syncServices(context: Context, settings: EssentialShareSettings) {
        val activeFiles = settings.activeSelectedFiles()
        val activeLinks = settings.activeSelectedLinks()
        EssentialShareServer.updateSharedState(
            context = context,
            files = activeFiles,
            links = activeLinks,
            deviceName = settings.deviceName,
            allowReceiving = settings.enableReceiving,
            startServer = false,
        )
        serverBaseUrl.value = EssentialShareServer.refreshLocalUrl()

        val port = EssentialShareServer.serverPort.value
        if (port > 0) {
            NsdDiscoveryHelper.start(
                context = context,
                deviceName = settings.deviceName,
                port = port,
                mode = if (activeFiles.isNotEmpty()) "SEND" else "RECEIVE",
                fileCount = activeFiles.size,
                totalSize = activeFiles.sumOf { it.sizeBytes },
            )
        }

        DynamicShortcutManager.updateShortcuts(context, settings)
        com.sameerasw.medrop.services.island.EssentialShareIslandBridge.notifyStateChanged()
    }

    fun addFilesFromUris(context: Context, uris: List<Uri>, replaceExisting: Boolean = false) {
        if (uris.isEmpty()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            fileOperationMutex.withLock {
                isImportingFiles.value = true
                hasFileImportError.value = false
                try {
                    val current = shareSettings.value ?: EssentialShareSettings()
                    val existingUris = if (replaceExisting) {
                        emptySet()
                    } else {
                        current.selectedFiles.map { it.uriString }.toSet()
                    }
                    val candidates = uris.distinctBy(Uri::toString).filterNot { it.toString() in existingUris }
                    if (candidates.isEmpty()) return@withLock

                    val resolved = withContext(Dispatchers.IO) {
                        candidates.mapNotNull { uri -> FileShareUtils.resolveFileInfo(appContext, uri) }
                    }
                    hasFileImportError.value = resolved.size < candidates.size
                    if (resolved.isEmpty()) return@withLock

                    val latest = shareSettings.value ?: current
                    val existingFiles = if (replaceExisting) emptyList() else latest.selectedFiles
                    EssentialShareServer.rotateToken()
                    saveSettings(
                        appContext,
                        latest.copy(
                            selectedFiles = existingFiles + resolved,
                            activeMode = ShareModeType.SEND,
                        ),
                    )
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Log.e("MeDropViewModel", "Failed to import shared files", error)
                    hasFileImportError.value = true
                } finally {
                    isImportingFiles.value = false
                }
            }
        }
    }

    fun addLink(context: Context, rawLink: String): Boolean {
        val link = rawLink.trim().trim('<', '>', '"', '\'')
        val uri = runCatching { Uri.parse(link) }.getOrNull() ?: return false
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) return false

        val current = shareSettings.value ?: EssentialShareSettings()
        val links = current.activeSelectedLinks()
        if (link in links) return true
        EssentialShareServer.rotateToken()
        saveSettings(
            context,
            current.copy(
                selectedLinks = links + link,
                activeMode = ShareModeType.SEND,
            ),
        )
        return true
    }

    fun addLinksFromText(context: Context, text: String): Int {
        val candidates = Regex("https?://[^\\s<>\\\"']+")
            .findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ':', ')', ']', '}') }
            .distinct()
            .toList()
        return candidates.count { addLink(context, it) }
    }

    fun removeLink(context: Context, link: String) {
        val current = shareSettings.value ?: EssentialShareSettings()
        val remaining = current.activeSelectedLinks().filterNot { it == link }
        EssentialShareServer.rotateToken()
        saveSettings(
            context,
            current.copy(selectedLinks = remaining),
        )
    }

    private fun scheduleImportedFileCleanup(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch(Dispatchers.IO) {
            fileOperationMutex.withLock {
                val json = MeDropRepository(appContext).getShareSettingsJson()
                val latest = try {
                    json?.let { gson.fromJson(it, EssentialShareSettings::class.java) }
                        ?: EssentialShareSettings()
                } catch (error: Exception) {
                    Log.e("MeDropViewModel", "Failed to read settings for imported file cleanup", error)
                    EssentialShareSettings()
                }
                val retainedUris = latest.selectedFiles.map { it.uriString }.toSet() +
                    latest.transferHistory.mapNotNull { it.localUriString }
                FileShareUtils.cleanupImportedFiles(appContext, retainedUris)
            }
        }
    }

    fun toggleFileSelection(context: Context, fileId: String, selected: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        val updated = current.selectedFiles.map { item ->
            if (item.id == fileId) item.copy(isSelected = selected) else item
        }
        saveSettings(context, current.copy(selectedFiles = updated))
    }

    fun removeFile(context: Context, fileId: String) {
        val current = shareSettings.value ?: EssentialShareSettings()
        val updated = current.selectedFiles.filterNot { it.id == fileId }
        val clearTitle = if (updated.isEmpty()) null else current.customBundleTitle
        saveSettings(
            context,
            current.copy(
                selectedFiles = updated,
                customBundleTitle = clearTitle,
            ),
        )
    }

    fun clearSelectedFiles(context: Context) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(
            context,
            current.copy(
                selectedFiles = emptyList(),
                customBundleTitle = null,
            ),
        )
    }

    fun setCustomBundleTitle(context: Context, title: String?) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(
            context,
            current.copy(customBundleTitle = title?.takeIf { it.isNotBlank() }),
        )
    }

    fun setDeviceName(context: Context, name: String) {
        val current = shareSettings.value ?: EssentialShareSettings()
        val clean = name.trim().ifBlank { android.os.Build.MODEL ?: "Android Device" }
        saveSettings(context, current.copy(deviceName = clean))
    }

    fun setActiveMode(context: Context, mode: ShareModeType) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(activeMode = mode))
    }

    fun setReceiveTabEnabled(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(receiveTabEnabled = enabled))
    }

    fun setHistoryTabEnabled(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(historyTabEnabled = enabled))
    }

    fun setAllowWhenLocked(context: Context, enabled: Boolean) {
        MeDropRepository(context).setAllowWhenLocked(enabled)
        isAllowWhenLocked.value = enabled
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(allowWhenLocked = enabled))
    }

    fun setShowRipple(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(showRipple = enabled))
    }

    fun setEnableReceiving(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(enableReceiving = enabled))
    }

    fun setAutoAcceptTransfers(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(autoAcceptTransfers = enabled))
    }

    fun setEnableWebFallback(context: Context, enabled: Boolean) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(enableWebFallback = enabled))
    }

    fun recordReceivedBundle(context: Context, bundle: ReceivedTransferBundle) {
        val current = shareSettings.value ?: EssentialShareSettings()
        val firstFile = bundle.files.firstOrNull()
        val record = TransferRecord(
            id = bundle.transferId.ifBlank { UUID.randomUUID().toString() },
            fileName = bundle.primaryTitle,
            fileCount = bundle.files.size,
            totalSizeBytes = bundle.totalSizeBytes,
            mimeType = firstFile?.mimeType ?: "*/*",
            direction = TransferDirection.RECEIVED,
            peerName = bundle.senderName,
            localUriString = firstFile?.savedUriString,
            timestamp = bundle.timestamp,
        )
        val updatedHistory = (listOf(record) + current.transferHistory.filterNot { it.id == record.id }).take(50)
        saveSettings(context, current.copy(transferHistory = updatedHistory))
    }

    fun recordSentFile(context: Context, file: SharedFileItem, peerName: String = "Nearby Device") {
        val current = shareSettings.value ?: EssentialShareSettings()
        val record = TransferRecord(
            id = UUID.randomUUID().toString(),
            fileName = file.name,
            fileCount = 1,
            totalSizeBytes = file.sizeBytes,
            mimeType = file.mimeType,
            direction = TransferDirection.SENT,
            peerName = peerName,
            localUriString = file.uriString,
        )
        val updatedHistory = (listOf(record) + current.transferHistory).take(50)
        saveSettings(context, current.copy(transferHistory = updatedHistory))
    }

    fun clearHistory(context: Context) {
        val current = shareSettings.value ?: EssentialShareSettings()
        saveSettings(context, current.copy(transferHistory = emptyList()))
    }
}
