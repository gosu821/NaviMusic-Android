package com.navimusic.bridge

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer

/**
 * Tra mã video YouTube của một bài (tên + ca sĩ) bằng YouTube Data API v3 (search.list, cần khóa API của người dùng).
 * Dùng cho "Nghe gần đây": có mã => mở music.youtube.com/watch?v=<mã> bằng đúng app, phát đúng bài.
 */
object YtLookup {
    class Hit(val id: String, val title: String, val channel: String, val sec: Int = 0)

    /** Câu tìm: tên bài + ca sĩ (+ album nếu có và khác tên bài). */
    fun query(title: String, artist: String, album: String = ""): String {
        val parts = arrayListOf(title.trim(), artist.trim())
        if (album.isNotBlank() && n(album) != n(title)) parts.add(album.trim())
        return parts.filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** Độ dài ISO 8601 của YouTube ("PT3M45S") => giây; sai định dạng => 0. */
    fun isoSec(s: String): Int {
        val m = Regex("^P(?:\\d+D)?T(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$").find(s) ?: return 0
        val (h, mi, se) = m.destructured
        return (h.toIntOrNull() ?: 0) * 3600 + (mi.toIntOrNull() ?: 0) * 60 + (se.toIntOrNull() ?: 0)
    }

    /** Video kế tiếp chưa thử (tự sửa khi mở nhầm). */
    fun nextAlt(ids: List<String>, tried: Set<String>): String? = ids.firstOrNull { it !in tried }

    private fun n(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace('đ', 'd').replace('Đ', 'D').lowercase()
        .replace(Regex("[^a-z0-9]+"), " ").trim()

    private val JUNK = listOf("cover", "karaoke", "beat", "instrumental", "live", "lyric", "remix", "reaction", "nightcore", "sped up", "slowed", "8d")

    private fun score(h: Hit, nt: String, na: String, wantSec: Int): Int {
        val ht = n(h.title); val hc = n(h.channel)
        var s = 0
        if (nt.isNotEmpty() && ht.contains(nt)) s += 3
        if (na.isNotEmpty() && (hc.contains(na) || ht.contains(na))) s += 2
        if (hc.endsWith(" topic")) s += 2
        for (j in JUNK) if (ht.contains(j) && !nt.contains(j)) s -= 4
        if (wantSec > 0 && h.sec > 0) {                   // độ dài: bản MV / live / remix thường lệch nhiều
            val d = kotlin.math.abs(h.sec - wantSec)
            s += when { d <= 3 -> 6; d <= 8 -> 3; d <= 20 -> 0; else -> -4 }
        }
        return s
    }

    /**
     * Xếp hạng (cao -> thấp, hòa giữ thứ tự YouTube), trả tối đa 3 mã.
     * Điểm: đúng tên +3, đúng ca sĩ +2, kênh "- Topic" +2, cover/karaoke/remix... (bài không phải) -4,
     * độ dài lệch <=3 s +6, <=8 s +3, >20 s -4 (wantSec = 0: bỏ qua độ dài).
     */
    fun rank(hits: List<Hit>, title: String, artist: String, wantSec: Int): List<String> {
        val nt = n(title); val na = n(artist)
        return hits.sortedByDescending { score(it, nt, na, wantSec) }.take(3).map { it.id }
    }

    fun pickBest(hits: List<Hit>, title: String, artist: String): String? = rank(hits, title, artist, 0).firstOrNull()

    private fun get(u: String): JSONObject {
        val c = URL(u).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 15000
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(body).getJSONObject("error").optString("message") } catch (_: Throwable) { "" }
                throw IllegalStateException("YouTube API HTTP $code $msg")
            }
            return JSONObject(body)
        } finally { c.disconnect() }
    }

    /**
     * Tìm trong mục Âm nhạc (videoCategoryId=10, 100 điểm hạn mức) rồi hỏi độ dài 5 video (videos.list, 1 điểm).
     * Trả tối đa 3 mã video đã xếp hạng (rỗng nếu không thấy). wantSec = độ dài bài đang nghe (0 = không biết).
     */
    fun lookup(key: String, title: String, artist: String, album: String = "", wantSec: Int = 0): List<String> {
        val k = URLEncoder.encode(key, "UTF-8")
        val sj = get("https://www.googleapis.com/youtube/v3/search?part=snippet&type=video&videoCategoryId=10&maxResults=5&q=" +
            URLEncoder.encode(query(title, artist, album), "UTF-8") + "&key=" + k)
        val items = sj.optJSONArray("items") ?: return emptyList()
        val base = ArrayList<Hit>()
        for (i in 0 until items.length()) {
            val it = items.getJSONObject(i)
            val id = it.optJSONObject("id")?.optString("videoId").orEmpty()
            val sn = it.optJSONObject("snippet")
            if (id.isNotEmpty()) base.add(Hit(id, sn?.optString("title").orEmpty(), sn?.optString("channelTitle").orEmpty()))
        }
        if (base.isEmpty()) return emptyList()
        val secs = HashMap<String, Int>()
        if (wantSec > 0) try {
            val vj = get("https://www.googleapis.com/youtube/v3/videos?part=contentDetails&id=" + base.joinToString(",") { it.id } + "&key=" + k)
            val vi = vj.optJSONArray("items")
            if (vi != null) for (i in 0 until vi.length()) {
                val o = vi.getJSONObject(i)
                secs[o.optString("id")] = isoSec(o.optJSONObject("contentDetails")?.optString("duration").orEmpty())
            }
        } catch (_: Throwable) {}                              // không lấy được độ dài: vẫn xếp theo tên
        return rank(base.map { Hit(it.id, it.title, it.channel, secs[it.id] ?: 0) }, title, artist, wantSec)
    }
}
