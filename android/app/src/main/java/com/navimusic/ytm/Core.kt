package com.navimusic.ytm

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * The Rust engine (libnavimusic.so: ytm-rs's network side and audio engine, with the
 * play queue). Commands go in as JSON, events come out as JSON. It lives as long as the
 * process, whatever the activity does.
 */
object Core {
    @JvmStatic external fun start(filesDir: String, app: Any)
    @JvmStatic external fun send(json: String)
    @JvmStatic external fun next(): String
    @JvmStatic external fun status(): String

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    fun cmd(name: String, vararg kv: Pair<String, Any?>) {
        val o = JSONObject().put("cmd", name)
        for ((k, v) in kv) o.put(k, v ?: JSONObject.NULL)
        runCatching { send(o.toString()) }.onFailure { NaviApp.log("send $name: $it") }
    }

    /** Events to the UI state (on the main thread), and playback position for the UI and the media session. */
    fun run() {
        if (running) return
        running = true
        Thread {
            while (true) {
                val text = runCatching { next() }.getOrDefault("")
                if (text.isEmpty()) continue
                val ev = runCatching { JSONObject(text) }.getOrNull() ?: continue
                main.post { runCatching { Store.onEvent(ev) }.onFailure { NaviApp.log("event ${ev.optString("ev")}: $it") } }
            }
        }.apply { isDaemon = true; name = "core-events" }.start()
        Thread {
            while (true) {
                val text = runCatching { status() }.getOrDefault("")
                if (text.isNotEmpty()) {
                    val st = runCatching { JSONObject(text) }.getOrNull()
                    if (st != null) main.post { Store.onStatus(st) }
                }
                Thread.sleep(if (Store.visible) 250 else 1000)
            }
        }.apply { isDaemon = true; name = "core-status" }.start()
    }
}

/** A song, as the engine sends it (ytm-rs's Track). */
class Song(val json: JSONObject) {
    val id: String = json.optString("id")
    val title: String = json.optString("title")
    val artists: List<Pair<String, String?>> = json.optJSONArray("artists").objs().map { it.optString("name") to it.optStr("id") }
    val artist: String = artists.joinToString(", ") { it.first }
    val album: Pair<String, String?>? = json.optJSONObject("album")?.let { it.optString("name") to it.optStr("id") }
    val duration: Int = if (json.isNull("duration")) 0 else json.optInt("duration")
    val thumbs: JSONArray? = json.optJSONArray("thumbs")
    fun art(px: Int = 226) = Art.pick(thumbs, px)
    val video: Boolean = json.optBoolean("video") || json.optBoolean("music_video")
}

/** A card: an album, playlist, artist or song tile. */
class Tile(val json: JSONObject) {
    val title: String = json.optString("title")
    val subtitle: String = json.optString("subtitle")
    val round: Boolean = json.optBoolean("round")
    val thumbs: JSONArray? = json.optJSONArray("thumbs")
    fun art(px: Int = 400) = Art.pick(thumbs, px)
    private val target: JSONObject? = json.optJSONObject("target")
    val kind: String = target?.keys()?.asSequence()?.firstOrNull() ?: ""
    val targetId: String = if (kind == "Song") target?.optJSONObject("Song")?.optString("id") ?: "" else target?.optString(kind) ?: ""
    val song: Song? = if (kind == "Song") target?.optJSONObject("Song")?.let { Song(it) } else null
    val targetJson: JSONObject? get() = target
}

class Shelf(val json: JSONObject) {
    val title: String = json.optString("title")
    val strapline: String? = json.optStr("strapline")
    private val kind = json.optJSONObject("kind")
    val tiles: List<Tile> = kind?.optJSONArray("Cards").objs().map { Tile(it) }
    val songs: List<Song> = kind?.optJSONObject("Songs")?.optJSONArray("tracks").objs().map { Song(it) }
}

fun JSONArray?.objs(): List<JSONObject> {
    if (this == null) return emptyList()
    val out = ArrayList<JSONObject>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { out.add(it) }
    return out
}

fun JSONObject.optStr(k: String): String? = if (isNull(k)) null else optString(k).ifEmpty { null }

fun JSONArray?.songs() = objs().map { Song(it) }
fun JSONArray?.tiles() = objs().map { Tile(it) }

object Art {
    private val wh = Regex("=w\\d+-h\\d+")
    private val sz = Regex("=s\\d+")

    /** The largest thumbnail, asked for at about `px` pixels where the host can resize it. */
    fun pick(thumbs: JSONArray?, px: Int): String {
        val list = thumbs.objs()
        if (list.isEmpty()) return ""
        val t = list.firstOrNull { it.optInt("width") >= px } ?: list.last()
        var url = t.optString("url")
        if (url.contains("googleusercontent.com") || url.contains("ggpht.com")) {
            url = when {
                wh.containsMatchIn(url) -> url.replace(wh, "=w$px-h$px")
                sz.containsMatchIn(url) -> url.replace(sz, "=s$px")
                else -> url
            }
        }
        return url
    }
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
