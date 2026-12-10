package com.example.device

import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Public requests use a separate, cookie-free client. Every connection resolves only public IPs. */
internal object JarvisHttp {
    private val client = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).also { addresses ->
                    if (addresses.any { !isPublic(it) }) throw UnknownHostException("Public HTTPS host required.")
                }
        })
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(40, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun url(raw: String): HttpUrl? {
        val input = raw.trim()
        val parsed = (if ("://" in input) input else "https://$input").toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
        val host = parsed.host
        if (host.contains(':') || host.matches(Regex("[\\d.]+")) ||
            '.' !in host || host.endsWith(".local") || host.endsWith(".localhost")
        ) return null
        return parsed
    }

    private fun isPublic(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress
        ) return false
        val bytes = ip.address.map { it.toInt() and 255 }
        return if (ip is Inet4Address) {
            val (first, second) = bytes
            first != 0 && first < 224 &&
                !(first == 100 && second in 64..127) &&
                !(first == 192 && second == 0) &&
                !(first == 198 && second in 18..19)
        } else {
            // Public IPv6 global unicast.
            bytes[0] and 0xe0 == 0x20 && (bytes[0] != 0x20 || bytes[1] != 2)
        }
    }

    suspend fun <T> get(url: HttpUrl, read: (Response, () -> Boolean) -> T): T {
        var next = url
        repeat(5) {
            currentCoroutineContext().ensureActive()
            val result = execute(Request.Builder().url(next).build()) { response, cancelled ->
                if (response.isRedirect) {
                    val target = response.header("Location")?.let { response.request.url.resolve(it) }
                    RedirectOrValue<T>(redirect = target ?: throw IOException("Missing redirect target."))
                } else {
                    RedirectOrValue(value = read(response, cancelled))
                }
            }
            val redirect = result.redirect
            if (redirect == null) return requireNotNull(result.value)
            next = url(redirect.toString()) ?: throw IOException("Redirect requires a public HTTPS URL.")
        }
        throw IOException("Too many redirects.")
    }

    private data class RedirectOrValue<T>(val redirect: HttpUrl? = null, val value: T? = null)

    suspend fun <T> execute(request: Request, read: (Response, () -> Boolean) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, failure: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(failure)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use { read(it, call::isCanceled) }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }

    fun readText(response: Response, limit: Int): String {
        if (!response.isSuccessful) throw IOException("Server returned HTTP ${response.code}.")
        val reader = response.body?.charStream() ?: return ""
        val buffer = CharArray(minOf(4096, limit))
        val result = StringBuilder()
        while (result.length < limit) {
            val n = reader.read(buffer, 0, minOf(buffer.size, limit - result.length))
            if (n == -1) break
            result.append(buffer, 0, n)
        }
        return result.toString()
    }
}
