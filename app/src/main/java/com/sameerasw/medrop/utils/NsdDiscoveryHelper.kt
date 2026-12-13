package com.sameerasw.medrop.utils

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.sameerasw.medrop.domain.model.DiscoveredPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object NsdDiscoveryHelper {
    private const val TAG = "NsdDiscoveryHelper"
    private const val SERVICE_TYPE = "_essentialshare._tcp."

    private var nsdManager: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registeredServiceName: String? = null

    private val _peers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val peers = _peers.asStateFlow()

    fun start(context: Context, deviceName: String, port: Int, mode: String, fileCount: Int, totalSize: Long) {
        if (port <= 0) return
        val manager = (context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager) ?: return
        nsdManager = manager

        registerService(manager, deviceName, port, mode, fileCount, totalSize)
        startDiscovery(manager)
    }

    fun stop() {
        val manager = nsdManager ?: return
        registrationListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Exception) {}
        }
        registrationListener = null
        registeredServiceName = null

        discoveryListener?.let {
            try {
                manager.stopServiceDiscovery(it)
            } catch (_: Exception) {}
        }
        discoveryListener = null
        _peers.value = emptyList()
    }

    private fun registerService(
        manager: NsdManager,
        deviceName: String,
        port: Int,
        mode: String,
        fileCount: Int,
        totalSize: Long,
    ) {
        registrationListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Exception) {}
        }

        val info = NsdServiceInfo().apply {
            serviceName = "EssentialShare-${deviceName.take(18)}"
            serviceType = SERVICE_TYPE
            setPort(port)
            setAttribute("dev", deviceName.take(32))
            setAttribute("mode", mode)
            setAttribute("cnt", fileCount.toString())
            setAttribute("sz", totalSize.toString())
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                registeredServiceName = serviceInfo.serviceName
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        try {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD register exception: ${e.message}")
        }
    }

    private fun startDiscovery(manager: NsdManager) {
        if (discoveryListener != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceName == registeredServiceName) return
                if (!serviceInfo.serviceType.contains("_essentialshare")) return

                @Suppress("DEPRECATION")
                manager.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}

                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            if (resolved.serviceName == registeredServiceName) return
                            @Suppress("DEPRECATION")
                            val host = resolved.host?.hostAddress ?: return
                            val attrs = resolved.attributes
                            val devName = attrs["dev"]?.toString(Charsets.UTF_8) ?: resolved.serviceName
                            val mode = attrs["mode"]?.toString(Charsets.UTF_8) ?: "RECEIVE"
                            val cnt = attrs["cnt"]?.toString(Charsets.UTF_8)?.toIntOrNull() ?: 0
                            val sz = attrs["sz"]?.toString(Charsets.UTF_8)?.toLongOrNull() ?: 0L

                            val peer = DiscoveredPeer(
                                serviceName = resolved.serviceName,
                                deviceName = devName,
                                host = host,
                                port = resolved.port,
                                mode = mode,
                                fileCount = cnt,
                                totalSizeBytes = sz,
                            )
                            _peers.value = (_peers.value.filterNot { it.serviceName == peer.serviceName } + peer)
                        }
                    },
                )
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                _peers.value = _peers.value.filterNot { it.serviceName == serviceInfo.serviceName }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD discover exception: ${e.message}")
        }
    }
}
