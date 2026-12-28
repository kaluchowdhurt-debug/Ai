package com.example.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

data class CachedAppEntry(
    val packageName: String,
    val displayLabel: String,
    val normalizedLabel: String,
    val compactLabel: String,
    val nicknames: List<String> = emptyList()
)

data class PendingAppDisambiguation(
    val query: String,
    val options: List<CachedAppEntry>,
    val remainingCommand: String? = null
)

sealed interface StrictAppMatchResult {
    data class Found(val entry: CachedAppEntry, val matchSource: String = "exact") : StrictAppMatchResult
    data class Ambiguous(val query: String, val options: List<CachedAppEntry>) : StrictAppMatchResult
    data class NotFound(val query: String) : StrictAppMatchResult
}

/**
 * Startup-cached installed app index with:
 * - Dynamic reload via ACTION_PACKAGE_ADDED / REMOVED / REPLACED / CHANGED receiver
 * - Persistent custom nicknames (via AppNicknameStore)
 * - Strict matching order (ignoring case, spaces, punctuation):
 *     1) Saved custom nickname
 *     2) Exact app name or built-in English/Hinglish/Hindi alias
 *     3) Partial name match if EXACTLY one app matches
 *     4) Otherwise top-3 Ambiguous list for user tap (saving choice as persistent nickname)
 * - Never guesses blindly and never falls back to a browser.
 */
object InstalledAppCache {
    private const val TAG = "ElectronPerf"
    const val MAX_DISAMBIGUATION_CHOICES = 3

    @Volatile
    private var cachedApps: List<CachedAppEntry> = emptyList()

    @Volatile
    private var cacheReady: Boolean = false

    @Volatile
    private var lastLoadedAtMs: Long = 0L

    private val lock = Any()
    private val receiverRefCount = AtomicInteger(0)
    private var packageReceiver: BroadcastReceiver? = null

    private val _appsFlow = MutableStateFlow<List<CachedAppEntry>>(emptyList())
    val appsFlow: StateFlow<List<CachedAppEntry>> = _appsFlow.asStateFlow()

    private val _pendingDisambiguation = MutableStateFlow<PendingAppDisambiguation?>(null)
    val pendingDisambiguation: StateFlow<PendingAppDisambiguation?> = _pendingDisambiguation.asStateFlow()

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

    suspend fun refreshAsync(context: Context): List<CachedAppEntry> = withContext(Dispatchers.IO) {
        loadAppsSync(context.applicationContext, forceRefresh = true)
    }

    fun registerPackageReceiver(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            receiverRefCount.incrementAndGet()
            if (packageReceiver != null) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    val pkg = intent.data?.schemeSpecificPart.orEmpty()
                    Log.d(TAG, "package_broadcast action=$action pkg=$pkg")
                    loadAppsSync(appContext, forceRefresh = true)
                    ElectronTouchAccessibilityService.recordLog(
                        "Apps",
                        "SYNC",
                        "Reloaded app list (${cachedApps.size} apps)"
                    )
                }
            }
            try {
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                packageReceiver = receiver
                Log.d(TAG, "package_receiver_registered")
            } catch (e: Exception) {
                Log.w(TAG, "package_receiver_register_failed msg=${e.localizedMessage}")
            }
        }
    }

    fun unregisterPackageReceiver(context: Context) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (receiverRefCount.decrementAndGet() > 0) return
            receiverRefCount.set(0)
            val receiver = packageReceiver ?: return
            packageReceiver = null
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }

    fun invalidate() {
        synchronized(lock) {
            cacheReady = false
            cachedApps = emptyList()
            _appsFlow.value = emptyList()
        }
    }

    fun getCachedApps(context: Context, forceRefresh: Boolean = false): List<CachedAppEntry> {
        if (!forceRefresh && cacheReady) return cachedApps
        return loadAppsSync(context.applicationContext, forceRefresh = forceRefresh)
    }

    fun setNicknames(context: Context, packageName: String, nicknames: List<String>) {
        AppNicknameStore.setNicknames(context, packageName, nicknames)
        syncNicknamesIntoCache(context.applicationContext)
    }

    fun addNickname(context: Context, packageName: String, nickname: String) {
        AppNicknameStore.addNickname(context, packageName, nickname)
        syncNicknamesIntoCache(context.applicationContext)
    }

    fun publishDisambiguation(
        query: String,
        options: List<CachedAppEntry>,
        remainingCommand: String? = null
    ) {
        val top3 = options.distinctBy { it.packageName }.take(MAX_DISAMBIGUATION_CHOICES)
        if (top3.isEmpty()) {
            _pendingDisambiguation.value = null
            return
        }
        _pendingDisambiguation.value = PendingAppDisambiguation(
            query = query.trim(),
            options = top3,
            remainingCommand = remainingCommand
        )
    }

    fun clearDisambiguation() {
        _pendingDisambiguation.value = null
    }

    fun learnNicknameAndClear(context: Context, entry: CachedAppEntry, queryToSave: String) {
        val clean = queryToSave.trim()
        if (clean.isNotEmpty()) {
            addNickname(context, entry.packageName, clean)
        }
        _pendingDisambiguation.value = null
    }

    private fun syncNicknamesIntoCache(appContext: Context) {
        val nicknameMap = AppNicknameStore.ensureLoaded(appContext)
        synchronized(lock) {
            if (!cacheReady) return
            val updated = cachedApps.map { entry ->
                entry.copy(nicknames = nicknameMap[entry.packageName].orEmpty())
            }
            cachedApps = updated
            _appsFlow.value = updated
        }
    }

    private fun loadAppsSync(appContext: Context, forceRefresh: Boolean): List<CachedAppEntry> {
        synchronized(lock) {
            if (!forceRefresh && cacheReady) return cachedApps
            val start = SystemClock.elapsedRealtime()
            val pm = appContext.packageManager
            val nicknameMap = AppNicknameStore.ensureLoaded(appContext)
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
                }.ifBlank { pkg.substringAfterLast('.') }
                val normalized = normalizeText(label)
                val compact = compactText(normalized)
                if (normalized.isNotEmpty()) {
                    seen[pkg] = CachedAppEntry(
                        packageName = pkg,
                        displayLabel = label,
                        normalizedLabel = normalized,
                        compactLabel = compact,
                        nicknames = nicknameMap[pkg].orEmpty()
                    )
                }
            }

            val result = seen.values.sortedBy { it.displayLabel.lowercase(Locale.ROOT) }
            cachedApps = result
            cacheReady = true
            _appsFlow.value = result
            lastLoadedAtMs = SystemClock.elapsedRealtime()
            val elapsed = lastLoadedAtMs - start
            Log.d(TAG, "app_cache_loaded count=${result.size} ms=$elapsed force=$forceRefresh")
            return result
        }
    }

    /**
     * Strict resolution ignoring case, spaces, and punctuation:
     * 1. Saved custom nickname
     * 2. Exact app name
     * 3. Known English / Hinglish / Hindi script alias group
     * 4. Partial name match if EXACTLY ONE app matches
     * 5. Otherwise top-3 Ambiguous list for user tap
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
            // One refresh in case an app was just installed before broadcast delivery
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
        // 1. Saved persistent custom nickname match (exact normalized / compact)
        val nicknameMatches = apps.filter { entry ->
            entry.nicknames.any { nick ->
                val nNorm = normalizeText(nick)
                val nCompact = compactText(nNorm)
                nNorm == normalizedQuery || (compactQuery.length >= 2 && nCompact == compactQuery)
            }
        }
        if (nicknameMatches.size == 1) {
            return StrictAppMatchResult.Found(nicknameMatches.first(), matchSource = "nickname")
        }
        if (nicknameMatches.size > 1) {
            return StrictAppMatchResult.Ambiguous(rawQuery, nicknameMatches.take(MAX_DISAMBIGUATION_CHOICES))
        }

        // 2. Exact display name match (case, spaces, punctuation ignored)
        val exactLabelMatches = apps.filter {
            it.normalizedLabel == normalizedQuery || (compactQuery.length >= 2 && it.compactLabel == compactQuery)
        }
        if (exactLabelMatches.size == 1) {
            return StrictAppMatchResult.Found(exactLabelMatches.first(), matchSource = "exact")
        }
        if (exactLabelMatches.size > 1) {
            return StrictAppMatchResult.Ambiguous(rawQuery, exactLabelMatches.take(MAX_DISAMBIGUATION_CHOICES))
        }

        // 3. Known English / Hinglish / Hindi script alias group match
        val group = ALIAS_GROUPS.firstOrNull { g ->
            g.aliases.any { alias ->
                val normAlias = normalizeText(alias)
                normAlias == normalizedQuery || (compactText(normAlias).isNotEmpty() && compactText(normAlias) == compactQuery)
            }
        }
        if (group != null) {
            val pkgMatches = apps.filter { it.packageName in group.packages }
            if (pkgMatches.isNotEmpty()) {
                return StrictAppMatchResult.Found(pkgMatches.first(), matchSource = "alias")
            }
            val normAliases = group.aliases.map { normalizeText(it) }.toSet()
            val labelMatches = apps.filter { it.normalizedLabel in normAliases }
            if (labelMatches.size == 1) {
                return StrictAppMatchResult.Found(labelMatches.first(), matchSource = "alias")
            }
            if (labelMatches.size > 1) {
                return StrictAppMatchResult.Ambiguous(rawQuery, labelMatches.take(MAX_DISAMBIGUATION_CHOICES))
            }
        }

        // 4. Partial name match (returns Found ONLY if exactly 1 app matches; else top 3 Ambiguous)
        if (compactQuery.length >= 2) {
            val partialScored = apps.mapNotNull { entry ->
                val score = scorePartialMatch(entry, normalizedQuery, compactQuery)
                if (score > 0) entry to score else null
            }.sortedWith(
                compareByDescending<Pair<CachedAppEntry, Int>> { it.second }
                    .thenBy { it.first.displayLabel.length }
                    .thenBy { it.first.displayLabel.lowercase(Locale.ROOT) }
            )
            if (partialScored.size == 1) {
                return StrictAppMatchResult.Found(partialScored.first().first, matchSource = "partial")
            }
            if (partialScored.size > 1) {
                return StrictAppMatchResult.Ambiguous(
                    rawQuery,
                    partialScored.take(MAX_DISAMBIGUATION_CHOICES).map { it.first }
                )
            }
        }

        return StrictAppMatchResult.NotFound(rawQuery)
    }

    private fun scorePartialMatch(
        entry: CachedAppEntry,
        normQuery: String,
        compactQuery: String
    ): Int {
        var best = 0
        val label = entry.normalizedLabel
        val compact = entry.compactLabel
        when {
            label.startsWith(normQuery) -> best = maxOf(best, 100)
            compact.startsWith(compactQuery) -> best = maxOf(best, 92)
            label.split(' ').any { it.startsWith(normQuery) } -> best = maxOf(best, 85)
            label.contains(normQuery) -> best = maxOf(best, 75)
            compact.contains(compactQuery) -> best = maxOf(best, 68)
        }
        for (nick in entry.nicknames) {
            val nNorm = normalizeText(nick)
            val nCompact = compactText(nNorm)
            when {
                nNorm.startsWith(normQuery) -> best = maxOf(best, 98)
                nCompact.startsWith(compactQuery) -> best = maxOf(best, 90)
                nNorm.contains(normQuery) || nCompact.contains(compactQuery) -> best = maxOf(best, 78)
            }
        }
        return best
    }

    /**
     * Kotlin-level enforcement: verifies that the ORIGINAL user command explicitly mentions
     * the requested app name, its resolved label, a saved custom nickname, or a known alias.
     */
    fun commandExplicitlyNamesApp(
        userCommand: String,
        requestedAppName: String,
        resolvedEntry: CachedAppEntry? = null
    ): Boolean {
        val normCmd = normalizeText(userCommand)
        if (normCmd.isBlank()) return false
        val paddedCmd = " $normCmd "
        val compactCmd = compactText(normCmd)

        val candidates = LinkedHashSet<String>()
        val normReq = normalizeText(requestedAppName)
        if (normReq.isNotBlank()) candidates.add(normReq)
        resolvedEntry?.normalizedLabel?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
        resolvedEntry?.nicknames?.forEach { nick ->
            val nn = normalizeText(nick)
            if (nn.isNotBlank()) candidates.add(nn)
        }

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
                paddedCmd.contains(" $candidate ")
            } else {
                paddedCmd.contains(" $candidate ") ||
                    Regex("(^|\\s)${Regex.escape(candidate)}(\\s|$)").containsMatchIn(normCmd) ||
                    (compactText(candidate).length >= 3 && compactCmd.contains(compactText(candidate)))
            }
        }
    }

    fun normalizeText(raw: String): String {
        return raw
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun compactText(normalized: String): String {
        return normalized.replace(Regex("\\s+"), "")
    }
}
