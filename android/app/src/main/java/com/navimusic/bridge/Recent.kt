package com.navimusic.bridge

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Nghe gần đây" cho ESP32: nhớ 20 bài nghe gần nhất (bỏ trùng), chọn ngẫu nhiên vài bài, phát lại trên đúng app đã phát.
 * Phát: có mã bài => playFromMediaId; 3 s sau bài đang phát không khớp => playFromSearch; app không có phiên => intent tìm & phát.
 */
object Recent {
    /** id: mã bài / link watch?v=; alb: album; dur: độ dài (giây); alt: tối đa 3 mã video đã xếp hạng, cách nhau dấu phẩy. */
    class Entry(val t: String, val a: String, val pkg: String, val id: String, val alb: String = "", val dur: Int = 0, val alt: String = "") {
        fun alts(): List<String> = alt.split(',').filter { it.isNotBlank() }
    }
    private fun link(v: String) = "https://music.youtube.com/watch?v=$v"

    private const val KEY = "recent_songs"
    private const val MAX = 20
    private var list: MutableList<Entry>? = null
    private var shown: List<Entry> = emptyList()       // lượt đang hiện trên ESP32 (RPLAY:<i> trỏ vào đây)
    private val h = Handler(Looper.getMainLooper())

    private fun load(ctx: Context): MutableList<Entry> {
        list?.let { return it }
        val l = ArrayList<Entry>()
        try {
            val arr = JSONArray(Prefs.str(ctx, KEY, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                l.add(Entry(o.optString("t"), o.optString("a"), o.optString("p"), o.optString("i"), o.optString("b"), o.optInt("d"), o.optString("x")))
            }
        } catch (_: Throwable) {}
        list = l
        return l
    }

    private fun save(ctx: Context, l: List<Entry>) {
        val arr = JSONArray()
        for (e in l) arr.put(JSONObject().put("t", e.t).put("a", e.a).put("p", e.pkg).put("i", e.id).put("b", e.alb).put("d", e.dur).put("x", e.alt))
        Prefs.putStr(ctx, KEY, arr.toString())
    }

    private fun key(t: String, a: String) = (t.trim() + "|" + a.trim()).lowercase()

    /** Ghi nhận bài đang phát (mới nhất lên đầu, bỏ bản trùng cũ, giữ 20 bài). */
    fun add(ctx: Context, title: String?, artist: String?, pkg: String?, mediaId: String?, album: String? = null, durMs: Long = 0L) {
        if (title.isNullOrBlank() || pkg.isNullOrBlank()) return
        val l = load(ctx)
        val k = key(title, artist ?: "")
        if (l.isNotEmpty() && key(l[0].t, l[0].a) == k && l[0].pkg == pkg) return
        val old = l.firstOrNull { key(it.t, it.a) == k }
        var id = mediaId ?: ""
        var alt = ""
        if (PlayWay.ytId(id) == null && old != null && PlayWay.ytId(old.id) != null) { id = old.id; alt = old.alt }   // giữ mã video đã tra (đỡ tốn hạn mức)
        l.removeAll { key(it.t, it.a) == k }
        val sec = if (durMs > 0) (durMs / 1000).toInt() else (old?.dur ?: 0)
        val e = Entry(title.trim(), (artist ?: "").trim(), pkg, id, (album ?: old?.alb ?: "").trim(), sec, alt)
        l.add(0, e)
        while (l.size > MAX) l.removeAt(l.size - 1)
        save(ctx, l)
        if (needsLookup(ctx, e)) Thread { resolve(ctx, e) }.start()
    }

    private val tried = HashSet<String>()                 // đã tra trong phiên này (không tra lại khi lỗi / không thấy)
    private fun needsLookup(ctx: Context, e: Entry) =
        e.pkg.contains("youtube") && PlayWay.ytId(e.id) == null && Prefs.str(ctx, "yt_key").isNotBlank() && !tried.contains(key(e.t, e.a))

    /** Tra mã video bằng YouTube Data API rồi lưu vào lịch sử. Trả về bản ghi đã có mã (hoặc bản cũ nếu không tra được). */
    @Synchronized
    private fun resolve(ctx: Context, e: Entry): Entry {
        val k = key(e.t, e.a)
        if (tried.contains(k)) return load(ctx).firstOrNull { key(it.t, it.a) == k } ?: e
        tried.add(k)
        return try {
            val ids = YtLookup.lookup(Prefs.str(ctx, "yt_key").trim(), e.t, e.a, e.alb, e.dur)
            if (ids.isEmpty()) { AppLog.add("NHẠC", "YouTube API: không thấy video cho \"${e.t}\""); e }
            else {
                val ne = Entry(e.t, e.a, e.pkg, link(ids[0]), e.alb, e.dur, ids.joinToString(","))
                replace(ctx, ne)
                AppLog.add("NHẠC", "YouTube API: \"${e.t}\" (${e.dur}s) => ${ids.joinToString(", ")}")
                ne
            }
        } catch (t: Throwable) { AppLog.add("NHẠC", "YouTube API lỗi: ${t.message}"); e }
    }

    /** Ghi đè bản ghi cùng bài (lịch sử + lượt đang hiện). */
    @Synchronized
    private fun replace(ctx: Context, ne: Entry) {
        val k = key(ne.t, ne.a)
        val l = load(ctx)
        val i = l.indexOfFirst { key(it.t, it.a) == k }
        if (i >= 0) { l[i] = ne; save(ctx, l) }
        shown = shown.map { if (key(it.t, it.a) == k) ne else it }
    }

    /** Chọn ngẫu nhiên n bài; lần sau cố tránh lặp lại lượt vừa hiện (khi đủ bài). */
    fun pick(ctx: Context, n: Int): List<Entry> {
        val l = load(ctx)
        val fresh = l.filter { e -> shown.none { it === e } }
        val pool = if (fresh.size >= n) fresh else l
        shown = pool.shuffled().take(n)
        return shown
    }

    fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg.substringAfterLast('.') }

    /** Phát bài thứ i của lượt đang hiện. sessions() = các phiên nhạc đang có (đọc lại mỗi lần gọi). */
    private var appCtx: Context? = null

    fun play(ctx: Context, i: Int, sessions: () -> List<MediaController>): String {
        appCtx = ctx.applicationContext
        val e0 = shown.getOrNull(i) ?: return "Không có bài $i"
        if (needsLookup(ctx, e0)) {                          // chưa có mã video: tra trước (mạng) rồi mới phát
            Thread { val ne = resolve(ctx, e0); h.post { AppLog.add("NHẠC", "Nghe gần đây: " + playEntry(ctx, ne, sessions)) } }.start()
            return "đang tra mã video cho \"${e0.t}\"…"
        }
        return playEntry(ctx, e0, sessions)
    }

    private fun playEntry(ctx: Context, e: Entry, sessions: () -> List<MediaController>): String {
        val c = sessions().firstOrNull { it.packageName == e.pkg }
        val acts = c?.playbackState?.actions ?: 0L
        val w = PlayWay.pickFor(acts, e.id, c != null)
        return "${e.pkg} mã=[${e.id}] lệnh nhận=${if (c == null) "không có phiên" else acts.toString()}: " + run(ctx, e, c, w, acts, sessions)
    }

    private fun run(ctx: Context, e: Entry, c: MediaController?, w: PlayWay.Way, acts: Long, sessions: () -> List<MediaController>): String {
        val q = (e.t + " " + e.a).trim()
        val res = try {
            when (w) {
                PlayWay.Way.MEDIA_ID -> { c!!.transportControls.playFromMediaId(e.id, null); "phát theo mã bài" }
                PlayWay.Way.SEARCH -> { c!!.transportControls.playFromSearch(q, Bundle()); "phát theo tên: $q" }
                PlayWay.Way.LINK -> openLink(ctx, e) ?: openApp(ctx, e, q)
                PlayWay.Way.INTENT -> openApp(ctx, e, q)
            }
        } catch (t: Throwable) { "lỗi ${w.name}: ${t.message}" }
        if (w == PlayWay.Way.LINK || w == PlayWay.Way.INTENT) watchAfterOpen(e, q, sessions, System.currentTimeMillis())
        else if (c != null) {
            h.postDelayed({                                  // 3 s sau chưa đúng bài => thử cách tiếp
                val now = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                if (!PlayWay.sameSong(e.t, now)) {
                    val n = PlayWay.next(w, acts)
                    if (n != null) AppLog.add("NHẠC", "Chưa đúng bài (đang: ${now ?: "-"}), thử ${n.name}: " + run(ctx, e, c, n, acts, sessions))
                }
            }, 3000)
        }
        return res
    }

    /** App vừa được mở: chờ phiên nhạc của nó (tối đa 12 s), rồi thử lần lượt cho đến khi đúng bài và đang phát (mỗi lần chờ 4 s). */
    private fun watchAfterOpen(e: Entry, q: String, sessions: () -> List<MediaController>, t0: Long) {
        var attempt = 0
        val alts = if (PlayWay.ytId(e.id) != null && e.id.startsWith("http")) e.alts() else emptyList()
        var cur = PlayWay.ytId(e.id) ?: ""
        val tried = HashSet<String>().apply { if (cur.isNotEmpty()) add(cur) }
        val bad = HashSet<String>()
        var saved = false
        h.postDelayed(object : Runnable {
            override fun run() {
                val waited = System.currentTimeMillis() - t0
                val c = try { sessions().firstOrNull { it.packageName == e.pkg } } catch (_: Throwable) { null }
                if (c == null || waited < 3000) {
                    if (waited < 12000) h.postDelayed(this, 1000) else AppLog.add("NHẠC", "App đã mở nhưng 12 s không thấy phiên nhạc: không tự phát được")
                    return
                }
                val title = c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                val playing = c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
                val acts = c.playbackState?.actions ?: 0L
                val match = PlayWay.sameSong(e.t, title)
                if (alts.isNotEmpty()) {
                    if (match) {                                     // đúng bài: video này lên đầu, video sai bị gạch
                        if (!saved && (cur != alts[0] || bad.isNotEmpty())) {
                            saved = true
                            val keep = listOf(cur) + alts.filter { it != cur && it !in bad }
                            appCtx?.let { replace(it, Entry(e.t, e.a, e.pkg, link(cur), e.alb, e.dur, keep.joinToString(","))) }
                            AppLog.add("NHẠC", "Đúng bài với video $cur (đã lưu làm video chính, bỏ: ${bad.joinToString(", ").ifEmpty { "-" }})")
                        }
                    } else {
                        val nx = YtLookup.nextAlt(alts, tried)
                        if (nx != null) {                            // sai bài: mở video kế tiếp đã lưu
                            bad.add(cur); tried.add(nx); cur = nx
                            try {
                                appCtx?.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link(nx))).setPackage(e.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            } catch (_: Throwable) {}
                            AppLog.add("NHẠC", "Sai bài (đang: ${title ?: "-"}), mở video kế tiếp $nx")
                            h.postDelayed(this, 4000)
                            return
                        }
                        if (!saved) {                                // cả 3 video đều sai: gạch hết, chuyển sang cách phát theo tên
                            saved = true; bad.add(cur)
                            val left = alts.filter { v -> v !in bad }
                            appCtx?.let { c2 -> replace(c2, Entry(e.t, e.a, e.pkg, if (left.isEmpty()) "" else link(left[0]), e.alb, e.dur, left.joinToString(","))) }
                        }
                    }
                }
                val a = PlayWay.afterOpen(acts, e.id, match, playing, attempt)
                var note = ""
                try {
                    when (a) {
                        PlayWay.After.PRESS_PLAY -> c.transportControls.play()
                        PlayWay.After.SEARCH -> c.transportControls.playFromSearch(q, Bundle())
                        PlayWay.After.MEDIA_ID -> c.transportControls.playFromMediaId(e.id, null)
                        PlayWay.After.SEARCH_PAGE -> {
                            val u = PlayWay.searchPage(e.pkg, q)
                            if (u != null) {
                                appCtx?.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).setPackage(e.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                note = " (mở trang tìm kiếm, bấm bài để phát)"
                            } else note = " (app này không có trang tìm kiếm)"
                        }
                        else -> {}
                    }
                } catch (t: Throwable) { note = " lỗi: ${t.message}" }
                AppLog.add("NHẠC", "Sau khi mở app (lần ${attempt + 1}): đang [${title ?: "-"}] ${if (playing) "phát" else "dừng"} => ${a.name}$note")
                attempt++
                val again = a == PlayWay.After.SEARCH || a == PlayWay.After.MEDIA_ID || a == PlayWay.After.PRESS_PLAY
                if (again && attempt < 5) h.postDelayed(this, 4000)       // chờ 4 s rồi kiểm tra lại
            }
        }, 1000)
    }

    /** Mã YouTube: mở music.youtube.com/watch?v=<mã> trong đúng app (YouTube Music / bản ReVanced) => phát đúng bài. */
    private fun openLink(ctx: Context, e: Entry): String? {
        val id = PlayWay.ytId(e.id) ?: return null
        return try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://music.youtube.com/watch?v=$id"))
                .setPackage(e.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "mở link bài: watch?v=$id"
        } catch (_: Throwable) { null }
    }

    /** Mở đúng app (theo tên gói, ví dụ app.revanced.android.apps.youtube.music) kèm yêu cầu tìm & phát. */
    private fun openApp(ctx: Context, e: Entry, q: String): String {
        val it = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(e.pkg)
            .putExtra(SearchManager.QUERY, q)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
            .putExtra(MediaStore.EXTRA_MEDIA_TITLE, e.t)
            .putExtra(MediaStore.EXTRA_MEDIA_ARTIST, e.a)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(it); "mở app + tìm & phát: $q" }
        catch (_: android.content.ActivityNotFoundException) {
            val li = ctx.packageManager.getLaunchIntentForPackage(e.pkg)
            if (li != null) { ctx.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "app không nhận lệnh tìm & phát, chỉ mở app" }
            else "không tìm thấy app ${e.pkg}"
        }
    }
}
