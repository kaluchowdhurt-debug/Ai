package com.example.device

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight persistent on-device nickname store backed by SharedPreferences JSON.
 * Maps packageName -> list of user-defined nicknames (lowercased/normalized on lookup).
 * Survives app closes and device restarts without requiring database migrations.
 */
object AppNicknameStore {
    private const val PREFS_NAME = "electron_app_nicknames_prefs"
    private const val KEY_MAP = "package_nicknames_json"

    private val lock = Any()

    @Volatile
    private var loaded = false

    private val _nicknamesFlow = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val nicknamesFlow: StateFlow<Map<String, List<String>>> = _nicknamesFlow.asStateFlow()

    fun ensureLoaded(context: Context): Map<String, List<String>> {
        if (loaded) return _nicknamesFlow.value
        synchronized(lock) {
            if (loaded) return _nicknamesFlow.value
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_MAP, null).orEmpty()
            val parsed = parseJson(raw)
            _nicknamesFlow.value = parsed
            loaded = true
            return parsed
        }
    }

    fun getNicknames(context: Context, packageName: String): List<String> {
        return ensureLoaded(context)[packageName].orEmpty()
    }

    fun setNicknames(context: Context, packageName: String, nicknames: List<String>) {
        val cleaned = nicknames
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { InstalledAppCache.normalizeText(it) }
            .take(12)
        synchronized(lock) {
            val current = ensureLoaded(context).toMutableMap()
            if (cleaned.isEmpty()) {
                current.remove(packageName)
            } else {
                current[packageName] = cleaned
            }
            _nicknamesFlow.value = current.toMap()
            persist(context.applicationContext, current)
        }
    }

    fun addNickname(context: Context, packageName: String, nickname: String) {
        val trimmed = nickname.trim()
        if (trimmed.isEmpty()) return
        val existing = getNicknames(context, packageName)
        val normNew = InstalledAppCache.normalizeText(trimmed)
        if (normNew.isBlank()) return
        if (existing.any { InstalledAppCache.normalizeText(it) == normNew }) return
        setNicknames(context, packageName, existing + trimmed)
    }

    fun parseCommaSeparated(raw: String): List<String> {
        return raw.split(',', '\n', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { InstalledAppCache.normalizeText(it) }
    }

    private fun persist(appContext: Context, map: Map<String, List<String>>) {
        val root = JSONObject()
        for ((pkg, list) in map) {
            if (list.isNotEmpty()) {
                val arr = JSONArray()
                list.forEach { arr.put(it) }
                root.put(pkg, arr)
            }
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MAP, root.toString())
            .apply()
    }

    private fun parseJson(raw: String): Map<String, List<String>> {
        if (raw.isBlank()) return emptyMap()
        return try {
            val root = JSONObject(raw)
            val out = LinkedHashMap<String, List<String>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val pkg = keys.next()
                val arr = root.optJSONArray(pkg) ?: continue
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) list.add(v)
                }
                if (list.isNotEmpty()) out[pkg] = list
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
