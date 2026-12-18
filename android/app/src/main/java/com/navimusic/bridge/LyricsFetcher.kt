package com.navimusic.bridge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Lời bài hát CÓ THỜI GIAN cho ESP32, theo đúng logic của ytm-rs (xem [YtmLyrics]): hỏi mọi nguồn cùng lúc
 * (Better Lyrics, Unison, LRCLib, NetEase nếu bật), rồi lấy nguồn đầu tiên theo thứ tự người dùng xếp có lời.
 * Nguồn chạy từng chữ gửi kèm thời gian từng chữ. Gọi hàm [fetch] trên luồng nền (chặn mạng).
 */
object LyricsFetcher {
    class Word(val t: Long, val dur: Long, val text: String)
    class Line(val t: Long, val text: String, val words: List<Word> = emptyList())
    class Result(val lines: List<Line>, val source: String)
    /** Một ứng viên lời từ 1 nguồn (dùng cho chọn thủ công). */
    class Option(val src: String, val score: Int, val lines: List<Line>)

    val SOURCE_IDS = YtmLyrics.PROVIDERS.map { it.key }
    fun sourceName(id: String): String = YtmLyrics.PROVIDERS.firstOrNull { it.key == id }?.let { it.name + "  " + it.kind } ?: id

    /** Thứ tự nguồn người dùng sắp xếp (mặc định như ytm-rs). */
    fun order(c: Context): List<String> {
        val saved = Prefs.str(c, "lyr_order2").split(",").filter { it in SOURCE_IDS }.distinct()
        return saved + SOURCE_IDS.filter { it !in saved }
    }
    fun disabled(c: Context): Set<String> {
        val raw = Prefs.str(c, "lyr_dis2")
        if (raw.isEmpty()) return YtmLyrics.OFF_BY_DEFAULT                     // mặc định: NetEase tắt, như ytm-rs
        return raw.split(",").filter { it in SOURCE_IDS }.toSet()
    }
    fun saveOrder(c: Context, ids: List<String>) = Prefs.putStr(c, "lyr_order2", ids.joinToString(","))
    fun saveDisabled(c: Context, ids: Set<String>) = Prefs.putStr(c, "lyr_dis2", if (ids.isEmpty()) "-" else ids.joinToString(","))

    private const val UA = "NaviMusicBridge/8.47 (ESP32 lyrics; Android)"
    private const val NEG_TTL_MS = 12L * 3600 * 1000     // nhớ "không có lời" 12 giờ

    // ---------------------------------------------------------------- cache (JSON, giữ cả thời gian từng chữ)
    private fun dir(c: Context) = File(c.cacheDir, "lyrics2").apply { mkdirs() }
    private fun keyOf(title: String, artist: String, durS: Int): String {
        val m = MessageDigest.getInstance("MD5").digest((title.lowercase() + "|" + artist.lowercase() + "|" + (durS / 3)).toByteArray())
        return m.joinToString("") { "%02x".format(it) }
    }

    fun clearCache(c: Context): Int {
        var n = 0
        dir(c).listFiles()?.forEach { if (it.delete()) n++ }
        return n
    }

    fun cacheCount(c: Context): Int = dir(c).listFiles()?.count { it.name.endsWith(".json") } ?: 0

    private fun readCache(c: Context, k: String): Pair<Boolean, Result?> {     // (có trong cache?, kết quả)
        val f = File(dir(c), "$k.json")
        if (f.exists()) {
            try {
                val j = JSONObject(f.readText())
                val arr = j.getJSONArray("lines")
                val lines = ArrayList<Line>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val w = o.optJSONArray("w")
                    val words = ArrayList<Word>()
                    if (w != null) for (k2 in 0 until w.length()) { val x = w.getJSONArray(k2); words.add(Word(x.getLong(0), x.getLong(1), x.getString(2))) }
                    lines.add(Line(o.getLong("t"), o.getString("x"), words))
                }
                if (lines.isNotEmpty()) return Pair(true, Result(lines, j.optString("src") + " (cache)"))
            } catch (_: Exception) {}
        }
        val n = File(dir(c), "$k.none")
        if (n.exists() && System.currentTimeMillis() - n.lastModified() < NEG_TTL_MS) return Pair(true, null)
        return Pair(false, null)
    }

    private fun writeCache(c: Context, k: String, r: Result?) {
        try {
            if (r == null) { File(dir(c), "$k.none").writeText("0"); return }
            val arr = JSONArray()
            for (l in r.lines) {
                val o = JSONObject().put("t", l.t).put("x", l.text)
                if (l.words.isNotEmpty()) o.put("w", JSONArray().apply { for (w in l.words) put(JSONArray().put(w.t).put(w.dur).put(w.text)) })
                arr.put(o)
            }
            File(dir(c), "$k.json").writeText(JSONObject().put("src", r.source).put("lines", arr).toString())
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- điều phối
    private class Cand(val lines: List<Line>, val src: String, val repDurMs: Long)

    private var lastKey = ""

    /** Lời của ytm-rs thành dòng cho ESP32: bỏ dòng nhạc dạo, chữ của bè phụ (bg) không chạy */
    private fun toLines(l: YtmLyrics.Lyrics): List<Line> = l.lines.filter { !it.instrumental && it.text.isNotBlank() }.map { x ->
        val words = if (l.word) x.parts.filter { !it.bg }.map { Word(it.start.toLong(), it.dur.toLong(), it.text) } else emptyList()
        Line(x.start.toLong(), x.text, words)
    }

    /** Mọi nguồn (như ytm-rs) cho bài này; null = lỗi mạng */
    private fun all(c: Context, title0: String, artist0: String, album: String, durMs: Long, log: (String) -> Unit): List<YtmLyrics.Lyrics> {
        val bare = cleanTitle(title0); val main = cleanArtist(artist0)
        log("Đang tìm bài trên YouTube Music…")
        val vid = try { ytVideoId(bare, main) } catch (_: Exception) { null } ?: ""
        log(if (vid.isEmpty()) "Không thấy bài trên YouTube Music, chỉ tra LRCLib" else "Đang tra lời (Better Lyrics, Unison, LRCLib…)")
        val q = YtmLyrics.Query(vid, title0.trim(), artist0.trim(), album.ifBlank { null }, (durMs / 1000).toInt(), bare, main)
        val neOn = "netease-wordsynced" !in disabled(c) || "netease-synced" !in disabled(c)
        return YtmLyrics.fetch(q, neOn, log)
    }

    fun fetch(c: Context, title0: String, artist0: String, album: String, durMs: Long, mxKey: String,
              log: (String) -> Unit): Result? {
        val title = cleanTitle(title0)
        val artist = cleanArtist(artist0)
        if (title.isBlank()) return null
        val durS = (durMs / 1000).toInt()
        val k = keyOf(title, artist, durS)
        if (lastKey.isNotEmpty() && lastKey != k) {                       // sang bài mới: xóa cache bài cũ
            File(dir(c), "$lastKey.json").delete(); File(dir(c), "$lastKey.none").delete()
        }
        lastKey = k
        val cached = readCache(c, k)
        if (cached.first) { log(if (cached.second != null) "Lấy từ cache" else "Đã tra trước đó: không có lời"); return cached.second }

        netFail = false
        val set = try { all(c, title0, artist0, album, durMs, log) } catch (e: Exception) { netFail = true; log("Lỗi tra lời: " + e.message); emptyList() }
        val off = disabled(c)
        val pick = order(c).filter { it !in off }.firstNotNullOfOrNull { id -> set.firstOrNull { it.provider == id && it.timed && it.usable } }
        val res = pick?.let { p ->
            val lines = toLines(p)
            if (lines.isEmpty()) null else Result(lines, sourceName(p.provider).replace("  ", " · ") + if (p.word) " · chạy từng chữ" else "")
        }
        if (res != null) writeCache(c, k, res) else if (!netFail && set.isNotEmpty()) writeCache(c, k, null)
        return res
    }

    @Volatile private var netFail = false

    /** Chọn thủ công: mọi nguồn có lời (kể cả nguồn đang tắt), theo thứ tự người dùng xếp. */
    fun candidates(c: Context, title0: String, artist0: String, album: String, durMs: Long, mxKey: String, log: (String) -> Unit): List<Option> {
        val set = all(c, title0, artist0, album, durMs, log)
        val out = ArrayList<Option>()
        for (id in order(c)) {
            val l = set.firstOrNull { it.provider == id && it.timed && it.usable } ?: continue
            val lines = toLines(l)
            if (lines.size >= 3) out.add(Option(sourceName(id).replace("  ", " · "), score(Cand(lines, id, 0), durMs), lines))
        }
        return out
    }

    /** Ghi cache cho lời người dùng chọn tay. */
    fun store(c: Context, title0: String, artist0: String, durMs: Long, o: Option) {
        val title = cleanTitle(title0); val artist = cleanArtist(artist0)
        val k = keyOf(title, artist, (durMs / 1000).toInt())
        lastKey = k
        writeCache(c, k, Result(o.lines, o.src + " · chọn tay"))
    }

    /** Điểm 0..100: lời này có khớp với bài đang phát (thời lượng) không. */
    private fun score(c: Cand, durMs: Long): Int {
        var s = 100
        val first = c.lines.first().t; val last = c.lines.last().t
        if (c.lines.size < 8) s -= 25
        if (durMs > 0) {
            if (c.repDurMs > 0) {
                val d = Math.abs(c.repDurMs - durMs) / 1000
                s -= when { d <= 2 -> 0; d <= 5 -> 10; d <= 10 -> 35; else -> 60 }
            }
            val cov = last.toDouble() / durMs
            s -= when { cov > 1.03 -> 60; cov >= 0.80 -> 0; cov >= 0.60 -> 15; else -> 40 }
            if (first > durMs * 0.3) s -= 30
        } else s -= 10
        return s.coerceIn(0, 100)
    }

    /** Độ giống 2 chuỗi (Dice theo cặp ký tự), 0..1 */
    private fun sim(a0: String, b0: String): Double {
        val a = norm(a0).replace(" ", ""); val b = norm(b0).replace(" ", "")
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val m = HashMap<String, Int>()
        for (i in 0 until a.length - 1) m.merge(a.substring(i, i + 2), 1, Int::plus)
        var hit = 0
        for (i in 0 until b.length - 1) { val g = b.substring(i, i + 2); val n = m[g] ?: 0; if (n > 0) { hit++; m[g] = n - 1 } }
        return 2.0 * hit / (a.length - 1 + b.length - 1)
    }

    private val metaRe = Regex("^(作词|作曲|编曲|制作人?|混音|母带|录音|监制|词|曲|lyrics?|music|composed?|arranged|produced|written)\\s*(by)?\\s*[:：]", RegexOption.IGNORE_CASE)
    private fun cleanLines(l: List<Line>): List<Line> = l.filter { !metaRe.containsMatchIn(it.text) }

    private fun cleanTitle(t: String): String {
        var s = t
        s = s.replace(Regex("\\s*[\\(\\[][^\\)\\]]*(official|video|audio|lyric|lyrics|mv|m/v|hd|4k|remaster|visualizer|live)[^\\)\\]]*[\\)\\]]", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\s*(feat\\.?|ft\\.?)\\s.*$", RegexOption.IGNORE_CASE), "")
        return s.trim()
    }

    private fun cleanArtist(a: String): String =
        a.replace(Regex("\\s*-\\s*Topic$", RegexOption.IGNORE_CASE), "").substringBefore(" & ").substringBefore(", ").trim()

    // ---------------------------------------------------------------- HTTP
    private fun http(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap()): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 8000; c.readTimeout = 10000
            c.setRequestProperty("User-Agent", UA)
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code == 404) return null
            if (code >= 500 || code == 429) { netFail = true; return null }
            if (code !in 200..299) return null
            return c.inputStream.bufferedReader().use { it.readText() }
        } catch (e: java.io.IOException) {
            netFail = true; throw e
        } finally { c.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---------------------------------------------------------------- LRC
    private val tsRe = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    fun parseLrc(text: String): List<Line> {
        val out = ArrayList<Line>()
        for (raw in text.lineSequence()) {
            val ms = tsRe.findAll(raw).toList()
            if (ms.isEmpty()) continue
            val body = raw.substring(ms.last().range.last + 1).trim()
                .replace(Regex("<\\d+:\\d+(?:[.:]\\d+)?>"), "")       // enhanced LRC: <mm:ss.xx>
            if (body.isEmpty()) continue
            for (m in ms) {
                val mm = m.groupValues[1].toLong(); val ss = m.groupValues[2].toLong()
                val f = m.groupValues[3]
                val frac = if (f.isEmpty()) 0L else when (f.length) { 1 -> f.toLong() * 100; 2 -> f.toLong() * 10; else -> f.take(3).toLong() }
                out.add(Line(mm * 60000 + ss * 1000 + frac, body))
            }
        }
        out.sortBy { it.t }
        return out
    }

    private fun lrcCand(text: String, src: String, repDurMs: Long): Cand? {
        val l = cleanLines(parseLrc(text))
        return if (l.size >= 3) Cand(l, src, repDurMs) else null
    }

    // ---------------------------------------------------------------- 1) Musixmatch (token "ảo" như app desktop, như thư viện syncedlyrics; hoặc khóa API chính thức nếu bạn nhập)
    private const val MX = "https://apic-desktop.musixmatch.com/ws/1.1/"
    private val mxHeaders = mapOf("Cookie" to "AWSELB=0; AWSELBCORS=0", "Accept" to "application/json")
    private var mxToken = ""
    private var mxTokenAt = 0L
    @Volatile var mxLastErr = ""

    /** Token Musixmatch miễn phí (tạo tự động như app desktop), lưu lại trong app, tự nạp lại khi hết hạn (~10 phút) hoặc bị từ chối. */
    @Synchronized fun mxGetToken(c: Context, force: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (mxToken.isEmpty()) { mxToken = Prefs.str(c, "mx_tok"); mxTokenAt = Prefs.str(c, "mx_tok_t", "0").toLongOrNull() ?: 0L }
        if (!force && mxToken.isNotEmpty() && now - mxTokenAt < 9 * 60 * 1000L) return mxToken
        mxToken = ""
        val r = try { http(MX + "token.get?user_language=en&app_id=web-desktop-app-v1.0&t=$now", headers = mxHeaders) } catch (e: Exception) { mxLastErr = "lỗi mạng"; null }
        if (r == null) { if (mxLastErr.isEmpty()) mxLastErr = "không có phản hồi"; return null }
        val msg = JSONObject(r).optJSONObject("message")
        val code = msg?.optJSONObject("header")?.optInt("status_code", 0) ?: 0
        val t = msg?.optJSONObject("body")?.optString("user_token", "") ?: ""
        if (code != 200 || t.isBlank() || t.startsWith("UpgradedUnitedToken")) { mxLastErr = "Musixmatch từ chối cấp token (mã $code)"; return null }
        mxToken = t; mxTokenAt = now; mxLastErr = ""
        Prefs.putStr(c, "mx_tok", t); Prefs.putStr(c, "mx_tok_t", now.toString())
        return t
    }

    fun mxTokenStatus(c: Context): String {
        val t = Prefs.str(c, "mx_tok"); val at = Prefs.str(c, "mx_tok_t", "0").toLongOrNull() ?: 0L
        if (t.isEmpty()) return "Token Musixmatch: chưa nạp" + (if (mxLastErr.isNotEmpty()) " ($mxLastErr)" else "")
        val min = (System.currentTimeMillis() - at) / 60000
        return "Token Musixmatch: ✓ đã nạp tự động ($min phút trước)" + (if (mxLastErr.isNotEmpty()) " – lần làm mới gần nhất lỗi: $mxLastErr" else "")
    }

    fun mxTokenAgeMs(c: Context): Long {
        val at = Prefs.str(c, "mx_tok_t", "0").toLongOrNull() ?: 0L
        return if (Prefs.str(c, "mx_tok").isEmpty()) Long.MAX_VALUE else System.currentTimeMillis() - at
    }

    /** Gọi API desktop của Musixmatch; tự lấy token mới và thử lại 1 lần khi token bị từ chối (401). */
    private fun mxCall(c: Context, ep: String, params: String): JSONObject? {
        for (attempt in 0..1) {
            val tok = mxGetToken(c, attempt == 1) ?: return null
            val r = http(MX + ep + "?" + params + "&app_id=web-desktop-app-v1.0&usertoken=" + enc(tok) + "&t=" + System.currentTimeMillis(), headers = mxHeaders) ?: return null
            val msg = JSONObject(r).optJSONObject("message") ?: return null
            val code = msg.optJSONObject("header")?.optInt("status_code", 0) ?: 0
            if (code == 401) { mxToken = ""; Prefs.putStr(c, "mx_tok", ""); continue }
            if (code != 200) return null
            return msg.optJSONObject("body") ?: JSONObject()
        }
        return null
    }

    private fun musixmatch(c: Context, title: String, artist: String, durS: Int, key: String): Cand? {
        if (key.isNotBlank()) {                                     // khóa chính thức của bạn (nếu có)
            var u = "https://api.musixmatch.com/ws/1.1/matcher.subtitle.get?format=json&subtitle_format=lrc" +
                "&q_track=" + enc(title) + "&q_artist=" + enc(artist) + "&apikey=" + enc(key.trim())
            if (durS > 0) u += "&f_subtitle_length=$durS&f_subtitle_length_max_deviation=4"
            val r = http(u)
            if (r != null) {
                val msg = JSONObject(r).optJSONObject("message")
                if ((msg?.optJSONObject("header")?.optInt("status_code", 0) ?: 0) == 200) {
                    val body = msg?.optJSONObject("body")?.optJSONObject("subtitle")?.optString("subtitle_body", "") ?: ""
                    if (body.isNotBlank()) lrcCand(body, "Musixmatch", durS * 1000L)?.let { return it }
                }
            }
        }
        val sb = mxCall(c, "track.search", "q=" + enc("$title $artist".trim()) + "&page_size=6&page=1") ?: return null
        val list = sb.optJSONArray("track_list") ?: return null
        var bestId = 0L; var bestScore = 0.0; var bestLen = 0L
        for (i in 0 until list.length()) {
            val t = list.optJSONObject(i)?.optJSONObject("track") ?: continue
            if (t.optInt("has_subtitles", 0) != 1) continue
            val sT = sim(title, t.optString("track_name", ""))
            val sA = if (artist.isBlank()) 0.7 else sim(artist, t.optString("artist_name", ""))
            if (sT < 0.7 || sA < 0.5) continue
            val len = t.optLong("track_length", 0) * 1000
            var sc = sT * 2 + sA
            if (durS > 0 && len > 0) sc -= Math.min(1.5, Math.abs(len / 1000 - durS) / 10.0)
            if (sc > bestScore) { bestScore = sc; bestId = t.optLong("track_id", 0); bestLen = len }
        }
        if (bestId == 0L) return null
        val lb = mxCall(c, "track.subtitle.get", "track_id=$bestId&subtitle_format=lrc") ?: return null
        val body = lb.optJSONObject("subtitle")?.optString("subtitle_body", "") ?: ""
        if (body.isBlank()) return null
        return lrcCand(body, "Musixmatch", bestLen)
    }

    // ---------------------------------------------------------------- 2) LRCLIB
    private fun lrclib(title: String, artist: String, album: String, durS: Int, durMs: Long): Cand? {
        val base = "https://lrclib.net/api/"
        var q = "get?track_name=" + enc(title) + "&artist_name=" + enc(artist)
        if (album.isNotBlank()) q += "&album_name=" + enc(album)
        if (durS > 0) q += "&duration=$durS"
        val r1 = http(base + q)
        var best: Cand? = null
        if (r1 != null) best = lrclibCand(JSONObject(r1))
        if (best == null && !netFail) {
            val r2 = http(base + "search?track_name=" + enc(title) + (if (artist.isNotBlank()) "&artist_name=" + enc(artist) else ""))
            val arr = if (r2 != null) JSONArray(r2) else JSONArray()
            var bestD = Long.MAX_VALUE
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cd = lrclibCand(o) ?: continue
                val d = if (durMs > 0 && cd.repDurMs > 0) Math.abs(cd.repDurMs - durMs) else 0L
                if (durMs > 0 && d > 6000) continue
                if (d < bestD) { bestD = d; best = cd }
            }
        }
        return best
    }

    private fun lrclibCand(o: JSONObject): Cand? {
        if (o.optBoolean("instrumental", false)) return null
        val s = o.optString("syncedLyrics", "")
        if (s.isBlank() || s == "null") return null
        return lrcCand(s, "LRCLIB", (o.optDouble("duration", 0.0) * 1000).toLong())
    }

    // ---------------------------------------------------------------- 3) NetEase (API công khai)
    private val neHeaders = mapOf("Referer" to "https://music.163.com/", "Cookie" to "appver=2.0.2; os=pc")

    private fun netease(title: String, artist: String, durMs: Long): Cand? {
        val sr = http("https://music.163.com/api/search/get/web?csrf_token=&hlpretag=&hlposttag=&s=" + enc("$title $artist".trim()) +
            "&type=1&offset=0&total=true&limit=8", headers = neHeaders) ?: return null
        val songs = JSONObject(sr).optJSONObject("result")?.optJSONArray("songs") ?: return null
        var bestId = 0L; var bestSc = 0.0; var bestLen = 0L
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val art = o.optJSONArray("artists")?.optJSONObject(0)?.optString("name", "") ?: ""
            val sT = sim(title, o.optString("name", ""))
            val sA = if (artist.isBlank()) 0.7 else sim(artist, art)
            if (sT < 0.7 || sA < 0.5) continue
            val len = o.optLong("duration", 0)
            var sc = sT * 2 + sA
            if (durMs > 0 && len > 0) sc -= Math.min(1.5, Math.abs(len - durMs) / 10000.0)
            if (sc > bestSc) { bestSc = sc; bestId = o.optLong("id", 0); bestLen = len }
        }
        if (bestId == 0L) return null
        val lr = http("https://music.163.com/api/song/lyric?id=$bestId&lv=1&kv=1&tv=-1", headers = neHeaders) ?: return null
        val lrc = JSONObject(lr).optJSONObject("lrc")?.optString("lyric", "") ?: ""
        if (lrc.isBlank()) return null
        return lrcCand(lrc, "NetEase", bestLen)
    }

    // ---------------------------------------------------------------- 3) YouTube Music (không chính thức, có thể hỏng khi YouTube đổi)
    private const val YT = "https://music.youtube.com/youtubei/v1/"
    private const val YT_KEY = "?prettyPrint=false&alt=json&key=AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30"

    private fun ytCtx(client: String, ver: String) =
        JSONObject().put("client", JSONObject().put("clientName", client).put("clientVersion", ver).put("hl", "en").put("gl", "US"))

    private val webHeaders = mapOf("Origin" to "https://music.youtube.com", "Referer" to "https://music.youtube.com/",
        "X-Goog-Api-Format-Version" to "1", "Accept-Language" to "en-US,en;q=0.9")

    private fun ytMusic(title: String, artist: String, durS: Int): Cand? {
        val web = ytCtx("WEB_REMIX", "1.20241127.01.00")
        // 1) tìm bài (bộ lọc "Songs")
        val sb = JSONObject().put("context", JSONObject().put("client", web.getJSONObject("client")))
            .put("query", "$title $artist").put("params", "EgWKAQIIAWoMEA4QChADEAQQCRAF")
        val sr = http(YT + "search" + YT_KEY, "POST", sb.toString(), webHeaders) ?: return null
        val vid = pickVideoId(JSONObject(sr), title) ?: return null
        // 2) lấy browseId của tab Lyrics
        val nb = JSONObject().put("context", JSONObject().put("client", web.getJSONObject("client")))
            .put("videoId", vid).put("isAudioOnly", true)
        val nr = http(YT + "next" + YT_KEY, "POST", nb.toString(), webHeaders) ?: return null
        val bid = findBrowseId(JSONObject(nr)) ?: return null
        // 3) lời có thời gian (cần client ANDROID_MUSIC)
        val and = ytCtx("ANDROID_MUSIC", "7.21.50")
        val bb = JSONObject().put("context", JSONObject().put("client", and.getJSONObject("client"))).put("browseId", bid)
        val hdr = webHeaders + mapOf("User-Agent" to "com.google.android.apps.youtube.music/7.21.50 (Linux; U; Android 14) gzip")
        val br = http(YT + "browse" + YT_KEY, "POST", bb.toString(), hdr) ?: return null
        val arr = findKey(JSONObject(br), "timedLyricsData") as? JSONArray ?: return null
        val out = ArrayList<Line>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val txt = o.optString("lyricLine", "").trim()
            if (txt.isEmpty()) continue
            val cue = o.optJSONObject("cueRange") ?: continue
            val st = cue.opt("startTimeMilliseconds")?.toString()?.toDoubleOrNull() ?: continue
            out.add(Line(st.toLong(), txt))
        }
        out.sortBy { it.t }
        return if (out.size >= 3) Cand(out, "YouTube Music", durS * 1000L) else null
    }

    /** Mã video YouTube Music của bài (Better Lyrics và Unison tra theo mã này, như ytm-rs). */
    fun ytVideoId(title: String, artist: String): String? {
        val web = ytCtx("WEB_REMIX", "1.20241127.01.00")
        val sb = JSONObject().put("context", JSONObject().put("client", web.getJSONObject("client")))
            .put("query", "$title $artist").put("params", "EgWKAQIIAWoMEA4QChADEAQQCRAF")
        val sr = http(YT + "search" + YT_KEY, "POST", sb.toString(), webHeaders) ?: return null
        return pickVideoId(JSONObject(sr), title)
    }

    /** Kết quả tìm kiếm đầu tiên có chữ khớp tên bài (tránh lấy nhầm bài khác). */
    private fun pickVideoId(root: JSONObject, title: String): String? {
        val items = ArrayList<JSONObject>()
        collect(root, "musicResponsiveListItemRenderer", items)
        val want = norm(title)
        var n = 0
        for (item in items) {
            if (n++ >= 6) break
            val txt = norm(allText(item))
            val id = firstString(item, "videoId") ?: continue
            if (want.isNotEmpty() && txt.contains(want)) return id
        }
        return null
    }

    private fun norm(s: String): String =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun allText(o: Any?, sb: StringBuilder = StringBuilder()): String {
        when (o) {
            is JSONObject -> { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); val v = o.opt(k); if (k == "text" && v is String) sb.append(v).append(' ') else allText(v, sb) } }
            is JSONArray -> for (i in 0 until o.length()) allText(o.opt(i), sb)
        }
        return sb.toString()
    }

    private fun collect(o: Any?, key: String, out: MutableList<JSONObject>) {
        when (o) {
            is JSONObject -> { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); val v = o.opt(k); if (k == key && v is JSONObject) out.add(v) else collect(v, key, out) } }
            is JSONArray -> for (i in 0 until o.length()) collect(o.opt(i), key, out)
        }
    }

    private fun firstString(o: Any?, key: String): String? {
        when (o) {
            is JSONObject -> { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); val v = o.opt(k); if (k == key && v is String) return v; firstString(v, key)?.let { return it } } }
            is JSONArray -> for (i in 0 until o.length()) firstString(o.opt(i), key)?.let { return it }
        }
        return null
    }

    private fun findKey(o: Any?, key: String): Any? {
        when (o) {
            is JSONObject -> { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); val v = o.opt(k); if (k == key) return v; findKey(v, key)?.let { return it } } }
            is JSONArray -> for (i in 0 until o.length()) findKey(o.opt(i), key)?.let { return it }
        }
        return null
    }

    private fun findBrowseId(o: Any?): String? {
        when (o) {
            is JSONObject -> { val ks = o.keys(); while (ks.hasNext()) { val k = ks.next(); val v = o.opt(k); if (k == "browseId" && v is String && v.startsWith("MPLYt")) return v; findBrowseId(v)?.let { return it } } }
            is JSONArray -> for (i in 0 until o.length()) findBrowseId(o.opt(i))?.let { return it }
        }
        return null
    }
}
