package com.navimusic.ytm

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * "Sign in with Google" (or Spotify): the service's own sign-in page. Once the flow lands
 * on the app's site with the session cookie set, the cookies go back to Rust. They stay on
 * this phone (the WebView's store and the app's private folder).
 */
class SignInActivity : Activity() {
    private var sent = false
    private lateinit var web: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val start = intent.getStringExtra("start") ?: return finish()
        val home = intent.getStringExtra("home") ?: return finish()
        val cookieName = intent.getStringExtra("cookie") ?: "SAPISID"
        web = WebView(this)
        setContentView(web)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // Google refuses sign-in in a page that says it is a WebView ("; wv").
        web.settings.userAgentString = web.settings.userAgentString
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+ "), "")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = check(url)
            override fun onPageFinished(view: WebView, url: String) = check(url)

            fun check(url: String) {
                if (sent || !url.startsWith(home)) return
                val cookies = cm.getCookie(home) ?: return
                if (!cookies.split(';').any { it.trim().startsWith("$cookieName=") }) return
                // YouTube Music's requests go to youtube.com: its cookies, as the desktop sends them.
                val header = if (home.contains("youtube.com")) cm.getCookie("https://www.youtube.com") ?: cookies else cookies
                cm.flush()
                sent = true
                runCatching { MainActivity.loginDone(0, header) }
                finish()
            }
        }
        web.loadUrl(start)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    override fun onDestroy() {
        if (!sent) {
            sent = true
            runCatching { MainActivity.loginDone(1, "") }
        }
        web.destroy()
        super.onDestroy()
    }
}
