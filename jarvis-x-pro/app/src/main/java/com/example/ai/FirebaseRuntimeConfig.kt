package com.example.ai

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.json.JSONObject

private const val TAG = "FirebaseRuntimeConfig"
private const val PREFS_NAME = "electron_firebase_runtime_config"
private const val KEY_APP_ID = "app_id"
private const val KEY_API_KEY = "api_key"
private const val KEY_PROJECT_ID = "project_id"
private const val KEY_GCM_SENDER_ID = "gcm_sender_id"
private const val KEY_STORAGE_BUCKET = "storage_bucket"

/**
 * Supports initializing FirebaseApp at runtime from a user-imported google-services.json file
 * if the APK was built externally (e.g. GitHub Actions) without bundling app/google-services.json.
 * Never embeds or hardcodes any credentials in the application binary.
 */
object FirebaseRuntimeConfig {

    fun initializeFromSavedConfig(context: Context): FirebaseApp? {
        val appContext = context.applicationContext
        val existing = FirebaseApp.getApps(appContext).firstOrNull()
        if (existing != null) return existing

        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val appId = prefs.getString(KEY_APP_ID, null).orEmpty()
        val apiKey = prefs.getString(KEY_API_KEY, null).orEmpty()
        val projectId = prefs.getString(KEY_PROJECT_ID, null).orEmpty()
        val gcmSenderId = prefs.getString(KEY_GCM_SENDER_ID, null).orEmpty()
        val storageBucket = prefs.getString(KEY_STORAGE_BUCKET, null).orEmpty()

        if (appId.isBlank() || apiKey.isBlank() || projectId.isBlank()) {
            return null
        }

        return try {
            val builder = FirebaseOptions.Builder()
                .setApplicationId(appId)
                .setApiKey(apiKey)
                .setProjectId(projectId)
            if (gcmSenderId.isNotBlank()) builder.setGcmSenderId(gcmSenderId)
            if (storageBucket.isNotBlank()) builder.setStorageBucket(storageBucket)
            FirebaseApp.initializeApp(appContext, builder.build())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize FirebaseApp from imported config", e)
            null
        }
    }

    fun importFromUri(context: Context, uri: Uri): Result<String> {
        return try {
            val appContext = context.applicationContext
            val rawJson = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                stream.bufferedReader().readText()
            }.orEmpty().trim()

            if (rawJson.isBlank()) {
                return Result.failure(IllegalArgumentException("Selected file is empty."))
            }

            val root = JSONObject(rawJson)
            val projectInfo = root.optJSONObject("project_info")
                ?: return Result.failure(IllegalArgumentException("Invalid google-services.json: missing project_info."))

            val projectId = projectInfo.optString("project_id", "").trim()
            val gcmSenderId = projectInfo.optString("project_number", "").trim()
            val storageBucket = projectInfo.optString("storage_bucket", "").trim()

            val clients = root.optJSONArray("client")
                ?: return Result.failure(IllegalArgumentException("Invalid google-services.json: missing client list."))

            var matchedClient: JSONObject? = null
            var fallbackClient: JSONObject? = null

            for (i in 0 until clients.length()) {
                val client = clients.optJSONObject(i) ?: continue
                if (fallbackClient == null) fallbackClient = client
                val pkg = client.optJSONObject("client_info")
                    ?.optJSONObject("android_client_info")
                    ?.optString("package_name", "")
                    .orEmpty()
                if (pkg.equals(appContext.packageName, ignoreCase = true)) {
                    matchedClient = client
                    break
                }
            }

            val chosen = matchedClient ?: fallbackClient
                ?: return Result.failure(IllegalArgumentException("No Android client found in google-services.json."))

            val appId = chosen.optJSONObject("client_info")
                ?.optString("mobilesdk_app_id", "")
                .orEmpty()
                .trim()
            val apiKey = chosen.optJSONArray("api_key")
                ?.optJSONObject(0)
                ?.optString("current_key", "")
                .orEmpty()
                .trim()

            if (projectId.isBlank() || appId.isBlank() || apiKey.isBlank()) {
                return Result.failure(
                    IllegalArgumentException("google-services.json is missing project_id, mobilesdk_app_id, or api_key.")
                )
            }

            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putString(KEY_APP_ID, appId)
                .putString(KEY_API_KEY, apiKey)
                .putString(KEY_PROJECT_ID, projectId)
                .putString(KEY_GCM_SENDER_ID, gcmSenderId)
                .putString(KEY_STORAGE_BUCKET, storageBucket)
                .commit()

            val app = initializeFromSavedConfig(appContext)
                ?: return Result.failure(IllegalStateException("Could not initialize FirebaseApp with imported file."))

            configureAppCheck(appContext, null)
            Log.d(TAG, "Successfully imported and initialized Firebase project: ${app.options.projectId}")
            Result.success(projectId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import google-services.json", e)
            Result.failure(e)
        }
    }
}
