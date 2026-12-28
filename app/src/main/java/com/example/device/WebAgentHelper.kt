package com.example.device

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebFetchResult(
    val url: String,
    val title: String,
    val excerpt: String,
    val success: Boolean,
    val error: String? = null
)

/**
 * Live Internet reader & search helper using standard HTTPS requests on Dispatchers.IO.
 * All fetched text is treated strictly as untrusted external data before passing to Gemini.
 */
object WebAgentHelper {

    private val URL_REGEX = Regex("https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+", RegexOption.IGNORE_CASE)

    fun extractFirstUrl(text: String): String? {
        return URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']', ';')
    }

    fun shouldRunLiveWebSearch(prompt: String): Boolean {
        val lower = prompt.lowercase().trim()
        // Never stall short app-open / call / settings / screen commands with web searches
        val commandWords = listOf("open ", "kholo", "khol ", "live call", "call kaat", "screen share", "scroll ", "swipe ", "volume ")
        if (lower.length < 48 && commandWords.any { lower.contains(it) }) return false

        val liveKeywords = listOf(
            "search google", "google search", "latest news", "today news", "aaj ki khabar",
            "news", "khabar", "weather", "mausam", "gold rate", "petrol price", "bitcoin price",
            "stock price", "cricket score", "live score", "match score", "who won", "who is the current",
            "ताजा खबर", "मौसम", "सर्च करो",
            "আজকের খবর", "আবহাওয়া"
        )
        return liveKeywords.any { lower.contains(it) }
    }

    suspend fun fetchPublicWebPage(rawUrl: String): WebFetchResult = withContext(Dispatchers.IO) {
        val normalizedUrl = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
            rawUrl.trim()
        } else {
            "https://${rawUrl.trim()}"
        }
        var connection: HttpURLConnection? = null
        try {
            val conn = (URL(normalizedUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 3000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "ElectronAI-Android/1.0 (Authorized Web Reader)")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain,application/json")
            }
            connection = conn
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext WebFetchResult(
                    url = normalizedUrl,
                    title = "",
                    excerpt = "",
                    success = false,
                    error = "HTTP $code from $normalizedUrl"
                )
            }
            val rawHtml = BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                var total = 0
                while (total < 60_000) {
                    val read = reader.read(buf)
                    if (read <= 0) break
                    sb.append(buf, 0, read)
                    total += read
                }
                sb.toString()
            }
            val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                .find(rawHtml)?.groupValues?.getOrNull(1)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                .orEmpty()

            val stripped = stripHtmlToReadableText(rawHtml).take(4500)
            WebFetchResult(
                url = normalizedUrl,
                title = title,
                excerpt = stripped,
                success = stripped.isNotBlank()
            )
        } catch (e: Exception) {
            WebFetchResult(
                url = normalizedUrl,
                title = "",
                excerpt = "",
                success = false,
                error = e.localizedMessage ?: "Failed to fetch URL"
            )
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Live public web lookup combining DuckDuckGo Instant Answer + Wikipedia summary for fast,
     * real-time factual grounding without requiring third-party search API keys.
     */
    suspend fun searchPublicWeb(query: String): String? = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().take(180)
        if (cleanQuery.isBlank()) return@withContext null

        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val results = StringBuilder()

        // 1. DuckDuckGo Instant Answer JSON API
        var ddgConn: HttpURLConnection? = null
        try {
            val url = URL("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
            ddgConn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5500
                requestMethod = "GET"
                setRequestProperty("User-Agent", "ElectronAI-Android/1.0")
            }
            if (ddgConn.responseCode in 200..299) {
                val body = ddgConn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val heading = json.optString("Heading").trim()
                val abstractText = json.optString("AbstractText").trim()
                val abstractUrl = json.optString("AbstractURL").trim()
                val answer = json.optString("Answer").trim()

                if (answer.isNotBlank()) {
                    results.append("Direct Answer: ").append(answer).append('\n')
                }
                if (abstractText.isNotBlank()) {
                    results.append("Summary ($heading): ").append(abstractText)
                    if (abstractUrl.isNotBlank()) results.append(" [Source: $abstractUrl]")
                    results.append('\n')
                }
                val related = json.optJSONArray("RelatedTopics")
                if (related != null) {
                    var added = 0
                    for (i in 0 until related.length()) {
                        if (added >= 4) break
                        val item = related.optJSONObject(i) ?: continue
                        val text = item.optString("Text").trim()
                        if (text.isNotBlank()) {
                            results.append("- ").append(text).append('\n')
                            added++
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            ddgConn?.disconnect()
        }

        // 2. Fallback/supplement: DuckDuckGo Lite HTML snippets for fresher web listings
        if (results.length < 180) {
            var liteConn: HttpURLConnection? = null
            try {
                val liteUrl = URL("https://html.duckduckgo.com/html/?q=$encoded")
                liteConn = (liteUrl.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 6000
                    requestMethod = "GET"
                    setRequestProperty(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36"
                    )
                }
                if (liteConn.responseCode in 200..299) {
                    val html = liteConn.inputStream.bufferedReader().use { it.readText().take(48_000) }
                    val snippetMatches = Regex(
                        "class=\"result__snippet\"[^>]*>([\\s\\S]*?)</",
                        RegexOption.IGNORE_CASE
                    ).findAll(html).take(5).toList()
                    snippetMatches.forEach { m ->
                        val cleaned = stripHtmlToReadableText(m.groupValues[1])
                        if (cleaned.isNotBlank()) {
                            results.append("- ").append(cleaned).append('\n')
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                liteConn?.disconnect()
            }
        }

        results.toString().trim().take(3200).ifBlank { null }
    }

    private fun stripHtmlToReadableText(html: String): String {
        return html
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<noscript[\\s\\S]*?</noscript>", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
