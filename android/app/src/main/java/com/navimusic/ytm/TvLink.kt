package com.navimusic.ytm

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Signs the Samsung TV app (NaviMusic-TV) in to Google. The listener types the code the TV
 * shows, signs in on Google's own page here (a session of its own, apart from this app's),
 * and that session's cookies go to the TV over the home network, sealed with the code.
 * Nothing of it is kept on this phone. The TV's half: startPairing in its service/core.js.
 */
object TvLink {
    private const val PORT = 8932
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    private var code = ""
    private var tv = ""

    /** Find the TV that shows `typed`, then open Google's sign-in page for it. */
    fun start(ctx: Context, typed: String, address: String) {
        val c = typed.uppercase().filter { it.isLetterOrDigit() }
        if (c.length != 8) { status = "Mã trên TV có 8 ký tự"; return }
        if (busy) return
        busy = true
        status = "Đang tìm TV trong mạng Wi-Fi…"
        Thread {
            try {
                val found = if (address.isNotBlank()) listOf(address.trim()) else scan()
                if (found.isEmpty()) throw Exception("Không thấy TV. Kiểm tra cùng Wi-Fi, hoặc nhập địa chỉ TV hiện trên màn hình.")
                var said = 0
                val ok = found.firstOrNull { ip -> runCatching { send(ip, c, JSONObject().put("check", true)).first }.getOrDefault(0).also { said = it } == 200 }
                if (ok == null) throw Exception(when (said) {
                    403 -> "Mã không đúng"
                    410 -> "Mã đã hết hạn, bấm Mã mới trên TV"
                    else -> "Không kết nối được TV"
                })
                code = c
                tv = ok
                status = "Đã thấy TV. Đăng nhập trên trang Google vừa mở."
                ctx.startActivity(
                    Intent(ctx, SignInActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("start", "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F")
                        .putExtra("home", "https://music.youtube.com/").putExtra("cookie", "SAPISID").putExtra("tv", true)
                )
            } catch (t: Throwable) {
                status = t.message ?: "Lỗi: $t"
                busy = false
            }
        }.start()
    }

    /** From SignInActivity: the new session's cookies. */
    fun cookies(header: String) {
        status = "Đang gửi sang TV…"
        Thread {
            status = try {
                val (http, said) = send(tv, code, JSONObject().put("cookie", header))
                if (http == 200) "Đã đăng nhập trên TV: $said" else "TV không nhận: $said"
            } catch (t: Throwable) {
                "Không gửi được sang TV: ${t.message}"
            }
            code = ""
            busy = false
        }.start()
    }

    fun cancelled() {
        status = "Chưa đăng nhập"
        code = ""
        busy = false
    }

    /** The devices on this phone's own networks that answer as the TV app. */
    private fun scan(): List<String> {
        val here = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
            .map { it.hostAddress!! }
        val pool = Executors.newFixedThreadPool(64)
        try {
            val jobs = here.map { it.substringBeforeLast('.') }.distinct().flatMap { net ->
                (1..254).map { "$net.$it" }.filter { it !in here }.map { ip ->
                    Callable { if (runCatching { talk(ip, "GET /hello HTTP/1.0\r\nHost: $ip\r\n\r\n", 900).second == "navimusic-tv" }.getOrDefault(false)) ip else null }
                }
            }
            return pool.invokeAll(jobs, 20, TimeUnit.SECONDS).mapNotNull { f -> if (f.isCancelled) null else f.get() }
        } finally {
            pool.shutdownNow()
        }
    }

    /** salt, IV and AES-256-GCM of `what`, the key from the TV's code. */
    private fun seal(code: String, what: String): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 100_000, 256)).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return Base64.encodeToString(salt + iv + cipher.doFinal(what.toByteArray()), Base64.NO_WRAP)
    }

    private fun send(ip: String, code: String, what: JSONObject): Pair<Int, String> {
        val body = seal(code, what.toString())
        return talk(ip, "POST /signin HTTP/1.0\r\nHost: $ip\r\nContent-Type: text/plain\r\nContent-Length: ${body.length}\r\n\r\n$body", 40_000)
    }

    /** One plain request (the app allows no cleartext HTTP elsewhere): its status and text. */
    private fun talk(ip: String, request: String, timeout: Int): Pair<Int, String> = Socket().use { s ->
        s.connect(InetSocketAddress(ip, PORT), minOf(timeout, 4000))
        s.soTimeout = timeout
        s.getOutputStream().apply { write(request.toByteArray()); flush() }
        val all = s.getInputStream().readBytes().toString(Charsets.UTF_8)
        val status = all.substringBefore("\r\n").split(' ').getOrNull(1)?.toIntOrNull() ?: throw Exception("trả lời lạ")
        status to all.substringAfter("\r\n\r\n", "")
    }
}
