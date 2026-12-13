package com.sameerasw.medrop.utils

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.widget.Toast
import com.google.gson.Gson
import com.sameerasw.medrop.R
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.NfcTransferPayload
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.services.EssentialShareServer
import com.sameerasw.medrop.services.MeDropHceService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream

object MeDropNfcManager {

    private val gson = Gson()
    private val broadcastMutex = Mutex()
    private val broadcastOwnerLock = Any()
    private var broadcastOwner: Any? = null

    private fun claimBroadcast(owner: Any) {
        synchronized(broadcastOwnerLock) { broadcastOwner = owner }
    }

    private fun ownsBroadcast(owner: Any): Boolean =
        synchronized(broadcastOwnerLock) { broadcastOwner === owner }

    private fun releaseBroadcast(owner: Any): Boolean = synchronized(broadcastOwnerLock) {
        if (broadcastOwner !== owner) return@synchronized false
        broadcastOwner = null
        true
    }

    private fun hasBroadcastOwner(): Boolean =
        synchronized(broadcastOwnerLock) { broadcastOwner != null }

    fun isNfcAvailable(context: Context): Boolean =
        NfcAdapter.getDefaultAdapter(context) != null

    fun isNfcEnabled(context: Context): Boolean =
        NfcAdapter.getDefaultAdapter(context)?.isEnabled == true

    suspend fun startBroadcast(
        activity: Activity,
        settings: EssentialShareSettings,
        owner: Any = activity,
    ) {
        claimBroadcast(owner)
        broadcastMutex.withLock {
            if (!ownsBroadcast(owner)) return@withLock

            val context = activity.applicationContext
            prepareServerAndHce(context, settings)
            if (!ownsBroadcast(owner)) {
                withContext(Dispatchers.IO) { MeDropHceService.clearTransfer() }
                return@withLock
            }

            withContext(Dispatchers.Main) {
                val component = ComponentName(context, MeDropHceService::class.java)
                val nfcAdapter = NfcAdapter.getDefaultAdapter(context)
                if (ownsBroadcast(owner) && nfcAdapter != null && !activity.isFinishing && !activity.isDestroyed) {
                    try {
                        CardEmulation.getInstance(nfcAdapter).setPreferredService(activity, component)
                    } catch (_: Exception) {}
                }
            }
        }
    }

    suspend fun stopBroadcast(activity: Activity, owner: Any = activity) {
        if (!releaseBroadcast(owner)) return

        broadcastMutex.withLock {
            if (hasBroadcastOwner()) return@withLock
            val context = activity.applicationContext
            withContext(Dispatchers.Main) {
                val nfcAdapter = NfcAdapter.getDefaultAdapter(context)
                if (nfcAdapter != null) {
                    try {
                        CardEmulation.getInstance(nfcAdapter).unsetPreferredService(activity)
                    } catch (_: Exception) {}
                }
            }
            withContext(Dispatchers.IO) { MeDropHceService.clearTransfer() }
        }
    }

    suspend fun startBroadcast(
        context: Context,
        settings: EssentialShareSettings,
        owner: Any = context,
    ) {
        if (context is Activity) {
            startBroadcast(context, settings, owner)
            return
        }

        claimBroadcast(owner)
        broadcastMutex.withLock {
            if (ownsBroadcast(owner)) {
                prepareServerAndHce(context.applicationContext, settings)
                if (!ownsBroadcast(owner)) {
                    withContext(Dispatchers.IO) { MeDropHceService.clearTransfer() }
                }
            }
        }
    }

    suspend fun stopBroadcast(context: Context, owner: Any = context) {
        if (context is Activity) {
            stopBroadcast(context, owner)
            return
        }
        if (!releaseBroadcast(owner)) return

        broadcastMutex.withLock {
            if (!hasBroadcastOwner()) {
                withContext(Dispatchers.IO) { MeDropHceService.clearTransfer() }
            }
        }
    }

    private suspend fun prepareServerAndHce(context: Context, settings: EssentialShareSettings) {
        withContext(Dispatchers.IO) {
            val activeFiles = settings.activeSelectedFiles()
            val activeLinks = settings.activeSelectedLinks()
            EssentialShareServer.updateSharedState(
                context = context,
                files = activeFiles,
                links = activeLinks,
                deviceName = settings.deviceName,
                allowReceiving = settings.enableReceiving,
            )

            val isReceiveMode = settings.activeMode == ShareModeType.RECEIVE
            val payload = if (isReceiveMode) null else EssentialShareServer.buildTransferPayload()
            val fallbackUrl = EssentialShareServer.getPageUrl(settings.activeMode)

            MeDropHceService.prepareTransfer(
                payload = payload,
                fallbackUrl = fallbackUrl,
                includeWebFallback = settings.enableWebFallback || isReceiveMode,
            )
        }
    }

    suspend fun parseNdefMessage(message: NdefMessage): ReceivedTransferBundle? {
        val downloadUri = message.records.asSequence()
            .mapNotNull { it.toUri() }
            .firstOrNull { uri ->
                (uri.scheme == "http" || uri.scheme == "https") &&
                    uri.pathSegments.firstOrNull() == "d"
            }

        if (downloadUri != null) {
            EssentialShareServer.fetchBundleFromUrl(downloadUri.toString())?.let { return it }
        }

        for (record in message.records) {
            if (record.toMimeType() != MeDropHceService.MIME_ESSENTIAL_SHARE_TRANSFER) continue
            val json = String(record.payload, Charsets.UTF_8)
            try {
                val payload = gson.fromJson(json, NfcTransferPayload::class.java)
                if (payload != null && payload.files.isNotEmpty()) {
                    return EssentialShareServer.payloadToBundle(payload)
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun receivePageUri(message: NdefMessage): Uri? =
        message.records.asSequence()
            .mapNotNull { it.toUri() }
            .firstOrNull { uri ->
                (uri.scheme == "http" || uri.scheme == "https") &&
                    uri.pathSegments.size > 1 && uri.pathSegments.first() == "r"
            }

    private fun sharedLinkUri(message: NdefMessage): Uri? =
        message.records.asSequence()
            .mapNotNull { it.toUri() }
            .firstOrNull { uri ->
                uri.scheme in setOf("http", "https") &&
                    uri.host != null &&
                    uri.pathSegments.firstOrNull() !in setOf("d", "r")
            }

    private fun handleNdefMessage(
        activity: Activity,
        message: NdefMessage,
        onTransferReceived: (ReceivedTransferBundle) -> Unit,
    ): Boolean {
        val bundle = runBlocking { parseNdefMessage(message) }
        if (bundle != null) {
            activity.runOnUiThread { onTransferReceived(bundle) }
            return true
        }

        val webUri = receivePageUri(message) ?: sharedLinkUri(message) ?: return false
        activity.runOnUiThread {
            val intent = Intent(Intent.ACTION_VIEW, webUri)
            try {
                activity.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(activity, R.string.feat_share_no_browser_available, Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    fun enableReaderMode(activity: Activity, onTransferReceived: (ReceivedTransferBundle) -> Unit) {
        val nfcAdapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V or
            NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS

        try {
            nfcAdapter.enableReaderMode(
                activity,
                { tag ->
                    try {
                        val ndef = android.nfc.tech.Ndef.get(tag)
                        if (ndef != null) {
                            ndef.connect()
                            val ndefMessage = ndef.ndefMessage
                            if (ndefMessage != null) {
                                if (handleNdefMessage(activity, ndefMessage, onTransferReceived)) {
                                    ndef.close()
                                    return@enableReaderMode
                                }
                            }
                            ndef.close()
                        }

                        val isoDep = android.nfc.tech.IsoDep.get(tag)
                        if (isoDep != null) {
                            isoDep.connect()
                            isoDep.timeout = 3000
                            val selectAid = byteArrayOf(
                                0x00, 0xA4.toByte(), 0x04, 0x00, 0x07,
                                0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00,
                            )
                            val respAid = isoDep.transceive(selectAid)
                            if (respAid.size >= 2 && respAid[respAid.size - 2] == 0x90.toByte()) {
                                val selectFile = byteArrayOf(
                                    0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02,
                                    0xE1.toByte(), 0x04,
                                )
                                val respFile = isoDep.transceive(selectFile)
                                if (respFile.size >= 2 && respFile[respFile.size - 2] == 0x90.toByte()) {
                                    val readNlen = byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x00, 0x02)
                                    val nlenResp = isoDep.transceive(readNlen)
                                    if (nlenResp.size >= 4 && nlenResp[nlenResp.size - 2] == 0x90.toByte()) {
                                        val nlen = ((nlenResp[0].toInt() and 0xFF) shl 8) or (nlenResp[1].toInt() and 0xFF)
                                        if (nlen in 1..65535) {
                                            var offset = 2
                                            var remaining = nlen
                                            val fullData = ByteArrayOutputStream()
                                            while (remaining > 0) {
                                                val chunkSize = minOf(remaining, 240)
                                                val readChunk = byteArrayOf(
                                                    0x00, 0xB0.toByte(),
                                                    ((offset shr 8) and 0xFF).toByte(),
                                                    (offset and 0xFF).toByte(),
                                                    (chunkSize and 0xFF).toByte(),
                                                )
                                                val chunkResp = isoDep.transceive(readChunk)
                                                if (chunkResp.size >= 2 && chunkResp[chunkResp.size - 2] == 0x90.toByte()) {
                                                    fullData.write(chunkResp, 0, chunkResp.size - 2)
                                                    offset += chunkSize
                                                    remaining -= chunkSize
                                                } else {
                                                    break
                                                }
                                            }
                                            val fullNdefBytes = fullData.toByteArray()
                                            if (fullNdefBytes.isNotEmpty()) {
                                                try {
                                                    val msg = NdefMessage(fullNdefBytes)
                                                    if (handleNdefMessage(activity, msg, onTransferReceived)) {
                                                        isoDep.close()
                                                        return@enableReaderMode
                                                    }
                                                } catch (_: Exception) {}
                                            }
                                        }
                                    }
                                }
                            }
                            isoDep.close()
                        }
                    } catch (_: Exception) {}
                },
                flags,
                null,
            )
        } catch (_: Exception) {}
    }

    fun disableReaderMode(activity: Activity) {
        val nfcAdapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        try {
            nfcAdapter.disableReaderMode(activity)
        } catch (_: Exception) {}
    }
}
