package com.sameerasw.medrop.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.gson.Gson
import com.sameerasw.medrop.MainActivity
import com.sameerasw.medrop.R
import com.sameerasw.medrop.data.repository.MeDropRepository
import com.sameerasw.medrop.domain.model.EssentialShareSettings
import com.sameerasw.medrop.domain.model.ReceivedTransferBundle
import com.sameerasw.medrop.utils.NsdDiscoveryHelper
import com.sameerasw.medrop.utils.WifiDirectDiscoveryHelper

class BackgroundReceiveService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopReceiving()
            return START_NOT_STICKY
        }

        createNotificationChannels()
        ServiceCompat.startForeground(
            this,
            SERVICE_NOTIFICATION_ID,
            buildServiceNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            },
        )

        val settings = loadSettings()
        if (!settings.enableReceiving || !hasLocalNetworkPermission()) {
            stopReceiving()
            return START_NOT_STICKY
        }

        val activeFiles = settings.activeSelectedFiles()
        receiveServiceActive = true
        EssentialShareServer.updateSharedState(
            context = applicationContext,
            files = activeFiles,
            links = settings.activeSelectedLinks(),
            deviceName = settings.deviceName,
            allowReceiving = true,
            startServer = true,
        )
        val port = EssentialShareServer.serverPort.value
        if (port > 0) {
            NsdDiscoveryHelper.start(
                context = applicationContext,
                deviceName = settings.deviceName,
                port = port,
                mode = "RECEIVE",
                fileCount = activeFiles.size,
                totalSize = activeFiles.sumOf { it.sizeBytes },
            )
            if (WifiDirectDiscoveryHelper.hasRequiredPermissions(applicationContext)) {
                WifiDirectDiscoveryHelper.start(
                    context = applicationContext,
                    deviceName = settings.deviceName,
                    port = port,
                    mode = "RECEIVE",
                )
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopReceiving() {
        receiveServiceActive = false
        WifiDirectDiscoveryHelper.stop()
        val settings = loadSettings()
        if (settings.activeSelectedFiles().isEmpty()) {
            NsdDiscoveryHelper.stop()
            EssentialShareServer.stop()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun loadSettings(): EssentialShareSettings {
        val json = MeDropRepository(applicationContext).getShareSettingsJson() ?: return EssentialShareSettings()
        return runCatching { Gson().fromJson(json, EssentialShareSettings::class.java) }
            .getOrNull() ?: EssentialShareSettings()
    }

    private fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < LOCAL_NETWORK_PERMISSION_API ||
            checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun buildServiceNotification(): Notification =
        NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setSmallIcon(R.drawable.rounded_wifi_24)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.feat_share_ready_to_receive))
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                SERVICE_CHANNEL_ID,
                getString(R.string.feat_share_ready_to_receive),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        manager.createNotificationChannel(
            NotificationChannel(
                INCOMING_CHANNEL_ID,
                getString(R.string.feat_share_received_title),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
    }

    companion object {
        const val ACTION_OPEN_RECEIVED = "com.sameerasw.medrop.action.OPEN_RECEIVED_TRANSFER"
        const val EXTRA_TRANSFER_JSON = "extra_received_transfer_json"

        private const val ACTION_START = "com.sameerasw.medrop.action.START_BACKGROUND_RECEIVE"
        private const val ACTION_STOP = "com.sameerasw.medrop.action.STOP_BACKGROUND_RECEIVE"
        private const val SERVICE_CHANNEL_ID = "background_receive"
        private const val INCOMING_CHANNEL_ID = "incoming_transfers"
        private const val SERVICE_NOTIFICATION_ID = 8401
        private const val LOCAL_NETWORK_PERMISSION_API = 37
        private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

        @Volatile
        private var startedActivityCount = 0

        @Volatile
        private var uiVisible = false

        @Volatile
        private var receiveServiceActive = false

        fun isReceiveServiceActive(): Boolean = receiveServiceActive

        fun onActivityStarted() {
            synchronized(this) {
                startedActivityCount += 1
                uiVisible = true
            }
        }

        fun onActivityStopped() {
            synchronized(this) {
                startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
                uiVisible = startedActivityCount > 0
            }
        }

        fun isUiVisible(): Boolean = uiVisible

        private fun createIncomingChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.createNotificationChannel(
                    NotificationChannel(
                        INCOMING_CHANNEL_ID,
                        context.getString(R.string.feat_share_received_title),
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ),
                )
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, BackgroundReceiveService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, BackgroundReceiveService::class.java).setAction(ACTION_STOP))
        }

        fun notifyIncomingTransfer(context: Context, bundle: ReceivedTransferBundle) {
            val bundleJson = Gson().toJson(bundle)
            val notificationId = (bundle.transferId.hashCode() and 0x7fffffff).coerceAtLeast(1)
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return

            val intent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_OPEN_RECEIVED
                putExtra(EXTRA_TRANSFER_JSON, bundleJson)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, INCOMING_CHANNEL_ID)
                .setSmallIcon(R.drawable.rounded_download_24)
                .setContentTitle(context.getString(R.string.feat_share_received_title))
                .setContentText(context.getString(R.string.feat_share_received_from, bundle.senderName))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()

            createIncomingChannel(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            runCatching { manager.notify(notificationId, notification) }
        }
    }
}
