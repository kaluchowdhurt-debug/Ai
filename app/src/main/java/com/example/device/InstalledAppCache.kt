package com.example.device

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class CachedAppEntry(
    val packageName: String,
    val displayLabel: String,
    val normalizedLabel: String,
    val compactLabel: String
)

sealed interface StrictAppMatchResult {
    data class Found(val entry: CachedAppEntry) : StrictAppMatchResult
    data class Ambiguous(val query: String, val options: List<CachedAppEntry>) : StrictAppMatchResult
    data class NotFound(val query: String) : StrictAppMatchResult
}

/**
 * Startup-cached installed app index with strict exact-name & multilingual alias matching
 * (English, Hinglish, and Hindi script). Never guesses fuzzily and never falls back to a browser.
 */
object InstalledAppCache {
    private const val TAG = "ElectronPerf"

    @Volatile
    private var cachedApps: List<CachedAppEntry> = emptyList()

    @Volatile
    private var cacheReady: Boolean = false

    @Volatile
    private var lastLoadedAtMs: Long = 0L

    private val lock = Any()

    // Canonical alias groups: first entry is canonical key, followed by English/Hinglish/Hindi variants and known package IDs.
    private data class AliasGroup(
        val canonical: String,
        val aliases: Set<String>,
        val packages: Set<String>
    )

    private val ALIAS_GROUPS: List<AliasGroup> = listOf(
        AliasGroup(
            canonical = "youtube",
            aliases = setOf("youtube", "yt", "you tube", "यूट्यूब", "यू ट्यूब", "यु ट्यूब", "यूटूब"),
            packages = setOf("com.google.android.youtube")
        ),
        AliasGroup(
            canonical = "whatsapp",
            aliases = setOf("whatsapp", "whats app", "wp", "व्हाट्सएप", "व्हाट्सऐप", "वाट्सएप", "वॉट्सएप", "व्हॉट्सॲप"),
            packages = setOf("com.whatsapp", "com.whatsapp.w4b")
        ),
        AliasGroup(
            canonical = "instagram",
            aliases = setOf("instagram", "insta", "ig", "इंस्टाग्राम", "इंस्टा"),
            packages = setOf("com.instagram.android")
        ),
        AliasGroup(
            canonical = "chrome",
            aliases = setOf("chrome", "google chrome", "क्रोम", "गूगल क्रोम"),
            packages = setOf("com.android.chrome")
        ),
        AliasGroup(
            canonical = "settings",
            aliases = setOf("settings", "setting", "सेटिंग्स", "सेटिंग"),
            packages = setOf("com.android.settings")
        ),
        AliasGroup(
            canonical = "camera",
            aliases = setOf("camera", "cam", "कैमरा", "केमरा"),
            packages = setOf("com.oplus.camera", "com.android.camera", "com.android.camera2", "com.google.android.GoogleCamera", "com.sec.android.app.camera")
        ),
        AliasGroup(
            canonical = "gmail",
            aliases = setOf("gmail", "g mail", "जीमेल"),
            packages = setOf("com.google.android.gm")
        ),
        AliasGroup(
            canonical = "maps",
            aliases = setOf("maps", "google maps", "map", "मैप्स", "मैप", "गूगल मैप्स", "नक्शा"),
            packages = setOf("com.google.android.apps.maps")
        ),
        AliasGroup(
            canonical = "telegram",
            aliases = setOf("telegram", "tg", "टेलीग्राम"),
            packages = setOf("org.telegram.messenger", "org.telegram.messenger.web")
        ),
        AliasGroup(
            canonical = "facebook",
            aliases = setOf("facebook", "fb", "फेसबुक"),
            packages = setOf("com.facebook.katana", "com.facebook.lite")
        ),
        AliasGroup(
            canonical = "spotify",
            aliases = setOf("spotify", "स्पॉटिफाई", "स्पोटिफाई"),
            packages = setOf("com.spotify.music")
        ),
        AliasGroup(
            canonical = "play store",
            aliases = setOf("play store", "playstore", "google play", "प्ले स्टोर", "प्लेस्टोर"),
            packages = setOf("com.android.vending")
        ),
        AliasGroup(
            canonical = "snapchat",
            aliases = setOf("snapchat", "snap", "स्नैपचैट", "स्नैप"),
            packages = setOf("com.snapchat.android")
        ),
        AliasGroup(
            canonical = "twitter",
            aliases = setOf("twitter", "x", "ट्विटर", "एक्स"),
            packages = setOf("com.twitter.android")
        ),
        AliasGroup(
            canonical = "linkedin",
            aliases = setOf("linkedin", "लिंक्डइन"),
            packages = setOf("com.linkedin.android")
        ),
        AliasGroup(
            canonical = "netflix",
            aliases = setOf("netflix", "नेटफ्लिक्स"),
            packages = setOf("com.netflix.mediaclient")
        ),
        AliasGroup(
            canonical = "hotstar",
            aliases = setOf("hotstar", "jiohotstar", "jio hotstar", "disney hotstar", "हॉटस्टार"),
            packages = setOf("in.startv.hotstar")
        ),
        AliasGroup(
            canonical = "jiocinema",
            aliases = setOf("jiocinema", "jio cinema", "जियो सिनेमा", "जिओ सिनेमा"),
            packages = setOf("com.jio.media.ondemand")
        ),
        AliasGroup(
            canonical = "flipkart",
            aliases = setOf("flipkart", "फ्लिपकार्ट"),
            packages = setOf("com.flipkart.android")
        ),
        AliasGroup(
            canonical = "amazon",
            aliases = setOf("amazon", "अमेज़न", "अमेजन"),
            packages = setOf("in.amazon.mShop.android.shopping")
        ),
        AliasGroup(
            canonical = "meesho",
            aliases = setOf("meesho", "मीशो"),
            packages = setOf("com.meesho.supply")
        ),
        AliasGroup(
            canonical = "gpay",
            aliases = setOf("gpay", "g pay", "google pay", "जीपे", "गूगल पे"),
            packages = setOf("com.google.android.apps.nbu.paisa.user")
        ),
        AliasGroup(
            canonical = "phonepe",
            aliases = setOf("phonepe", "phone pe", "फोनपे", "फ़ोनपे"),
            packages = setOf("com.phonepe.app")
        ),
        AliasGroup(
            canonical = "paytm",
            aliases = setOf("paytm", "पेटीएम"),
            packages = setOf("net.one97.paytm")
        ),
        AliasGroup(
            canonical = "chatgpt",
            aliases = setOf("chatgpt", "chat gpt", "चैटजीपीटी"),
            packages = setOf("com.openai.chatgpt")
        ),
        AliasGroup(
            canonical = "calculator",
            aliases = setOf("calculator", "calc", "कैलकुलेटर"),
            packages = setOf("com.google.android.calculator", "com.coloros.calculator", "com.sec.android.app.popupcalculator", "com.miui.calculator")
        ),
        AliasGroup(
            canonical = "calendar",
            aliases = setOf("calendar", "कैलेंडर"),
            packages = setOf("com.google.android.calendar")
        ),
        AliasGroup(
            canonical = "clock",
            aliases = setOf("clock", "alarm", "क्लॉक", "घड़ी", "अलार्म"),
            packages = setOf("com.google.android.deskclock", "com.coloros.alarmclock")
        ),
        AliasGroup(
            canonical = "messages",
            aliases = setOf("messages", "message", "sms", "मैसेज", "मैसेजेस", "संदेश"),
            packages = setOf("com.google.android.apps.messaging")
        ),
        AliasGroup(
            canonical = "phone",
            aliases = setOf("phone", "dialer", "फोन", "फ़ोन", "डायलर"),
            packages = setOf("com.google.android.dialer")
        ),
        AliasGroup(
            canonical = "photos",
            aliases = setOf("photos", "photo", "gallery", "गैलरी", "फोटो", "फ़ोटो"),
            packages = setOf("com.google.android.apps.photos", "com.coloros.gallery3d", "com.miui.gallery", "com.sec.android.gallery3d")
        ),
        AliasGroup(
            canonical = "notes",
            aliases = setOf("notes", "keep", "google keep", "नोट्स", "कीप"),
            packages = setOf("com.google.android.keep")
        ),
        AliasGroup(
            canonical = "drive",
            aliases = setOf("drive", "google drive", "ड्राइव"),
            packages = setOf("com.google.android.apps.docs")
        ),
        AliasGroup(
            canonical = "zoom",
            aliases = setOf("zoom", "ज़ूम", "जूम"),
            packages = setOf("us.zoom.videomeetings")
        ),
        AliasGroup(
            canonical = "discord",
            aliases = setOf("discord", "डिस्कॉर्ड"),
            packages = setOf("com.discord")
        )
    )

    suspend fun warmUpAsync(context: Context) = withContext(Dispatchers.IO) {
        loadAppsSync(context.applicationContext, forceRefresh = false)
    }

    fun invalidate() {
        synchronized(lock) {
            cacheReady = false
            cachedApps = emptyList()
        }
    }

    fun getCachedApps(context: Context, forceRefresh: Boolean = false): List<CachedAppEntry> {
        if (!forceRefresh && cacheReady) return cachedApps
        return loadAppsSync(context.applicationContext, forceRefresh = forceRefresh)
    }

    private fun loadAppsSync(appContext: Context, forceRefresh: Boolean): List<CachedAppEntry> {
        synchronized(lock) {
            if (!forceRefresh && cacheReady) return cachedApps
            val start = SystemClock.elapsedRealtime()
            val pm = appContext.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(launcherIntent, 0)
                }
            } catch (e: Exception) {
                Log.e(TAG, "app_cache_load_failed error=${e.localizedMessage}", e)
                return emptyList()
            }

            val seen = LinkedHashMap<String, CachedAppEntry>()
            for (info in activities) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == appContext.packageName || seen.containsKey(pkg)) continue
                val label = try {
                    info.loadLabel(pm)?.toString()?.trim().orEmpty()
                } catch (_: Exception) {
                    ""
                }.ifBlank { continue }
                val normalized = normalizeText(label)
                val compact = compactText(normalized)
                if (normalized.isNotEmpty()) {
                    seen[pkg] = CachedAppEntry(
                        packageName = pkg,
                        displayLabel = label,
                        normalizedLabel = normalized,
                        compactLabel = compact
                    )
                }
            }

            val result = seen.values.toList()
            cachedApps = result
            cacheReady = true
            lastLoadedAtMs = SystemClock.elapsedRealtime()
            val elapsed = lastLoadedAtMs - start
            Log.d(TAG, "app_cache_loaded count=${result.size} ms=$elapsed force=$forceRefresh")
            return result
        }
    }

    /**
     * Strict resolution: exact normalized label, exact compact label, or known alias group ONLY.
     * Zero fuzzy substring guesses and zero browser fallback.
     */
    fun resolveStrict(context: Context, rawQuery: String): StrictAppMatchResult {
        val normalizedQuery = normalizeText(rawQuery)
        val compactQuery = compactText(normalizedQuery)
        if (normalizedQuery.isBlank() || compactQuery.isEmpty()) {
            return StrictAppMatchResult.NotFound(rawQuery)
        }

        val apps = getCachedApps(context)
        val match = resolveFromList(apps, rawQuery, normalizedQuery, compactQuery)
        if (match is StrictAppMatchResult.NotFound) {
            // One refresh in case the user just installed the app after startup
            val refreshed = getCachedApps(context, forceRefresh = true)
            if (refreshed.size != apps.size) {
                return resolveFromList(refreshed, rawQuery, normalizedQuery, compactQuery)
            }
        }
        return match
    }

    private fun resolveFromList(
        apps: List<CachedAppEntry>,
        rawQuery: String,
        normalizedQuery: String,
        compactQuery: String
    ): StrictAppMatchResult {
        // 1. Exact label match
        val exactLabelMatches = apps.filter {
            it.normalizedLabel == normalizedQuery || (compactQuery.length >= 2 && it.compactLabel == compactQuery)
        }
        if (exactLabelMatches.size == 1) return StrictAppMatchResult.Found(exactLabelMatches.first())
        if (exactLabelMatches.size > 1) return StrictAppMatchResult.Ambiguous(rawQuery, exactLabelMatches)

        // 2. Known English / Hinglish / Hindi script alias match
        val group = ALIAS_GROUPS.firstOrNull { g ->
            g.aliases.any { alias ->
                val normAlias = normalizeText(alias)
                normAlias == normalizedQuery || (compactText(normAlias).isNotEmpty() && compactText(normAlias) == compactQuery)
            }
        }
        if (group != null) {
            // Prefer exact package ID from alias group
            val pkgMatches = apps.filter { it.packageName in group.packages }
            if (pkgMatches.size == 1) return StrictAppMatchResult.Found(pkgMatches.first())
            if (pkgMatches.size > 1) return StrictAppMatchResult.Found(pkgMatches.first())

            // Next check exact label match against any alias in the group (e.g. OEM Camera / Clock / Gallery)
            val normAliases = group.aliases.map { normalizeText(it) }.toSet()
            val labelMatches = apps.filter { it.normalizedLabel in normAliases }
            if (labelMatches.size == 1) return StrictAppMatchResult.Found(labelMatches.first())
            if (labelMatches.size > 1) return StrictAppMatchResult.Ambiguous(rawQuery, labelMatches)
        }

        return StrictAppMatchResult.NotFound(rawQuery)
    }

    /**
     * Kotlin-level enforcement (Requirement #8): verifies that the ORIGINAL user command
     * explicitly mentions the requested app name, its resolved label, or one of its known aliases.
     * Prevents Gemini from ever opening an app the user did not ask for.
     */
    fun commandExplicitlyNamesApp(
        userCommand: String,
        requestedAppName: String,
        resolvedEntry: CachedAppEntry? = null
    ): Boolean {
        val normCmd = normalizeText(userCommand)
        if (normCmd.isBlank()) return false
        val paddedCmd = " $normCmd "

        val candidates = LinkedHashSet<String>()
        val normReq = normalizeText(requestedAppName)
        if (normReq.isNotBlank()) candidates.add(normReq)
        resolvedEntry?.normalizedLabel?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }

        // Add all aliases belonging to the matching alias group (so Hindi script command authorizes English name and vice-versa)
        for (group in ALIAS_GROUPS) {
            val matchesGroup = group.aliases.any { alias ->
                val na = normalizeText(alias)
                na == normReq || (resolvedEntry != null && na == resolvedEntry.normalizedLabel)
            } || (resolvedEntry != null && resolvedEntry.packageName in group.packages)
            if (matchesGroup) {
                group.aliases.forEach { candidates.add(normalizeText(it)) }
            }
        }

        return candidates.any { candidate ->
            if (candidate.length == 1) {
                // Single-letter aliases like "x" must match as a standalone token only
                paddedCmd.contains(" $candidate ")
            } else {
                paddedCmd.contains(" $candidate ") ||
                    Regex("(^|\\s)${Regex.escape(candidate)}(\\s|$)").containsMatchIn(normCmd)
            }
        }
    }

    fun normalizeText(raw: String): String {
        return raw
            .lowercase(Locale.ROOT)
            .replace(Regex("[.,?!।;:\"'()\\[\\]{}\\-_/]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun compactText(normalized: String): String {
        return normalized.replace(Regex("\\s+"), "")
    }
}
