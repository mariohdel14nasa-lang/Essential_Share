package com.sameerasw.medrop.services

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.google.gson.Gson
import com.sameerasw.medrop.data.repository.MeDropRepository
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.NfcTransferPayload
import com.sameerasw.medrop.domain.model.ShareModeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MeDropHceService : HostApduService() {

    companion object {
        const val MIME_ESSENTIAL_SHARE_TRANSFER = "application/vnd.essentialshare.transfer"

        private val SELECT_AID_PREFIX = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00)
        private val NDEF_AID = byteArrayOf(
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01,
        )

        private val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        private val SW_UNKNOWN_CMD = byteArrayOf(0x00, 0x00)
        private val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())

        private val CC_FILE_ID = byteArrayOf(0xE1.toByte(), 0x03)
        private val NDEF_FILE_ID = byteArrayOf(0xE1.toByte(), 0x04)

        private val CC_CONTENT = byteArrayOf(
            0x00, 0x0F,
            0x20,
            0x00, 0xFF.toByte(),
            0x00, 0xFF.toByte(),
            0x04, 0x06,
            0xE1.toByte(), 0x04,
            0x7F, 0xFF.toByte(),
            0x00,
            0xFF.toByte(),
        )

        private val NDEF_AID_FCI = byteArrayOf(
            0x6F.toByte(), 0x10,
            0x84.toByte(), 0x07,
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01,
            0xA5.toByte(), 0x05,
            0x50.toByte(), 0x03,
            0x4E, 0x46, 0x43,
        )

        private val READ_BINARY_CMD_PREFIX = byteArrayOf(0x00, 0xB0.toByte())

        @Volatile
        var pendingTransferBytes: ByteArray? = null

        @Volatile
        private var transferPreparedForForeground = false

        val isScanActive = MutableStateFlow(false)

        private val gson = Gson()

        private fun ndefWrap(
            payload: NfcTransferPayload?,
            fallbackUrl: String?,
            includeWebFallback: Boolean,
        ): ByteArray? {
            val records = mutableListOf<NdefRecord>()
            val sharedLinks = payload?.links.orEmpty().filter { link ->
                val uri = runCatching { android.net.Uri.parse(link) }.getOrNull()
                uri != null && uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
            }
            sharedLinks.forEach { link ->
                records.add(NdefRecord.createUri(link))
            }
            if (sharedLinks.isEmpty() && includeWebFallback && !fallbackUrl.isNullOrBlank()) {
                records.add(NdefRecord.createUri(fallbackUrl))
            }
            if (payload != null) {
                val jsonBytes = gson.toJson(payload).toByteArray(Charsets.UTF_8)
                records.add(NdefRecord.createMime(MIME_ESSENTIAL_SHARE_TRANSFER, jsonBytes))
            }
            if (records.isEmpty()) return null
            val message = NdefMessage(records.toTypedArray())
            val ndefData = message.toByteArray()
            val nlen = byteArrayOf((ndefData.size shr 8).toByte(), (ndefData.size and 0xFF).toByte())
            return nlen + ndefData
        }

        @Synchronized
        fun prepareTransfer(
            payload: NfcTransferPayload?,
            fallbackUrl: String?,
            includeWebFallback: Boolean = true,
        ) {
            pendingTransferBytes = ndefWrap(payload, fallbackUrl, includeWebFallback)
            transferPreparedForForeground = true
        }

        @Synchronized
        fun clearTransfer() {
            pendingTransferBytes = null
            transferPreparedForForeground = false
            isScanActive.value = false
        }

        @Synchronized
        private fun isTransferPreparedForForeground(): Boolean = transferPreparedForForeground
    }

    private var selectedFile: ByteArray? = null
    private var scanResetJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        if (isTransferPreparedForForeground()) return

        val json = MeDropRepository(this).getShareSettingsJson()
        if (json != null) {
            try {
                val settings = gson.fromJson(json, EssentialShareSettings::class.java) ?: return
                val activeFiles = settings.activeSelectedFiles()
                val isReceiveMode = settings.activeMode == ShareModeType.RECEIVE && settings.enableReceiving
                val activeLinks = settings.activeSelectedLinks()
                val isSendMode = settings.activeMode == ShareModeType.SEND &&
                    (activeFiles.isNotEmpty() || activeLinks.isNotEmpty())
                if (isReceiveMode || isSendMode) {
                    EssentialShareServer.updateSharedState(
                        context = this,
                        files = activeFiles,
                        links = activeLinks,
                        deviceName = settings.deviceName,
                        allowReceiving = settings.enableReceiving,
                    )
                    prepareTransfer(
                        payload = if (isReceiveMode) null else EssentialShareServer.buildTransferPayload(),
                        fallbackUrl = if (isReceiveMode) {
                            EssentialShareServer.getReceivePageUrl()
                        } else {
                            EssentialShareServer.getDownloadPageUrl()
                        },
                        includeWebFallback = settings.enableWebFallback || isReceiveMode,
                    )
                }
            } catch (_: Exception) {}
        }
    }

    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray {
        if (commandApdu.size < 4) return SW_UNKNOWN_CMD

        return when {
            isSelectAidCommand(commandApdu) -> {
                selectedFile = null
                NDEF_AID_FCI + SW_OK
            }
            isSelectFileCommand(commandApdu) -> {
                if (commandApdu.size < 7) return SW_FILE_NOT_FOUND
                val fileId = commandApdu.copyOfRange(5, 7)
                when {
                    fileId.contentEquals(CC_FILE_ID) -> {
                        selectedFile = CC_CONTENT
                        SW_OK
                    }
                    fileId.contentEquals(NDEF_FILE_ID) -> {
                        selectedFile = pendingTransferBytes
                        if (selectedFile == null) SW_FILE_NOT_FOUND else SW_OK
                    }
                    else -> SW_FILE_NOT_FOUND
                }
            }
            isReadBinaryCommand(commandApdu) -> {
                val data = selectedFile ?: return SW_FILE_NOT_FOUND
                val offset = ((commandApdu[2].toInt() and 0xFF) shl 8) or (commandApdu[3].toInt() and 0xFF)
                val length = if (commandApdu.size == 5) {
                    val rawLe = commandApdu[4].toInt() and 0xFF
                    if (rawLe == 0) 256 else rawLe
                } else if (commandApdu.size >= 7 && commandApdu[4] == 0x00.toByte()) {
                    val extLe = ((commandApdu[5].toInt() and 0xFF) shl 8) or (commandApdu[6].toInt() and 0xFF)
                    if (extLe == 0) 65536 else extLe
                } else if (commandApdu.size >= 5) {
                    val rawLe = commandApdu[4].toInt() and 0xFF
                    if (rawLe == 0) 256 else rawLe
                } else {
                    return SW_UNKNOWN_CMD
                }

                if (selectedFile === pendingTransferBytes) {
                    if (!isScanActive.value) {
                        isScanActive.value = true
                    }
                    scanResetJob?.cancel()
                    scanResetJob = CoroutineScope(Dispatchers.Main).launch {
                        delay(1200L)
                        isScanActive.value = false
                    }
                }

                if (offset >= data.size) return SW_FILE_NOT_FOUND
                val end = minOf(offset + length, data.size)
                data.copyOfRange(offset, end) + SW_OK
            }
            else -> SW_UNKNOWN_CMD
        }
    }

    override fun onDeactivated(reason: Int) {
        selectedFile = null
        scanResetJob?.cancel()
        scanResetJob = CoroutineScope(Dispatchers.Main).launch {
            delay(400L)
            isScanActive.value = false
        }
    }

    private fun isSelectAidCommand(apdu: ByteArray): Boolean {
        if (apdu.size < SELECT_AID_PREFIX.size + NDEF_AID.size + 1) return false
        for (i in SELECT_AID_PREFIX.indices) {
            if (apdu[i] != SELECT_AID_PREFIX[i]) return false
        }
        val aidLen = apdu[4].toInt() and 0xFF
        if (aidLen != NDEF_AID.size) return false
        for (i in NDEF_AID.indices) {
            if (apdu[5 + i] != NDEF_AID[i]) return false
        }
        return true
    }

    private fun isSelectFileCommand(apdu: ByteArray): Boolean {
        return apdu.size >= 7 && apdu[0] == 0x00.toByte() && apdu[1] == 0xA4.toByte() &&
            apdu[2] == 0x00.toByte() && (apdu[3] == 0x0C.toByte() || apdu[3] == 0x00.toByte()) &&
            apdu[4] == 0x02.toByte()
    }

    private fun isReadBinaryCommand(apdu: ByteArray): Boolean =
        apdu.size >= 5 && apdu[0] == READ_BINARY_CMD_PREFIX[0] && apdu[1] == READ_BINARY_CMD_PREFIX[1]
}
