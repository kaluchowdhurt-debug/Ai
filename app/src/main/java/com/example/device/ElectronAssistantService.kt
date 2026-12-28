package com.example.device

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Foreground service (foregroundServiceType="microphone") explicitly started by the user
 * via the "Start assistant" button while the app is visible.
 *
 * Strictly privacy-respecting:
 * - Does NOT listen automatically in the background.
 * - Keeps the microphone foreground service ready ONLY so the user can tap the floating mic
 *   button to record a single command on demand.
 * - Provides a persistent notification with a Stop action button.
 */
class ElectronAssistantService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAssistantCleanup()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            Log.w(TAG, "Cannot start assistant service without RECORD_AUDIO permission")
            ElectronTouchAccessibilityService.recordLog(
                "Assistant",
                "BLOCKED",
                "Grant Microphone permission first"
            )
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                Log.e(TAG, "Foreground service start blocked while app not visible", e)
                ElectronTouchAccessibilityService.recordLog(
                    "Assistant",
                    "ERROR",
                    "Open app to start assistant (${e.localizedMessage ?: "blocked"})"
                )
            } else {
                Log.e(TAG, "Failed to start assistant foreground service", e)
                ElectronTouchAccessibilityService.recordLog(
                    "Assistant",
                    "FAILED",
                    e.localizedMessage ?: "Could not start assistant service"
                )
            }
            _isRunning.value = false
            stopSelf()
            return START_NOT_STICKY
        }

        _isRunning.value = true
        ElectronTouchAccessibilityService.recordLog(
            "Assistant",
            "ON",
            "Ready — tap floating mic to listen"
        )
        serviceScope.launch {
            InstalledAppCache.warmUpAsync(applicationContext)
        }
        if (ElectronTouchAccessibilityService.isConnected.value) {
            ElectronTouchAccessibilityService.showFloatingPanel()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAssistantCleanup()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopAssistantCleanup() {
        _isRunning.value = false
        ElectronTouchAccessibilityService.stopAllAssistantWork()
        ElectronTouchAccessibilityService.recordLog("Assistant", "OFF", "Assistant service stopped")
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Electron Assistant Ready",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shown while Electron Assistant is ready. Listens only when you tap the floating mic."
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ElectronAssistantService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Electron Assistant ready")
            .setContentText("Tap the floating mic to speak — never listens automatically.")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    companion object {
        private const val TAG = "ElectronAssistantSvc"
        private const val CHANNEL_ID = "electron_assistant_channel"
        private const val NOTIFICATION_ID = 4401
        const val ACTION_START = "com.example.device.ACTION_START_ASSISTANT"
        const val ACTION_STOP = "com.example.device.ACTION_STOP_ASSISTANT"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        /**
         * Call ONLY while the app Activity is visible (explicit user tap on "Start assistant").
         */
        fun start(context: Context): Boolean {
            val appCtx = context.applicationContext
            val hasMic = ContextCompat.checkSelfPermission(
                appCtx,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasMic) return false

            val intent = Intent(appCtx, ElectronAssistantService::class.java).apply {
                action = ACTION_START
            }
            return try {
                ContextCompat.startForegroundService(appCtx, intent)
                true
            } catch (e: Exception) {
                Log.e(TAG, "Unable to start foreground assistant service", e)
                false
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, ElectronAssistantService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                if (_isRunning.value) {
                    appCtx.startService(intent)
                } else {
                    appCtx.stopService(Intent(appCtx, ElectronAssistantService::class.java))
                    ElectronTouchAccessibilityService.stopAllAssistantWork()
                }
            } catch (_: Exception) {
                appCtx.stopService(Intent(appCtx, ElectronAssistantService::class.java))
                _isRunning.value = false
                ElectronTouchAccessibilityService.stopAllAssistantWork()
            }
        }
    }
}
