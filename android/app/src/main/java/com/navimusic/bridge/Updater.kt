package com.navimusic.bridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Cập nhật từ xa qua GitHub Release (repo riêng tư => cần token chỉ đọc, lưu trong điện thoại):
 * - App: tải NaviMusicBridge.apk rồi mở màn hình cài đặt của Android (không thể cài im lặng).
 * - Firmware ESP32: tải firmware_ota.bin rồi BridgeService gửi qua Bluetooth.
 */
object Updater {
    const val OWNER = "gosu821"
    const val APP_REPO = "NaviMusic-Android"
    const val FW_REPO = "NaviMusicESP32-S3"
    const val APP_ASSET = "NaviMusicYTM.apk"
    const val FW_ASSET = "firmware_ota.bin"
    private const val CH = "update"
    private const val NOTIF_ID = 2101

    class Rel(val tag: String, val notes: String, val assetUrl: String, val size: Long)

    @Volatile var checking = false
    @Volatile var progress = ""          // dòng trạng thái tải / cài / gửi firmware

    fun token(ctx: Context) = Prefs.str(ctx, "gh_token").trim()

    fun appVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (_: Throwable) { "" }

    fun appAvail(ctx: Context) = Ver.newer(Prefs.str(ctx, "upd_app_tag"), appVersion(ctx))
    fun fwAvail(ctx: Context) = Ver.newer(Prefs.str(ctx, "upd_fw_tag"), BridgeService.espVer)
    fun anyAvail(ctx: Context) = appAvail(ctx) || fwAvail(ctx)

    private fun open(url: String, tok: String?, accept: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.instanceFollowRedirects = false
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        c.setRequestProperty("User-Agent", "NaviMusicBridge")
        if (tok != null) c.setRequestProperty("Authorization", "Bearer $tok")
        return c
    }

    private fun latest(tok: String, repo: String, asset: String): Rel? {
        val c = open("https://api.github.com/repos/$OWNER/$repo/releases/latest", tok, "application/vnd.github+json")
        try {
            val code = c.responseCode
            if (code == 404) return null                               // chưa có bản phát hành
            if (code == 401) throw IllegalStateException("token sai hoặc hết hạn")
            if (code !in 200..299) throw IllegalStateException("GitHub HTTP $code")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val arr = j.optJSONArray("assets")
            var url = ""; var size = 0L
            if (arr != null) for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                if (a.optString("name") == asset) { url = a.optString("url"); size = a.optLong("size") }
            }
            return Rel(j.optString("tag_name"), j.optString("body").trim(), url, size)
        } finally { c.disconnect() }
    }

    /** Kiểm tra cả app và firmware (chạy nền). notify = được phép báo khi có bản mới. */
    fun check(ctx: Context, notify: Boolean): String {
        val tok = token(ctx)
        if (tok.isEmpty()) return "Chưa có GitHub token".also { Prefs.putStr(ctx, "upd_err", it) }
        if (checking) return "Đang kiểm tra…"
        checking = true
        try {
            val a = latest(tok, APP_REPO, APP_ASSET)
            val f = try { latest(tok, FW_REPO, FW_ASSET) } catch (t: Throwable) { AppLog.add("CẬP NHẬT", "Firmware: ${t.message}"); null }
            if (a != null) { Prefs.putStr(ctx, "upd_app_tag", a.tag); Prefs.putStr(ctx, "upd_app_notes", a.notes); Prefs.putStr(ctx, "upd_app_url", a.assetUrl) }
            if (f != null) { Prefs.putStr(ctx, "upd_fw_tag", f.tag); Prefs.putStr(ctx, "upd_fw_notes", f.notes); Prefs.putStr(ctx, "upd_fw_url", f.assetUrl) }
            Prefs.putStr(ctx, "upd_err", "")
            Prefs.putLong(ctx, "upd_at", System.currentTimeMillis())
            val msg = "App ${a?.tag ?: "-"}, firmware ${f?.tag ?: "-"}"
            AppLog.add("CẬP NHẬT", "Kiểm tra: $msg (đang dùng app ${appVersion(ctx)}, ESP32 ${BridgeService.espVer.ifEmpty { "?" }})")
            if (notify) maybeNotify(ctx)
            if (appAvail(ctx) && Prefs.bool(ctx, "upd_auto", false)) autoDownload(ctx)
            return msg
        } catch (t: Throwable) {
            val e = "Lỗi kiểm tra: ${t.message}"
            Prefs.putStr(ctx, "upd_err", e); AppLog.add("CẬP NHẬT", e)
            return e
        } finally { checking = false }
    }

    /** Báo 1 lần cho mỗi bản mới (app hoặc firmware). */
    fun notifyIfNew(ctx: Context) = maybeNotify(ctx)
    private fun maybeNotify(ctx: Context) {
        if (!Prefs.bool(ctx, "upd_notify", true)) return
        val parts = ArrayList<String>()
        if (appAvail(ctx)) parts.add("App " + Prefs.str(ctx, "upd_app_tag"))
        if (fwAvail(ctx)) parts.add("ESP32 " + Prefs.str(ctx, "upd_fw_tag"))
        if (parts.isEmpty()) return
        val key = parts.joinToString(",")
        if (Prefs.str(ctx, "upd_notified") == key) return
        Prefs.putStr(ctx, "upd_notified", key)
        notifyUser(ctx, I18n.tr(ctx, "Có bản cập nhật mới"), parts.joinToString(" · ") + " - " + I18n.tr(ctx, "Mở NaviMusic > Cài đặt > Cập nhật"), false)
    }

    fun notifyUser(ctx: Context, title: String, text: String, install: Boolean) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH, I18n.tr(ctx, "Cập nhật"), NotificationManager.IMPORTANCE_DEFAULT))
            val it = Intent(ctx, MainActivity::class.java).putExtra("open_update", true).putExtra("do_install", install)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pi = PendingIntent.getActivity(ctx, if (install) 2 else 1, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(NOTIF_ID, Notification.Builder(ctx, CH).setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build())
        } catch (_: Throwable) {}
    }

    /** Tải file của bản phát hành (repo riêng tư: API trả 302 sang link tạm, link tạm không được gửi token). */
    fun download(ctx: Context, apiUrl: String, out: File, label: String) {
        val tok = token(ctx)
        var c = open(apiUrl, tok, "application/octet-stream")
        var code = c.responseCode
        if (code in 300..399) {
            val loc = c.getHeaderField("Location") ?: throw IllegalStateException("không có link tải")
            c.disconnect()
            c = open(loc, null, "application/octet-stream")
            code = c.responseCode
        }
        if (code !in 200..299) { c.disconnect(); throw IllegalStateException("tải lỗi HTTP $code") }
        val total = c.contentLengthLong
        val tmp = File(out.path + ".part")
        try {
            c.inputStream.use { ins ->
                tmp.outputStream().use { os ->
                    val buf = ByteArray(32 * 1024); var got = 0L; var n: Int
                    while (ins.read(buf).also { n = it } > 0) {
                        os.write(buf, 0, n); got += n
                        if (total > 0) progress = "$label: ${got * 100 / total}%"
                    }
                }
            }
        } finally { c.disconnect() }
        if (out.exists()) out.delete()
        if (!tmp.renameTo(out)) throw IllegalStateException("không lưu được file")
    }

    fun apkFile(ctx: Context) = File(ctx.cacheDir, "update.apk")
    fun fwFile(ctx: Context) = File(ctx.cacheDir, "firmware_ota.bin")

    /** Tải APK bản mới (nếu chưa tải). Trả về file hoặc ném lỗi. */
    fun fetchApk(ctx: Context): File {
        val tag = Prefs.str(ctx, "upd_app_tag"); val url = Prefs.str(ctx, "upd_app_url")
        if (url.isEmpty()) throw IllegalStateException("bản ${tag.ifEmpty { "mới" }} chưa có file APK")
        val f = apkFile(ctx)
        if (f.exists() && Prefs.str(ctx, "upd_apk_tag") == tag) return f
        progress = "Đang tải app $tag…"
        download(ctx, url, f, "Tải app $tag")
        Prefs.putStr(ctx, "upd_apk_tag", tag)
        progress = "Đã tải app $tag"
        return f
    }

    private fun autoDownload(ctx: Context) {
        try {
            fetchApk(ctx)
            notifyUser(ctx, I18n.tr(ctx, "Bản app mới đã tải xong"), Prefs.str(ctx, "upd_app_tag") + " - " + I18n.tr(ctx, "Bấm để cài đặt"), true)
        } catch (t: Throwable) { AppLog.add("CẬP NHẬT", "Tự tải app lỗi: ${t.message}") }
    }

    fun fetchFw(ctx: Context): File {
        val tag = Prefs.str(ctx, "upd_fw_tag"); val url = Prefs.str(ctx, "upd_fw_url")
        if (url.isEmpty()) throw IllegalStateException("bản firmware ${tag.ifEmpty { "mới" }} chưa có file cập nhật")
        val f = fwFile(ctx)
        if (f.exists() && Prefs.str(ctx, "upd_fwfile_tag") == tag) return f
        download(ctx, url, f, "Tải firmware $tag")
        Prefs.putStr(ctx, "upd_fwfile_tag", tag)
        return f
    }

    fun md5Hex(b: ByteArray): String = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    /** Mở màn hình cài đặt của Android cho file APK (PackageInstaller, không cần FileProvider). */
    fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { os -> apk.inputStream().use { it.copyTo(os) }; s.fsync(os) }
            val it = Intent(ctx, InstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, 3, it, flags).intentSender)
        }
        progress = "Đang mở màn hình cài đặt…"
    }
}

/** Nhận kết quả cài: cần người dùng bấm "Cài đặt" => mở màn hình xác nhận của Android. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(confirm) } catch (t: Throwable) {
                    Updater.notifyUser(ctx, I18n.tr(ctx, "Bản app mới đã tải xong"), I18n.tr(ctx, "Bấm để cài đặt"), true)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.progress = "Đã cài bản mới"
            else -> {
                val m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Updater.progress = "Cài không thành công: $m"
                AppLog.add("CẬP NHẬT", "Cài APK: $m")
            }
        }
    }
}
