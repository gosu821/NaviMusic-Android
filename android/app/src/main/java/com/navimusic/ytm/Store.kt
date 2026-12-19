package com.navimusic.ytm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

class Word(val t: Long, val d: Long, val text: String, val bg: Boolean)

class Lyric(val t: Long, val d: Long, val text: String, val words: List<Word>, val instrumental: Boolean, val agent: String?) {
    val end: Long get() = t + d
}

class ListPage(val json: JSONObject) {
    val id: String = json.optString("id")
    val album: Boolean = json.optBoolean("album")
    val title: String = json.optString("title")
    val subtitle: String = json.optString("subtitle")
    val description: String? = json.optStr("description")
    val art: String = Art.pick(json.optJSONArray("thumbs"), 544)
    val tracks = mutableStateListOf<Song>().apply { addAll(json.optJSONArray("tracks").songs()) }
}

class Artist(val json: JSONObject) {
    val id: String = json.optString("id")
    val name: String = json.optString("name")
    val banner: String = Art.pick(json.optJSONArray("banner"), 1080)
    val subscribers: Long = json.optLong("subscribers")
    val audience: Long = json.optLong("audience")
    val description: String? = json.optStr("description")
    val top = json.optJSONArray("top").songs()
    val mix: String? = json.optStr("mix")
    val shelves: List<Pair<String, List<Tile>>> =
        json.optJSONArray("releases").objs().map { it.optString("title") to it.optJSONArray("cards").tiles() } +
            listOf(
                "Video" to json.optJSONArray("videos").tiles(),
                "Danh sách phát" to json.optJSONArray("playlists").tiles(),
                "Người hâm mộ cũng thích" to json.optJSONArray("similar").tiles(),
            )
}

/** What the UI shows, fed by the engine's events. Main thread only. */
object Store {
    @Volatile var visible = false

    // Account
    var loggedIn by mutableStateOf(false)
    var accountName by mutableStateOf<String?>(null)
    var accountPhoto by mutableStateOf<String?>(null)

    // Pages
    var home by mutableStateOf<List<Shelf>>(emptyList())
    var homeChips by mutableStateOf<List<JSONObject>>(emptyList())
    var homeMore by mutableStateOf<String?>(null)
    var homeLoading by mutableStateOf(false)
    var explore by mutableStateOf<JSONObject?>(null)
    var mood by mutableStateOf<Pair<String, List<Shelf>>?>(null)
    var search by mutableStateOf<JSONObject?>(null)
    var searching by mutableStateOf(false)
    var suggestions by mutableStateOf<List<String>>(emptyList())
    var collection by mutableStateOf<ListPage?>(null)
    var artist by mutableStateOf<Artist?>(null)
    var library by mutableStateOf<JSONObject?>(null)
    var history by mutableStateOf<List<Song>>(emptyList())
    var loadFailed by mutableStateOf(false)

    // Playback
    var now by mutableStateOf<Song?>(null)
    var queue by mutableStateOf<List<Song>>(emptyList())
    var index by mutableStateOf(-1)
    var playing by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var position by mutableStateOf(0L)
    /** When `position` was read (uptime ms), to run the clock between status reads. */
    @Volatile var positionAt = 0L
    var latency = 0L
    var duration by mutableStateOf(0L)
    var repeat by mutableStateOf(0)
    var autoplay by mutableStateOf(true)
    var lyrics by mutableStateOf<List<Lyric>>(emptyList())
    var lyricsSynced by mutableStateOf(false)
    var lyricsSync by mutableStateOf("None")
    var lyricsWriters by mutableStateOf<List<String>>(emptyList())
    var lyricsFor by mutableStateOf("")
    val liked = mutableStateListOf<String>()

    var toast by mutableStateOf<String?>(null)
    private var toastSeq = 0L
    var toastId by mutableStateOf(0L)

    fun say(msg: String) {
        toast = msg
        toastId = ++toastSeq
    }

    fun onEvent(e: JSONObject) {
        when (e.optString("ev")) {
            "login" -> {
                val was = loggedIn
                loggedIn = e.optBoolean("on")
                if (!loggedIn) { accountName = null; accountPhoto = null; library = null }
                if (was != loggedIn || home.isEmpty()) loadHome()
            }
            "account" -> { accountName = e.optStr("name"); accountPhoto = e.optStr("photo") }
            "home" -> {
                val shelves = e.optJSONArray("shelves").objs().map { Shelf(it) }
                home = if (appending) home + shelves else shelves
                appending = false
                homeChips = e.optJSONArray("chips").objs().ifEmpty { homeChips }
                homeMore = e.optStr("more")
                homeLoading = false
            }
            "explore" -> explore = e
            "mood" -> mood = e.optString("title") to e.optJSONArray("shelves").objs().map { Shelf(it) }
            "search" -> { search = e; searching = false }
            "suggest" -> suggestions = e.optJSONArray("terms")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            "collection" -> collection = ListPage(e)
            "collectionMore" -> collection?.takeIf { it.id == e.optString("id") }?.tracks?.addAll(e.optJSONArray("tracks").songs())
            "artist" -> artist = Artist(e)
            "library" -> library = e
            "history" -> history = e.optJSONArray("tracks").songs()
            "now" -> {
                val s = Song(e.getJSONObject("track"))
                if (s.id != now?.id) { lyrics = emptyList(); lyricsFor = "" }
                now = s
                index = e.optInt("index", -1)
                position = 0
                duration = s.duration * 1000L
                loading = true
                Media.track(s)
            }
            "queue" -> { queue = e.optJSONArray("tracks").songs(); index = e.optInt("index", -1) }
            "started" -> loading = false
            "ended" -> { playing = false; Media.state(false, position) }
            "modes" -> { repeat = e.optInt("repeat"); autoplay = e.optBoolean("autoplay", true) }
            "lyrics" -> {
                if (e.optString("id") == now?.id) {
                    lyrics = e.optJSONArray("lines").objs().map { l ->
                        Lyric(
                            l.optLong("t"), l.optLong("d"), l.optString("text"),
                            l.optJSONArray("parts").objs().map { Word(it.optLong("t"), it.optLong("d"), it.optString("text"), it.optBoolean("bg")) },
                            l.optBoolean("inst"), l.optStr("agent"),
                        )
                    }
                    lyricsSync = e.optString("sync", "None")
                    lyricsSynced = lyricsSync != "None"
                    lyricsWriters = e.optJSONArray("writers")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                    lyricsFor = e.optString("id")
                }
            }
            "liked" -> { val id = e.optString("id"); if (e.optBoolean("like")) { if (id !in liked) liked.add(id) } else liked.remove(id) }
            "toast" -> say(e.optString("msg"))
            "loadFailed" -> { loadFailed = true; homeLoading = false; searching = false }
        }
    }

    private var appending = false

    fun loadHome(params: String? = null) {
        homeLoading = true
        appending = false
        homeMore = null
        Core.cmd("home", "params" to params)
    }

    fun loadHomeMore() {
        val t = homeMore ?: return
        if (homeLoading) return
        homeLoading = true
        appending = true
        Core.cmd("homeMore", "token" to t)
    }

    fun onStatus(st: JSONObject) {
        val p = st.optBoolean("playing")
        val pos = st.optLong("pos")
        val dur = st.optLong("dur")
        if (p != playing || kotlin.math.abs(pos - position) > 3000) Media.state(p, pos)
        if (p) loading = false
        playing = p
        position = pos
        positionAt = android.os.SystemClock.uptimeMillis()
        latency = st.optLong("lat")
        if (dur > 0) duration = dur
    }

    // ---- actions ----
    fun play(list: List<Song>, i: Int) {
        val arr = org.json.JSONArray()
        list.forEach { arr.put(it.json) }
        Core.cmd("play", "tracks" to arr, "index" to i)
        now = list.getOrNull(i)
        loading = true
    }

    fun radio(s: Song) { Core.cmd("radio", "track" to s.json); now = s; loading = true }
    fun playTarget(t: JSONObject) = Core.cmd("playTarget", "target" to t)
    fun playPlaylist(id: String) = playTarget(JSONObject().put("Playlist", id))
    fun playAlbum(id: String) = playTarget(JSONObject().put("Album", id))
    fun toggle() = Core.cmd("toggle")
    fun next() = Core.cmd("next")
    fun prev() = Core.cmd("prev")
    fun seek(ms: Long) { position = ms; positionAt = android.os.SystemClock.uptimeMillis(); Core.cmd("seek", "ms" to ms) }

    /** The song's position right now, running on between the engine's status reads. */
    fun clock(): Long {
        val base = position
        return if (playing) base + (android.os.SystemClock.uptimeMillis() - positionAt).coerceIn(0, 1500) else base
    }
    fun addNext(s: Song) = Core.cmd("addNext", "track" to s.json)
    fun enqueue(s: Song) = Core.cmd("enqueue", "track" to s.json)
    fun like(s: Song) = Core.cmd("like", "id" to s.id, "like" to (s.id !in liked))
}
