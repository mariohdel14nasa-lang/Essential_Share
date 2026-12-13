package com.sameerasw.medrop.services

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.sameerasw.medrop.domain.model.NfcFileDescriptor
import com.sameerasw.medrop.domain.model.NfcTransferPayload
import com.sameerasw.medrop.domain.model.ReceivedFileEntry
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.ShareModeType
import com.sameerasw.medrop.domain.model.SharedFileItem
import com.sameerasw.medrop.utils.FileShareUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors

object EssentialShareServer {
    private const val TAG = "EssentialShareServer"
    private const val PREFERRED_PORT = 8473

    private val gson = Gson()
    private val serverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clientPool = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var currentFiles: List<SharedFileItem> = emptyList()

    @Volatile
    private var currentLinks: List<String> = emptyList()

    @Volatile
    private var currentDeviceName: String = android.os.Build.MODEL ?: "Android"

    @Volatile
    private var currentToken: String = UUID.randomUUID().toString().take(8)

    @Volatile
    private var receivingEnabled: Boolean = true

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _serverPort = MutableStateFlow(0)
    val serverPort = _serverPort.asStateFlow()

    private val _localBaseUrl = MutableStateFlow<String?>(null)
    val localBaseUrl = _localBaseUrl.asStateFlow()

    private val _receivedTransfers = MutableSharedFlow<ReceivedTransferBundle>(extraBufferCapacity = 8)
    val receivedTransfers = _receivedTransfers.asSharedFlow()

    private const val PENDING_RECEIVED_PREFS = "pending_received_transfers"
    private const val PENDING_TRANSFER_PREFIX = "transfer_"

    private val _sentFilesEvents = MutableSharedFlow<SharedFileItem>(extraBufferCapacity = 16)
    val sentFilesEvents = _sentFilesEvents.asSharedFlow()

    fun ensureStarted(context: Context) {
        appContext = context.applicationContext
        if (_isRunning.value && serverSocket?.isClosed == false) {
            refreshLocalUrl()
            return
        }

        synchronized(this) {
            if (_isRunning.value && serverSocket?.isClosed == false) {
                refreshLocalUrl()
                return
            }

            try {
                val socket = try {
                    ServerSocket(PREFERRED_PORT)
                } catch (_: Exception) {
                    ServerSocket(0)
                }
                serverSocket = socket
                _serverPort.value = socket.localPort
                _isRunning.value = true
                refreshLocalUrl()

                serverScope.launch {
                    while (_isRunning.value && !socket.isClosed) {
                        try {
                            val client = socket.accept()
                            clientPool.execute { handleClient(client) }
                        } catch (e: Exception) {
                            if (_isRunning.value) {
                                Log.w(TAG, "Accept error: ${e.message}")
                            }
                            break
                        }
                    }
                    _isRunning.value = false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start server", e)
                _isRunning.value = false
            }
        }
    }

    fun stop() {
        synchronized(this) {
            _isRunning.value = false
            try {
                serverSocket?.close()
            } catch (_: Exception) {}
            serverSocket = null
            _serverPort.value = 0
            _localBaseUrl.value = null
        }
    }

    fun updateSharedState(
        context: Context,
        files: List<SharedFileItem>,
        links: List<String> = emptyList(),
        deviceName: String,
        allowReceiving: Boolean,
        startServer: Boolean = true,
    ) {
        appContext = context.applicationContext
        currentFiles = files.filter { it.isSelected }
        currentLinks = links.filter(::isWebLink).distinct()
        currentDeviceName = deviceName.ifBlank { android.os.Build.MODEL ?: "Android" }
        receivingEnabled = allowReceiving
        if (startServer) ensureStarted(context)
    }

    fun rotateToken() {
        currentToken = UUID.randomUUID().toString().take(8)
    }

    fun refreshLocalUrl(preferUsb: Boolean = false): String? {
        val ip = FileShareUtils.getLocalIpAddress(preferUsb = preferUsb)
        val port = _serverPort.value
        val url = if (ip != null && port > 0) "http://$ip:$port" else null
        _localBaseUrl.value = url
        return url
    }

    fun getDownloadPageUrl(preferUsb: Boolean = false): String? {
        val base = refreshLocalUrl(preferUsb) ?: return null
        return "$base/d/$currentToken"
    }

    fun getReceivePageUrl(preferUsb: Boolean = false): String? {
        val base = refreshLocalUrl(preferUsb) ?: return null
        return "$base/r/$currentToken"
    }

    fun getPageUrl(mode: ShareModeType, preferUsb: Boolean = false): String? =
        when (mode) {
            ShareModeType.SEND -> getDownloadPageUrl(preferUsb)
            ShareModeType.RECEIVE -> getReceivePageUrl(preferUsb)
            ShareModeType.HISTORY -> null
        }

    fun buildTransferPayload(): NfcTransferPayload? {
        val base = refreshLocalUrl() ?: return null
        val files = currentFiles
        val links = currentLinks
        if (files.isEmpty() && links.isEmpty()) return null
        return NfcTransferPayload(
            transferId = currentToken,
            senderName = currentDeviceName,
            baseUrl = base,
            files = files.mapIndexed { index, item ->
                NfcFileDescriptor(
                    index = index,
                    name = item.name,
                    sizeBytes = item.sizeBytes,
                    mimeType = item.mimeType,
                )
            },
            links = links,
        )
    }

    private fun isWebLink(value: String): Boolean {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        return uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 60_000
                val input = BufferedInputStream(client.getInputStream())
                val output = client.getOutputStream()

                val requestLine = readAsciiLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val rawPath = parts[1].substringBefore('?')

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readAsciiLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        headers[key] = value
                    }
                }

                when {
                    method == "GET" && rawPath == "/api/transfer-info" -> {
                        if (receivingEnabled) {
                            sendTextResponse(
                                output,
                                200,
                                "OK",
                                "application/json; charset=utf-8",
                                gson.toJson(mapOf("token" to currentToken, "deviceName" to currentDeviceName)),
                            )
                        } else {
                            sendTextResponse(output, 403, "Forbidden", "application/json; charset=utf-8", "{\"error\":\"Receiving is disabled\"}")
                        }
                    }
                    method == "GET" && (rawPath == "/" || rawPath == "/manifest.json") -> {
                        handleGetDownload(rawPath, output)
                    }
                    method == "GET" && rawPath.startsWith("/d/") -> {
                        if (isCurrentTokenRoute(rawPath, "/d/")) {
                            handleGetDownload(rawPath, output)
                        } else {
                            sendTextResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "This share link has expired.")
                        }
                    }
                    method == "GET" && rawPath.startsWith("/r/") -> {
                        if (isCurrentTokenRoute(rawPath, "/r/")) {
                            handleGetReceivePage(rawPath, output)
                        } else {
                            sendTextResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "This receive link has expired.")
                        }
                    }
                    method == "POST" && rawPath.startsWith("/r/") -> {
                        if (isCurrentTokenRoute(rawPath, "/r/")) {
                            handlePostUpload(headers, input, output)
                        } else {
                            sendTextResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "This receive link has expired.")
                        }
                    }
                    method == "POST" && rawPath == "/upload" -> {
                        handlePostUpload(headers, input, output)
                    }
                    method == "POST" && rawPath == "/push" -> {
                        handlePostPush(headers, input, output)
                    }
                    else -> {
                        sendTextResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Not found")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Client error: ${e.message}")
            }
        }
    }

    private fun isCurrentTokenRoute(path: String, prefix: String): Boolean {
        val routeToken = path.removePrefix(prefix).substringBefore('/')
        return routeToken.isNotBlank() && routeToken == currentToken
    }

    private fun handleGetDownload(path: String, output: OutputStream) {
        val files = currentFiles
        if (path.endsWith("/manifest.json")) {
            val payload = buildTransferPayload()
            if (payload == null) {
                sendTextResponse(output, 404, "Not Found", "application/json", "{\"error\":\"No files selected\"}")
            } else {
                sendTextResponse(output, 200, "OK", "application/json; charset=utf-8", gson.toJson(payload))
            }
            return
        }

        val fileMarker = "/file/"
        val markerIdx = path.indexOf(fileMarker)
        if (markerIdx >= 0) {
            val idxStr = path.substring(markerIdx + fileMarker.length).substringBefore('/')
            val index = idxStr.toIntOrNull()
            val item = if (index != null) files.getOrNull(index) else null
            val ctx = appContext
            if (item == null || ctx == null) {
                sendTextResponse(output, 404, "Not Found", "text/plain", "File not found")
                return
            }
            streamSharedFile(ctx, item, output)
            return
        }

        // Serve clean Essential Share download HTML page
        val html = buildDownloadHtml(files, currentLinks)
        sendTextResponse(output, 200, "OK", "text/html; charset=utf-8", html)
    }

    private fun streamSharedFile(context: Context, item: SharedFileItem, output: OutputStream) {
        try {
            val uri = Uri.parse(item.uriString)
            val encodedName = URLEncoder.encode(item.name, "UTF-8").replace("+", "%20")
            val headerName = item.name.replace("\"", "_").replace("\r", "_").replace("\n", "_")
            val safeMimeType = item.mimeType
                .takeIf { it.matches(Regex("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")) }
                ?: "application/octet-stream"
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: $safeMimeType\r\n")
                if (item.sizeBytes > 0L) {
                    append("Content-Length: ${item.sizeBytes}\r\n")
                }
                append("Content-Disposition: attachment; filename=\"$headerName\"; filename*=UTF-8''$encodedName\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(Charsets.UTF_8))

            context.contentResolver.openInputStream(uri)?.use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
            _sentFilesEvents.tryEmit(item)
        } catch (e: Exception) {
            Log.e(TAG, "Error streaming file ${item.name}", e)
        }
    }

    private fun handleGetReceivePage(path: String, output: OutputStream) {
        if (!receivingEnabled) {
            sendTextResponse(output, 403, "Forbidden", "text/plain", "Receiving is disabled on this device.")
            return
        }
        val html = buildReceiveUploadHtml()
        sendTextResponse(output, 200, "OK", "text/html; charset=utf-8", html)
    }

    private fun handlePostUpload(
        headers: Map<String, String>,
        input: BufferedInputStream,
        output: OutputStream,
    ) {
        val ctx = appContext
        if (ctx == null || !receivingEnabled) {
            sendTextResponse(output, 403, "Forbidden", "text/plain", "Receiving disabled")
            return
        }

        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength <= 0L) {
            sendTextResponse(output, 411, "Length Required", "text/plain; charset=utf-8", "The browser did not provide the upload size.")
            return
        }
        if (contentLength > ctx.cacheDir.usableSpace / 2L) {
            sendTextResponse(output, 507, "Insufficient Storage", "text/plain; charset=utf-8", "Not enough temporary storage for this upload.")
            return
        }

        val contentType = headers["content-type"] ?: ""
        val senderName = headers["x-sender-name"]?.let {
            try {
                URLDecoder.decode(it, "UTF-8")
            } catch (_: Exception) {
                it
            }
        }?.ifBlank { null } ?: "Nearby Device"

        val receivedLinks = headers["x-essential-share-links"]?.let { encoded ->
            runCatching {
                val json = Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP).toString(Charsets.UTF_8)
                gson.fromJson(json, Array<String>::class.java).orEmpty().filter(::isWebLink).take(100)
            }.getOrDefault(emptyList())
        }.orEmpty()
        val savedEntries = mutableListOf<ReceivedFileEntry>()

        if (contentType.contains("multipart/form-data", ignoreCase = true)) {
            val boundary = extractBoundary(contentType)
            if (boundary == null) {
                sendTextResponse(output, 400, "Bad Request", "text/plain", "Missing boundary")
                return
            }
            val parsedFiles = try {
                parseMultipartToTempFiles(ctx, input, boundary, contentLength)
            } catch (error: Exception) {
                Log.w(TAG, "Could not parse uploaded files", error)
                sendTextResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "The uploaded form data was incomplete.")
                return
            }
            for ((fileName, mimeType, tempFile) in parsedFiles) {
                try {
                    val size = tempFile.length()
                    val savedUri = FileInputStream(tempFile).use { fis ->
                        FileShareUtils.saveStreamToDownloads(ctx, fileName, mimeType, fis)
                    }
                    if (savedUri != null) {
                        savedEntries.add(
                            ReceivedFileEntry(
                                name = fileName,
                                sizeBytes = size,
                                mimeType = mimeType,
                                savedUriString = savedUri.toString(),
                            )
                        )
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Could not save uploaded file $fileName", error)
                } finally {
                    tempFile.delete()
                }
            }
        } else {
            val rawName = headers["x-file-name"]?.let {
                try {
                    URLDecoder.decode(it, "UTF-8")
                } catch (_: Exception) {
                    it
                }
            } ?: "received_${System.currentTimeMillis()}"
            val mimeType = contentType.substringBefore(';').ifBlank { FileShareUtils.guessMimeType(rawName) }
            val tempFile = File.createTempFile("es_recv_", ".tmp", ctx.cacheDir)
            try {
                FileOutputStream(tempFile).use { fos ->
                    copyBounded(input, fos, contentLength)
                }
                val savedUri = FileInputStream(tempFile).use { fis ->
                    FileShareUtils.saveStreamToDownloads(ctx, rawName, mimeType, fis)
                }
                if (savedUri != null) {
                    savedEntries.add(
                        ReceivedFileEntry(
                            name = rawName,
                            sizeBytes = tempFile.length(),
                            mimeType = mimeType,
                            savedUriString = savedUri.toString(),
                        )
                    )
                }
            } finally {
                tempFile.delete()
            }
        }

        if (savedEntries.isNotEmpty() || receivedLinks.isNotEmpty()) {
            val bundle = ReceivedTransferBundle(
                transferId = UUID.randomUUID().toString(),
                senderName = senderName,
                files = savedEntries,
                links = receivedLinks,
                isAlreadySaved = savedEntries.isNotEmpty(),
            )
            publishReceivedTransfer(bundle)
            sendTextResponse(
                output,
                200,
                "OK",
                "application/json; charset=utf-8",
                "{\"ok\":true,\"count\":${savedEntries.size}}",
            )
        } else {
            sendTextResponse(output, 400, "Bad Request", "text/plain", "No files saved")
        }
    }

    private fun handlePostPush(
        headers: Map<String, String>,
        input: BufferedInputStream,
        output: OutputStream,
    ) {
        if (!receivingEnabled) {
            sendTextResponse(output, 403, "Forbidden", "text/plain", "Receiving disabled")
            return
        }
        val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L
        if (contentLength <= 0 || contentLength > 1024 * 1024) {
            sendTextResponse(output, 400, "Bad Request", "text/plain", "Invalid payload")
            return
        }
        val bodyBytes = ByteArrayOutputStream()
        copyBounded(input, bodyBytes, contentLength)
        val json = bodyBytes.toString("UTF-8")
        val payload = try {
            gson.fromJson(json, NfcTransferPayload::class.java)
        } catch (_: Exception) {
            null
        }
        if (payload == null || (payload.files.isEmpty() && payload.links.orEmpty().none(::isWebLink))) {
            sendTextResponse(output, 400, "Bad Request", "text/plain", "Malformed transfer payload")
            return
        }
        val bundle = payloadToBundle(payload)
        publishReceivedTransfer(bundle)
        sendTextResponse(output, 200, "OK", "application/json", "{\"ok\":true}")
    }

    private fun publishReceivedTransfer(bundle: ReceivedTransferBundle) {
        val context = appContext
        if (context != null) savePendingReceivedTransfer(context, bundle)
        _receivedTransfers.tryEmit(bundle)
        com.sameerasw.medrop.services.island.EssentialShareIslandBridge.notifyIncomingTransfer(bundle)
        if (context != null && !BackgroundReceiveService.isUiVisible()) {
            BackgroundReceiveService.notifyIncomingTransfer(context, bundle)
        }
    }

    fun pendingReceivedTransfers(context: Context): List<ReceivedTransferBundle> =
        context.getSharedPreferences(PENDING_RECEIVED_PREFS, Context.MODE_PRIVATE)
            .all
            .filterKeys { it.startsWith(PENDING_TRANSFER_PREFIX) }
            .values
            .mapNotNull { json ->
                runCatching { gson.fromJson(json as? String, ReceivedTransferBundle::class.java) }.getOrNull()
            }
            .sortedBy { it.timestamp }

    fun acknowledgeReceivedTransfer(context: Context, transferId: String) {
        context.getSharedPreferences(PENDING_RECEIVED_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(PENDING_TRANSFER_PREFIX + transferId)
            .apply()
    }

    private fun savePendingReceivedTransfer(context: Context, bundle: ReceivedTransferBundle) {
        context.getSharedPreferences(PENDING_RECEIVED_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(PENDING_TRANSFER_PREFIX + bundle.transferId, gson.toJson(bundle))
            .apply()
    }

    fun payloadToBundle(payload: NfcTransferPayload): ReceivedTransferBundle {
        val cleanBase = payload.baseUrl.trimEnd('/')
        return ReceivedTransferBundle(
            transferId = payload.transferId,
            senderName = payload.senderName,
            downloadBaseUrl = cleanBase,
            files = payload.files.map { f ->
                ReceivedFileEntry(
                    name = f.name,
                    sizeBytes = f.sizeBytes,
                    mimeType = f.mimeType,
                    downloadUrl = "$cleanBase/d/${payload.transferId}/file/${f.index}",
                )
            },
            links = payload.links.orEmpty().filter(::isWebLink).distinct().take(100),
            isAlreadySaved = false,
        )
    }

    suspend fun fetchBundleFromUrl(url: String, baseUrlOverride: String? = null): ReceivedTransferBundle? = withContext(Dispatchers.IO) {
        try {
            val manifestUrl = if (url.endsWith("/manifest.json")) url else "${url.trimEnd('/')}/manifest.json"
            val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                val json = conn.inputStream.bufferedReader().use { it.readText() }
                val payload = gson.fromJson(json, NfcTransferPayload::class.java)
                if (payload != null && (payload.files.isNotEmpty() || payload.links.orEmpty().any(::isWebLink))) {
                    val directPayload = if (baseUrlOverride.isNullOrBlank()) payload else payload.copy(baseUrl = baseUrlOverride)
                    return@withContext payloadToBundle(directPayload)
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching manifest from $url: ${e.message}")
            null
        }
    }

    suspend fun downloadBundleToDevice(
        context: Context,
        bundle: ReceivedTransferBundle,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): ReceivedTransferBundle = withContext(Dispatchers.IO) {
        val updatedEntries = mutableListOf<ReceivedFileEntry>()
        val total = bundle.files.size
        bundle.files.forEachIndexed { index, entry ->
            if (!entry.savedUriString.isNullOrBlank()) {
                updatedEntries.add(entry)
                onProgress(index + 1, total)
                return@forEachIndexed
            }
            val sourceUri = entry.sourceUriString
            if (!sourceUri.isNullOrBlank()) {
                try {
                    val savedUri = context.contentResolver.openInputStream(Uri.parse(sourceUri))?.use { stream ->
                        FileShareUtils.saveStreamToDownloads(
                            context = context,
                            fileName = entry.name,
                            mimeType = entry.mimeType,
                            inputStream = stream,
                        )
                    }
                    updatedEntries.add(entry.copy(savedUriString = savedUri?.toString()))
                } catch (error: Exception) {
                    Log.e(TAG, "Could not save local Bluetooth file ${entry.name}", error)
                    updatedEntries.add(entry)
                }
                onProgress(index + 1, total)
                return@forEachIndexed
            }

            val urlStr = entry.downloadUrl
            if (urlStr.isNullOrBlank()) {
                updatedEntries.add(entry)
                return@forEachIndexed
            }
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 30000
                    requestMethod = "GET"
                }
                if (conn.responseCode in 200..299) {
                    val savedUri = conn.inputStream.use { stream ->
                        FileShareUtils.saveStreamToDownloads(
                            context = context,
                            fileName = entry.name,
                            mimeType = entry.mimeType,
                            inputStream = stream,
                        )
                    }
                    updatedEntries.add(entry.copy(savedUriString = savedUri?.toString()))
                } else {
                    updatedEntries.add(entry)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Download error for ${entry.name}", e)
                updatedEntries.add(entry)
            }
            onProgress(index + 1, total)
        }
        bundle.copy(
            files = updatedEntries,
            isAlreadySaved = updatedEntries.any { !it.savedUriString.isNullOrBlank() },
        )
    }

    suspend fun sendFilesOverWifiDirect(
        context: Context,
        peerHost: String,
        peerPort: Int,
        senderName: String,
        files: List<SharedFileItem>,
        links: List<String> = emptyList(),
    ): Boolean = withContext(Dispatchers.IO) {
        if ((files.isEmpty() && links.isEmpty()) || peerPort !in 1..65535) return@withContext false
        val safeLinks = links.filter(::isWebLink).distinct().take(100)
        if (files.isEmpty()) {
            if (safeLinks.isEmpty()) return@withContext false
            return@withContext pushBundleToPeer(
                peerHost,
                peerPort,
                NfcTransferPayload(
                    transferId = UUID.randomUUID().toString(),
                    senderName = senderName,
                    baseUrl = "http://$peerHost:$peerPort",
                    files = emptyList(),
                    links = safeLinks,
                ),
            )
        }
        var infoConnection: HttpURLConnection? = null
        var uploadConnection: HttpURLConnection? = null
        try {
            infoConnection = (URL("http://$peerHost:$peerPort/api/transfer-info").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                requestMethod = "GET"
            }
            if (infoConnection.responseCode !in 200..299) return@withContext false
            val info = gson.fromJson(infoConnection.inputStream.bufferedReader().use { it.readText() }, com.google.gson.JsonObject::class.java)
            val token = info?.get("token")?.asString?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
                ?: return@withContext false

            val boundary = "EssentialShare-${UUID.randomUUID()}"
            val partHeaders = files.map { file ->
                val safeName = file.name.replace("\r", "_").replace("\n", "_").replace("\"", "_")
                val safeMime = file.mimeType
                    .takeIf { it.matches(Regex("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+")) }
                    ?: "application/octet-stream"
                "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n" +
                    "Content-Type: $safeMime\r\n\r\n"
            }
            val closing = "--$boundary--\r\n"
            val contentLength = files.indices.sumOf { index ->
                partHeaders[index].toByteArray(Charsets.UTF_8).size.toLong() +
                    files[index].sizeBytes.coerceAtLeast(0L) + 2L
            } + closing.toByteArray(Charsets.UTF_8).size
            if (files.any { it.sizeBytes < 0L }) return@withContext false

            uploadConnection = (URL("http://$peerHost:$peerPort/r/$token/upload").openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 120_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                setRequestProperty("X-Sender-Name", URLEncoder.encode(senderName, "UTF-8"))
                if (safeLinks.isNotEmpty()) {
                    val encodedLinks = Base64.encodeToString(
                        gson.toJson(safeLinks).toByteArray(Charsets.UTF_8),
                        Base64.URL_SAFE or Base64.NO_WRAP,
                    )
                    setRequestProperty("X-Essential-Share-Links", encodedLinks)
                }
                setFixedLengthStreamingMode(contentLength)
            }
            DataOutputStream(uploadConnection.outputStream.buffered()).use { output ->
                files.forEachIndexed { index, file ->
                    output.write(partHeaders[index].toByteArray(Charsets.UTF_8))
                    val uri = Uri.parse(file.uriString)
                    val copied = context.contentResolver.openInputStream(uri)?.use { source ->
                        val buffer = ByteArray(64 * 1024)
                        var remaining = file.sizeBytes
                        var total = 0L
                        while (remaining > 0L) {
                            val count = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            remaining -= count
                            total += count
                        }
                        if (remaining != 0L) throw java.io.IOException("File ended before its reported size: ${file.name}")
                        total
                    } ?: throw java.io.IOException("Could not open shared file: ${file.name}")
                    if (copied != file.sizeBytes) throw java.io.IOException("File size changed during transfer: ${file.name}")
                    output.write(byteArrayOf(13, 10))
                }
                output.write(closing.toByteArray(Charsets.UTF_8))
                output.flush()
            }
            uploadConnection.responseCode in 200..299
        } catch (error: Exception) {
            Log.w(TAG, "Wi-Fi Direct file transfer to $peerHost failed", error)
            false
        } finally {
            infoConnection?.disconnect()
            uploadConnection?.disconnect()
        }
    }

    suspend fun pushBundleToPeer(peerHost: String, peerPort: Int, payload: NfcTransferPayload): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL("http://$peerHost:$peerPort/push").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 8000
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                val bytes = gson.toJson(payload).toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(bytes) }
                conn.responseCode in 200..299
            } catch (e: Exception) {
                Log.w(TAG, "Push to peer failed: ${e.message}")
                false
            }
        }

    private data class TempUploadedFile(
        val fileName: String,
        val mimeType: String,
        val file: File,
    )

    private fun parseMultipartToTempFiles(
        context: Context,
        input: BufferedInputStream,
        boundary: String,
        contentLength: Long,
    ): List<TempUploadedFile> {
        val rawBodyFile = File.createTempFile("es_body_", ".bin", context.cacheDir)
        val result = mutableListOf<TempUploadedFile>()
        var parsedSuccessfully = false
        try {
            FileOutputStream(rawBodyFile).buffered().use { output ->
                if (contentLength > 0) {
                    copyBounded(input, output, contentLength)
                } else {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }

            val boundaryBytes = "--$boundary".toByteArray(Charsets.ISO_8859_1)
            val positions = findBoundaryIndices(rawBodyFile, boundaryBytes)
            RandomAccessFile(rawBodyFile, "r").use { body ->
                for (i in 0 until positions.size - 1) {
                    var partStart = positions[i] + boundaryBytes.size
                    if (partStart + 1 < body.length()) {
                        body.seek(partStart)
                        val first = body.read()
                        val second = body.read()
                        when {
                            first == 13 && second == 10 -> partStart += 2
                            first == 10 -> partStart += 1
                        }
                    }

                    var partEnd = positions[i + 1]
                    if (partEnd >= 2) {
                        body.seek(partEnd - 2)
                        if (body.read() == 13 && body.read() == 10) {
                            partEnd -= 2
                        } else if (partEnd >= 1) {
                            body.seek(partEnd - 1)
                            if (body.read() == 10) partEnd -= 1
                        }
                    }

                    if (partStart >= partEnd) continue
                    val headerLength = minOf(MAX_MULTIPART_HEADER_BYTES.toLong(), partEnd - partStart).toInt()
                    val headerBytes = ByteArray(headerLength)
                    body.seek(partStart)
                    body.readFully(headerBytes)
                    val headerSeparator = indexOfBytes(
                        headerBytes,
                        byteArrayOf(13, 10, 13, 10),
                        0,
                        headerBytes.size,
                    )
                    if (headerSeparator < 0) continue

                    val headerText = String(headerBytes, 0, headerSeparator, Charsets.UTF_8)
                    val fileName = Regex("filename=\"([^\"]+)\"")
                        .find(headerText)
                        ?.groupValues
                        ?.getOrNull(1)
                        ?.takeIf { it.isNotBlank() }
                        ?: continue
                    val mimeLine = headerText.lines().firstOrNull { it.startsWith("Content-Type:", ignoreCase = true) }
                    val mimeType = mimeLine?.substringAfter(':')?.trim()?.ifBlank { null }
                        ?: FileShareUtils.guessMimeType(fileName)
                    val dataStart = partStart + headerSeparator + 4
                    if (dataStart > partEnd) continue

                    val partFile = File.createTempFile("es_part_", ".tmp", context.cacheDir)
                    try {
                        copyFileRange(rawBodyFile, dataStart, partEnd - dataStart, partFile)
                        result.add(TempUploadedFile(fileName, mimeType, partFile))
                    } catch (error: Exception) {
                        partFile.delete()
                        throw error
                    }
                }
            }
            parsedSuccessfully = true
            return result
        } finally {
            rawBodyFile.delete()
            if (!parsedSuccessfully) {
                result.forEach { it.file.delete() }
            }
        }
    }

    private const val MAX_MULTIPART_HEADER_BYTES = 16 * 1024

    private fun findBoundaryIndices(file: File, pattern: ByteArray): List<Long> {
        val prefix = IntArray(pattern.size)
        var matched = 0
        for (i in 1 until pattern.size) {
            while (matched > 0 && pattern[i] != pattern[matched]) {
                matched = prefix[matched - 1]
            }
            if (pattern[i] == pattern[matched]) matched++
            prefix[i] = matched
        }

        val positions = mutableListOf<Long>()
        val buffer = ByteArray(64 * 1024)
        var matchedBytes = 0
        var position = 0L
        RandomAccessFile(file, "r").use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                for (i in 0 until count) {
                    val byte = buffer[i]
                    while (matchedBytes > 0 && byte != pattern[matchedBytes]) {
                        matchedBytes = prefix[matchedBytes - 1]
                    }
                    if (byte == pattern[matchedBytes]) matchedBytes++
                    if (matchedBytes == pattern.size) {
                        positions.add(position + i - pattern.size + 1)
                        matchedBytes = prefix[matchedBytes - 1]
                    }
                }
                position += count
            }
        }
        return positions
    }

    private fun copyFileRange(source: File, start: Long, length: Long, destination: File) {
        RandomAccessFile(source, "r").use { input ->
            input.seek(start)
            FileOutputStream(destination).buffered().use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0L) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (count < 0) throw java.io.EOFException("Unexpected end of multipart body")
                    output.write(buffer, 0, count)
                    remaining -= count
                }
            }
        }
    }
    private fun indexOfBytes(data: ByteArray, pattern: ByteArray, start: Int, end: Int): Int {
        val limit = minOf(end, data.size) - pattern.size
        var i = start
        while (i <= limit) {
            var matched = true
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
            i++
        }
        return -1
    }

    private fun extractBoundary(contentType: String): String? {
        val parts = contentType.split(";")
        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.startsWith("boundary=", ignoreCase = true)) {
                return trimmed.substringAfter("=").trim().removeSurrounding("\"")
            }
        }
        return null
    }

    private fun copyBounded(input: InputStream, output: OutputStream, length: Long) {
        if (length <= 0L) return
        val buf = ByteArray(32 * 1024)
        var remaining = length
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val read = input.read(buf, 0, toRead)
            if (read <= 0) break
            output.write(buf, 0, read)
            remaining -= read
        }
        output.flush()
    }

    private fun readAsciiLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return baos.toString("UTF-8")
    }

    private fun sendTextResponse(
        output: OutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun buildDownloadHtml(files: List<SharedFileItem>, links: List<String>): String {
        val safeDeviceName = escapeHtml(currentDeviceName)
        val totalSize = escapeHtml(FileShareUtils.formatFileSize(files.sumOf { it.sizeBytes }))
        val fileCount = files.size
        val itemCount = fileCount + links.size
        val countLabel = if (itemCount == 1) "1 item" else "$itemCount items"
        val totalSummary = if (fileCount > 0) {
            "<span class=\"pill\">$totalSize files</span>"
        } else {
            "<span class=\"pill\">Links open directly</span>"
        }
        val heroHeading = if (files.isEmpty() && links.isNotEmpty()) "Links ready for you" else "Download shared files"
        val linkRows = links.filter(::isWebLink).map { link ->
            val safeLink = escapeHtml(link)
            val host = escapeHtml(Uri.parse(link).host.orEmpty())
            """
            <article class="file-card">
              <div class="file-type" aria-hidden="true">URL</div>
              <div class="file-info">
                <h2 class="file-name" title="$safeLink">$host</h2>
                <p class="file-size">$safeLink</p>
              </div>
              <a class="download-button" href="$safeLink" target="_blank" rel="noopener noreferrer">
                <span aria-hidden="true">↗</span><span>Open link</span>
              </a>
            </article>
            """.trimIndent()
        }.joinToString("\n")
        val linkSection = if (linkRows.isNotEmpty()) {
            """
            <section aria-label="Shared links">
              <div class="section-heading"><h2>Shared links</h2><span>Open a link shared by the sender</span></div>
              <div class="file-list">$linkRows</div>
            </section>
            """.trimIndent()
        } else {
            ""
        }
        val rows = if (files.isEmpty() && links.isEmpty()) {
            """
            <section class="empty-state" aria-live="polite">
              <div class="empty-icon" aria-hidden="true">↓</div>
              <h2>Nothing is ready yet</h2>
              <p>Ask the sender to add files or links and try again.</p>
            </section>
            """.trimIndent()
        } else {
            files.mapIndexed { index, file ->
                val safeName = escapeHtml(file.name)
                val safeSize = escapeHtml(FileShareUtils.formatFileSize(file.sizeBytes))
                val typeLabel = escapeHtml(file.name.substringAfterLast('.', "FILE").take(5).uppercase())
                """
                <article class="file-card">
                  <div class="file-type" aria-hidden="true">$typeLabel</div>
                  <div class="file-info">
                    <h2 class="file-name" title="$safeName">$safeName</h2>
                    <p class="file-size">$safeSize</p>
                  </div>
                  <a class="download-button" href="/d/$currentToken/file/$index" download="$safeName" aria-label="Download $safeName">
                    <span aria-hidden="true">↓</span><span>Download</span>
                  </a>
                </article>
                """.trimIndent()
            }.joinToString("\n")
        }
        val filesSection = if (files.isNotEmpty()) {
            """
            <section aria-label="Shared files">
              <div class="section-heading"><h2>Your files</h2><span>Choose a file to download</span></div>
              <div class="file-list">$rows</div>
            </section>
            """.trimIndent()
        } else {
            ""
        }

        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"/>
              <meta name="theme-color" content="#11131b"/>
              <title>Files from $safeDeviceName · Essential Share</title>
              <style>
                :root{color-scheme:dark light;--bg:#11131b;--panel:#1b1e29;--panel-strong:#222635;--text:#f4f5fb;--muted:#a9aec0;--accent:#b9c5ff;--accent-ink:#18224d;--stroke:rgba(255,255,255,.09);--shadow:0 18px 50px rgba(0,0,0,.2)}
                *{box-sizing:border-box}
                body{min-height:100vh;margin:0;padding:clamp(20px,5vw,56px) 18px 32px;background:radial-gradient(ellipse at 50% -20%,#343b5b 0,transparent 58%),var(--bg);color:var(--text);font:16px/1.5 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
                .page{width:min(100%,760px);margin:0 auto}
                .brand{display:flex;align-items:center;gap:12px;margin:0 0 clamp(36px,8vw,72px)}
                .brand-mark{display:grid;place-items:center;width:44px;height:44px;border-radius:15px;background:var(--accent);color:var(--accent-ink);font-weight:850;letter-spacing:-.08em}
                .brand-name{font-weight:750;letter-spacing:-.02em}
                .brand-caption{color:var(--muted);font-size:13px}
                .hero{margin-bottom:28px}
                .eyebrow{margin:0 0 10px;color:var(--accent);font-size:13px;font-weight:750;letter-spacing:.1em;text-transform:uppercase}
                h1{max-width:620px;margin:0;font-size:clamp(32px,7vw,54px);line-height:1.04;letter-spacing:-.055em}
                .intro{margin:14px 0 0;color:var(--muted);font-size:17px}
                .sender{color:var(--text);font-weight:650}
                .summary{display:flex;flex-wrap:wrap;gap:8px;margin-top:22px}
                .pill{padding:7px 12px;border:1px solid var(--stroke);border-radius:999px;background:rgba(255,255,255,.04);color:var(--muted);font-size:13px}
                .section-heading{display:flex;align-items:baseline;justify-content:space-between;gap:12px;margin:34px 2px 12px}
                .section-heading h2{margin:0;font-size:16px;letter-spacing:.01em}
                .section-heading span{color:var(--muted);font-size:13px}
                .file-list{display:grid;gap:10px}
                .file-card{display:flex;align-items:center;gap:14px;min-width:0;padding:14px;border:1px solid var(--stroke);border-radius:20px;background:linear-gradient(145deg,rgba(255,255,255,.055),transparent 65%),var(--panel);box-shadow:var(--shadow)}
                .file-type{display:grid;place-items:center;flex:0 0 48px;height:48px;border-radius:16px;background:var(--panel-strong);color:var(--accent);font-size:10px;font-weight:800;letter-spacing:.04em}
                .file-info{flex:1;min-width:0}
                .file-name{overflow:hidden;margin:0;font-size:15px;font-weight:680;text-overflow:ellipsis;white-space:nowrap}
                .file-size{margin:4px 0 0;color:var(--muted);font-size:13px;overflow-wrap:anywhere}
                .download-button{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-height:44px;padding:0 16px;border-radius:999px;background:var(--accent);color:var(--accent-ink);font-size:14px;font-weight:750;text-decoration:none;white-space:nowrap;transition:transform .15s ease,filter .15s ease}
                .download-button:hover{filter:brightness(1.07);transform:translateY(-1px)}
                .download-button:focus-visible{outline:3px solid white;outline-offset:3px}
                .empty-state{padding:36px 22px;border:1px dashed var(--stroke);border-radius:24px;background:var(--panel);text-align:center}
                .empty-icon{display:grid;place-items:center;width:54px;height:54px;margin:0 auto 16px;border-radius:18px;background:var(--panel-strong);color:var(--accent);font-size:30px}
                .empty-state h2{margin:0;font-size:19px}
                .empty-state p{margin:8px 0 0;color:var(--muted)}
                footer{margin:30px 2px 0;color:var(--muted);font-size:12px}
                @media(prefers-color-scheme:light){:root{--bg:#f4f5fa;--panel:#fff;--panel-strong:#eef0fa;--text:#202333;--muted:#626a7d;--accent:#4559b8;--accent-ink:#fff;--stroke:rgba(20,25,48,.1);--shadow:0 12px 32px rgba(31,39,75,.08)}body{background:radial-gradient(ellipse at 50% -20%,#e0e5ff 0,transparent 58%),var(--bg)}.file-card{background:var(--panel)}}
                @media(max-width:520px){body{padding:22px 14px 26px}.brand{margin-bottom:44px}.file-card{gap:10px;padding:11px;border-radius:17px}.file-type{flex-basis:42px;height:42px;border-radius:13px}.download-button{gap:6px;min-height:42px;padding:0 12px;font-size:13px}.download-button span:first-child{font-size:18px}}
                @media(prefers-reduced-motion:reduce){*,*::before,*::after{scroll-behavior:auto!important;transition:none!important}}
              </style>
            </head>
            <body>
              <main class="page">
                <header class="brand">
                  <div class="brand-mark" aria-hidden="true">ES</div>
                  <div><div class="brand-name">Essential Share</div><div class="brand-caption">Private local transfer</div></div>
                </header>
                <section class="hero">
                  <p class="eyebrow">Files ready for you</p>
                  <h1>$heroHeading</h1>
                  <p class="intro">Shared from <span class="sender">$safeDeviceName</span></p>
                  <div class="summary"><span class="pill">$countLabel</span>$totalSummary</div>
                </section>
                $filesSection
                $linkSection
                <footer>Stay on the same local network while downloading. This link is managed by the sender’s device.</footer>
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun buildReceiveUploadHtml(): String {
        val safeDeviceName = escapeHtml(currentDeviceName)
        return """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover"/>
              <meta name="theme-color" content="#11131b"/>
              <title>Send files to $safeDeviceName · Essential Share</title>
              <style>
                :root{color-scheme:dark light;--bg:#11131b;--panel:#1b1e29;--panel-strong:#242838;--text:#f4f5fb;--muted:#a9aec0;--accent:#b9c5ff;--accent-ink:#18224d;--stroke:rgba(255,255,255,.1);--danger:#ffb4ab;--success:#a8e6c1;--shadow:0 18px 50px rgba(0,0,0,.2)}
                *{box-sizing:border-box}
                body{min-height:100vh;margin:0;padding:clamp(20px,5vw,56px) 18px 32px;background:radial-gradient(ellipse at 50% -20%,#343b5b 0,transparent 58%),var(--bg);color:var(--text);font:16px/1.5 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}
                button,input{font:inherit}
                .page{width:min(100%,760px);margin:0 auto}
                .brand{display:flex;align-items:center;gap:12px;margin:0 0 clamp(36px,8vw,72px)}
                .brand-mark{display:grid;place-items:center;width:44px;height:44px;border-radius:15px;background:var(--accent);color:var(--accent-ink);font-weight:850;letter-spacing:-.08em}
                .brand-name{font-weight:750;letter-spacing:-.02em}
                .brand-caption{color:var(--muted);font-size:13px}
                .hero{margin-bottom:26px}
                .eyebrow{margin:0 0 10px;color:var(--accent);font-size:13px;font-weight:750;letter-spacing:.1em;text-transform:uppercase}
                h1{max-width:640px;margin:0;font-size:clamp(32px,7vw,54px);line-height:1.04;letter-spacing:-.055em}
                .intro{margin:14px 0 0;color:var(--muted);font-size:17px}
                .device{color:var(--text);font-weight:650}
                .panel{padding:clamp(16px,4vw,26px);border:1px solid var(--stroke);border-radius:26px;background:linear-gradient(145deg,rgba(255,255,255,.055),transparent 65%),var(--panel);box-shadow:var(--shadow)}
                .dropzone{display:flex;width:100%;min-height:170px;align-items:center;justify-content:center;gap:15px;padding:24px;border:1px dashed rgba(185,197,255,.5);border-radius:22px;background:rgba(185,197,255,.055);color:var(--text);text-align:left;cursor:pointer;transition:background .15s ease,border-color .15s ease}
                .dropzone:hover,.dropzone.dragging{border-color:var(--accent);background:rgba(185,197,255,.12)}
                .dropzone:focus-visible,.button:focus-visible,.remove:focus-visible{outline:3px solid white;outline-offset:3px}
                .drop-icon{display:grid;place-items:center;flex:0 0 52px;height:52px;border-radius:17px;background:var(--panel-strong);color:var(--accent);font-size:29px}
                .drop-title{display:block;font-weight:750}
                .drop-help{display:block;margin-top:4px;color:var(--muted);font-size:13px}
                .file-input{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;clip-path:inset(50%)}
                .section-title{display:flex;justify-content:space-between;gap:12px;margin:24px 2px 10px;color:var(--muted);font-size:13px}
                .file-list{display:grid;gap:8px}
                .file-row{display:flex;align-items:center;gap:12px;min-width:0;padding:11px 12px;border:1px solid var(--stroke);border-radius:16px;background:rgba(255,255,255,.035)}
                .file-symbol{display:grid;place-items:center;flex:0 0 38px;height:38px;border-radius:12px;background:var(--panel-strong);color:var(--accent);font-size:10px;font-weight:800}
                .file-meta{flex:1;min-width:0}
                .file-name{overflow:hidden;margin:0;font-size:14px;font-weight:650;text-overflow:ellipsis;white-space:nowrap}
                .file-size{margin:2px 0 0;color:var(--muted);font-size:12px}
                .remove{width:38px;height:38px;border:0;border-radius:12px;background:transparent;color:var(--muted);font-size:20px;cursor:pointer}
                .remove:hover{background:rgba(255,255,255,.08);color:var(--text)}
                .sender-field{display:grid;gap:7px;margin-top:22px}
                .sender-field label{font-size:13px;font-weight:650}
                .sender-field input{width:100%;min-height:48px;padding:0 14px;border:1px solid var(--stroke);border-radius:14px;background:var(--bg);color:var(--text)}
                .sender-field input:focus{border-color:var(--accent);outline:2px solid rgba(185,197,255,.22)}
                .actions{display:flex;gap:10px;margin-top:20px}
                .button{display:inline-flex;min-height:48px;align-items:center;justify-content:center;gap:9px;padding:0 20px;border:0;border-radius:999px;font-weight:750;cursor:pointer}
                .button-primary{flex:1;background:var(--accent);color:var(--accent-ink)}
                .button-primary:hover:not(:disabled){filter:brightness(1.07)}
                .button-secondary{background:var(--panel-strong);color:var(--text)}
                .button:disabled{opacity:.45;cursor:not-allowed}
                .progress-wrap{margin-top:18px}
                .progress-label{display:flex;justify-content:space-between;gap:12px;margin-bottom:7px;color:var(--muted);font-size:13px}
                progress{display:block;width:100%;height:8px;overflow:hidden;border:0;border-radius:999px;background:var(--panel-strong);accent-color:var(--accent)}
                progress::-webkit-progress-bar{border-radius:999px;background:var(--panel-strong)}
                progress::-webkit-progress-value{border-radius:999px;background:var(--accent)}
                progress::-moz-progress-bar{border-radius:999px;background:var(--accent)}
                .status{min-height:24px;margin:12px 2px 0;color:var(--muted);font-size:14px}
                .status.success{color:var(--success)}.status.error{color:var(--danger)}
                footer{margin:22px 2px 0;color:var(--muted);font-size:12px}
                @media(prefers-color-scheme:light){:root{--bg:#f4f5fa;--panel:#fff;--panel-strong:#eef0fa;--text:#202333;--muted:#626a7d;--accent:#4559b8;--accent-ink:#fff;--stroke:rgba(20,25,48,.1);--danger:#a8211c;--success:#167344;--shadow:0 12px 32px rgba(31,39,75,.08)}body{background:radial-gradient(ellipse at 50% -20%,#e0e5ff 0,transparent 58%),var(--bg)}.dropzone{background:rgba(69,89,184,.035)}.file-row{background:#fff}}
                @media(max-width:520px){body{padding:22px 14px 26px}.brand{margin-bottom:44px}.dropzone{min-height:145px;padding:18px}.panel{border-radius:22px}.actions{flex-direction:column}.button-secondary{width:100%}}
                @media(prefers-reduced-motion:reduce){*,*::before,*::after{scroll-behavior:auto!important;transition:none!important}}
              </style>
            </head>
            <body>
              <main class="page">
                <header class="brand">
                  <div class="brand-mark" aria-hidden="true">ES</div>
                  <div><div class="brand-name">Essential Share</div><div class="brand-caption" data-i18n="brandCaption">Private local transfer</div></div>
                </header>
                <section class="hero">
                  <p class="eyebrow" data-i18n="eyebrow">Send to this device</p>
                  <h1><span data-i18n="headingPrefix">Share files with</span> <span class="device-name">$safeDeviceName</span></h1>
                  <p class="intro"><span id="intro-start" data-i18n="introStart">Choose files to save directly on</span> <span class="device-name">$safeDeviceName</span>.</p>
                </section>
                <form id="upload-form" class="panel">
                  <input id="file-input" class="file-input" type="file" multiple/>
                  <button id="dropzone" class="dropzone" type="button" aria-describedby="drop-help">
                    <span class="drop-icon" aria-hidden="true">＋</span>
                    <span><span class="drop-title" data-i18n="dropTitle">Choose files to send</span><span id="drop-help" class="drop-help" data-i18n="dropHelp">Tap to browse, or drag files here</span></span>
                  </button>
                  <div class="section-title"><span data-i18n="selectedFiles">Selected files</span><span id="file-summary">0 files · 0 B</span></div>
                  <div id="file-list" class="file-list" aria-live="polite"></div>
                  <div class="sender-field">
                    <label for="sender-name" data-i18n="senderLabel">Your name (optional)</label>
                    <input id="sender-name" type="text" maxlength="48" autocomplete="name" data-i18n-placeholder="senderPlaceholder" placeholder="Device name"/>
                  </div>
                  <div class="actions">
                    <button id="send-button" class="button button-primary" type="submit" disabled><span aria-hidden="true">↑</span><span data-i18n="sendButton">Send files</span></button>
                    <button id="cancel-button" class="button button-secondary" type="button" hidden data-i18n="cancelButton">Cancel</button>
                  </div>
                  <div id="progress-wrap" class="progress-wrap" hidden>
                    <div class="progress-label"><span id="progress-text" data-i18n="preparing">Preparing upload…</span><span id="progress-percent">0%</span></div>
                    <progress id="progress" max="100" value="0" aria-label="Upload progress"></progress>
                  </div>
                  <p id="status" class="status" role="status" aria-live="polite"></p>
                </form>
                <footer data-i18n="footer">Keep both devices on the same local network until the transfer finishes.</footer>
              </main>
              <script>
                const isSpanish = (navigator.language || "").toLowerCase().startsWith("es");
                const text = isSpanish ? {
                  brandCaption:"Transferencia local privada",eyebrow:"Enviar a este dispositivo",headingPrefix:"Comparte archivos con",introStart:"Selecciona los archivos que quieres guardar en",dropTitle:"Elige los archivos",dropHelp:"Toca para buscar o arrastra archivos aquí",selectedFiles:"Archivos seleccionados",senderLabel:"Tu nombre (opcional)",senderPlaceholder:"Nombre del dispositivo",sendButton:"Enviar archivos",cancelButton:"Cancelar",preparing:"Preparando envío…",footer:"Mantén ambos dispositivos en la misma red local hasta que termine la transferencia.",empty:"Todavía no has seleccionado archivos",fileSingular:"archivo",filePlural:"archivos",sendProgress:"Enviando archivos…",success:"¡Archivos recibidos correctamente!",failed:"No se pudieron enviar los archivos.",storage:"No hay espacio temporal suficiente en este dispositivo.",expired:"Este enlace de recepción ha caducado.",network:"Error de conexión. Comprueba que ambos dispositivos siguen en la misma red.",cancelled:"Transferencia cancelada.",remove:"Quitar archivo",choose:"Elige al menos un archivo antes de enviar."
                } : {
                  brandCaption:"Private local transfer",eyebrow:"Send to this device",headingPrefix:"Share files with",introStart:"Choose files to save directly on",dropTitle:"Choose files to send",dropHelp:"Tap to browse, or drag files here",selectedFiles:"Selected files",senderLabel:"Your name (optional)",senderPlaceholder:"Device name",sendButton:"Send files",cancelButton:"Cancel",preparing:"Preparing upload…",footer:"Keep both devices on the same local network until the transfer finishes.",empty:"No files selected yet",fileSingular:"file",filePlural:"files",sendProgress:"Sending files…",success:"Files received successfully!",failed:"The files could not be sent.",storage:"There is not enough temporary storage on this device.",expired:"This receive link has expired.",network:"Connection error. Check that both devices are still on the same network.",cancelled:"Transfer cancelled.",remove:"Remove file",choose:"Choose at least one file before sending."
                };
                document.querySelectorAll("[data-i18n]").forEach((node) => {
                  const key = node.dataset.i18n;
                  if (text[key]) node.textContent = text[key];
                });
                document.querySelectorAll("[data-i18n-placeholder]").forEach((node) => {
                  const key = node.dataset.i18nPlaceholder;
                  if (text[key]) node.placeholder = text[key];
                });
                document.getElementById("intro-start").textContent = text.introStart;
                const deviceName = document.querySelector(".device-name").textContent;
                document.querySelectorAll(".device-name").forEach((node) => {
                  node.textContent = deviceName;
                });
                const form = document.getElementById("upload-form");
                const fileInput = document.getElementById("file-input");
                const dropzone = document.getElementById("dropzone");
                const fileList = document.getElementById("file-list");
                const fileSummary = document.getElementById("file-summary");
                const sendButton = document.getElementById("send-button");
                const cancelButton = document.getElementById("cancel-button");
                const progressWrap = document.getElementById("progress-wrap");
                const progress = document.getElementById("progress");
                const progressText = document.getElementById("progress-text");
                const progressPercent = document.getElementById("progress-percent");
                const status = document.getElementById("status");
                const senderName = document.getElementById("sender-name");
                let selectedFiles = [];
                let activeRequest = null;

                function formatSize(bytes) {
                  if (!bytes) return "0 B";
                  const units = ["B","KB","MB","GB","TB"];
                  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
                  return (bytes / Math.pow(1024, index)).toFixed(index === 0 ? 0 : 1) + " " + units[index];
                }

                function renderFiles() {
                  fileList.replaceChildren();
                  const totalBytes = selectedFiles.reduce((sum, file) => sum + file.size, 0);
                  const countWord = selectedFiles.length === 1 ? text.fileSingular : text.filePlural;
                  fileSummary.textContent = selectedFiles.length + " " + countWord + " · " + formatSize(totalBytes);
                  sendButton.disabled = selectedFiles.length === 0 || activeRequest !== null;
                  selectedFiles.forEach((file, index) => {
                    const row = document.createElement("div");
                    row.className = "file-row";
                    const ext = (file.name.split(".").pop() || "FILE").slice(0, 5).toUpperCase();
                    const icon = document.createElement("span");
                    icon.className = "file-symbol";
                    icon.setAttribute("aria-hidden", "true");
                    icon.textContent = ext;
                    const meta = document.createElement("div");
                    meta.className = "file-meta";
                    const name = document.createElement("p");
                    name.className = "file-name";
                    name.textContent = file.name;
                    const size = document.createElement("p");
                    size.className = "file-size";
                    size.textContent = formatSize(file.size);
                    meta.append(name, size);
                    const remove = document.createElement("button");
                    remove.className = "remove";
                    remove.type = "button";
                    remove.textContent = "×";
                    remove.setAttribute("aria-label", text.remove + " " + file.name);
                    remove.addEventListener("click", () => {
                      selectedFiles.splice(index, 1);
                      renderFiles();
                    });
                    row.append(icon, meta, remove);
                    fileList.append(row);
                  });
                }

                function addFiles(fileCollection) {
                  selectedFiles = selectedFiles.concat(Array.from(fileCollection || []));
                  fileInput.value = "";
                  status.className = "status";
                  status.textContent = "";
                  renderFiles();
                }

                dropzone.addEventListener("click", () => fileInput.click());
                fileInput.addEventListener("change", () => addFiles(fileInput.files));
                dropzone.addEventListener("dragover", (event) => {
                  event.preventDefault();
                  dropzone.classList.add("dragging");
                });
                dropzone.addEventListener("dragleave", () => dropzone.classList.remove("dragging"));
                dropzone.addEventListener("drop", (event) => {
                  event.preventDefault();
                  dropzone.classList.remove("dragging");
                  addFiles(event.dataTransfer.files);
                });

                form.addEventListener("submit", (event) => {
                  event.preventDefault();
                  if (activeRequest !== null) return;
                  if (selectedFiles.length === 0) {
                    status.className = "status error";
                    status.textContent = text.choose;
                    return;
                  }
                  const payload = new FormData();
                  selectedFiles.forEach((file) => payload.append("file", file, file.name));
                  const request = new XMLHttpRequest();
                  activeRequest = request;
                  request.open("POST", "/r/$currentToken/upload");
                  request.setRequestHeader("X-Sender-Name", encodeURIComponent(senderName.value.trim() || "Nearby device"));
                  request.upload.addEventListener("progress", (event) => {
                    if (!event.lengthComputable) {
                      progressText.textContent = text.sendProgress;
                      return;
                    }
                    const percent = Math.round((event.loaded / event.total) * 100);
                    progress.value = percent;
                    progressPercent.textContent = percent + "%";
                    progressText.textContent = text.sendProgress + " " + formatSize(event.loaded) + " / " + formatSize(event.total);
                  });
                  request.addEventListener("load", () => {
                    activeRequest = null;
                    progressWrap.hidden = true;
                    cancelButton.hidden = true;
                    sendButton.disabled = selectedFiles.length === 0;
                    if (request.status >= 200 && request.status < 300) {
                      status.className = "status success";
                      status.textContent = text.success;
                      selectedFiles = [];
                      renderFiles();
                    } else {
                      status.className = "status error";
                      status.textContent = request.status === 507 ? text.storage : request.status === 404 ? text.expired : text.failed;
                    }
                  });
                  request.addEventListener("error", () => {
                    activeRequest = null;
                    progressWrap.hidden = true;
                    cancelButton.hidden = true;
                    sendButton.disabled = selectedFiles.length === 0;
                    status.className = "status error";
                    status.textContent = text.network;
                  });
                  request.addEventListener("abort", () => {
                    activeRequest = null;
                    progressWrap.hidden = true;
                    cancelButton.hidden = true;
                    sendButton.disabled = selectedFiles.length === 0;
                    status.className = "status";
                    status.textContent = text.cancelled;
                  });
                  activeRequest = request;
                  progressWrap.hidden = false;
                  cancelButton.hidden = false;
                  sendButton.disabled = true;
                  progress.value = 0;
                  progressPercent.textContent = "0%";
                  progressText.textContent = text.preparing;
                  status.className = "status";
                  status.textContent = "";
                  request.send(payload);
                });

                cancelButton.addEventListener("click", () => {
                  if (activeRequest !== null) activeRequest.abort();
                });
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
