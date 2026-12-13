package com.sameerasw.medrop.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.sameerasw.medrop.domain.model.DiscoveredPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object WifiDirectDiscoveryHelper {
    private const val TAG = "WifiDirectDiscovery"
    private const val SERVICE_TYPE = "_essentialshare._tcp"
    private const val SERVICE_INSTANCE = "EssentialShare"

    data class State(
        val peers: List<DiscoveredPeer> = emptyList(),
        val isDiscovering: Boolean = false,
        val isConnecting: Boolean = false,
        val isConnected: Boolean = false,
        val isGroupOwner: Boolean = false,
        val groupOwnerHost: String? = null,
        val connectedPeerAddress: String? = null,
        val message: Message = Message.IDLE,
    )

    enum class Message { IDLE, SEARCHING, CONNECTING, CONNECTED, PERMISSION_REQUIRED, WIFI_DIRECT_UNAVAILABLE, WIFI_OFF, FAILED }

    private val _state = MutableStateFlow(State())
    val state = _state.asStateFlow()

    private var appContext: Context? = null
    private var manager: WifiP2pManager? = null
    private var channel: WifiP2pManager.Channel? = null
    private var receiver: BroadcastReceiver? = null
    private var localService: WifiP2pDnsSdServiceInfo? = null
    private var serviceRequest: WifiP2pDnsSdServiceRequest? = null
    private var latestDeviceNames = mutableMapOf<String, String>()
    private var latestRecords = mutableMapOf<String, Map<String, String>>()

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        }

    fun hasRequiredPermissions(context: Context): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(context: Context, deviceName: String, port: Int, mode: String): Boolean {
        val app = context.applicationContext
        if (port !in 1..65535) {
            _state.value = _state.value.copy(message = Message.FAILED)
            return false
        }
        if (!hasRequiredPermissions(app)) {
            _state.value = _state.value.copy(message = Message.PERMISSION_REQUIRED)
            return false
        }
        val p2pManager = app.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (p2pManager == null) {
            _state.value = _state.value.copy(message = Message.WIFI_DIRECT_UNAVAILABLE)
            return false
        }
        appContext = app
        manager = p2pManager
        if (channel == null || receiver == null) {
            channel = p2pManager.initialize(app, Looper.getMainLooper()) {
                Log.w(TAG, "Wi-Fi Direct channel disconnected")
                channel = null
                _state.value = State(message = Message.FAILED)
            }
            if (channel == null) {
                _state.value = State(message = Message.WIFI_DIRECT_UNAVAILABLE)
                return false
            }
            registerReceiver(app)
            installDnsSdListeners()
        }

        val activeChannel = channel ?: return false
        try {
            localService?.let { p2pManager.removeLocalService(activeChannel, it, actionListener("remove local service")) }
            val txt = mapOf(
                "dev" to deviceName.take(28),
                "port" to port.toString(),
                "mode" to mode,
            )
            val service = WifiP2pDnsSdServiceInfo.newInstance(SERVICE_INSTANCE, SERVICE_TYPE, txt)
            localService = service
            p2pManager.addLocalService(activeChannel, service, actionListener("add local service"))

            if (serviceRequest == null) {
                val request = WifiP2pDnsSdServiceRequest.newInstance(SERVICE_TYPE)
                serviceRequest = request
                p2pManager.addServiceRequest(activeChannel, request, actionListener("add service request"))
            }
            discover(p2pManager, activeChannel)
            return true
        } catch (error: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct permission was revoked", error)
            _state.value = _state.value.copy(message = Message.PERMISSION_REQUIRED)
            return false
        } catch (error: Exception) {
            Log.e(TAG, "Could not start Wi-Fi Direct discovery", error)
            _state.value = _state.value.copy(message = Message.FAILED)
            return false
        }
    }

    private fun registerReceiver(context: Context) {
        if (receiver != null) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        val newReceiver = object : BroadcastReceiver() {
            @Suppress("DEPRECATION")
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                        val enabled = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                        if (!enabled) _state.value = State(message = Message.WIFI_OFF)
                    }
                    WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
                    WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> requestConnectionInfo()
                }
            }
        }
        receiver = newReceiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.registerReceiver(context, newReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(newReceiver, filter)
        }
    }

    @SuppressLint("MissingPermission")
    private fun installDnsSdListeners() {
        val p2pManager = manager ?: return
        val activeChannel = channel ?: return
        p2pManager.setDnsSdResponseListeners(
            activeChannel,
            { _, instanceName, device ->
                if (instanceName == SERVICE_INSTANCE) {
                    latestDeviceNames[device.deviceAddress] = device.deviceName ?: instanceName
                    updatePeer(device.deviceAddress)
                }
            },
            { _, record, device ->
                latestRecords[device.deviceAddress] = record
                if (record["port"]?.toIntOrNull() != null) {
                    latestDeviceNames[device.deviceAddress] = record["dev"] ?: device.deviceName ?: "Essential Share"
                    updatePeer(device.deviceAddress)
                }
            },
        )
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    private fun discover(p2pManager: WifiP2pManager, activeChannel: WifiP2pManager.Channel) {
        try {
            p2pManager.discoverServices(activeChannel, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _state.value = _state.value.copy(isDiscovering = true, message = Message.SEARCHING)
                }
                override fun onFailure(reason: Int) {
                    Log.w(TAG, "Wi-Fi Direct service discovery failed: $reason")
                    _state.value = _state.value.copy(isDiscovering = false, message = Message.FAILED)
                }
            })
        } catch (error: SecurityException) {
            _state.value = _state.value.copy(isDiscovering = false, message = Message.PERMISSION_REQUIRED)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestPeers() {
        val p2pManager = manager ?: return
        val activeChannel = channel ?: return
        try {
            p2pManager.requestPeers(activeChannel) { list ->
                val availableAddresses = list.deviceList.mapTo(mutableSetOf()) { it.deviceAddress }
                _state.value = _state.value.copy(peers = _state.value.peers.filter { it.host in availableAddresses })
                list.deviceList.forEach { device ->
                    val hasService = latestRecords[device.deviceAddress]?.get("port")?.toIntOrNull() != null
                    if (hasService) updatePeer(device.deviceAddress, device)
                }
            }
        } catch (error: SecurityException) {
            _state.value = _state.value.copy(message = Message.PERMISSION_REQUIRED)
        }
    }

    @SuppressLint("MissingPermission")
    private fun updatePeer(address: String, device: WifiP2pDevice? = null) {
        val record = latestRecords[address] ?: return
        val port = record["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return
        val currentDeviceName = latestDeviceNames[address]
            ?: device?.deviceName
            ?: address.takeLast(5)
        val peer = DiscoveredPeer(
            serviceName = "$SERVICE_INSTANCE-$address",
            deviceName = currentDeviceName,
            host = address,
            port = port,
            mode = record["mode"] ?: "RECEIVE",
            fileCount = 0,
            totalSizeBytes = 0L,
        )
        _state.value = _state.value.copy(peers = (_state.value.peers.filterNot { it.host == address } + peer))
    }

    @SuppressLint("MissingPermission")
    fun connect(context: Context, peer: DiscoveredPeer): Boolean {
        val p2pManager = manager ?: return false
        val activeChannel = channel ?: return false
        if (!hasRequiredPermissions(context)) {
            _state.value = _state.value.copy(message = Message.PERMISSION_REQUIRED)
            return false
        }
        val config = WifiP2pConfig().apply {
            deviceAddress = peer.host
            groupOwnerIntent = 0
        }
        _state.value = _state.value.copy(isConnecting = true, isConnected = false, message = Message.CONNECTING)
        try {
            p2pManager.connect(activeChannel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {}
                override fun onFailure(reason: Int) {
                    Log.w(TAG, "Could not connect to ${peer.deviceName}: $reason")
                    _state.value = _state.value.copy(isConnecting = false, message = Message.FAILED)
                }
            })
            return true
        } catch (error: SecurityException) {
            _state.value = _state.value.copy(isConnecting = false, message = Message.PERMISSION_REQUIRED)
            return false
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupInfo() {
        val p2pManager = manager ?: return
        val activeChannel = channel ?: return
        try {
            p2pManager.requestGroupInfo(activeChannel) { group ->
                val connectedAddress = when {
                    group == null -> null
                    group.isGroupOwner -> group.clientList.firstOrNull()?.deviceAddress
                    else -> group.owner?.deviceAddress
                }
                _state.value = _state.value.copy(connectedPeerAddress = connectedAddress)
            }
        } catch (error: SecurityException) {
            Log.w(TAG, "Could not read Wi-Fi Direct group information", error)
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfo() {
        val p2pManager = manager ?: return
        val activeChannel = channel ?: return
        try {
            p2pManager.requestConnectionInfo(activeChannel) { info: WifiP2pInfo ->
                val connected = info.groupFormed && info.groupOwnerAddress != null
                _state.value = _state.value.copy(
                    isConnecting = false,
                    isConnected = connected,
                    isGroupOwner = connected && info.isGroupOwner,
                    groupOwnerHost = if (connected) info.groupOwnerAddress?.hostAddress else null,
                    connectedPeerAddress = null,
                    message = if (connected) Message.CONNECTED else if (_state.value.isConnecting) Message.CONNECTING else Message.SEARCHING,
                )
                if (connected) requestGroupInfo()
            }
        } catch (error: SecurityException) {
            _state.value = _state.value.copy(message = Message.PERMISSION_REQUIRED)
        }
    }

    fun disconnect() {
        val p2pManager = manager
        val activeChannel = channel
        if (p2pManager != null && activeChannel != null) {
            try {
                p2pManager.removeGroup(activeChannel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {}
                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "Could not remove Wi-Fi Direct group: $reason")
                    }
                })
            } catch (error: Exception) {
                Log.w(TAG, "Could not disconnect Wi-Fi Direct group", error)
            }
        }
        _state.value = _state.value.copy(isConnecting = false, isConnected = false, isGroupOwner = false, groupOwnerHost = null, connectedPeerAddress = null, message = Message.SEARCHING)
    }

    @Synchronized
    fun stop() {
        val app = appContext
        val p2pManager = manager
        val activeChannel = channel
        if (app != null && receiver != null) {
            try {
                app.unregisterReceiver(receiver)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "Wi-Fi Direct receiver was already removed", error)
            }
        }
        receiver = null
        if (p2pManager != null && activeChannel != null) {
            try {
                p2pManager.removeGroup(activeChannel, actionListener("remove group"))
                localService?.let { p2pManager.removeLocalService(activeChannel, it, actionListener("remove local service")) }
                serviceRequest?.let { p2pManager.removeServiceRequest(activeChannel, it, actionListener("remove service request")) }
                p2pManager.stopPeerDiscovery(activeChannel, actionListener("stop peer discovery"))
            } catch (error: Exception) {
                Log.w(TAG, "Could not stop Wi-Fi Direct discovery", error)
            }
        }
        localService = null
        serviceRequest = null
        manager = null
        channel = null
        appContext = null
        latestRecords.clear()
        latestDeviceNames.clear()
        _state.value = State()
    }

    private fun actionListener(operation: String) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {}
        override fun onFailure(reason: Int) {
            Log.w(TAG, "Wi-Fi Direct $operation failed: $reason")
        }
    }
}
