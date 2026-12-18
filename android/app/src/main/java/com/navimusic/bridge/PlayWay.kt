package com.navimusic.bridge

import android.media.session.PlaybackState

/**
 * Chọn cách phát lại một bài "Nghe gần đây" theo những lệnh mà phiên nhạc của app nhận (PlaybackState.actions).
 * Nhiều app (YouTube Music, bản ReVanced...) không nhận lệnh phát theo mã / theo tên qua phiên nhạc,
 * nên phải mở app bằng intent "tìm & phát" (MEDIA_PLAY_FROM_SEARCH).
 */
object PlayWay {
    enum class Way { MEDIA_ID, SEARCH, LINK, INTENT }
    /** Việc cần làm khi app nhạc đã mở (phiên nhạc đã hiện). */
    enum class After { DONE, PRESS_PLAY, SEARCH, MEDIA_ID, SEARCH_PAGE, NONE }

    private fun has(actions: Long, a: Long) = (actions and a) != 0L

    /** Mã video YouTube 11 ký tự (mã trơn hoặc trong link ...watch?v=<mã>), null nếu không phải. */
    fun ytId(id: String): String? {
        Regex("[?&]v=([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])").find(id)?.let { return it.groupValues[1] }
        return if (Regex("^[A-Za-z0-9_-]{11}$").matches(id)) id else null
    }

    /** Mã video đầu tiên tìm thấy trong các chỗ app nhạc có thể để (bỏ chuỗi toàn số: đó là mã hàng đợi). */
    fun findYtId(cands: List<String?>): String? {
        for (c in cands) {
            val s = c?.trim() ?: continue
            if (s.isEmpty()) continue
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])").find(s)?.let { return it.groupValues[1] }
            val id = ytId(s) ?: continue
            if (id.all { it.isDigit() }) continue
            return id
        }
        return null
    }

    /** Như [pick] nhưng biết mã bài: mã YouTube + app không nhận lệnh qua phiên nhạc => mở link watch?v= (tự phát đúng bài). */
    /** Mã đã lưu dạng link (tra từ YouTube API): không phải mã riêng của app nhạc. */
    private fun isLink(id: String) = id.startsWith("http")

    fun pickFor(actions: Long, id: String, hasSession: Boolean): Way = when {
        isLink(id) && ytId(id) != null -> Way.LINK
        hasSession && id.isNotEmpty() && has(actions, PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) -> Way.MEDIA_ID
        hasSession && has(actions, PlaybackState.ACTION_PLAY_FROM_SEARCH) -> Way.SEARCH
        ytId(id) != null -> Way.LINK
        else -> Way.INTENT
    }

    /**
     * Sau khi mở app: đúng bài => DONE / PRESS_PLAY. Sai bài => thử lần lượt (attempt = lần thử thứ mấy, từ 0):
     * phát theo mã (nếu app khai nhận) -> phát theo tên (kể cả app không khai, nhiều app vẫn làm) -> theo mã (chưa thử) -> trang tìm kiếm -> thôi.
     */
    fun afterOpen(actions: Long, id: String, titleMatches: Boolean, playing: Boolean, attempt: Int = 0): After {
        if (titleMatches) return if (playing) After.DONE else After.PRESS_PLAY
        @Suppress("NAME_SHADOWING") val id = if (isLink(id)) "" else id
        val plan = ArrayList<After>()
        val advId = has(actions, PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
        if (id.isNotEmpty() && advId) plan.add(After.MEDIA_ID)
        plan.add(After.SEARCH)
        if (id.isNotEmpty() && !advId) plan.add(After.MEDIA_ID)
        plan.add(After.SEARCH_PAGE)
        return plan.getOrNull(attempt) ?: After.NONE
    }

    /** Trang tìm kiếm bài trong app (để bấm tay khi mọi cách tự phát đều không được); null nếu app không có kiểu link này. */
    fun searchPage(pkg: String, q: String): String? = when {
        pkg.contains("youtube") -> "https://music.youtube.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")
        pkg.contains("spotify") -> "spotify:search:" + java.net.URLEncoder.encode(q, "UTF-8").replace("+", "%20")
        else -> null
    }

    fun pick(actions: Long, hasId: Boolean, hasSession: Boolean): Way = when {
        !hasSession -> Way.INTENT
        hasId && (actions and PlaybackState.ACTION_PLAY_FROM_MEDIA_ID) != 0L -> Way.MEDIA_ID
        (actions and PlaybackState.ACTION_PLAY_FROM_SEARCH) != 0L -> Way.SEARCH
        else -> Way.INTENT
    }

    /** Cách thử tiếp khi 3 s sau bài đang phát vẫn không khớp (null = hết cách). */
    fun next(failed: Way, actions: Long): Way? = when (failed) {
        Way.MEDIA_ID -> if ((actions and PlaybackState.ACTION_PLAY_FROM_SEARCH) != 0L) Way.SEARCH else Way.INTENT
        Way.SEARCH -> Way.INTENT
        Way.LINK -> Way.INTENT
        Way.INTENT -> null
    }

    private fun norm(s: String): String = s.lowercase()
        .replace(Regex("[(\\[].*?[)\\]]"), " ")
        .substringBefore(" - ")
        .replace(Regex("\\s+"), " ").trim()

    /** Cùng một bài: bỏ hoa thường và phần thêm như "(Official Music Video)", "[Remix]", " - Topic". */
    fun sameSong(want: String, playing: String?): Boolean {
        val a = norm(want); val b = norm(playing ?: "")
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.startsWith(b) || b.startsWith(a)
    }
}
