package com.example.device

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Centralized real Android system permission checks, Settings launchers, and device control helpers.
 * Every status check queries the live Android OS — never mocked or hardcoded.
 */
object SystemControlEngine {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    fun canWriteSystemSettings(context: Context): Boolean {
        return try {
            Settings.System.canWrite(context)
        } catch (_: Exception) {
            false
        }
    }

    fun hasNotificationPolicyAccess(context: Context): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            nm.isNotificationPolicyAccessGranted
        } catch (_: Exception) {
            false
        }
    }

    fun hasUsageAccess(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun isDeviceAdminActive(context: Context): Boolean = ElectronDeviceAdminReceiver.isAdminActive(context)

    fun hasBluetoothConnect(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    // ─── Real Device Actions ─────────────────────────────────────────────────

    /**
     * Locks screen immediately with NO extra confirmation:
     * 1) Prefers Device Admin `lockNow()` when enabled (instant & works even if Accessibility is off)
     * 2) Falls back to Accessibility `GLOBAL_ACTION_LOCK_SCREEN` (API 28+)
     */
    suspend fun lockScreenNow(context: Context): Pair<Boolean, String> {
        if (ElectronDeviceAdminReceiver.isAdminActive(context)) {
            val (ok, msg) = ElectronDeviceAdminReceiver.lockNow(context)
            ElectronTouchAccessibilityService.recordProof(
                heardText = "lock screen",
                targetPackage = ElectronTouchAccessibilityService.foregroundExternalPackage(),
                action = "Lock Screen",
                status = if (ok) "OK" else "FAILED",
                detail = msg,
                durationMs = 0L,
                success = ok
            )
            if (ok) return true to msg
        }
        if (ElectronTouchAccessibilityService.isConnected.value) {
            return ElectronTouchAccessibilityService.lockScreen(bypassConfirmation = true)
        }
        val msg = "Enable Device Admin or Accessibility in Permissions to lock your screen."
        ElectronTouchAccessibilityService.recordProof("lock screen", "", "Lock Screen", "PERMISSION", msg, 0L, false)
        return false to msg
    }

    /**
     * Changes ringer / Do Not Disturb mode immediately with NO extra confirmation.
     * Supports: "dnd", "dnd_off", "silent", "vibrate", "normal".
     */
    fun setRingerOrDndMode(context: Context, rawMode: String): Pair<Boolean, String> {
        val mode = rawMode.trim().lowercase()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false to "AudioManager unavailable."
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false to "NotificationManager unavailable."
        val hasPolicy = nm.isNotificationPolicyAccessGranted

        return try {
            val result: Pair<Boolean, String> = when (mode) {
                "dnd", "do_not_disturb" -> {
                    if (!hasPolicy) {
                        false to "Turn on Do Not Disturb access in Permissions first."
                    } else {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                        true to "Do Not Disturb turned ON."
                    }
                }
                "dnd_off" -> {
                    if (!hasPolicy) {
                        false to "Turn on Do Not Disturb access in Permissions first."
                    } else {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                        true to "Do Not Disturb turned OFF."
                    }
                }
                "silent" -> {
                    if (!hasPolicy) {
                        false to "Turn on Do Not Disturb access in Permissions to switch to Silent mode."
                    } else {
                        am.ringerMode = AudioManager.RINGER_MODE_SILENT
                        true to "Phone set to Silent."
                    }
                }
                "vibrate" -> {
                    if (hasPolicy && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    true to "Phone set to Vibrate."
                }
                else -> {
                    if (hasPolicy && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    true to "Phone set to Normal ring."
                }
            }
            ElectronTouchAccessibilityService.recordProof(
                heardText = mode,
                targetPackage = "",
                action = "Ringer/DND",
                status = if (result.first) "OK" else "PERMISSION",
                detail = result.second,
                durationMs = 0L,
                success = result.first
            )
            result
        } catch (e: SecurityException) {
            val msg = "Turn on Do Not Disturb access in Permissions (${e.localizedMessage ?: "denied"})."
            ElectronTouchAccessibilityService.recordProof(mode, "", "Ringer/DND", "PERMISSION", msg, 0L, false)
            false to msg
        } catch (e: Exception) {
            val msg = "Failed to change mode: ${e.localizedMessage ?: e.javaClass.simpleName}"
            ElectronTouchAccessibilityService.recordProof(mode, "", "Ringer/DND", "FAILED", msg, 0L, false)
            false to msg
        }
    }

    fun isDndActive(context: Context): Boolean {
        return try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (_: Exception) {
            false
        }
    }

    fun setBrightnessPercent(context: Context, percent: Int): Pair<Boolean, String> {
        if (!canWriteSystemSettings(context)) {
            val msg = "Turn on Modify System Settings in Permissions to adjust brightness."
            ElectronTouchAccessibilityService.recordProof("brightness $percent%", "", "Brightness", "PERMISSION", msg, 0L, false)
            return false to msg
        }
        val clamped = percent.coerceIn(1, 100)
        val rawValue = ((clamped / 100f) * 255f).toInt().coerceIn(5, 255)
        return try {
            val cr = context.contentResolver
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, rawValue)
            val msg = "Brightness set to $clamped%."
            ElectronTouchAccessibilityService.recordProof("brightness $clamped%", "", "Brightness", "OK", msg, 0L, true)
            true to msg
        } catch (e: Exception) {
            val msg = "Could not set brightness: ${e.localizedMessage ?: e.javaClass.simpleName}"
            ElectronTouchAccessibilityService.recordProof("brightness $clamped%", "", "Brightness", "FAILED", msg, 0L, false)
            false to msg
        }
    }

    fun adjustBrightness(context: Context, deltaPercent: Int): Pair<Boolean, String> {
        if (!canWriteSystemSettings(context)) {
            val msg = "Turn on Modify System Settings in Permissions to adjust brightness."
            return false to msg
        }
        return try {
            val currentRaw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val currentPct = ((currentRaw / 255f) * 100f).toInt().coerceIn(1, 100)
            setBrightnessPercent(context, (currentPct + deltaPercent).coerceIn(5, 100))
        } catch (e: Exception) {
            false to "Could not read current brightness: ${e.localizedMessage ?: e.javaClass.simpleName}"
        }
    }

    fun setScreenTimeoutSeconds(context: Context, seconds: Int): Pair<Boolean, String> {
        if (!canWriteSystemSettings(context)) {
            val msg = "Turn on Modify System Settings in Permissions to change screen timeout."
            ElectronTouchAccessibilityService.recordProof("timeout ${seconds}s", "", "Timeout", "PERMISSION", msg, 0L, false)
            return false to msg
        }
        val clampedSec = seconds.coerceIn(15, 1800)
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_OFF_TIMEOUT,
                clampedSec * 1000
            )
            val label = if (clampedSec >= 60 && clampedSec % 60 == 0) "${clampedSec / 60} min" else "${clampedSec}s"
            val msg = "Screen timeout set to $label."
            ElectronTouchAccessibilityService.recordProof("timeout $label", "", "Timeout", "OK", msg, 0L, true)
            true to msg
        } catch (e: Exception) {
            val msg = "Could not set screen timeout: ${e.localizedMessage ?: e.javaClass.simpleName}"
            false to msg
        }
    }

    fun getForegroundAppPackage(context: Context): String {
        if (!hasUsageAccess(context)) return ""
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return ""
            val end = System.currentTimeMillis()
            val begin = end - 120_000L
            val events = usm.queryEvents(begin, end) ?: return ""
            val event = UsageEvents.Event()
            var lastPkg = ""
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val isForeground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                } else {
                    @Suppress("DEPRECATION")
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                }
                if (isForeground) {
                    val pkg = event.packageName.orEmpty()
                    if (pkg.isNotBlank() && pkg != context.packageName) {
                        lastPkg = pkg
                    }
                }
            }
            lastPkg
        } catch (_: Exception) {
            ""
        }
    }

    @SuppressLint("MissingPermission")
    fun getBluetoothAudioStatus(context: Context): String {
        if (!hasBluetoothConnect(context)) return "Permission OFF"
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val btOutput = am?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
            if (btOutput != null) {
                val name = btOutput.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
                return "Connected: $name"
            }
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = bm?.adapter ?: return "Unavailable"
            if (!adapter.isEnabled) return "Bluetooth OFF"
            val headsetConnected = try {
                adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
            } catch (_: Exception) {
                false
            }
            if (headsetConnected) "Headset connected" else "No audio device connected"
        } catch (_: Exception) {
            "Unavailable"
        }
    }

    // ─── Settings Screen Launchers ───────────────────────────────────────────

    @SuppressLint("BatteryLife")
    fun openBatteryOptimizationSettings(context: Context) {
        try {
            if (!isIgnoringBatteryOptimizations(context)) {
                val req = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(req)
                return
            }
        } catch (_: Exception) {
        }
        try {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            openAppDetails(context)
        }
    }

    fun openWriteSettings(context: Context) {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppDetails(context)
        }
    }

    fun openNotificationPolicySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppDetails(context)
        }
    }

    fun openUsageAccessSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppDetails(context)
        }
    }

    fun openBluetoothSettings(context: Context) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            openAppDetails(context)
        }
    }

    fun openDeviceAdminSettings(context: Context) = ElectronDeviceAdminReceiver.openActivationScreen(context)

    private fun openAppDetails(context: Context) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}
