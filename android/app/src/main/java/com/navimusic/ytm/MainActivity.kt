package com.navimusic.ytm

import android.Manifest
import android.app.AlertDialog
import android.app.NativeActivity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import java.io.File

/**
 * ytm-rs (Rust, libnavimusic.so) runs in this NativeActivity. Rust calls the methods
 * below from its own threads over JNI; the `external` functions go the other way.
 */
class MainActivity : NativeActivity() {

    companion object {
        @JvmStatic external fun loginDone(kind: Int, value: String)
        @JvmStatic external fun mediaEvent(kind: Int, value: Long)

        @Volatile var current: MainActivity? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        PlaybackService.start(this)
        showLastCrash()
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    /** Back leaves the app playing, as a music app does. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }

    private fun showLastCrash() {
        val f = File(filesDir, "crash.txt")
        if (!f.exists()) return
        val text = runCatching { f.readText() }.getOrDefault("").takeLast(6000)
        f.renameTo(File(filesDir, "crash.prev.txt"))
        if (text.isBlank()) return
        AlertDialog.Builder(this)
            .setTitle("Lần chạy trước bị lỗi")
            .setMessage(text)
            .setPositiveButton("OK", null)
            .show()
    }

    // ---- Called from Rust (any thread) ----

    fun openUrl(url: String) {
        runOnUiThread {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun showKeyboard() {
        runOnUiThread {
            val v = window.decorView
            v.isFocusable = true
            v.isFocusableInTouchMode = true
            v.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (!imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)) {
                @Suppress("DEPRECATION")
                imm.toggleSoftInput(InputMethodManager.SHOW_FORCED, 0)
            }
        }
    }

    fun hideKeyboard() {
        runOnUiThread {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        }
    }

    fun startLogin(start: String, home: String, cookie: String) {
        runOnUiThread {
            startActivity(
                Intent(this, SignInActivity::class.java)
                    .putExtra("start", start).putExtra("home", home).putExtra("cookie", cookie)
            )
        }
    }

    fun clearCookies() {
        runOnUiThread {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
    }

    fun mediaMetadata(title: String, artist: String, album: String, cover: String, durationMs: Long) {
        MediaHub.metadata(applicationContext, title, artist, album, cover, durationMs)
    }

    fun mediaPlayback(state: Int, positionMs: Long) {
        MediaHub.playback(applicationContext, state, positionMs)
    }
}
