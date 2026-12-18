package com.navimusic.bridge

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import java.text.Normalizer
import kotlin.math.min

/**
 * Đoán tên điểm đến từ chữ hiển thị trên màn hình Google Maps (qua Trợ năng).
 * Google không có API công khai cho điểm đến đang dẫn, nên đây là cách duy nhất để tự nhận.
 * Dựa trên 3 dạng màn hình: nhãn "Điểm đến: X", màn hình chỉ đường (dưới "Vị trí của bạn"),
 * và bảng thông tin địa điểm (có nút "Chỉ đường" + "Bắt đầu").
 * Kết quả chỉ là ĐỀ XUẤT: BridgeService còn kiểm tra khớp quãng đường còn lại của Google Maps.
 */
object DestCapture {
    class Cand(val name: String, val at: Long, val id: Long)

    @Volatile var candidate: Cand? = null
    @Volatile var lastDump: String = "(chưa đọc được màn hình Google Maps)"
    @Volatile var lastRule: String = "-"
    @Volatile var via: String = ""          // tên đường chính Google Maps ghi ở nhãn tuyến ("Qua Đường X" / "via X")
    @Volatile var viaAt = 0L
    private val VIA_RE = Regex("(?:^|\\s)(?:qua|via)\\s+(.{3,60})$", RegexOption.IGNORE_CASE)
    private var idGen = 0L

    private class Item(val text: String, val top: Int, val left: Int, val heading: Boolean)

    private val ORIGIN = setOf("your location", "vi tri cua ban", "vi tri hien tai", "your current location", "my location")
    private val START = setOf("start", "bat dau")
    private val DIRECTIONS = setOf("directions", "chi duong")
    private val IGNORE = setOf(
        "driving", "walking", "transit", "cycling", "two-wheeler", "flights", "o to", "di bo", "phuong tien cong cong",
        "xe dap", "xe may", "chuyen bay", "options", "tuy chon", "start", "bat dau", "add stop", "them diem dung",
        "leave now", "khoi hanh ngay", "depart at", "arrive by", "steps & more", "cac buoc va khac", "back", "quay lai",
        "swap", "hoan doi", "more", "them", "close", "dong", "search", "tim kiem", "directions", "chi duong", "call",
        "goi", "save", "luu", "share", "chia se", "website", "trang web", "nearby", "gan day", "reviews", "danh gia",
        "photos", "anh", "about", "gioi thieu", "overview", "tong quan", "menu", "go", "di", "saved", "da luu",
        "explore", "kham pha", "commute", "di lai", "contribute", "dong gop", "you", "ban", "your location", "vi tri cua ban"
    )
    private val NUMBERISH = Regex("^[\\d\\s.,:()\\-+/*]*$")
    private val DURATION = Regex("^\\d+(?:[.,]\\d+)?\\s*(?:min|mins|phut|h|gio|hr|km|m|mi|ft)\\b.*", RegexOption.IGNORE_CASE)
    private val CLOCK = Regex("\\d{1,2}:\\d{2}")
    private val LABEL_RE = Regex("^(?:destination|điểm đến|diem den|đến|to)\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace('Đ', 'D').lowercase().trim()

    private fun isNoise(raw: String): Boolean {
        val t = raw.trim()
        if (t.length < 3) return true
        if (NUMBERISH.matches(t)) return true
        if (DURATION.matches(t)) return true
        if (t.contains("·") || t.contains("•")) return true
        if (CLOCK.containsMatchIn(t) && t.length < 14) return true
        return norm(t) in IGNORE
    }

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<Item>, depth: Int) {
        if (n == null || depth > 40 || out.size > 400) return
        if (n.isVisibleToUser) {
            val t = (n.text ?: n.contentDescription)?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length <= 120) {
                val r = Rect()
                n.getBoundsInScreen(r)
                val heading = if (Build.VERSION.SDK_INT >= 28) n.isHeading else false
                out.add(Item(t, r.top, r.left, heading))
            }
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), out, depth + 1)
    }

    fun process(root: AccessibilityNodeInfo) {
        val items = ArrayList<Item>()
        collect(root, items, 0)
        if (items.isEmpty()) return
        items.sortWith(compareBy({ it.top }, { it.left }))
        lastDump = items.take(30).joinToString(" | ") { it.text.take(40) }

        // Tên đường chính của tuyến Google đang chọn (nhãn "Qua Đường X") → dùng để chọn đúng tuyến Mapbox
        for (item in items) {
            val vm = VIA_RE.find(item.text) ?: continue
            val v = vm.groupValues[1].trim().trimEnd('.', ',', ';')
            if (v.isNotEmpty()) { via = v; viaAt = System.currentTimeMillis(); break }
        }

        var name: String? = null
        var rule = "-"

        // 1) Nhãn rõ ràng "Điểm đến: X"
        for (item in items) {
            val m = LABEL_RE.find(item.text)
            if (m != null) { name = m.groupValues[1].trim(); rule = "nhãn"; break }
        }

        // 2) Màn hình chỉ đường: tên điểm đến nằm ngay dưới ô "Vị trí của bạn"
        if (name == null) {
            val oi = items.indexOfFirst { norm(it.text) in ORIGIN }
            if (oi >= 0) {
                for (j in oi + 1 until min(items.size, oi + 8)) {
                    val x = items[j]
                    if (x.top <= items[oi].top) continue
                    if (isNoise(x.text)) continue
                    name = x.text; rule = "màn hình chỉ đường"; break
                }
            }
        }

        // 3) Bảng thông tin địa điểm (có "Chỉ đường" và "Bắt đầu"): lấy tiêu đề phía trên hàng nút
        if (name == null) {
            val di = items.indexOfFirst { norm(it.text) in DIRECTIONS }
            val si = items.indexOfFirst { norm(it.text) in START }
            if (di >= 0 && si >= 0) {
                val yD = items[di].top
                val above = items.filter { it.top < yD - 8 && it.top > yD - 450 && !isNoise(it.text) }
                val pick = above.firstOrNull { it.heading } ?: above.firstOrNull()
                if (pick != null) { name = pick.text; rule = "bảng địa điểm" }
            }
        }

        val n = name?.trim()
        if (n.isNullOrEmpty() || n.length < 3 || n.length > 90) return
        val now = System.currentTimeMillis()
        val cur = candidate
        if (cur == null || cur.name != n || now - cur.at > 60000) candidate = Cand(n, now, ++idGen)
        lastRule = rule
    }
}
