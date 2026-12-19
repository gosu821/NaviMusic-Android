package com.navimusic.ytm

import android.Manifest
import android.app.AlertDialog
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import java.io.File

/**
 * The window: Compose UI over the engine (Core). Closing it leaves the engine and the
 * music running; opening it again shows where things are.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Light status and navigation bar icons on the dark app, in the phone's light theme too.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Core.run()
        Core.cmd("state")
        setContent { NaviTheme { AppRoot(onExit = { moveTaskToBack(true) }) } }
        showLastCrash()
        startLogExport()
    }

    override fun onStart() {
        super.onStart()
        Store.visible = true
    }

    override fun onStop() {
        Store.visible = false
        super.onStop()
    }

    /**
     * Test builds: the app's log (and the last crash) copied to Download/NaviMusicYTM/
     * every few seconds while it changes, so it can be read from a computer over USB.
     */
    private fun startLogExport() {
        if (exporting) return
        exporting = true
        val app = applicationContext
        Thread {
            val seen = HashMap<String, Long>()
            while (true) {
                for ((src, name) in listOf(
                    File(app.filesDir, "ytm/ytm-rs.log") to "ytm-rs-log.txt",
                    File(app.filesDir, "crash.txt") to "crash.txt",
                    File(app.filesDir, "crash.prev.txt") to "crash-prev.txt",
                    File(app.filesDir, "kotlin.log") to "kotlin-log.txt",
                )) {
                    runCatching {
                        if (src.exists() && src.lastModified() != seen[name]) {
                            seen[name] = src.lastModified()
                            exportFile(app, src, name)
                        }
                    }
                }
                Thread.sleep(4000)
            }
        }.apply { isDaemon = true; name = "log-export" }.start()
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

    companion object {
        @Volatile private var exporting = false
        private val exported = HashMap<String, Uri>()

        private fun exportFile(ctx: android.content.Context, src: File, name: String) {
            if (Build.VERSION.SDK_INT < 29) return
            val cr = ctx.contentResolver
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
    }
}
