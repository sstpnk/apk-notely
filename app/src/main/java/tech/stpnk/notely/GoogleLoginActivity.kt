package tech.stpnk.notely

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebSettings
import android.webkit.WebStorage

/** Isolated Google sign-in; the Keep interface itself is never loaded here. */
class GoogleLoginActivity : Activity() {
    private lateinit var browser: WebView
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private val poll = object : Runnable {
        override fun run() {
            if (finished || isFinishing || isDestroyed) return
            val cookie = CookieManager.getInstance().getCookie(SETUP_URL).orEmpty()
                .split(';').map { it.trim() }.firstOrNull { it.startsWith("oauth_token=") }
                ?.substringAfter('=')
            if (!cookie.isNullOrBlank()) {
                finished = true
                browser.stopLoading()
                CookieManager.getInstance().removeAllCookies(null)
                setResult(RESULT_OK, Intent().putExtra("oauth_token", Uri.decode(cookie)))
                finish()
            } else handler.postDelayed(this, 500)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        browser = WebView(this)
        browser.settings.javaScriptEnabled = true
        browser.settings.domStorageEnabled = true
        browser.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        browser.settings.saveFormData = false
        browser.settings.userAgentString += " MinuteMaid"
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val host = uri.host.orEmpty()
                return uri.scheme != "https" || !(host == "google.com" || host.endsWith(".google.com"))
            }
        }
        setContentView(browser)
        CookieManager.getInstance().removeAllCookies {
            if (!isFinishing && !isDestroyed) {
                val url = Uri.parse(SETUP_URL).buildUpon()
                    .appendQueryParameter("source", "android")
                    .appendQueryParameter("xoauth_display_name", "Android Device")
                    .appendQueryParameter("tmpl", "new_account")
                    .build().toString()
                browser.loadUrl(url)
                handler.post(poll)
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        browser.stopLoading()
        browser.clearCache(true)
        browser.clearHistory()
        WebStorage.getInstance().deleteAllData()
        browser.destroy()
        super.onDestroy()
    }

    companion object {
        private const val SETUP_URL = "https://accounts.google.com/EmbeddedSetup"
    }
}
