package org.ytm.app.core

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * In-app Instagram sign-in WebView so users can enable live artist Instagram posts with 1 tap —
 * zero PC, Python, or external servers required. Only `sessionid`, `csrftoken`, and `ds_user_id`
 * are saved into Tarane's encrypted on-device [AndroidSecrets] keystore.
 */
class InstagramSignInActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var completed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D0D12"))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            setBackgroundColor(Color.parseColor("#14141D"))
        }
        val title = TextView(this).apply {
            text = "Sign in to Instagram"
            setTextColor(Color.WHITE)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val cancelBtn = Button(this).apply {
            text = "Cancel"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
        bar.addView(title)
        bar.addView(cancelBtn)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (3 * dp).toInt())
        }

        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(this, true)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    checkInstagramCookies()
                    return false
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    checkInstagramCookies()
                }
            }
        }
        webView = wv

        root.addView(bar)
        root.addView(progress)
        root.addView(wv)
        setContentView(root)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val cur = webView
                if (cur != null && cur.canGoBack()) cur.goBack()
                else {
                    setResult(RESULT_CANCELED)
                    finish()
                }
            }
        })

        // If already signed into Instagram in WebView, capture right away; otherwise load login page.
        if (!checkInstagramCookies()) {
            wv.loadUrl(INSTAGRAM_LOGIN_URL)
        }
    }

    private fun checkInstagramCookies(): Boolean {
        if (completed) return true
        val raw = CookieManager.getInstance().getCookie("https://www.instagram.com").orEmpty()
        val parsed = extractInstagramSession(raw) ?: return false
        completed = true
        val music = (applicationContext as? YtmApplication)?.music
        music?.saveInstagramSession(parsed.first, parsed.second)
        setResult(RESULT_OK)
        finish()
        return true
    }

    override fun onDestroy() {
        webView?.let { wv ->
            wv.stopLoading()
            wv.destroy()
        }
        webView = null
        super.onDestroy()
    }

    internal companion object {
        private const val INSTAGRAM_LOGIN_URL = "https://www.instagram.com/accounts/login/"

        /**
         * Extracts `(cookieHeader, csrfToken)` from a raw `CookieManager` string when a valid
         * `sessionid` cookie is present; returns null before login completes.
         */
        internal fun extractInstagramSession(rawCookieHeader: String): Pair<String, String>? {
            if (rawCookieHeader.isBlank()) return null
            val map = LinkedHashMap<String, String>()
            rawCookieHeader.split(';').forEach { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val k = part.substring(0, eq).trim()
                    val v = part.substring(eq + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                }
            }
            val sessionId = map["sessionid"]?.takeIf { it.length >= 12 && it != "\"\"" } ?: return null
            val csrf = map["csrftoken"].orEmpty()
            val userId = map["ds_user_id"].orEmpty()
            val header = buildString {
                append("sessionid=").append(sessionId)
                if (csrf.isNotEmpty()) append("; csrftoken=").append(csrf)
                if (userId.isNotEmpty()) append("; ds_user_id=").append(userId)
            }
            return header to csrf
        }
    }
}
