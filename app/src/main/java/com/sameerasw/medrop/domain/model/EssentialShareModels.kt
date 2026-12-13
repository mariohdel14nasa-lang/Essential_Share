package com.sameerasw.medrop.domain.model

import android.os.Build

enum class ShareModeType {
    SEND,
    RECEIVE,
    HISTORY,
}

data class SharedFileItem(
    val id: String,
    val uriString: String,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val isSelected: Boolean = true,
    val addedAt: Long = System.currentTimeMillis(),
)

enum class TransferDirection {
    SENT,
    RECEIVED,
}

data class TransferRecord(
    val id: String,
    val fileName: String,
    val fileCount: Int = 1,
    val totalSizeBytes: Long,
    val mimeType: String,
    val direction: TransferDirection,
    val peerName: String,
    val localUriString: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

data class ReceivedFileEntry(
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val downloadUrl: String? = null,
    val savedUriString: String? = null,
    val sourceUriString: String? = null,
)

data class ReceivedTransferBundle(
    val transferId: String,
    val senderName: String,
    val downloadBaseUrl: String? = null,
    val files: List<ReceivedFileEntry>,
    val links: List<String> = emptyList(),
    val isAlreadySaved: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
) {
    val totalSizeBytes: Long
        get() = files.sumOf { it.sizeBytes }

    val primaryTitle: String
        get() =
            when {
                files.isEmpty() -> "Essential Share"
                files.size == 1 -> files.first().name
                else -> "${files.size} files"
            }
}

data class DiscoveredPeer(
    val serviceName: String,
    val deviceName: String,
    val host: String,
    val port: Int,
    val mode: String,
    val fileCount: Int = 0,
    val totalSizeBytes: Long = 0L,
)

data class NfcTransferPayload(
    val transferId: String,
    val senderName: String,
    val baseUrl: String,
    val files: List<NfcFileDescriptor>,
    val links: List<String> = emptyList(),
)

data class NfcFileDescriptor(
    val index: Int,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
)

data class EssentialShareSettings(
    val deviceName: String = Build.MODEL ?: "Android Device",
    val receiveTabEnabled: Boolean = true,
    val historyTabEnabled: Boolean = true,
    val allowWhenLocked: Boolean = true,
    val showRipple: Boolean = true,
    val enableReceiving: Boolean = true,
    val autoAcceptTransfers: Boolean = false,
    val enableWebFallback: Boolean = true,
    val activeMode: ShareModeType = ShareModeType.SEND,
    val selectedFiles: List<SharedFileItem> = emptyList(),
    val selectedLinks: List<String> = emptyList(),
    val transferHistory: List<TransferRecord> = emptyList(),
    val customBundleTitle: String? = null,
) {
    fun activeSelectedFiles(): List<SharedFileItem> = selectedFiles.filter { it.isSelected }

    fun activeSelectedLinks(): List<String> = selectedLinks.orEmpty()

    fun totalSelectedSize(): Long = activeSelectedFiles().sumOf { it.sizeBytes }

    fun effectiveBundleTitle(fallbackEmpty: String, multipleFormat: String): String {
        val custom = customBundleTitle?.takeIf { it.isNotBlank() }
        if (custom != null) return custom
        val active = activeSelectedFiles()
        return when {
            active.isEmpty() -> fallbackEmpty
            active.size == 1 -> active.first().name
            else -> String.format(multipleFormat, active.size)
        }
    }
}
