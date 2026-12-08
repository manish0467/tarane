package org.ytm.app.core

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    private var clearing = false
    private var activity: GoogleSignInActivity? = null

    override fun begin(requestId: ULong, kind: ChallengeKind) {
        scope.launch {
            // A sign-in right after signing out waits for the sign-out to clear the cookies.
            withTimeoutOrNull(3_000) { while (clearing) delay(50) }
            if (clearing || pending.isNotEmpty() || kind !in listOf(ChallengeKind.GOOGLE, ChallengeKind.SPOTIFY)) {
                completeNative(requestId, ChallengeOutcome.Failed)
                return@launch
            }
            pending.add(requestId)
            try {
                application.startActivity(
                    Intent(application, GoogleSignInActivity::class.java)
                        .putExtra(REQUEST_ID, requestId.toLong())
                        .putExtra(SPOTIFY, kind == ChallengeKind.SPOTIFY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (_: RuntimeException) {
                complete(requestId, ChallengeOutcome.Failed)
            }
        }
    }

    override fun cancel(requestId: ULong) {
        scope.launch {
            if (pending.remove(requestId)) {
                activity?.takeIf { it.requestId == requestId }?.finish()
            }
        }
    }

    override fun forgetSignIn(site: SignInSite) {
        if (site == SignInSite.GOOGLE || site == SignInSite.SPOTIFY) {
            scope.launch { if (pending.isEmpty()) clearBrowserCookies() }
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

    /**
     * The sign-in page keeps its Google sign-in afterwards, so the next time (YouTube rejecting
     * the saved one, say) is a tap on your account rather than typing it all again. Only signing
     * out clears it ([forgetSignIn]).
     */
    fun complete(requestId: ULong, outcome: ChallengeOutcome) {
        if (!pending.remove(requestId)) return
        scope.launch { completeNative(requestId, outcome) }
    }

    private suspend fun completeNative(requestId: ULong, outcome: ChallengeOutcome) {
        try {
            client().completeChallenge(requestId, outcome)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Rust may have cancelled the request while the browser was closing.
        }
    }

    private fun clearBrowserCookies() {
        val cookies = CookieManager.getInstance()
        clearing = true
        cookies.removeAllCookies {
            cookies.flush()
            clearing = false
        }
    }
}

class GoogleSignInActivity : ComponentActivity() {
    internal val requestId by lazy { intent.getLongExtra(REQUEST_ID, 0L).toULong() }
    private val spotify by lazy { intent.getBooleanExtra(SPOTIFY, false) }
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
                text = if (spotify) "Sign in to Spotify" else "Sign in to YouTube Music"
                setTextColor(Color.WHITE)
                textSize = 17f
            })
        }
        val hint = TextView(this).apply {
            text = "Use the Google account you listen with on YouTube Music, so your library, likes and mixes come with you."
            setTextColor(Color.LTGRAY)
            textSize = 13f
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, pad / 2)
            visibility = if (spotify) View.GONE else View.VISIBLE
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val view = WebView(this).apply {
            // Password managers fill and save Google's (and Spotify's) sign-in form.
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            // The Google sign-in page needs JavaScript and its own DOM storage.
            @Suppress("SetJavaScriptEnabled")
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            CookieManager.getInstance().setAcceptCookie(true)
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress < 100) View.VISIBLE else View.INVISIBLE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return request.isForMainFrame && !permitted(request.url)
                }

                // Sign-in is detected as soon as YouTube Music starts loading, not only once its
                // heavy page finishes, which on a slow connection can take a long time.
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = checkSignedIn(url)

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = checkSignedIn(url)

                override fun onPageFinished(view: WebView, url: String) = checkSignedIn(url)

                private fun checkSignedIn(url: String) {
                    val uri = Uri.parse(url)
                    if (!permitted(uri)) return
                    if (spotify) {
                        if (uri.host != "open.spotify.com") return
                        val token = CookieManager.getInstance().getCookie(SPOTIFY_HOME)
                            ?.split(';')?.firstNotNullOfOrNull { entry ->
                                entry.trim().takeIf { it.startsWith("sp_dc=") }?.substringAfter('=')
                                    ?.takeIf { it.isNotBlank() }
                            }
                        if (token != null) finishWith(ChallengeOutcome.Cookie(token))
                        return
                    }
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
            addView(hint, LinearLayout.LayoutParams(-1, -2))
            addView(progress, LinearLayout.LayoutParams(-1, -2))
            addView(view, LinearLayout.LayoutParams(-1, 0, 1f))
            ViewCompat.setOnApplyWindowInsetsListener(this) { root, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                root.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        })
        if (savedInstanceState == null || view.restoreState(savedInstanceState) == null) {
            view.loadUrl(if (spotify) SPOTIFY_SIGN_IN else GOOGLE_SIGN_IN)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView?.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    private fun finishWith(outcome: ChallengeOutcome) {
        if (completed) return
        completed = true
        // Signed in: tell the password manager the sign-in form is done, so it offers to save
        // what was typed (a page in an app closing on its own isn't enough), and fills it next time.
        if (outcome is ChallengeOutcome.Cookie) {
            runCatching { getSystemService(android.view.autofill.AutofillManager::class.java)?.commit() }
        }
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
        if (uri.scheme != "https") return false
        val sites = if (spotify) listOf("spotify.com") else listOf("google.com", "youtube.com")
        // Google passes sign-in through its country sites (accounts.google.co.in, ...): blocking
        // one of those stalled the page on a blank, endlessly loading screen.
        return sites.any { host == it || host.endsWith(".$it") } || (!spotify && GOOGLE_COUNTRY.matches(host))
    }
}

private const val REQUEST_ID = "challengeRequest"
private const val YOUTUBE = "https://www.youtube.com"
/** Google's country sites, such as google.co.in or accounts.google.com.br. */
private val GOOGLE_COUNTRY = Regex("(?:[a-z0-9-]+\\.)*google\\.(?:co\\.|com\\.)?[a-z]{2,3}")
private const val GOOGLE_SIGN_IN =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"

private const val SPOTIFY = "spotify"
private const val SPOTIFY_HOME = "https://open.spotify.com/"
private const val SPOTIFY_SIGN_IN =
    "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
