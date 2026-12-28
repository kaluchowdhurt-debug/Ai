package com.example.device

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

private const val SCREEN_SHARE_CHANNEL_ID = "electron_live_screen_share"
private const val SCREEN_SHARE_NOTIFICATION_ID = 4109
private const val ACTION_STOP_SCREEN_SHARE = "com.example.device.ACTION_STOP_SCREEN_SHARE"
private const val EXTRA_RESULT_CODE = "extra_projection_result_code"
private const val EXTRA_RESULT_DATA = "extra_projection_result_data"

/**
 * Play-policy-compliant Android MediaProjection Foreground Service for voice-controlled Live Screen Share.
 * - Starts ONLY after explicit user confirmation on Android's system Screen Share dialog.
 * - Shows a transparent silent ongoing notification with a 1-tap Stop button.
 * - Captures scaled live screen frames in RAM (never written to disk) so Electron AI can visually
 *   understand what's on screen when the user asks a question, and stops immediately on command.
 */
class ElectronScreenShareService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var readerHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopScreenShareInternal()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SCREEN_SHARE) {
            stopScreenShareInternal()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopScreenShareInternal()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()

        try {
            // Android 14+ requires startForeground(MEDIA_PROJECTION) BEFORE getMediaProjection()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    SCREEN_SHARE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(SCREEN_SHARE_NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
            stopScreenShareInternal()
            return START_NOT_STICKY
        }

        val started = setupProjection(resultCode, resultData)
        if (!started) {
            stopScreenShareInternal()
            return START_NOT_STICKY
        }

        _isSharing.value = true
        ElectronBackgroundService.refreshNotification(applicationContext)
        return START_NOT_STICKY
    }

    private fun setupProjection(resultCode: Int, resultData: Intent): Boolean {
        teardownProjectionOnly()
        return try {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                ?: return false
            val projection = mgr.getMediaProjection(resultCode, resultData) ?: return false
            mediaProjection = projection
            projection.registerCallback(projectionCallback, mainHandler)

            val dm = resources.displayMetrics
            val rawW = dm.widthPixels.coerceAtLeast(360)
            val rawH = dm.heightPixels.coerceAtLeast(640)
            val maxDim = maxOf(rawW, rawH).toFloat()
            val scale = if (maxDim > 960f) 960f / maxDim else 1f
            val capW = (rawW * scale).roundToInt().coerceAtLeast(240)
            val capH = (rawH * scale).roundToInt().coerceAtLeast(240)
            val density = dm.densityDpi.coerceAtLeast(160)

            val thread = HandlerThread("ElectronScreenShareReader").apply { start() }
            readerThread = thread
            val handler = Handler(thread.looper)
            readerHandler = handler

            val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                val image = try {
                    r.acquireLatestImage()
                } catch (_: Exception) {
                    null
                } ?: return@setOnImageAvailableListener

                try {
                    val planes = image.planes
                    if (planes.isNotEmpty()) {
                        val buffer = planes[0].buffer
                        val pixelStride = planes[0].pixelStride
                        val rowStride = planes[0].rowStride
                        val rowPadding = rowStride - pixelStride * capW
                        val paddedWidth = capW + if (pixelStride > 0) rowPadding / pixelStride else 0
                        val fullBitmap = Bitmap.createBitmap(paddedWidth, capH, Bitmap.Config.ARGB_8888)
                        fullBitmap.copyPixelsFromBuffer(buffer)
                        val cropped = if (paddedWidth != capW) {
                            Bitmap.createBitmap(fullBitmap, 0, 0, capW, capH).also {
                                fullBitmap.recycle()
                            }
                        } else {
                            fullBitmap
                        }
                        synchronized(frameLock) {
                            latestFrame?.recycle()
                            latestFrame = cropped
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    try {
                        image.close()
                    } catch (_: Exception) {
                    }
                }
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "ElectronLiveScreenShare",
                capW,
                capH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
            true
        } catch (_: Exception) {
            teardownProjectionOnly()
            false
        }
    }

    private fun teardownProjectionOnly() {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        try {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null

        try {
            readerThread?.quitSafely()
        } catch (_: Exception) {
        }
        readerThread = null
        readerHandler = null

        synchronized(frameLock) {
            latestFrame?.recycle()
            latestFrame = null
        }
    }

    private fun stopScreenShareInternal() {
        teardownProjectionOnly()
        _isSharing.value = false
        ElectronBackgroundService.refreshNotification(applicationContext)
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        teardownProjectionOnly()
        _isSharing.value = false
        ElectronBackgroundService.refreshNotification(applicationContext)
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                SCREEN_SHARE_CHANNEL_ID,
                "Electron AI Live Screen Share",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active while Electron AI is viewing your shared screen on command"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ElectronScreenShareService::class.java).apply {
            action = ACTION_STOP_SCREEN_SHARE
        }
        val stopPending = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, SCREEN_SHARE_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Electron AI Screen Share Live")
            .setContentText("Say \"screen share band karo\" or tap Stop anytime")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .addAction(0, "Stop Share", stopPending)
            .build()
    }

    companion object {
        private val frameLock = Any()

        @Volatile
        private var latestFrame: Bitmap? = null

        private val _isSharing = MutableStateFlow(false)
        val isSharing: StateFlow<Boolean> = _isSharing.asStateFlow()

        fun createConsentIntent(context: Context): Intent? {
            return try {
                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                mgr?.createScreenCaptureIntent()
            } catch (_: Exception) {
                null
            }
        }

        fun startWithPermission(context: Context, resultCode: Int, data: Intent): Boolean {
            return try {
                val intent = Intent(context, ElectronScreenShareService::class.java).apply {
                    putExtra(EXTRA_RESULT_CODE, resultCode)
                    putExtra(EXTRA_RESULT_DATA, data)
                }
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ElectronScreenShareService::class.java))
            } catch (_: Exception) {
            }
            synchronized(frameLock) {
                latestFrame?.recycle()
                latestFrame = null
            }
            _isSharing.value = false
        }

        /**
         * Returns a safe, caller-owned copy of the latest shared screen frame (or null if not sharing).
         * Caller is responsible for recycling the returned Bitmap.
         */
        fun captureCurrentScreenBitmap(): Bitmap? {
            if (!_isSharing.value) return null
            synchronized(frameLock) {
                val src = latestFrame ?: return null
                if (src.isRecycled) return null
                return try {
                    src.copy(Bitmap.Config.ARGB_8888, false)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}
