package com.navimusic.ytm

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The object Rust reaches over JNI (android-activity hands native code the Application,
 * not the activity). Its methods are called from Rust's threads.
 */
class NaviApp : com.navimusic.bridge.App() {
    companion object {
        @Volatile lateinit var instance: NaviApp
        private val main = Handler(Looper.getMainLooper())

        /** A line in files/kotlin.log (copied out with the app's log in test builds). */
        fun log(msg: String) {
            runCatching {
                val f = File(instance.filesDir, "kotlin.log")
                if (f.length() > 200_000) f.delete()
                val t = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                f.appendText("$t $msg\n")
            }
        }
    }

    /** On the main thread; returns nothing, so the JNI signatures end in V. */
    private fun ui(f: () -> Unit) {
        main.post(f)
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        log("app start")
        // NativeActivity dlopens the library itself, which Java's native-method lookup
        // doesn't see: loading it here too makes MainActivity's `external` functions work.
        runCatching { System.loadLibrary("navimusic") }.onFailure { log("loadLibrary: $it") }
        writeUpdateStatus()
        main.postDelayed({ autoCheck() }, 20_000)
    }

    // ---- OTA: GitHub Release of NaviMusic-Android (private repo, read-only token kept on the phone)
    private fun autoCheck() {
        if (com.navimusic.bridge.Prefs.bool(this, "upd_check", true) && com.navimusic.bridge.Updater.token(this).isNotEmpty()) {
            Thread { runCatching { com.navimusic.bridge.Updater.check(this, true) }; writeUpdateStatus() }.start()
        }
        main.postDelayed({ autoCheck() }, 3600_000L)
    }

    /** files/update-status.txt, read by the Rust settings page: one value per line. */
    fun writeUpdateStatus() {
        runCatching {
            val u = com.navimusic.bridge.Updater
            val lines = listOf(
                u.appVersion(this),
                com.navimusic.bridge.Prefs.str(this, "upd_app_tag"),
                if (u.appAvail(this)) "1" else "0",
                if (u.checking || busy) "1" else "0",
                u.progress,
                com.navimusic.bridge.Prefs.str(this, "upd_err"),
                if (u.token(this).isEmpty()) "0" else "1",
                com.navimusic.bridge.Prefs.str(this, "upd_app_notes").replace('\n', ' ').take(400),
            )
            File(filesDir, "update-status.txt").writeText(lines.joinToString("\n"))
        }
    }

    @Volatile private var busy = false

    fun updateCheck() {
        Thread {
            busy = true; writeUpdateStatus()
            runCatching { com.navimusic.bridge.Updater.check(this, false) }.onFailure { log("updateCheck: $it") }
            busy = false; writeUpdateStatus()
        }.start()
    }

    fun updateInstall() {
        Thread {
            busy = true; writeUpdateStatus()
            Thread { while (busy) { writeUpdateStatus(); Thread.sleep(500) } }.start()
            try {
                val u = com.navimusic.bridge.Updater
                if (!u.appAvail(this)) u.check(this, false)
                if (u.appAvail(this)) {
                    val f = u.fetchApk(this)
                    u.install(this, f)
                } else u.progress = "Đang là bản mới nhất"
            } catch (t: Throwable) {
                com.navimusic.bridge.Updater.progress = "Lỗi cập nhật: ${t.message}"
                log("updateInstall: $t")
            }
            busy = false; writeUpdateStatus()
        }.start()
    }

    fun updateToken(tok: String) {
        com.navimusic.bridge.Prefs.putStr(this, "gh_token", tok.trim())
        writeUpdateStatus()
        if (tok.isNotBlank()) updateCheck()
    }

    fun openUrl(url: String) = ui {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { log("openUrl: $it") }
    }

    fun showKeyboard() = ui {
        val a = MainActivity.current ?: return@ui
        val v = a.imeView
        v.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.restartInput(v)
        imm.showSoftInput(v, 0)
    }

    fun hideKeyboard() = ui {
        val a = MainActivity.current ?: return@ui
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(a.imeView.windowToken, 0)
    }

    fun startLogin(start: String, home: String, cookie: String) = ui {
        log("startLogin $home")
        startActivity(
            Intent(this, SignInActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("start", start).putExtra("home", home).putExtra("cookie", cookie)
        )
    }

    fun openBridge() = ui {
        startActivity(Intent(this, com.navimusic.bridge.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun clearCookies() = ui {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }

    fun mediaMetadata(title: String, artist: String, album: String, cover: String, durationMs: Long) {
        MediaHub.metadata(this, title, artist, album, cover, durationMs)
    }

    fun mediaPlayback(state: Int, positionMs: Long) {
        MediaHub.playback(this, state, positionMs)
    }
}
