package com.example.device

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class PhraseCorrection(
    val wrongPhrase: String,
    val correctedCommand: String,
    val hitCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

data class AppStrategyProfile(
    val packageName: String,
    val preferredScroll: String = "gesture", // "gesture" or "node"
    val preferredTap: String = "node_click", // "node_click", "bounds_tap", "reveal_then_tap"
    val scrollWins: Int = 0,
    val tapWins: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

data class ErrorStat(
    val category: String,
    val count: Int,
    val lastMessage: String,
    val lastSeenAt: String,
    val fixTitle: String,
    val fixTarget: String // "accessibility", "write_settings", "dnd_policy", "microphone", "device_admin", "battery", "overlay", "contacts", "phone", "grid", "none"
)

data class SelfHealLesson(
    val id: Long,
    val timestamp: String,
    val command: String,
    val targetPackage: String,
    val category: String,
    val attemptsUsed: Int,
    val strategyUsed: String,
    val outcome: String, // "AUTO_FIXED", "LEARNED", "REPAIRED", "NEEDS_PERMISSION", "FAILED"
    val detail: String
)

data class EngineHealthSnapshot(
    val speechStatus: String = "IDLE",
    val ttsStatus: String = "IDLE",
    val audioStatus: String = "READY",
    val accessibilityStatus: String = "OFF",
    val totalAutoRepairs: Int = 0,
    val totalAutoFixes: Int = 0,
    val lastRepairText: String = "",
    val lastRepairTime: String = ""
)

data class ErrorClassification(
    val category: String,
    val fixTitle: String,
    val fixTarget: String,
    val spokenHint: String,
    val isRetryable: Boolean
)

sealed interface VoiceCorrectionFeedback {
    data class ReplaceWith(val correctedCommand: String) : VoiceCorrectionFeedback
    data object UndoAndAsk : VoiceCorrectionFeedback
}

/**
 * Real, safe, persistent on-device Self-Healing & Adaptive Learning Engine.
 * - Never dynamically modifies/loads APK code (Play-safe, zero DCL).
 * - Learns phrase corrections, per-app winning scroll/tap strategies, and repeated error diagnostics.
 * - Tracks live Speech / TTS / Audio / Accessibility health and auto-repair history.
 */
object SelfHealEngine {

    const val MAX_AUTO_RETRIES = 2 // max 3 total attempts per command

    private const val PREFS_NAME = "electron_self_heal_store"
    private const val KEY_CORRECTIONS = "phrase_corrections_json"
    private const val KEY_STRATEGIES = "app_strategies_json"
    private const val KEY_ERROR_STATS = "error_stats_json"
    private const val KEY_LESSONS = "lessons_json"
    private const val KEY_REPAIR_COUNT = "total_repair_count"
    private const val KEY_AUTOFIX_COUNT = "total_autofix_count"
    private const val MAX_LESSONS = 60

    private val idCounter = AtomicLong(1L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    @Volatile
    private var loaded = false

    private val _corrections = MutableStateFlow<List<PhraseCorrection>>(emptyList())
    val corrections: StateFlow<List<PhraseCorrection>> = _corrections.asStateFlow()

    private val _strategies = MutableStateFlow<List<AppStrategyProfile>>(emptyList())
    val strategies: StateFlow<List<AppStrategyProfile>> = _strategies.asStateFlow()

    private val _errorStats = MutableStateFlow<List<ErrorStat>>(emptyList())
    val errorStats: StateFlow<List<ErrorStat>> = _errorStats.asStateFlow()

    private val _lessons = MutableStateFlow<List<SelfHealLesson>>(emptyList())
    val lessons: StateFlow<List<SelfHealLesson>> = _lessons.asStateFlow()

    private val _health = MutableStateFlow(EngineHealthSnapshot())
    val health: StateFlow<EngineHealthSnapshot> = _health.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _corrections.value = decodeCorrections(prefs.getString(KEY_CORRECTIONS, null))
        _strategies.value = decodeStrategies(prefs.getString(KEY_STRATEGIES, null))
        _errorStats.value = decodeErrorStats(prefs.getString(KEY_ERROR_STATS, null))
        _lessons.value = decodeLessons(prefs.getString(KEY_LESSONS, null))
        val repairs = prefs.getInt(KEY_REPAIR_COUNT, 0)
        val fixes = prefs.getInt(KEY_AUTOFIX_COUNT, 0)
        val maxLessonId = _lessons.value.maxOfOrNull { it.id } ?: 0L
        if (maxLessonId >= idCounter.get()) idCounter.set(maxLessonId + 1L)
        _health.value = _health.value.copy(
            totalAutoRepairs = repairs,
            totalAutoFixes = fixes,
            accessibilityStatus = if (ElectronTouchAccessibilityService.isConnected.value) "ON" else "OFF"
        )
        loaded = true
    }

    // ─── Phrase Correction Memory ────────────────────────────────────────────

    fun resolvePhraseCorrection(context: Context, rawCommand: String): String? {
        init(context)
        val norm = InstalledAppCache.normalizeText(rawCommand)
        if (norm.isBlank()) return null
        val list = _corrections.value
        val idx = list.indexOfFirst { InstalledAppCache.normalizeText(it.wrongPhrase) == norm }
        if (idx < 0) return null
        val entry = list[idx]
        val updated = list.toMutableList().apply {
            this[idx] = entry.copy(hitCount = entry.hitCount + 1)
        }
        _corrections.value = updated
        persistCorrections(context, updated)
        Log.i("ElectronSelfHeal", "phrase_correction_hit wrong=\"${entry.wrongPhrase}\" -> \"${entry.correctedCommand}\"")
        return entry.correctedCommand
    }

    fun savePhraseCorrection(context: Context, wrongPhrase: String, correctedCommand: String) {
        init(context)
        val cleanWrong = wrongPhrase.trim()
        val cleanRight = correctedCommand.trim()
        if (cleanWrong.isBlank() || cleanRight.isBlank()) return
        val normWrong = InstalledAppCache.normalizeText(cleanWrong)
        val normRight = InstalledAppCache.normalizeText(cleanRight)
        if (normWrong.isBlank() || normWrong == normRight) return

        val current = _corrections.value.toMutableList()
        val existingIdx = current.indexOfFirst { InstalledAppCache.normalizeText(it.wrongPhrase) == normWrong }
        if (existingIdx >= 0) {
            current[existingIdx] = current[existingIdx].copy(
                correctedCommand = cleanRight,
                createdAt = System.currentTimeMillis()
            )
        } else {
            current.add(0, PhraseCorrection(wrongPhrase = cleanWrong, correctedCommand = cleanRight))
        }
        val trimmed = current.take(80)
        _corrections.value = trimmed
        persistCorrections(context, trimmed)
        addLesson(
            context = context,
            command = cleanWrong,
            targetPackage = ElectronTouchAccessibilityService.foregroundExternalPackage(),
            category = "USER_CORRECTION",
            attemptsUsed = 1,
            strategyUsed = "saved_phrase",
            outcome = "LEARNED",
            detail = "Learned: \"$cleanWrong\" → \"$cleanRight\""
        )
    }

    fun removePhraseCorrection(context: Context, wrongPhrase: String) {
        init(context)
        val norm = InstalledAppCache.normalizeText(wrongPhrase)
        val updated = _corrections.value.filterNot { InstalledAppCache.normalizeText(it.wrongPhrase) == norm }
        _corrections.value = updated
        persistCorrections(context, updated)
    }

    // ─── Per-App Adaptive Scroll & Tap Strategy Memory ───────────────────────

    fun preferredScrollMethod(context: Context, packageName: String): String {
        init(context)
        if (packageName.isBlank()) return "gesture"
        return _strategies.value.firstOrNull { it.packageName == packageName }?.preferredScroll ?: "gesture"
    }

    fun preferredTapMethod(context: Context, packageName: String): String {
        init(context)
        if (packageName.isBlank()) return "node_click"
        return _strategies.value.firstOrNull { it.packageName == packageName }?.preferredTap ?: "node_click"
    }

    fun recordScrollSuccess(context: Context, packageName: String, method: String) {
        init(context)
        if (packageName.isBlank()) return
        val normMethod = if (method == "node") "node" else "gesture"
        val current = _strategies.value.toMutableList()
        val idx = current.indexOfFirst { it.packageName == packageName }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(
                preferredScroll = normMethod,
                scrollWins = prev.scrollWins + 1,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            current.add(0, AppStrategyProfile(packageName = packageName, preferredScroll = normMethod, scrollWins = 1))
        }
        val trimmed = current.sortedByDescending { it.updatedAt }.take(50)
        _strategies.value = trimmed
        persistStrategies(context, trimmed)
    }

    fun recordTapSuccess(context: Context, packageName: String, method: String) {
        init(context)
        if (packageName.isBlank()) return
        val current = _strategies.value.toMutableList()
        val idx = current.indexOfFirst { it.packageName == packageName }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(
                preferredTap = method,
                tapWins = prev.tapWins + 1,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            current.add(0, AppStrategyProfile(packageName = packageName, preferredTap = method, tapWins = 1))
        }
        val trimmed = current.sortedByDescending { it.updatedAt }.take(50)
        _strategies.value = trimmed
        persistStrategies(context, trimmed)
    }

    fun removeAppStrategy(context: Context, packageName: String) {
        init(context)
        val updated = _strategies.value.filterNot { it.packageName == packageName }
        _strategies.value = updated
        persistStrategies(context, updated)
    }

    // ─── Mistake Classifier & Repeated Error Diagnostics ─────────────────────

    fun classifyFailure(rawDetail: String): ErrorClassification {
        val lower = rawDetail.lowercase()
        return when {
            "password" in lower || "otp" in lower || "cvv" in lower || "blocked for security" in lower ||
                "confirmation required" in lower || "confirm to" in lower || "didn't ask for it" in lower ->
                ErrorClassification(
                    category = "SAFETY_GUARD",
                    fixTitle = "Protected by Safety Rule",
                    fixTarget = "none",
                    spokenHint = "Safety check ne is action ko roka hai.",
                    isRetryable = false
                )
            "accessibility" in lower && ("off" in lower || "enable" in lower || "first" in lower) ->
                ErrorClassification(
                    category = "NO_ACCESSIBILITY",
                    fixTitle = "Turn ON Accessibility Service",
                    fixTarget = "accessibility",
                    spokenHint = "Accessibility service band hai, Permissions me jaakar on karein.",
                    isRetryable = false
                )
            "modify system settings" in lower || "write settings" in lower ->
                ErrorClassification(
                    category = "NO_WRITE_SETTINGS",
                    fixTitle = "Allow Modify System Settings",
                    fixTarget = "write_settings",
                    spokenHint = "Brightness ya timeout ke liye Modify System Settings allow karein.",
                    isRetryable = false
                )
            "do not disturb" in lower || "notification policy" in lower || "dnd access" in lower ->
                ErrorClassification(
                    category = "NO_DND_POLICY",
                    fixTitle = "Allow Do Not Disturb Access",
                    fixTarget = "dnd_policy",
                    spokenHint = "Silent ya DND ke liye Do Not Disturb access on karein.",
                    isRetryable = false
                )
            "device admin" in lower ->
                ErrorClassification(
                    category = "NO_DEVICE_ADMIN",
                    fixTitle = "Activate Device Admin (Quick Lock)",
                    fixTarget = "device_admin",
                    spokenHint = "Instant lock ke liye Device Admin activate karein.",
                    isRetryable = false
                )
            "microphone" in lower || "no_mic_perm" in lower || "record_audio" in lower ->
                ErrorClassification(
                    category = "NO_MICROPHONE",
                    fixTitle = "Grant Microphone Permission",
                    fixTarget = "microphone",
                    spokenHint = "Microphone permission off hai.",
                    isRetryable = false
                )
            "recognizer_busy" in lower || "speech_timeout" in lower || "error_audio" in lower || "mic" in lower ->
                ErrorClassification(
                    category = "MIC_ENGINE",
                    fixTitle = "Auto-Reset Microphone Engine",
                    fixTarget = "microphone",
                    spokenHint = "Mic busy tha, engine reset kar rahi hoon.",
                    isRetryable = true
                )
            "timeout" in lower || "timed out" in lower || "503" in lower || "504" in lower || "network" in lower ->
                ErrorClassification(
                    category = "TIMEOUT_NET",
                    fixTitle = "Transient Timeout / Network",
                    fixTarget = "none",
                    spokenHint = "Response slow tha, dobara try kar rahi hoon.",
                    isRetryable = true
                )
            "429" in lower || "rate limit" in lower || "quota" in lower ->
                ErrorClassification(
                    category = "RATE_LIMIT",
                    fixTitle = "API Quota Limit (429)",
                    fixTarget = "none",
                    spokenHint = "AI limit hit hui hai, local mode use kar rahi hoon.",
                    isRetryable = false
                )
            "could not find" in lower || "not found on" in lower || "no text field" in lower ->
                ErrorClassification(
                    category = "ELEMENT_NOT_FOUND",
                    fixTitle = "Use 'Grid dikhao' for unlabeled buttons",
                    fixTarget = "grid",
                    spokenHint = "Button nahi mila, doosre tarike se dhoondh rahi hoon.",
                    isRetryable = true
                )
            "scroll" in lower || "gesture" in lower || "cancelled" in lower ->
                ErrorClassification(
                    category = "GESTURE_FAILED",
                    fixTitle = "Switch to Node Scroll Fallback",
                    fixTarget = "accessibility",
                    spokenHint = "Swipe kaam nahi kiya, alternate scroll try kar rahi hoon.",
                    isRetryable = true
                )
            "could not open" in lower || "launch intent" in lower || "no launch intent" in lower ->
                ErrorClassification(
                    category = "APP_OPEN_FAILED",
                    fixTitle = "Check App Nickname in Apps Hub",
                    fixTarget = "apps",
                    spokenHint = "App open nahi hua, doosre tarike se try kar rahi hoon.",
                    isRetryable = true
                )
            else ->
                ErrorClassification(
                    category = "GENERAL_FAILURE",
                    fixTitle = "Auto-Retry With Context",
                    fixTarget = "none",
                    spokenHint = "Pehla try fail hua, doosre tarike se fix kar rahi hoon.",
                    isRetryable = true
                )
        }
    }

    fun recordError(
        context: Context,
        command: String,
        targetPackage: String,
        rawDetail: String,
        attemptsUsed: Int
    ): ErrorClassification {
        init(context)
        val cls = classifyFailure(rawDetail)
        val nowStr = timeFmt.format(Date())

        val stats = _errorStats.value.toMutableList()
        val idx = stats.indexOfFirst { it.category == cls.category }
        if (idx >= 0) {
            val prev = stats[idx]
            stats[idx] = prev.copy(
                count = prev.count + 1,
                lastMessage = rawDetail.take(120),
                lastSeenAt = nowStr
            )
        } else {
            stats.add(
                0,
                ErrorStat(
                    category = cls.category,
                    count = 1,
                    lastMessage = rawDetail.take(120),
                    lastSeenAt = nowStr,
                    fixTitle = cls.fixTitle,
                    fixTarget = cls.fixTarget
                )
            )
        }
        val sortedStats = stats.sortedByDescending { it.count }.take(20)
        _errorStats.value = sortedStats
        persistErrorStats(context, sortedStats)

        val outcome = when {
            cls.fixTarget != "none" && cls.fixTarget != "grid" && cls.fixTarget != "apps" -> "NEEDS_PERMISSION"
            else -> "FAILED"
        }
        addLesson(
            context = context,
            command = command,
            targetPackage = targetPackage,
            category = cls.category,
            attemptsUsed = attemptsUsed,
            strategyUsed = "exhausted",
            outcome = outcome,
            detail = rawDetail.take(140)
        )
        return cls
    }

    fun recordAutoFixed(
        context: Context,
        command: String,
        targetPackage: String,
        category: String,
        attemptsUsed: Int,
        strategyUsed: String,
        detail: String
    ) {
        init(context)
        val nextCount = _health.value.totalAutoFixes + 1
        _health.value = _health.value.copy(totalAutoFixes = nextCount)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_AUTOFIX_COUNT, nextCount).apply()
        addLesson(
            context = context,
            command = command,
            targetPackage = targetPackage,
            category = category,
            attemptsUsed = attemptsUsed,
            strategyUsed = strategyUsed,
            outcome = "AUTO_FIXED",
            detail = detail.take(140)
        )
    }

    fun recordEngineRepair(context: Context, engine: String, detail: String) {
        init(context)
        val nowStr = timeFmt.format(Date())
        val nextCount = _health.value.totalAutoRepairs + 1
        _health.value = _health.value.copy(
            totalAutoRepairs = nextCount,
            lastRepairText = "$engine: $detail",
            lastRepairTime = nowStr
        )
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_REPAIR_COUNT, nextCount).apply()
        addLesson(
            context = context,
            command = "Watchdog ($engine)",
            targetPackage = context.packageName,
            category = "ENGINE_REPAIR",
            attemptsUsed = 1,
            strategyUsed = "auto_reset",
            outcome = "REPAIRED",
            detail = detail.take(140)
        )
        Log.i("ElectronSelfHeal", "engine_repaired engine=$engine count=$nextCount detail=\"$detail\"")
    }

    fun updateEngineStatus(
        speechStatus: String? = null,
        ttsStatus: String? = null,
        audioStatus: String? = null,
        accessibilityStatus: String? = null
    ) {
        val cur = _health.value
        _health.value = cur.copy(
            speechStatus = speechStatus ?: cur.speechStatus,
            ttsStatus = ttsStatus ?: cur.ttsStatus,
            audioStatus = audioStatus ?: cur.audioStatus,
            accessibilityStatus = accessibilityStatus ?: cur.accessibilityStatus
        )
    }

    // ─── Voice Feedback Correction Parser ────────────────────────────────────

    fun parseVoiceCorrection(rawInput: String): VoiceCorrectionFeedback? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val norm = InstalledAppCache.normalizeText(trimmed)
        if (norm.isEmpty()) return null

        // Direct "ye nahi <right>" / "nahi <right> karo" / "actually <right>" / "matlab <right>"
        val replacePrefixes = listOf(
            "ye nahi ", "yeh nahi ", "wo nahi ", "nahi mera matlab ", "mera matlab ",
            "matlab ", "nahi actually ", "actually ", "instead ", "not that ", "correction "
        )
        for (prefix in replacePrefixes) {
            if (norm.startsWith(prefix)) {
                val rest = norm.removePrefix(prefix)
                    .replace(Regex("^(tha|hai|tha ki|ye tha|yeh tha)\\s+"), "")
                    .trim()
                if (rest.isNotBlank() && rest !in setOf("galat", "galat tha", "wrong")) {
                    return VoiceCorrectionFeedback.ReplaceWith(rest)
                }
            }
        }

        // Pure mistake feedback ("nahi ye galat tha", "wrong app", "galat hai", etc.)
        val undoPhrases = setOf(
            "nahi ye galat tha", "nahi yeh galat tha", "ye galat tha", "yeh galat tha",
            "galat tha", "galat hai", "galat", "galat app", "galat app khul gaya",
            "galat khol diya", "wrong", "wrong action", "wrong app", "that was wrong",
            "nope wrong", "nahi galat", "nahi galat tha", "mistake", "galti hui",
            "नहीं ये गलत था", "गलत था", "गलत है", "गलत ऐप"
        )
        if (norm in undoPhrases) {
            return VoiceCorrectionFeedback.UndoAndAsk
        }
        return null
    }

    fun clearLessons(context: Context) {
        init(context)
        _lessons.value = emptyList()
        _errorStats.value = emptyList()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LESSONS)
            .remove(KEY_ERROR_STATS)
            .apply()
    }

    private fun addLesson(
        context: Context,
        command: String,
        targetPackage: String,
        category: String,
        attemptsUsed: Int,
        strategyUsed: String,
        outcome: String,
        detail: String
    ) {
        val entry = SelfHealLesson(
            id = idCounter.getAndIncrement(),
            timestamp = timeFmt.format(Date()),
            command = command.take(64),
            targetPackage = targetPackage.take(64),
            category = category,
            attemptsUsed = attemptsUsed.coerceIn(1, 3),
            strategyUsed = strategyUsed.take(32),
            outcome = outcome,
            detail = detail.take(140)
        )
        val updated = (listOf(entry) + _lessons.value).take(MAX_LESSONS)
        _lessons.value = updated
        persistLessons(context, updated)
    }

    // ─── JSON Persistence Helpers ────────────────────────────────────────────

    private fun persistCorrections(context: Context, list: List<PhraseCorrection>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("wrong", c.wrongPhrase)
                put("right", c.correctedCommand)
                put("hits", c.hitCount)
                put("ts", c.createdAt)
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_CORRECTIONS, arr.toString()).apply()
    }

    private fun decodeCorrections(raw: String?): List<PhraseCorrection> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val w = o.optString("wrong").trim()
                val r = o.optString("right").trim()
                if (w.isEmpty() || r.isEmpty()) null
                else PhraseCorrection(w, r, o.optInt("hits", 0), o.optLong("ts", 0L))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistStrategies(context: Context, list: List<AppStrategyProfile>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().apply {
                put("pkg", s.packageName)
                put("scroll", s.preferredScroll)
                put("tap", s.preferredTap)
                put("sWins", s.scrollWins)
                put("tWins", s.tapWins)
                put("ts", s.updatedAt)
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_STRATEGIES, arr.toString()).apply()
    }

    private fun decodeStrategies(raw: String?): List<AppStrategyProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val pkg = o.optString("pkg").trim()
                if (pkg.isEmpty()) null
                else AppStrategyProfile(
                    pkg,
                    o.optString("scroll", "gesture"),
                    o.optString("tap", "node_click"),
                    o.optInt("sWins", 0),
                    o.optInt("tWins", 0),
                    o.optLong("ts", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistErrorStats(context: Context, list: List<ErrorStat>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("cat", e.category)
                put("cnt", e.count)
                put("msg", e.lastMessage)
                put("ts", e.lastSeenAt)
                put("title", e.fixTitle)
                put("target", e.fixTarget)
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ERROR_STATS, arr.toString()).apply()
    }

    private fun decodeErrorStats(raw: String?): List<ErrorStat> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val cat = o.optString("cat").trim()
                if (cat.isEmpty()) null
                else ErrorStat(
                    cat,
                    o.optInt("cnt", 1),
                    o.optString("msg"),
                    o.optString("ts"),
                    o.optString("title"),
                    o.optString("target", "none")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun persistLessons(context: Context, list: List<SelfHealLesson>) {
        val arr = JSONArray()
        list.forEach { l ->
            arr.put(JSONObject().apply {
                put("id", l.id)
                put("ts", l.timestamp)
                put("cmd", l.command)
                put("pkg", l.targetPackage)
                put("cat", l.category)
                put("att", l.attemptsUsed)
                put("strat", l.strategyUsed)
                put("out", l.outcome)
                put("det", l.detail)
            })
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_LESSONS, arr.toString()).apply()
    }

    private fun decodeLessons(raw: String?): List<SelfHealLesson> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                SelfHealLesson(
                    o.optLong("id", i.toLong() + 1L),
                    o.optString("ts"),
                    o.optString("cmd"),
                    o.optString("pkg"),
                    o.optString("cat"),
                    o.optInt("att", 1),
                    o.optString("strat"),
                    o.optString("out", "FAILED"),
                    o.optString("det")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
