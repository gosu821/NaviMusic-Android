package com.navimusic.bridge

import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lời bài hát theo đúng logic của ytm-rs (grapedjuice/ytm-rs, GPL-3.0, src/lyrics.rs), viết lại bằng Kotlin:
 * cùng các nguồn (Better Lyrics qua proxy của ytm-rs, Unison, LRCLib, NetEase), cùng thứ tự ưu tiên,
 * cùng cách đọc TTML / QRC / LRC có thời gian từng chữ / yrc. Bỏ phần dịch, phiên âm và ca sĩ (ESP32 không dùng).
 * Gọi trên luồng nền.
 */
object YtmLyrics {
    /** Một nguồn của ytm-rs: khóa (giống ytm-rs), tên, kiểu thời gian. Chỉ các nguồn CÓ thời gian (ESP32 cần). */
    class Provider(val key: String, val name: String, val kind: String)

    val PROVIDERS = listOf(
        Provider("bLyrics-richsynced", "Better Lyrics", "syllable"),
        Provider("unison-richsynced", "Unison", "syllable"),
        Provider("binimum-richsynced", "BiniLyrics", "syllable"),
        Provider("unison-wordsynced", "Unison", "word"),
        Provider("portato-richsynced", "QQ Music (Portato)", "word"),
        Provider("netease-wordsynced", "NetEase Cloud Music", "word"),
        Provider("bLyrics-synced", "Better Lyrics", "line"),
        Provider("unison-synced", "Unison", "line"),
        Provider("binimum-synced", "BiniLyrics", "line"),
        Provider("lrclib-synced", "LRCLib", "line"),
        Provider("legato-synced", "KuGou (Legato)", "line"),
        Provider("netease-synced", "NetEase Cloud Music", "line"),
    )
    /** NetEase mặc định tắt, như ytm-rs. */
    val OFF_BY_DEFAULT = setOf("netease-wordsynced", "netease-synced")

    class Part(var start: Int, var dur: Int, var text: String, val bg: Boolean)
    class Line(var start: Int, var dur: Int, var text: String, val parts: MutableList<Part> = ArrayList(), var instrumental: Boolean = false) {
        fun end() = start + dur
    }
    class Lyrics(val provider: String, val lines: List<Line>) {
        /** ytm-rs deriveSync: có chữ nào có độ dài => chạy từng chữ */
        val word: Boolean = lines.any { !it.instrumental && it.parts.any { p -> p.dur != 0 } }
        val timed: Boolean = word || !lines.all { it.start == 0 }
        val usable: Boolean = lines.any { !it.instrumental && it.text.isNotBlank() }
    }

    class Query(val videoId: String, val song: String, val artist: String, val album: String?, val durationS: Int,
                val bareSong: String, val mainArtist: String)

    private const val LYRICS_PROXY = "https://ytm-rs-lyrics.grapedjuice.workers.dev/"
    private const val UNISON_API = "https://unison.betterlyrics.org/lyrics"
    private const val LRCLIB_SEARCH = "https://lrclib.net/api/search"
    private const val NETEASE = "https://music.163.com"
    private const val UA = "NaviMusicBridge (lyrics as in ytm-rs; +https://github.com/grapedjuice/ytm-rs)"
    private var proxyDownAt = 0L

    // ---------------------------------------------------------------- tra lời
    /** Mọi nguồn có lời cho bài này (như ytm-rs Client::fetch), xếp theo thứ tự mặc định. */
    fun fetch(q: Query, netease: Boolean, log: (String) -> Unit): List<Lyrics> {
        val out = ArrayList<Lyrics>()
        val jobs = ArrayList<Thread>()
        fun job(name: String, f: () -> List<Lyrics>) {
            jobs.add(Thread {
                val r = try { f() } catch (e: Exception) { log("$name: " + (e.message ?: e.javaClass.simpleName)); emptyList() }
                synchronized(out) { out.addAll(r) }
            }.apply { start() })
        }
        if (q.videoId.isNotEmpty()) {
            job("Better Lyrics") { fetchStream(q) }
            job("Unison") { fetchUnison(q) }
        }
        if (netease) job("NetEase") { fetchNetease(q) }
        for (t in jobs) t.join(25000)
        val have = synchronized(out) { out.toList() }
        val res = ArrayList(have)
        // ytm-rs: hỏi LRCLib trực tiếp nếu luồng Better Lyrics không có LRCLib
        if (res.none { it.provider == "lrclib-synced" }) {
            try { res.addAll(fetchLrclib(q)) } catch (e: Exception) { log("LRCLib: " + e.message) }
        }
        val order = PROVIDERS.map { it.key }
        res.sortBy { order.indexOf(it.provider).let { i -> if (i < 0) 999 else i } }
        return res
    }

    private fun stamp(r: List<Lyrics>, p: String, lines: List<Line>): List<Lyrics> =
        if (lines.isEmpty()) r else r.filter { it.provider != p } + Lyrics(p, lines)

    private fun fetchStream(q: Query): List<Lyrics> {
        if (System.currentTimeMillis() - proxyDownAt < 60_000) return emptyList()
        val form = ArrayList<Pair<String, String>>()
        form.add("videoId" to q.videoId)
        if (q.song.isNotEmpty()) form.add("song" to q.song)
        if (q.artist.isNotEmpty()) form.add("artist" to q.artist)
        if (q.durationS > 0) form.add("duration" to q.durationS.toString())
        q.album?.let { form.add("album" to it) }
        form.add("alwaysFetchMetadata" to "false")
        val body = form.joinToString("&") { enc(it.first) + "=" + enc(it.second) }
        val (code, text) = try { http(LYRICS_PROXY + "v2/lyrics", "POST", body, mapOf("Content-Type" to "application/x-www-form-urlencoded"), 20000) }
                           catch (e: Exception) { proxyDownAt = System.currentTimeMillis(); throw e }
        if (code !in 200..299) { if (code >= 500 || code == 404) proxyDownAt = System.currentTimeMillis(); return emptyList() }
        return fromStream(text ?: "", q)
    }

    /** processStreamData: lời của từng nhà cung cấp trong 1 câu trả lời SSE */
    fun fromStream(body: String, q: Query): List<Lyrics> {
        var out: List<Lyrics> = emptyList()
        var durMs = q.durationS * 1000
        var title = q.song; var artist = q.artist
        for (block in body.split("\n\n").flatMap { it.split("\r\n\r\n") }) {
            var event = ""; val data = StringBuilder()
            for (line in block.lines()) {
                if (line.startsWith("event:")) event = line.substring(6).trim()
                else if (line.startsWith("data:")) data.append(line.substring(5).trim())
            }
            val d = data.toString()
            if (d.isEmpty() || d == "[DONE]") continue
            val v = try { JSONObject(d) } catch (_: Exception) { continue }
            if (event == "metadata") {
                val du = v.opt("duration")
                val ds = when (du) { is String -> du.toDoubleOrNull(); is Number -> du.toDouble(); else -> null }
                if (ds != null) durMs = (ds * 1000).toInt()
                v.optString("song").takeIf { it.isNotEmpty() }?.let { title = it }
                v.optString("artist").takeIf { it.isNotEmpty() }?.let { artist = it }
                continue
            }
            val r = v.optJSONObject("results") ?: continue
            fun s(k: String): String? = r.optString(k).takeIf { it.isNotEmpty() && r.opt(k) is String }
            fun inner(k: String): String? = s(k)?.let { try { JSONObject(it).optString("lyrics").takeIf { x -> x.isNotEmpty() } } catch (_: Exception) { null } }
            when (v.optString("provider")) {
                "lrclib" -> s("synced")?.let { out = stamp(out, "lrclib-synced", parseLrc(it, durMs)) }
                "kugou" -> inner("lyrics")?.let { out = stamp(out, "legato-synced", parseLrc(it, durMs)) }
                "qq" -> inner("lyrics")?.let { out = stamp(out, "portato-richsynced", parseQrc(it, durMs, title, artist)) }
                "golyrics" -> s("lyrics")?.let { raw ->
                    val ttml = try { JSONObject(raw).optString("ttml").takeIf { it.isNotEmpty() } } catch (_: Exception) { null } ?: raw
                    val t = parseTtml(ttml, durMs)
                    out = stamp(out, if (t.second) "bLyrics-richsynced" else "bLyrics-synced", t.first)
                }
                "binimum" -> s("lyrics")?.let { raw ->
                    val t = parseTtml(raw, durMs)
                    val word = when (r.optString("timingType")) { "syllable" -> true; "line" -> false; else -> t.second }
                    out = stamp(out, if (word) "binimum-richsynced" else "binimum-synced", t.first)
                }
            }
        }
        return out
    }

    private fun fetchUnison(q: Query): List<Lyrics> {
        val p = ArrayList<Pair<String, String>>()
        p.add("v" to q.videoId); p.add("song" to q.song); p.add("artist" to q.artist); p.add("duration" to q.durationS.toString())
        q.album?.let { p.add("album" to it) }
        val (code, text) = http(UNISON_API + "?" + p.joinToString("&") { enc(it.first) + "=" + enc(it.second) }, timeout = 10000)
        if (code == 404 || code !in 200..299 || text == null) return emptyList()
        val data = JSONObject(text).optJSONObject("data") ?: return emptyList()
        val format = data.optString("format"); val lyr = data.optString("lyrics")
        if (lyr.isEmpty()) return emptyList()
        val durMs = q.durationS * 1000
        return when (format) {
            "ttml" -> { val t = parseTtml(lyr, durMs); stamp(emptyList(), if (t.second) "unison-richsynced" else "unison-synced", t.first) }
            "lrc" -> stamp(emptyList(), if (data.optString("syncType") == "richsync") "unison-wordsynced" else "unison-synced", parseLrc(lyr, durMs))
            else -> emptyList()
        }
    }

    /** LRCLib: khớp theo tên bài + ca sĩ chính, lệch thời lượng <= 3 s, ưu tiên có thời gian rồi gần nhất */
    private fun fetchLrclib(q: Query): List<Lyrics> {
        if (q.bareSong.isEmpty() || q.mainArtist.isEmpty() || q.durationS <= 0) return emptyList()
        val (code, text) = http(LRCLIB_SEARCH + "?track_name=" + enc(q.bareSong) + "&artist_name=" + enc(q.mainArtist), timeout = 10000)
        if (code !in 200..299 || text == null) return emptyList()
        val hits = JSONArray(text)
        val durMs = q.durationS * 1000
        var best: JSONObject? = null; var bestKey = Pair(true, Int.MAX_VALUE)
        for (i in 0 until hits.length()) {
            val h = hits.optJSONObject(i) ?: continue
            if (h.optBoolean("instrumental")) continue
            val off = if (h.has("duration")) abs((h.optDouble("duration") * 1000).toInt() - durMs) else Int.MAX_VALUE
            if (off > 3000) continue
            val k = Pair(h.optString("syncedLyrics").isBlank(), off)
            if (best == null || compareValuesBy(k, bestKey, { it.first }, { it.second }) < 0) { best = h; bestKey = k }
        }
        val t = best?.optString("syncedLyrics")?.takeIf { it.isNotBlank() } ?: return emptyList()
        return stamp(emptyList(), "lrclib-synced", parseLrc(t, durMs))
    }

    private fun fetchNetease(q: Query): List<Lyrics> {
        if (q.durationS <= 0 || q.mainArtist.isBlank()) return emptyList()
        val hdr = mapOf("Referer" to NETEASE, "User-Agent" to "Mozilla/5.0")
        val (_, found) = http("$NETEASE/api/cloudsearch/pc?s=" + enc(q.bareSong + " " + q.mainArtist) + "&type=1&limit=10", headers = hdr, timeout = 4000)
        val songs = JSONObject(found ?: return emptyList()).optJSONObject("result")?.optJSONArray("songs") ?: return emptyList()
        val durMs = q.durationS * 1000
        var id = 0L; var bestOff = Int.MAX_VALUE
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val off = abs(s.optInt("dt") - durMs)
            if (off <= 3000 && sim(s.optString("name"), q.bareSong) > 0.6 && off < bestOff) { bestOff = off; id = s.optLong("id") }
        }
        if (id == 0L) return emptyList()
        val (_, ly) = http("$NETEASE/api/song/lyric/v1?id=$id&lv=-1&tv=-1&rv=-1&yv=-1", headers = hdr, timeout = 4000)
        val v = JSONObject(ly ?: return emptyList())
        fun text(k: String) = v.optJSONObject(k)?.optString("lyric") ?: ""
        val lrcOnly = { t: String -> t.lines().filter { !it.trimStart().startsWith("{") }.joinToString("\n") }
        var out: List<Lyrics> = emptyList()
        out = stamp(out, "netease-wordsynced", parseYrc(text("yrc"), durMs))
        val lines = parseLrc(lrcOnly(text("lrc")), durMs).filter { !neteaseNotice(it.text) }
        val starts = lines.filter { !it.instrumental && it.text.isNotBlank() }.map { it.start }
        if (starts.zipWithNext().any { it.first != it.second } || (starts.size == 1 && starts[0] > 0)) out = stamp(out, "netease-synced", lines)
        return out
    }

    private fun neteaseNotice(t: String): Boolean {
        val s = t.trim()
        return s.startsWith("纯音乐") || s.contains("请欣赏") || s.contains("暂无歌词")
    }

    // ---------------------------------------------------------------- HTTP
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun http(url: String, method: String = "GET", body: String? = null, headers: Map<String, String> = emptyMap(), timeout: Int = 10000): Pair<Int, String?> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 8000; c.readTimeout = timeout
            c.setRequestProperty("User-Agent", UA)
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            val text = if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
            return Pair(code, text)
        } finally { c.disconnect() }
    }

    // ---------------------------------------------------------------- dùng chung
    private const val INSTRUMENTAL_GAP_MS = 5000

    /** ytm-rs insert_instrumentals: dòng không có kết thúc chạy tới dòng sau; khoảng lặng > 5 s thành dòng nhạc dạo */
    private fun insertInstrumentals(lines: MutableList<Line>, songMs: Int): List<Line> {
        if (lines.isEmpty()) return lines
        for (i in lines.indices) if (lines[i].dur < 0) {
            val until = if (i + 1 < lines.size) lines[i + 1].start else songMs
            lines[i].dur = max(until - lines[i].start, 0)
        }
        val out = ArrayList<Line>()
        fun gap(s: Int, d: Int) = Line(s, d, "", instrumental = true)
        if (lines[0].start > INSTRUMENTAL_GAP_MS) out.add(gap(0, lines[0].start))
        val lastEnd = lines.maxOf { it.end() }
        for ((i, l) in lines.withIndex()) {
            out.add(l)
            if (i + 1 < lines.size) { val f = lines[i + 1].start - l.end(); if (f > INSTRUMENTAL_GAP_MS) out.add(gap(l.end(), f)) }
        }
        if (songMs - lastEnd > INSTRUMENTAL_GAP_MS) out.add(gap(lastEnd, songMs - lastEnd))
        return out
    }

    private val WRITER_TAGS = setOf("词", "詞", "作词", "作詞", "曲", "作曲", "词曲", "詞曲", "作词作曲", "作詞作曲", "writtenby", "lyricsby", "composedby", "lyricist", "composer")
    private val CREDIT_TAGS = setOf("编曲", "編曲", "和声", "和聲", "混音", "吉他", "制作人", "製作人", "演唱", "原唱", "翻唱", "后期", "後期", "和音", "录音", "錄音", "策划", "策劃",
        "伴奏", "美工", "海报", "海報", "旁白", "producedby", "arrangedby", "mixing", "mastering", "vocal", "vocals", "guitar", "bass", "drums", "producer", "arranger")
    private val CREDIT_SUFFIXES = setOf('词', '詞', '曲', '声', '聲', '音')

    private fun isCreditTag(t: String) = t in WRITER_TAGS || t in CREDIT_TAGS || (t.codePointCount(0, t.length) <= 4 && t.isNotEmpty() && t.last() in CREDIT_SUFFIXES)
    private fun isCreditLabel(t: String): Boolean {
        val n = t.lowercase().split(Regex("\\s+")).joinToString("")
        if (n in WRITER_TAGS || n in CREDIT_TAGS) return true
        val pieces = n.filter { it !in 'a'..'z' }.split('/', '&', '、', ',', '，', '・', '·').filter { it.isNotEmpty() }
        return pieces.isNotEmpty() && pieces.all { isCreditTag(it) }
    }
    /** "Nhãn: tên" là dòng ghi công chứ không phải lời */
    private fun isCreditLine(t0: String): Boolean {
        val t = t0.trim()
        val i = t.indexOfFirst { it == ':' || it == '：' }
        if (i <= 0) return false
        val rest = t.substring(i + 1).trimStart()
        return rest.isNotEmpty() && isCreditLabel(t.substring(0, i))
    }

    private fun sim(a0: String, b0: String): Float {
        val a = a0.lowercase(); val b = b0.lowercase()
        if (a.length < 2 || b.length < 2) return 0f
        val m = HashMap<String, Int>()
        for (i in 0 until a.length - 1) m.merge(a.substring(i, i + 2), 1, Int::plus)
        var hit = 0
        for (i in 0 until b.length - 1) { val g = b.substring(i, i + 2); val n = m[g] ?: 0; if (n > 0) { hit++; m[g] = n - 1 } }
        return hit * 2f / (a.length + b.length - 2)
    }

    // ---------------------------------------------------------------- LRC (cả LRC từng chữ <mm:ss.xx> và [bg: ...])
    private fun lrcTime(t: String): Int {
        val p = t.split(':')
        val s = when (p.size) {
            1 -> (p[0].toDoubleOrNull() ?: 0.0) * 1000
            2 -> (p[0].toDoubleOrNull() ?: 0.0).toInt() * 60000.0 + (p[1].toDoubleOrNull() ?: 0.0) * 1000
            3 -> (p[0].toDoubleOrNull() ?: 0.0).toInt() * 3600000.0 + (p[1].toDoubleOrNull() ?: 0.0).toInt() * 60000.0 + (p[2].toDoubleOrNull() ?: 0.0) * 1000
            else -> 0.0
        }
        return s.roundToInt()
    }

    private val META_TAGS = setOf("ti", "ar", "al", "au", "lr", "length", "by", "offset", "re", "tool", "ve", "#")

    /** (khoảng ký tự, thời gian) của các dấu [mm:ss.xx] hoặc <mm:ss.xx> */
    private fun stamps(s: String, open: Char, close: Char): List<Pair<IntRange, String>> {
        val out = ArrayList<Pair<IntRange, String>>()
        var i = 0
        while (true) {
            val o = s.indexOf(open, i); if (o < 0) break
            val c = s.indexOf(close, o + 1); if (c < 0) break
            val inner = s.substring(o + 1, c)
            val colon = inner.indexOf(':')
            val ok = colon > 0 && inner.substring(0, colon).all { it.isDigit() } && inner.substring(colon + 1).let { sec ->
                val dot = sec.indexOf('.')
                dot > 0 && dot < sec.length - 1 && sec.removeRange(dot, dot + 1).all { it.isDigit() }
            }
            if (ok) { out.add(Pair(o..c, inner)); i = c + 1 } else i = o + 1
        }
        return out
    }

    private fun removeRanges(s: String, r: List<Pair<IntRange, String>>): String {
        val sb = StringBuilder(); var at = 0
        for ((rg, _) in r) { sb.append(s, at, rg.first); at = rg.last + 1 }
        sb.append(s.substring(at)); return sb.toString()
    }

    /** Chữ và dấu thời gian xen kẽ (như split của JS có nhóm bắt) */
    private fun splitStamps(s: String): List<String> {
        val out = ArrayList<String>(); var at = 0
        for ((r, t) in stamps(s, '<', '>')) { out.add(s.substring(at, r.first)); out.add(t); at = r.last + 1 }
        out.add(s.substring(at)); return out
    }

    fun parseLrc(text: String, songMs: Int): List<Line> {
        val lines = ArrayList<Line>()
        var offset: String? = null
        for (raw in text.split('\n')) {
            val a = raw.trim()
            if (a.startsWith("[") && a.endsWith("]")) {
                val inner = a.substring(1, a.length - 1); val c = inner.indexOf(':')
                if (c > 0) { val tag = inner.substring(0, c); if (tag.all { it.isLetterOrDigit() || it == '_' } && tag in META_TAGS) { if (tag == "offset") offset = inner.substring(c + 1); continue } }
            }
            val ls = stamps(a, '[', ']')
            if (ls.isEmpty()) continue
            val times = ls.map { lrcTime(it.second) }
            val c = times.min(); val u = times.max()
            val g = removeRanges(a, ls).trim()
            val bgAt = g.lastIndexOf("[bg:")
            val (main, bg) = if (bgAt >= 0 && g.substring(bgAt).trimEnd().endsWith("]")) {
                val inner = g.substring(bgAt + 4).trimEnd(); Pair(g.substring(0, bgAt), inner.substring(0, inner.length - 1))
            } else Pair(g, null)
            val o = splitStamps(main)
            val spaced = o.withIndex().any { (e, w) -> e % 2 == 0 && e > 0 && e < o.size - 1 && w.isNotEmpty() && w.isBlank() }
            val parts = ArrayList<Part>(); var prev: Int? = null; val b = StringBuilder()
            fun walk(w: String, isBg: Boolean) {
                for ((m, seg) in splitStamps(w).withIndex()) {
                    if (m % 2 == 0) {
                        var d = seg
                        if (spaced) { val t = d.trim(); d = if (t.isEmpty() && d.isNotEmpty()) " " else t }
                        b.append(d)
                        parts.lastOrNull()?.let { it.text += d }
                    } else {
                        val d = lrcTime(seg)
                        val pv = prev; val last = parts.lastOrNull()
                        if (pv != null && last != null) last.dur = d - pv
                        parts.add(Part(d, 0, "", isBg)); prev = d
                    }
                }
            }
            walk(main, false)
            if (bg != null) walk(bg, true)
            if (isCreditLine(removeRanges(main, stamps(main, '<', '>')))) continue
            lines.add(Line(c, u - c, b.toString().trim(), parts))
        }
        val n = lines.size
        for (l in 0 until n) {
            val a = lines[l]
            if (l + 1 < n) {
                val next = lines[l + 1].start
                if (a.dur == 0) a.dur = max(next - a.start, 0)
                if (a.parts.isNotEmpty()) {
                    var c = next
                    for (f in a.parts) c = max(c, f.start)
                    val last = a.parts.last(); last.dur = max(next - last.start, 0)
                    a.dur = max(c - a.start, 0)
                }
            } else {
                val i = songMs - a.start
                if (a.dur == 0 && i > 0) a.dur = i
                a.parts.lastOrNull()?.let { val u = songMs - it.start; if (u > 0) it.dur = u }
            }
        }
        offset?.let { o ->
            val off = ((o.trim().toDoubleOrNull() ?: 0.0) * 1000).toInt()
            for (a in lines) { a.start -= off; for (p in a.parts) p.start -= off }
        }
        return lines
    }

    // ---------------------------------------------------------------- QRC (QQ Music, từng chữ)
    private fun qrcContent(t: String): String {
        val i = t.indexOf("LyricContent=\""); if (i < 0) return t
        val rest = t.substring(i + 14)
        var end = -1; var j = rest.indexOf('"')
        while (j >= 0) {
            val after = rest.substring(j + 1).trimStart()
            val eq = after.indexOf('=')
            if (after.startsWith("/>") || after.startsWith(">") || (eq > 0 && after.substring(0, eq).all { it in 'a'..'z' || it in 'A'..'Z' })) { end = j; break }
            j = rest.indexOf('"', j + 1)
        }
        if (end < 0) return t
        return rest.substring(0, end).replace("&quot;", "\"").replace("&amp;", "&")
    }

    private class QSyl(var text: String, val start: Int, val dur: Int)

    private fun qrcSyllables(t: String): MutableList<QSyl> {
        val out = ArrayList<QSyl>(); var s = 0; var i = 0
        while (true) {
            val o = t.indexOf('(', i); if (o < 0) break
            val c = t.indexOf(')', o + 1)
            val inner = if (c > 0) t.substring(o + 1, c) else null
            val ab = inner?.split(',')
            if (ab != null && ab.size == 2 && ab.all { x -> x.isNotEmpty() && x.all { it.isDigit() } }) {
                out.add(QSyl(t.substring(s, o), ab[0].toInt(), ab[1].toInt())); s = c + 1; i = c + 1
            } else i = o + 1
        }
        return out
    }

    fun parseQrc(text: String, songMs: Int, title: String, artist: String): List<Line> {
        if (text.isEmpty()) return emptyList()
        class Q(var time: Int, var duration: Int, var text: String, val syl: MutableList<QSyl>)
        val r = ArrayList<Q>()
        for (a in qrcContent(text).split('\n')) {
            val i = a.trim()
            if (i.isEmpty()) continue
            if (i.startsWith("[")) { val c = i.indexOf(':', 1); if (c > 1 && i.substring(1, c).all { it in 'a'..'z' || it in 'A'..'Z' }) continue }
            if (!i.startsWith("[")) continue
            val close = i.indexOf(']'); if (close < 0) continue
            val head = i.substring(1, close).split(','); if (head.size != 2) continue
            val time = head[0].toIntOrNull() ?: continue; val dur = head[1].toIntOrNull() ?: continue
            val syl = qrcSyllables(i.substring(close + 1))
            val g = Q(time, dur, syl.joinToString("") { it.text }, syl)
            if (r.size < 5 && syl.isNotEmpty()) {                     // bỏ dòng tên bài / ca sĩ / ghi công ở đầu
                val bf = { p: String -> p.lowercase().filter { it in 'a'..'z' || it.isDigit() || it in '\u3000'..'\u9fff' || it in '\uac00'..'\ud7af' } }
                val h = bf(g.text); val tt = bf(title); val ra = bf(artist)
                if ((tt.isNotEmpty() && h.contains(tt) && ra.isNotEmpty() && h.contains(ra)) || (tt.isNotEmpty() && h.contains(tt) && ra.isEmpty() && h.length < tt.length + 15) || (ra.isNotEmpty() && h == ra)) continue
                if (sim(g.text, "$title $artist") > 0.5f) continue
                if (syl.size > 2 && syl.all { abs(it.dur - syl[0].dur) < 10 }) continue
            }
            if (syl.isNotEmpty()) {                                    // "Ca sĩ: ..." ở đầu dòng: bỏ tên, dòng ghi công thì bỏ cả dòng
                val sb = StringBuilder(); var o = 0
                for (p in syl) { sb.append(p.text); o++; if (sb.contains(':') || sb.contains('：') || sb.length > 40) break }
                val ci = sb.indexOfFirst { it == ':' || it == '：' }
                if (ci > 0 && sb.length <= 40) {
                    val name = sb.substring(0, ci).trim(); val after = sb.substring(ci + 1)
                    if (isCreditLabel(name)) continue
                    if (name.isNotEmpty() && name.length <= 20 && (after.isNotBlank() || name.length <= 30)) {
                        val u = o - 1
                        val tc = syl[u].text.indexOfFirst { it == ':' || it == '：' }
                        val tail = if (tc >= 0) syl[u].text.substring(tc + 1).trimStart() else ""
                        if (tail.isNotEmpty()) { syl[u].text = tail; repeat(u) { syl.removeAt(0) } } else repeat(o) { syl.removeAt(0) }
                        g.text = syl.joinToString("") { it.text }.trimStart()
                        if (syl.isNotEmpty()) { g.time = syl.first().start; g.duration = syl.last().start + syl.last().dur - syl.first().start }
                    }
                }
            }
            r.add(g)
        }
        if (r.isEmpty()) return emptyList()
        val lines = ArrayList<Line>()
        for (i in r.indices) {
            val a = r[i]
            val parts = a.syl.map { Part(it.start, it.dur, it.text, false) }.toMutableList()
            var u = a.duration
            if (u == 0) u = if (i + 1 < r.size) max(r[i + 1].time - a.time, 0) else songMs - a.time
            parts.lastOrNull()?.let { f -> if (f.dur == 0) f.dur = if (i + 1 < r.size) max(r[i + 1].time - f.start, 0) else songMs - f.start }
            lines.add(Line(a.time, u, a.text, parts))
        }
        return insertInstrumentals(lines, songMs)
    }

    // ---------------------------------------------------------------- NetEase yrc (từng chữ)
    fun parseYrc(text: String, songMs: Int): List<Line> {
        val lines = ArrayList<Line>()
        val ms = { s: String -> s.trim().toIntOrNull()?.takeIf { it in 0..86_400_000 } }
        for (raw in text.lines()) {
            val t = raw.trim()
            if (!t.startsWith("[")) continue
            val close = t.indexOf(']'); if (close < 0) continue
            val hd = t.substring(1, close).split(','); if (hd.size != 2) continue
            val start = ms(hd[0]) ?: continue; val dur = ms(hd[1]) ?: continue
            var rest = t.substring(close + 1)
            val parts = ArrayList<Part>()
            while (rest.isNotEmpty()) {
                val m = Regex("^\\((\\d+),(\\d+),(-?\\d+)\\)").find(rest)
                if (m != null && ms(m.groupValues[1]) != null && ms(m.groupValues[2]) != null) {
                    parts.add(Part(m.groupValues[1].toInt(), m.groupValues[2].toInt(), "", false)); rest = rest.substring(m.value.length)
                } else {
                    val cp = rest.codePointAt(0); val n = Character.charCount(cp)
                    parts.lastOrNull()?.let { it.text += rest.substring(0, n) }
                    rest = rest.substring(n)
                }
            }
            val txt = parts.joinToString("") { it.text }.trim()
            if (txt.isEmpty() || isCreditLine(txt) || neteaseNotice(txt)) continue
            lines.add(Line(start, dur, txt, parts))
        }
        return insertInstrumentals(lines, songMs)
    }

    // ---------------------------------------------------------------- TTML (Better Lyrics, BiniLyrics, Unison)
    private class Node(val name: String, val attrs: Map<String, String>) { val kids = ArrayList<Any>() }

    private fun local(n: String) = n.substringAfter(':')

    private fun parseXml(src: String): Node? {
        val f = XmlPullParserFactory.newInstance(); f.isNamespaceAware = false
        val p = f.newPullParser()
        p.setInput(StringReader(src))
        val stack = ArrayList<Node>(); var root: Node? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val a = HashMap<String, String>()
                    for (i in 0 until p.attributeCount) a[local(p.getAttributeName(i))] = p.getAttributeValue(i)
                    val n = Node(local(p.name), a)
                    if (stack.isEmpty()) root = n else stack.last().kids.add(n)
                    stack.add(n)
                }
                XmlPullParser.END_TAG -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                XmlPullParser.TEXT -> if (stack.isNotEmpty()) p.text?.let { stack.last().kids.add(it) }
            }
            ev = p.next()
        }
        return root
    }

    /** parseTTMLTime: 1.5s / 2m / 1h / 250ms, hoặc h:m:s.fff */
    fun ttmlTime(t0: String?): Int {
        val t = (t0 ?: "").trim(); if (t.isEmpty()) return 0
        for ((suf, mul) in listOf("ms" to 1.0, "h" to 3_600_000.0, "m" to 60_000.0, "s" to 1000.0)) {
            if (t.endsWith(suf)) { val n = t.dropLast(suf.length); if (n.isNotEmpty() && n.all { it.isDigit() || it == '.' }) return ((n.toDoubleOrNull() ?: 0.0) * mul).roundToInt() }
        }
        val s = t.split(':').map { p -> p.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: 0.0 }
        val ms = when (s.size) {
            1 -> s[0] * 1000
            2 -> s[0].toInt() * 60000.0 + s[1] * 1000
            3 -> s[0].toInt() * 3600000.0 + s[1].toInt() * 60000.0 + s[2] * 1000
            else -> 0.0
        }
        return ms.roundToInt()
    }

    private fun spanText(n: Node): String {
        val sb = StringBuilder()
        for (c in n.kids) { if (c is String) sb.append(c) else if (c is Node && c.name == "span") sb.append(spanText(c)) }
        return sb.toString()
    }

    /** Lời (dòng, có chạy từng chữ không) */
    fun parseTtml(text: String, songMs: Int): Pair<List<Line>, Boolean> {
        val tt = try { parseXml(text.replace("\\\"", "\"")) } catch (_: Exception) { null } ?: return Pair(emptyList(), false)
        if (tt.name != "tt") return Pair(emptyList(), false)
        val body = tt.kids.filterIsInstance<Node>().firstOrNull { it.name == "body" } ?: return Pair(emptyList(), false)
        val lines = ArrayList<Line>(); var word = false
        for (d in body.kids.filterIsInstance<Node>().filter { it.name == "div" }) for (p in d.kids.filterIsInstance<Node>().filter { it.name == "p" }) {
            val begin = p.attrs["begin"] ?: continue
            val start = ttmlTime(begin); val end = ttmlTime(p.attrs["end"])
            val sb = StringBuilder(); val e = ArrayList<Part>(); var timed = false
            for (u in p.kids) {
                val bg = u is Node && u.attrs["role"] == "x-bg"
                val group: List<Any> = if (bg) (u as Node).kids else listOf(u)
                for (m in group) {
                    if (m is String) {
                        if (m.isEmpty()) continue
                        sb.append(m)
                        val st = e.lastOrNull()?.let { it.start + it.dur } ?: start
                        e.add(Part(st, 0, m, bg))
                    } else if (m is Node && m.name == "span") {
                        val pt = spanText(m); if (pt.isEmpty()) continue
                        val b = ttmlTime(m.attrs["begin"]); val h = ttmlTime(m.attrs["end"])
                        e.add(Part(b, h - b, pt, bg)); sb.append(pt); timed = true
                    }
                }
            }
            if (!timed) e.clear()
            word = word || timed
            lines.add(Line(start, end - start, sb.toString(), e))
        }
        val song = body.attrs["dur"]?.let { ttmlTime(it) } ?: songMs
        return Pair(insertInstrumentals(lines, song), word)
    }
}
