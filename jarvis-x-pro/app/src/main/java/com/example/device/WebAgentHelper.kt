package com.example.device

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import okhttp3.HttpUrl.Companion.toHttpUrl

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
        val lower = prompt.lowercase()
        val liveKeywords = listOf(
            "search", "google", "internet", "online", "live", "today", "aaj", "abhi", "latest",
            "current", "news", "khabar", "weather", "mausam", "price", "rate", "score", "match",
            "stock", "bitcoin", "gold rate", "petrol", "who won", "who is the current",
            "आज", "ताजा", "खबर", "मौसम", "सर्च", "इंटरनेट",
            "আজকের", "খবর", "আবহাওয়া", "সার্চ"
        )
        return liveKeywords.any { lower.contains(it) }
    }

    suspend fun fetchPublicWebPage(rawUrl: String): WebFetchResult {
        val url = JarvisHttp.url(rawUrl)
            ?: return WebFetchResult("", "", "", false, "A public HTTPS URL is required.")
        return try {
            JarvisHttp.get(url) { response, _ ->
                val body = JarvisHttp.readText(response, 60_000)
                val title = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                    .find(body)?.groupValues?.get(1)?.let(::stripHtmlToReadableText).orEmpty()
                val excerpt = if (response.body?.contentType()?.subtype?.contains("html") == true) {
                    stripHtmlToReadableText(body).take(4500)
                } else body.take(4500)
                WebFetchResult(response.request.url.toString(), title, excerpt, excerpt.isNotBlank(), 
                    if (excerpt.isBlank()) "No readable text was returned." else null)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            WebFetchResult(url.toString(), "", "", false, "Could not read this public web page.")
        }
    }

    suspend fun searchPublicWeb(query: String): String? {
        val terms = query.trim().take(180)
        if (terms.isBlank()) return null
        val instant = "https://api.duckduckgo.com/".toHttpUrl().newBuilder()
            .addQueryParameter("q", terms)
            .addQueryParameter("format", "json")
            .addQueryParameter("no_html", "1")
            .build()
        try {
            val result = JarvisHttp.get(instant) { response, _ ->
                JSONObject(JarvisHttp.readText(response, 48_000))
            }
            val lines = buildList {
                listOf(result.optString("Answer"), result.optString("AbstractText"), result.optString("AbstractURL"))
                    .filter { it.isNotBlank() }.forEach(::add)
                val related = result.optJSONArray("RelatedTopics")
                if (related != null) {
                    for (i in 0 until minOf(related.length(), 5)) {
                        related.optJSONObject(i)?.optString("Text")?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            if (lines.isNotEmpty()) return lines.joinToString("\n").take(3200)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The HTML endpoint is a safe alternate source for the same public lookup.
        }
        val listings = "https://html.duckduckgo.com/html/".toHttpUrl().newBuilder()
            .addQueryParameter("q", terms).build()
        return try {
            JarvisHttp.get(listings) { response, _ -> JarvisHttp.readText(response, 48_000) }
                .let { html ->
                    Regex("class=\\\"result__snippet[^\\\"]*\\\"[^>]*>([\\s\\S]*?)</", RegexOption.IGNORE_CASE)
                        .findAll(html).take(5).map { stripHtmlToReadableText(it.groupValues[1]) }
                        .filter { it.isNotBlank() }.joinToString("\n").take(3200).ifBlank { null }
                }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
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
