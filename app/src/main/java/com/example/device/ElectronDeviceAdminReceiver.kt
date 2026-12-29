package com.example.device

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.widget.Toast

/**
 * Minimal Device Admin receiver strictly for instant screen locking (`force-lock` policy only).
 * Never requests wipe-data or password-reset privileges.
 */
class ElectronDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i("ElectronProof", "device_admin_enabled=true")
        ElectronTouchAccessibilityService.recordLog("Device Admin", "ON", "Instant screen lock enabled")
        Toast.makeText(context, "Electron AI instant screen lock enabled.", Toast.LENGTH_SHORT).show()
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Log.i("ElectronProof", "device_admin_enabled=false")
        ElectronTouchAccessibilityService.recordLog("Device Admin", "OFF", "Instant screen lock disabled")
        Toast.makeText(context, "Electron AI Device Admin disabled.", Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, ElectronDeviceAdminReceiver::class.java)

        fun isAdminActive(context: Context): Boolean {
            return try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                    ?: return false
                dpm.isAdminActive(componentName(context))
            } catch (_: Exception) {
                false
            }
        }

        fun lockNow(context: Context): Pair<Boolean, String> {
            return try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
                    ?: return false to "DevicePolicyManager unavailable."
                if (!dpm.isAdminActive(componentName(context))) {
                    return false to "Device Admin is OFF."
                }
                dpm.lockNow()
                true to "Screen locked via Device Admin."
            } catch (e: Exception) {
                false to "Device Admin lock failed: ${e.localizedMessage ?: e.javaClass.simpleName}"
            }
        }

        fun openActivationScreen(context: Context) {
            try {
                if (isAdminActive(context)) {
                    val intent = Intent(Settings.ACTION_SECURITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                } else {
                    val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName(context))
                        putExtra(
                            DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "Allows Electron AI to lock your screen instantly when you say 'lock screen'. No wipe or password access is requested."
                        )
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            } catch (_: Exception) {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Exception) {
                }
            }
        }
    }
}
