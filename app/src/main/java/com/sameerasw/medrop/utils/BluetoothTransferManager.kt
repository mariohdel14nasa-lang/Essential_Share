package com.sameerasw.medrop.utils

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.sameerasw.medrop.domain.model.ReceivedFileEntry
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.domain.model.SharedFileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object BluetoothTransferManager {
    private const val TAG = "BluetoothTransfer"
    private const val SERVICE_NAME = "Essential Share"
    private const val SERVICE_UUID_STRING = "6d5f3b2a-8f41-4f34-9b25-2b9f1d8f0201"
    private const val MAGIC = 0x45535348
    private const val ACK_MAGIC = 0x41434b31
    private const val MAX_FILES = 100

    enum class Message {
        IDLE,
        SEARCHING,
        READY,
        SENDING,
        SENT,
        RECEIVED,
        FAILED,
        PERMISSION_REQUIRED,
        BLUETOOTH_OFF,
        UNSUPPORTED,
    }

    data class Peer(val device: BluetoothDevice, val displayName: String)

    data class State(
        val peers: List<Peer> = emptyList(),
        val isDiscovering: Boolean = false,
        val isTransferring: Boolean = false,
        val message: Message = Message.IDLE,
    )

    private val adapter: BluetoothAdapter? by lazy { BluetoothAdapter.getDefaultAdapter() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeSockets = ConcurrentHashMap.newKeySet<BluetoothSocket>()
    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    private val _incomingTransfers = MutableSharedFlow<ReceivedTransferBundle>(extraBufferCapacity = 8)
    val incomingTransfers = _incomingTransfers.asSharedFlow()

    private var appContext: Context? = null
    private var receiver: BroadcastReceiver? = null
    private var serverSocket: BluetoothServerSocket? = null
    private var acceptJob: Job? = null
    @Volatile private var running = false

    fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
        )
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun hasRequiredPermissions(context: Context): Boolean =
        requiredPermissions().all { permission ->
            ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }

    fun isBluetoothAvailable(): Boolean = adapter != null

    fun isBluetoothEnabled(): Boolean = try {
        adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(context: Context, allowReceiving: Boolean = true): Boolean {
        stopInternal()
        val app = context.applicationContext
        if (!hasRequiredPermissions(app)) {
            updateMessage(Message.PERMISSION_REQUIRED)
            return false
        }
        val bluetoothAdapter = adapter
        if (bluetoothAdapter == null) {
            updateMessage(Message.UNSUPPORTED)
            return false
        }
        if (!isBluetoothEnabled()) {
            updateMessage(Message.BLUETOOTH_OFF)
            return false
        }

        appContext = app
        running = true
        try {
            registerReceiver(app)
            if (ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                bluetoothAdapter.bondedDevices.forEach(::addPeer)
            }
            if (allowReceiving) {
                serverSocket = bluetoothAdapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, UUID.fromString(SERVICE_UUID_STRING))
                acceptJob = scope.launch {
                    while (isActive && running) {
                        val accepted = try {
                            serverSocket?.accept()
                        } catch (error: IOException) {
                            if (running) Log.w(TAG, "Bluetooth accept failed", error)
                            null
                        } ?: break
                        activeSockets.add(accepted)
                        _state.value = _state.value.copy(isTransferring = true)
                        launch {
                            try {
                                receiveTransfer(app, accepted)
                            } finally {
                                activeSockets.remove(accepted)
                                _state.value = _state.value.copy(isTransferring = false)
                                try {
                                    accepted.close()
                                } catch (_: IOException) {
                                }
                            }
                        }
                    }
                }
            }
            startDiscovery(bluetoothAdapter)
            return true
        } catch (error: Exception) {
            Log.e(TAG, "Unable to start Bluetooth sharing", error)
            stopInternal()
            updateMessage(Message.FAILED)
            return false
        }
    }

    @Synchronized
    fun stop() {
        stopInternal()
    }

    @SuppressLint("MissingPermission")
    private fun stopInternal() {
        running = false
        val bluetoothAdapter = adapter
        val currentContext = appContext
        if (bluetoothAdapter != null && currentContext != null && hasRequiredPermissions(currentContext)) {
            try {
                if (bluetoothAdapter.isDiscovering) bluetoothAdapter.cancelDiscovery()
            } catch (error: SecurityException) {
                Log.w(TAG, "Unable to stop Bluetooth discovery", error)
            }
        }
        val currentReceiver = receiver
        if (currentReceiver != null && currentContext != null) {
            try {
                currentContext.unregisterReceiver(currentReceiver)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "Bluetooth receiver was already unregistered", error)
            }
        }
        receiver = null
        try {
            serverSocket?.close()
        } catch (error: IOException) {
            Log.w(TAG, "Unable to close Bluetooth server socket", error)
        }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        activeSockets.forEach { socket ->
            try {
                socket.close()
            } catch (error: IOException) {
                Log.w(TAG, "Unable to close Bluetooth transfer socket", error)
            }
        }
        activeSockets.clear()
        appContext = null
        _state.value = State()
    }

    private fun registerReceiver(context: Context) {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        val broadcastReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> getDevice(intent)?.let(::addPeer)
                    BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                        _state.value = _state.value.copy(isDiscovering = true, message = Message.SEARCHING)
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        _state.value = _state.value.copy(isDiscovering = false)
                        if (running) scope.launch {
                            delay(1500)
                            if (running) adapter?.let(::startDiscovery)
                        }
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(broadcastReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(broadcastReceiver, filter)
        }
        receiver = broadcastReceiver
    }

    private fun getDevice(intent: Intent): BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    }

    @SuppressLint("MissingPermission")
    private fun startDiscovery(bluetoothAdapter: BluetoothAdapter) {
        if (!running || !hasRequiredPermissions(appContext ?: return)) return
        try {
            val started = bluetoothAdapter.startDiscovery()
            _state.value = _state.value.copy(
                isDiscovering = started,
                message = if (started) Message.SEARCHING else Message.READY,
            )
        } catch (error: SecurityException) {
            Log.e(TAG, "Bluetooth discovery permission was revoked", error)
            updateMessage(Message.PERMISSION_REQUIRED)
        }
    }

    @SuppressLint("MissingPermission")
    private fun addPeer(device: BluetoothDevice) {
        val displayName = try {
            device.name?.takeIf { it.isNotBlank() } ?: "Bluetooth device"
        } catch (_: SecurityException) {
            "Bluetooth device"
        }
        val peer = Peer(device, displayName)
        _state.value = _state.value.copy(
            peers = (_state.value.peers.filterNot { it.device.address == device.address } + peer)
                .sortedBy { it.displayName.lowercase() },
        )
    }

    @SuppressLint("MissingPermission")
    suspend fun sendFiles(
        context: Context,
        peer: Peer,
        senderName: String,
        files: List<SharedFileItem>,
    ) = withContext(Dispatchers.IO) {
        require(files.size in 1..MAX_FILES) { "Select between 1 and $MAX_FILES files before sending." }
        require(hasRequiredPermissions(context)) { "Bluetooth permissions are required." }
        val bluetoothAdapter = adapter ?: throw IOException("Bluetooth is not available on this device.")
        if (!isBluetoothEnabled()) throw IOException("Bluetooth is turned off.")

        _state.value = _state.value.copy(isTransferring = true, message = Message.SENDING)
        var socket: BluetoothSocket? = null
        try {
            bluetoothAdapter.cancelDiscovery()
            socket = peer.device.createRfcommSocketToServiceRecord(UUID.fromString(SERVICE_UUID_STRING))
            activeSockets.add(socket)
            socket.connect()
            val output = DataOutputStream(BufferedOutputStream(socket.outputStream))
            output.writeInt(MAGIC)
            output.writeUTF(senderName.take(80))
            output.writeInt(files.size)
            files.forEach { file ->
                val source = openSizedSource(context, file)
                try {
                    output.writeUTF(FileShareUtils.sanitizeFileName(file.name).take(200))
                    output.writeUTF(file.mimeType.take(200))
                    output.writeLong(source.sizeBytes)
                    copyExactly(source.input, output, source.sizeBytes)
                    output.flush()
                } finally {
                    source.input.close()
                    source.temporaryFile?.delete()
                }
            }
            output.flush()
            val acknowledgement = DataInputStream(BufferedInputStream(socket.inputStream)).readInt()
            if (acknowledgement != ACK_MAGIC) throw IOException("The receiving device did not confirm the transfer.")
            _state.value = _state.value.copy(message = Message.SENT)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            _state.value = _state.value.copy(message = Message.FAILED)
            throw error
        } finally {
            socket?.let {
                activeSockets.remove(it)
                try {
                    it.close()
                } catch (_: IOException) {
                }
            }
            _state.value = _state.value.copy(isTransferring = false)
        }
    }

    private data class SizedSource(val input: java.io.InputStream, val sizeBytes: Long, val temporaryFile: File? = null)

    private fun openSizedSource(context: Context, file: SharedFileItem): SizedSource {
        val uri = Uri.parse(file.uriString)
        val knownSize = file.sizeBytes.takeIf { it > 0L }
            ?: context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it >= 0L }
        if (knownSize != null) {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Unable to read ${file.name}.")
            return SizedSource(input, knownSize)
        }

        val temporaryFile = File.createTempFile("es_bt_send_", ".tmp", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(temporaryFile).use { output -> input.copyTo(output) }
            } ?: throw IOException("Unable to read ${file.name}.")
            return SizedSource(FileInputStream(temporaryFile), temporaryFile.length(), temporaryFile)
        } catch (error: Exception) {
            temporaryFile.delete()
            throw error
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun receiveTransfer(context: Context, socket: BluetoothSocket) {
        val receivedFiles = mutableListOf<File>()
        try {
            val input = DataInputStream(BufferedInputStream(socket.inputStream))
            if (input.readInt() != MAGIC) throw IOException("Unrecognized Essential Share transfer.")
            val senderName = input.readUTF().take(80).ifBlank { "Bluetooth device" }
            val count = input.readInt()
            if (count !in 1..MAX_FILES) throw IOException("Invalid number of files in the Bluetooth transfer.")

            val entries = ArrayList<ReceivedFileEntry>(count)
            repeat(count) {
                val fileName = FileShareUtils.sanitizeFileName(input.readUTF().take(200))
                val mimeType = input.readUTF().take(200).ifBlank { FileShareUtils.guessMimeType(fileName) }
                val sizeBytes = input.readLong()
                if (sizeBytes < 0L || sizeBytes > context.cacheDir.usableSpace) {
                    throw IOException("Not enough storage for $fileName.")
                }
                val temporaryFile = File.createTempFile("es_bt_received_", ".tmp", context.cacheDir)
                try {
                    FileOutputStream(temporaryFile).use { output -> copyExactly(input, output, sizeBytes) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", temporaryFile)
                    entries.add(
                        ReceivedFileEntry(
                            name = fileName,
                            sizeBytes = sizeBytes,
                            mimeType = mimeType,
                            sourceUriString = uri.toString(),
                        ),
                    )
                    receivedFiles.add(temporaryFile)
                } catch (error: Exception) {
                    temporaryFile.delete()
                    throw error
                }
            }

            DataOutputStream(socket.outputStream).apply {
                writeInt(ACK_MAGIC)
                flush()
            }
            _incomingTransfers.emit(
                ReceivedTransferBundle(
                    transferId = UUID.randomUUID().toString(),
                    senderName = senderName,
                    files = entries,
                ),
            )
            _state.value = _state.value.copy(message = Message.RECEIVED)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Log.e(TAG, "Bluetooth receive failed", error)
            receivedFiles.forEach(File::delete)
            try {
                DataOutputStream(socket.outputStream).apply {
                    writeInt(-1)
                    flush()
                }
            } catch (_: Exception) {
            }
            _state.value = _state.value.copy(message = Message.FAILED)
        }
    }

    private fun copyExactly(input: java.io.InputStream, output: java.io.OutputStream, sizeBytes: Long) {
        var remaining = sizeBytes
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw IOException("The Bluetooth connection ended before the file was complete.")
            if (read == 0) continue
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun updateMessage(message: Message) {
        _state.value = _state.value.copy(message = message)
    }
}
