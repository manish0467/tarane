package org.ytm.app.core

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import uniffi.ytm_ffi.ChallengeKind
import uniffi.ytm_ffi.ChallengeOutcome
import uniffi.ytm_ffi.SignInSite
import uniffi.ytm_ffi.WebChallenge
import uniffi.ytm_ffi.YtmClient

internal class AndroidWebChallenge(
    private val application: Application,
    private val scope: CoroutineScope,
    private val client: suspend () -> YtmClient,
) : WebChallenge {
    // These fields and WebView operations are confined to the main thread.
    private val pending = mutableSetOf<ULong>()
    private var activity: GoogleSignInActivity? = null

    override fun begin(requestId: ULong, kind: ChallengeKind) {
        scope.launch {
            pending.add(requestId)
            if (kind != ChallengeKind.GOOGLE) {
                complete(requestId, ChallengeOutcome.Failed)
                return@launch
            }
            try {
                application.startActivity(
                    Intent(application, GoogleSignInActivity::class.java)
                        .putExtra(REQUEST_ID, requestId.toLong())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: RuntimeException) {
                complete(requestId, ChallengeOutcome.Failed)
            }
        }
    }

    override fun cancel(requestId: ULong) {
        scope.launch {
            pending.remove(requestId)
            activity?.takeIf { it.requestId == requestId }?.finish()
        }
    }

    override fun forgetSignIn(site: SignInSite) {
        if (site == SignInSite.GOOGLE) {
            scope.launch { clearBrowserCookies() }
        }
    }

    fun attach(activity: GoogleSignInActivity): Boolean {
        if (activity.requestId !in pending) return false
        this.activity = activity
        return true
    }

    fun detach(activity: GoogleSignInActivity) {
        if (this.activity === activity) this.activity = null
    }

    fun complete(requestId: ULong, outcome: ChallengeOutcome) {
        if (!pending.remove(requestId)) return
        scope.launch {
            try {
                client().completeChallenge(requestId, outcome)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Rust may have cancelled the request while the browser was closing.
            } finally {
                // The native session owns the cookie after the browser hands it over.
                clearBrowserCookies()
            }
        }
    }

    private fun clearBrowserCookies() {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies { cookies.flush() }
    }
}

class GoogleSignInActivity : ComponentActivity() {
    internal val requestId by lazy { intent.getLongExtra(REQUEST_ID, 0L).toULong() }
    private val browser by lazy { (application as YtmApplication).music.browser }
    private var webView: WebView? = null
    private var completed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!browser.attach(this)) {
            finish()
            return
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finishWith(ChallengeOutcome.Cancelled)
        })

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Button(context).apply {
                text = "Cancel"
                setOnClickListener { finishWith(ChallengeOutcome.Cancelled) }
            })
            addView(TextView(context).apply {
                text = "Sign in to YouTube Music"
                setTextColor(Color.WHITE)
                textSize = 17f
            })
        }
        val view = WebView(this).apply {
            // The Google sign-in page needs JavaScript and its own DOM storage.
            @Suppress("SetJavaScriptEnabled")
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return request.isForMainFrame && !permitted(request.url)
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val uri = Uri.parse(url)
                    if (uri.scheme != "https" || uri.host != "music.youtube.com") return
                    val cookies = CookieManager.getInstance().getCookie(YOUTUBE) ?: return
                    val signedIn = cookies.split(';').any { entry ->
                        val cookie = entry.trim()
                        listOf("SAPISID=", "__Secure-1PAPISID=", "__Secure-3PAPISID=").any {
                            cookie.startsWith(it) && cookie.length > it.length
                        }
                    }
                    if (signedIn) finishWith(ChallengeOutcome.Cookie(cookies))
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) finishWith(ChallengeOutcome.Failed)
                }
            }
        }
        webView = view
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(controls, LinearLayout.LayoutParams(-1, -2))
            addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
            ViewCompat.setOnApplyWindowInsetsListener(this) { root, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })
        if (savedInstanceState == null || view.restoreState(savedInstanceState) == null) {
            view.loadUrl(GOOGLE_SIGN_IN)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView?.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    private fun finishWith(outcome: ChallengeOutcome) {
        if (completed) return
        completed = true
        browser.complete(requestId, outcome)
        finish()
    }

    override fun onDestroy() {
        if (isFinishing && !completed) browser.complete(requestId, ChallengeOutcome.Cancelled)
        browser.detach(this)
        webView?.let { view ->
            (view.parent as? LinearLayout)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private fun permitted(uri: Uri): Boolean {
        val host = uri.host ?: return false
        return uri.scheme == "https" && listOf("google.com", "youtube.com").any {
            host == it || host.endsWith(".$it")
        }
    }
}

private const val REQUEST_ID = "challengeRequest"
private const val YOUTUBE = "https://www.youtube.com"
private const val GOOGLE_SIGN_IN =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
