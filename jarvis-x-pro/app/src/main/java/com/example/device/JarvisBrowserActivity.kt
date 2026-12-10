package com.example.device

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** User-operated WebView with an isolated Android app session and no JavaScript bridge. */
class JarvisBrowserActivity : ComponentActivity() {
    private lateinit var browser: WebView
    private lateinit var address: EditText
    private lateinit var loadIndicator: ProgressBar
    private var requestId: Long? = null
    private var pageStarted = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = fileCallback
        fileCallback = null
        callback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
    }

    @Suppress("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val browserLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ViewCompat.setOnApplyWindowInsetsListener(browserLayout) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val bar = LinearLayout(this)
        val close = Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        address = EditText(this).apply {
            setSingleLine(true)
            hint = "Website address"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, code, event ->
                if (code == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    navigateManually()
                    true
                } else {
                    false
                }
            }
        }
        val go = Button(this).apply {
            text = "Go"
            setOnClickListener { navigateManually() }
        }
        bar.addView(close)
        bar.addView(address, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(go)
        loadIndicator = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = android.view.View.GONE
        }
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    webView: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean {
                    fileCallback?.onReceiveValue(null)
                    fileCallback = callback
                    try {
                        filePicker.launch(params.createIntent())
                    } catch (_: android.content.ActivityNotFoundException) {
                        fileCallback = null
                        callback.onReceiveValue(null)
                    }
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    secureWebUrl(request.url.toString()) == null

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    pageStarted = true
                    loadIndicator.visibility = android.view.View.VISIBLE
                    address.setText(url)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (pageStarted && url == view.url && secureWebUrl(url) != null) {
                        finishLoad(BrowserOutcome(url))
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) finishLoad(BrowserOutcome(error = "Page could not load."))
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                    if (request.isForMainFrame) finishLoad(BrowserOutcome(error = "Page returned HTTP ${errorResponse.statusCode}."))
                }
            }
        }
        browserLayout.addView(bar)
        browserLayout.addView(loadIndicator)
        browserLayout.addView(browser, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(browserLayout)
        readIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        val url = secureWebUrl(intent.getStringExtra("url").orEmpty()) ?: return
        val id = intent.getLongExtra("request", -1)
        if (pending?.id != id) return
        startLoad(url, id)
    }

    private fun navigateManually() {
        val url = secureWebUrl(address.text.toString())
        if (url == null) {
            Toast.makeText(this, "Enter a valid HTTPS website address", Toast.LENGTH_SHORT).show()
            return
        }
        address.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(address.windowToken, 0)
        startLoad(url, null)
    }

    private fun startLoad(url: String, id: Long?) {
        if (requestId != id) finishLoad(BrowserOutcome(error = "Browser navigation was replaced."))
        browser.stopLoading()
        requestId = id
        pageStarted = false
        address.setText(url)
        browser.loadUrl(url)
    }

    private fun finishLoad(result: BrowserOutcome) {
        loadIndicator.visibility = android.view.View.GONE
        val id = requestId ?: return
        requestId = null
        pageStarted = false
        pending?.takeIf { it.id == id }?.result?.complete(result)
    }

    override fun onResume() {
        super.onResume()
        visibleBrowser = this
    }

    override fun onPause() {
        if (visibleBrowser === this) visibleBrowser = null
        super.onPause()
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        finishLoad(BrowserOutcome(error = "Browser closed before the page loaded."))
        (browser.parent as? ViewGroup)?.removeView(browser)
        browser.destroy()
        super.onDestroy()
    }

    internal data class BrowserOutcome(val url: String? = null, val error: String? = null)
    private data class BrowserRequest(val id: Long, val result: CompletableDeferred<BrowserOutcome>)

    companion object {
        private var nextId = 0L
        private var pending: BrowserRequest? = null
        private var visibleBrowser: JarvisBrowserActivity? = null
        internal val isVisible: Boolean get() = visibleBrowser != null

        internal fun secureWebUrl(raw: String): String? {
            val input = raw.trim()
            val url = (if ("://" in input) input else "https://$input").toHttpUrlOrNull() ?: return null
            return url.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }?.toString()
        }

        internal suspend fun open(context: Context, url: String): BrowserOutcome {
            val request = BrowserRequest(++nextId, CompletableDeferred())
            pending?.result?.complete(BrowserOutcome(error = "Browser navigation was replaced."))
            pending = request
            return try {
                context.startActivity(Intent(context, JarvisBrowserActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra("url", url)
                    putExtra("request", request.id)
                })
                withTimeoutOrNull(25_000) { request.result.await() }
                    ?: BrowserOutcome(error = "Could not verify page load within 25 seconds.")
            } finally {
                if (pending === request) pending = null
                val current = visibleBrowser
                if (current?.requestId == request.id) {
                    current.browser.stopLoading()
                    current.finishLoad(BrowserOutcome(error = "Browser navigation stopped."))
                }
            }
        }
    }
}
