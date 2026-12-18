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
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowInsets
import android.content.ContentValues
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
        @JvmStatic external fun insets(left: Int, top: Int, right: Int, bottom: Int)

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
        watchInsets()
        showLastCrash()
        startLogExport()
    }

    /** What the status bar, gesture bar, cutout and keyboard cover: egui keeps out of it. */
    private fun watchInsets() {
        window.decorView.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val t = ins.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                runCatching { insets(t.left, t.top, t.right, t.bottom) }
            } else {
                @Suppress("DEPRECATION")
                runCatching { insets(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom) }
            }
            v.onApplyWindowInsets(ins)
        }
        window.decorView.requestApplyInsets()
    }

    /**
     * Test builds: the app's log (and the last crash) copied to Download/NaviMusicYTM/
     * every few seconds while it changes, so it can be read from a computer over USB.
     */
    private fun startLogExport() {
        Thread {
            val seen = HashMap<String, Long>()
            while (true) {
                for ((src, name) in listOf(
                    File(filesDir, "ytm/ytm-rs.log") to "ytm-rs-log.txt",
                    File(filesDir, "crash.txt") to "crash.txt",
                    File(filesDir, "crash.prev.txt") to "crash-prev.txt",
                )) {
                    runCatching {
                        if (src.exists() && src.lastModified() != seen[name]) {
                            seen[name] = src.lastModified()
                            exportFile(src, name)
                        }
                    }
                }
                Thread.sleep(4000)
            }
        }.apply { isDaemon = true; name = "log-export" }.start()
    }

    private val exported = HashMap<String, Uri>()

    private fun exportFile(src: File, name: String) {
        if (Build.VERSION.SDK_INT < 29) return
        val cr = contentResolver
        val dir = Environment.DIRECTORY_DOWNLOADS + "/NaviMusicYTM/"
        val uri = exported[name] ?: run {
            cr.delete(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(name, dir)
            )
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, dir)
            }
            cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)?.also { exported[name] = it }
        } ?: return
        cr.openOutputStream(uri, "wt")?.use { out -> src.inputStream().use { it.copyTo(out) } }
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
