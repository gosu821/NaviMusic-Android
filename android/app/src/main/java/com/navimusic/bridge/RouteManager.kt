package com.navimusic.bridge

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Điểm đến + tuyến đường xanh (Mapbox Directions / Google Directions), tìm địa điểm (geocoding),
 * đọc link chia sẻ từ Google Maps. Các hàm mạng phải gọi trên luồng nền.
 */
object RouteManager {
    @Volatile var destLat = Double.NaN
    @Volatile var destLon = Double.NaN
    @Volatile var destName = ""
    @Volatile var points: List<DoubleArray> = emptyList()
    @Volatile var distM = 0.0
    @Volatile var durS = 0.0
    @Volatile var version = 0          // tăng mỗi khi tuyến/điểm đến đổi => buộc tải lại ảnh bản đồ
    @Volatile var destSource = "manual"   // "manual" (nhập/chia sẻ) hoặc "auto" (tự nhận từ Google Maps)
    @Volatile var destSetAt = 0L

    fun hasDest() = !destLat.isNaN() && !destLon.isNaN()
    fun hasRoute() = points.size >= 2

    fun load(ctx: Context) {
        val la = Prefs.str(ctx, "dest_lat")
        val lo = Prefs.str(ctx, "dest_lon")
        if (la.isNotEmpty() && lo.isNotEmpty() && !hasDest()) {
            destLat = la.toDoubleOrNull() ?: Double.NaN
            destLon = lo.toDoubleOrNull() ?: Double.NaN
            destName = Prefs.str(ctx, "dest_name")
            version++
        }
    }

    fun setDestination(ctx: Context, lat: Double, lon: Double, name: String, source: String = "manual") {
        destLat = lat; destLon = lon; destName = name
        destSource = source; destSetAt = System.currentTimeMillis()
        points = emptyList(); distM = 0.0; durS = 0.0; mans = emptyList()
        Prefs.putStr(ctx, "dest_lat", lat.toString())
        Prefs.putStr(ctx, "dest_lon", lon.toString())
        Prefs.putStr(ctx, "dest_name", name)
        version++
    }

    fun clear(ctx: Context) {
        destLat = Double.NaN; destLon = Double.NaN; destName = ""
        points = emptyList(); distM = 0.0; durS = 0.0
        Prefs.putStr(ctx, "dest_lat", "")
        Prefs.putStr(ctx, "dest_lon", "")
        Prefs.putStr(ctx, "dest_name", "")
        version++
    }

    // ---------------------------------------------------------------- mạng
    private fun httpGet(url: String, timeout: Int = 10000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        try {
            val code = c.responseCode
            if (code != 200) {
                val body = try { c.errorStream?.bufferedReader()?.use { it.readText() } ?: "" } catch (_: Exception) { "" }
                val msg = try { JSONObject(body).optString("message") } catch (_: Exception) { "" }
                throw RuntimeException("HTTP $code" + if (msg.isNotBlank()) " – $msg" else "")
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Tính đường từ (fromLat, fromLon) tới điểm đến. Trả về null nếu OK, hoặc thông báo lỗi. */
    @Volatile var matchInfo = ""        // mô tả cách chọn tuyến (hiện ở Debug)

    private fun norm(t: String): String =
        java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .replace('đ', 'd').replace('Đ', 'D').lowercase()

    @Volatile var engine = ""           // động cơ tính đường đã dùng

    class Man(val lat: Double, val lon: Double, val code: Int)
    @Volatile var mans: List<Man> = emptyList()      // các chỗ rẽ đáng kể trên tuyến hiện tại (từ chỉ dẫn Mapbox)

    private fun codeOf(type: String, mod: String): Int = when {
        type == "arrive" -> 7
        type.contains("roundabout") || type == "rotary" -> 4
        mod == "uturn" -> 3
        mod == "slight left" -> 5
        mod == "slight right" -> 6
        mod == "left" || mod == "sharp left" -> 1
        mod == "right" || mod == "sharp right" -> 2
        else -> 0
    }

    private fun isSignificant(type: String, mod: String): Boolean =
        type == "turn" || type == "end of road" || type == "fork" || type == "on ramp" || type == "off ramp" ||
            type.contains("roundabout") || type == "rotary" || type == "arrive" ||
            (mod.isNotEmpty() && mod != "straight" && type != "new name" && type != "depart")

    private fun family(c: Int) = when (c) { 5 -> 1; 6 -> 2; else -> c }

    private fun alongPos(pts: List<DoubleArray>, n: Polyline.Near): Double {
        var s = 0.0
        for (i in 0 until n.index) s += Polyline.dist(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1])
        val a = pts[n.index]; val b = pts[n.index + 1]
        return s + Polyline.dist(a[0], a[1], b[0], b[1]) * n.t
    }

    /** Chỗ rẽ kế tiếp phía trước trên tuyến của MÌNH: (khoảng cách m, mã hướng rẽ) — để so với thông báo Google Maps. */
    fun nextManeuver(lat: Double, lon: Double): Pair<Double, Int>? {
        val pts = points
        if (pts.size < 2) return null
        val me = Polyline.nearest(pts, lat, lon) ?: return null
        val meAt = alongPos(pts, me)
        for (m in mans) {
            val mn = Polyline.nearest(pts, m.lat, m.lon) ?: continue
            val d = alongPos(pts, mn) - meAt
            if (d > 5) return Pair(d, m.code)
        }
        return null
    }

    fun sameTurn(a: Int, b: Int) = family(a) == family(b)

    /**
     * Tính đường xanh bằng Mapbox (có giao thông, nhiều tuyến) rồi CHỌN tuyến khớp nhất với Google Maps.
     * Google không đưa đường đi cho app khác, nên khớp bằng những gì thông báo/màn hình Google Maps cho biết:
     *  • quãng đường còn lại tới đích • khoảng cách + hướng của chỗ rẽ kế tiếp • tên đường chính ("qua …") • tên đường ở chỉ dẫn.
     */
    fun computeRoute(ctx: Context, fromLat: Double, fromLon: Double, gRemainM: Double = Double.NaN, gInstr: String = "",
                     gTurnM: Double = Double.NaN, gCode: Int = 9, via: String = ""): String? {
        if (!hasDest()) return "Chưa có điểm đến"
        val dLat = destLat
        val dLon = destLon
        try {
            val tok = Prefs.str(ctx, "mbtoken")
            if (tok.isBlank()) return "Cần Mapbox token để tính đường xanh (Google Static Maps chỉ dùng cho ảnh nền)"
            val ins = norm(gInstr)
            val viaN = norm(via)
            if (fromLat.isNaN() || fromLon.isNaN() || (fromLat == 0.0 && fromLon == 0.0) || abs(fromLat) > 90 || abs(fromLon) > 180)
                return "Chưa có vị trí GPS hợp lệ để tính đường (đợi icon GPS xanh)"
            if (abs(dLat) > 90 || abs(dLon) > 180 || (dLat == 0.0 && dLon == 0.0))
                return "Toạ độ điểm đến không hợp lệ – hãy chọn lại điểm đến"
            fun dir(profile: String, alt: Boolean, steps: Boolean) = JSONObject(httpGet(String.format(java.util.Locale.US,
                "https://api.mapbox.com/directions/v5/mapbox/%s/%.6f,%.6f;%.6f,%.6f" +
                    "?geometries=polyline&overview=full&alternatives=%b&steps=%b&access_token=%s",
                profile, fromLon, fromLat, dLon, dLat, alt, steps, tok), 15000))
            // 422 "Route exceeds maximum distance": đích quá xa → tính tới điểm trung gian nằm trên hướng về đích
            // (Mapbox tự gắn vào đường gần nhất), thử xa nhất trước rồi gần dần. Tuyến xanh sẽ được tính lại khi xe chạy tới gần.
            fun tryAll(tLat: Double, tLon: Double): JSONObject? {
                fun d(profile: String, alt: Boolean) = JSONObject(httpGet(String.format(java.util.Locale.US,
                    "https://api.mapbox.com/directions/v5/mapbox/%s/%.6f,%.6f;%.6f,%.6f" +
                        "?geometries=polyline&overview=full&alternatives=%b&steps=true&access_token=%s",
                    profile, fromLon, fromLat, tLon, tLat, alt, tok), 15000))
                for ((pr, alt) in listOf("driving-traffic" to true, "driving" to true, "driving" to false)) {
                    try { return d(pr, alt) } catch (e: RuntimeException) {
                        if (e.message?.contains("422") != true) throw e
                    }
                }
                return null
            }
            var j: JSONObject? = tryAll(dLat, dLon)
            var partial = ""
            if (j == null) {
                val R = 6371.0
                val p1 = Math.toRadians(fromLat); val p2 = Math.toRadians(dLat)
                val dl = Math.toRadians(dLon - fromLon)
                val a1 = Math.sin((p2 - p1) / 2).let { it * it } + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2).let { it * it }
                val totalKm = 2 * R * Math.asin(Math.sqrt(a1))
                for (km in doubleArrayOf(300.0, 150.0, 80.0, 40.0, 15.0)) {
                    if (km >= totalKm) continue
                    val f = km / totalKm
                    val tLat = fromLat + (dLat - fromLat) * f
                    val tLon = fromLon + (dLon - fromLon) * f
                    j = tryAll(tLat, tLon)
                    if (j != null) { partial = " (đích xa ${totalKm.toInt()} km – hiện đoạn đầu ~${km.toInt()} km)"; break }
                }
            }
            if (j == null) return "Mapbox từ chối: đích quá xa / không có đường đi (HTTP 422)"
            matchInfo = partial
            val jj: JSONObject = j!!
            val routes = jj.optJSONArray("routes")
            if (routes == null || routes.length() == 0) return "Không tìm thấy đường đi (" + jj.optString("code") + ")"
            var best = 0
            var bestScore = Double.MAX_VALUE
            val sb = StringBuilder()
            for (i in 0 until routes.length()) {
                val rt = routes.getJSONObject(i)
                val rd = rt.getDouble("distance")
                var score = 0.0
                val notes = StringBuilder()
                // 1) quãng đường còn lại
                if (partial.isEmpty() && !gRemainM.isNaN() && gRemainM > 0) score += abs(rd - gRemainM) / gRemainM
                val steps = rt.optJSONArray("legs")?.optJSONObject(0)?.optJSONArray("steps")
                if (steps != null) {
                    // 2) chỗ rẽ kế tiếp: khoảng cách + hướng
                    var cum = 0.0
                    for (k in 0 until steps.length()) {
                        val st = steps.getJSONObject(k)
                        cum += st.optDouble("distance", 0.0)
                        val nx = steps.optJSONObject(k + 1) ?: break
                        val mv = nx.optJSONObject("maneuver") ?: continue
                        val ty = mv.optString("type"); val md = mv.optString("modifier")
                        if (!isSignificant(ty, md)) continue
                        val c = codeOf(ty, md)
                        if (!gTurnM.isNaN()) {
                            val dd = abs(cum - gTurnM) / max(gTurnM, 100.0)
                            score += 0.7 * min(1.0, dd)
                            notes.append(String.format(java.util.Locale.US, " rẽ@%.0fm", cum))
                        }
                        if (gCode in 1..6 && !sameTurn(c, gCode)) { score += 0.4; notes.append(" sai-hướng") }
                        break
                    }
                    // 3) tên đường chính khớp "qua …" của Google
                    if (viaN.length >= 3) {
                        val byName = HashMap<String, Double>()
                        for (k in 0 until steps.length()) {
                            val st = steps.getJSONObject(k)
                            val nm = norm(st.optString("name"))
                            if (nm.length >= 3) byName[nm] = (byName[nm] ?: 0.0) + st.optDouble("distance", 0.0)
                        }
                        val top = byName.entries.sortedByDescending { it.value }.take(3).map { it.key }
                        if (top.any { viaN.contains(it) || it.contains(viaN) }) { score -= 0.5; notes.append(" khớp-qua") }
                    }
                    // 4) tên đường ở chỉ dẫn đầu khớp câu Google đang hiện
                    if (ins.isNotEmpty()) {
                        var hit = false
                        for (k in 0 until min(4, steps.length())) {
                            val nm = norm(steps.getJSONObject(k).optString("name"))
                            if (nm.length >= 3 && ins.contains(nm)) { hit = true; break }
                        }
                        if (hit) { score -= 0.4; notes.append(" khớp-tên") }
                    }
                }
                if (i == 0) score -= 0.02          // hòa => tuyến nhanh nhất của Mapbox
                sb.append(String.format(java.util.Locale.US, "#%d %.1fkm%s score=%.2f; ", i, rd / 1000, notes, score))
                if (score < bestScore) { bestScore = score; best = i }
            }
            matchInfo = "Google Maps: còn " + (if (gRemainM.isNaN()) "?" else String.format(java.util.Locale.US, "%.1fkm", gRemainM / 1000)) +
                ", rẽ " + (if (gTurnM.isNaN()) "?" else String.format(java.util.Locale.US, "%.0fm", gTurnM)) + " mã$gCode" +
                (if (viaN.isNotEmpty()) ", qua \"$viaN\"" else "") + " · " + sb + "→ chọn #" + best + partial
            val rt = routes.getJSONObject(best)
            val dist = rt.getDouble("distance")
            val dur = rt.getDouble("duration")
            val pts = Polyline.decode(rt.getString("geometry"), 5)
            if (pts.size < 2) return "Đường đi rỗng"
            // các chỗ rẽ đáng kể của tuyến được chọn (để so với Google Maps khi đang đi)
            val ml = ArrayList<Man>()
            val st2 = rt.optJSONArray("legs")?.optJSONObject(0)?.optJSONArray("steps")
            if (st2 != null) for (k in 1 until st2.length()) {
                val mv = st2.getJSONObject(k).optJSONObject("maneuver") ?: continue
                val loc = mv.optJSONArray("location") ?: continue
                val ty = mv.optString("type"); val md = mv.optString("modifier")
                if (isSignificant(ty, md)) ml.add(Man(loc.getDouble(1), loc.getDouble(0), codeOf(ty, md)))
            }
            // Nếu người dùng đã đổi điểm đến trong lúc tính thì bỏ kết quả cũ
            if (destLat != dLat || destLon != dLon) return "Điểm đến đã đổi, bỏ kết quả cũ"
            mans = ml
            engine = "Mapbox (khớp Google Maps)"
            points = pts; distM = dist; durS = dur
            version++
            return null
        } catch (t: Throwable) {
            return t.message ?: t.javaClass.simpleName
        }
    }

    /** Tìm địa điểm theo tên/địa chỉ. Trả về (lat, lon, tên) hoặc null. */
    fun geocode(ctx: Context, query: String, nearLat: Double, nearLon: Double): Triple<Double, Double, String>? {
        parseCoords(query)?.let { return Triple(it.first, it.second, "Tọa độ ${it.first}, ${it.second}") }
        val q = URLEncoder.encode(query, "UTF-8")
        return try {
            if (Prefs.str(ctx, "provider", "mapbox") == "google") {
                val key = Prefs.str(ctx, "gkey")
                val j = JSONObject(httpGet("https://maps.googleapis.com/maps/api/geocode/json?address=$q&key=$key"))
                val r = j.getJSONArray("results").getJSONObject(0)
                val loc = r.getJSONObject("geometry").getJSONObject("location")
                Triple(loc.getDouble("lat"), loc.getDouble("lng"), r.optString("formatted_address", query))
            } else {
                val tok = Prefs.str(ctx, "mbtoken")
                val prox = if (!nearLat.isNaN()) String.format(java.util.Locale.US, "&proximity=%.5f,%.5f", nearLon, nearLat) else ""
                try {
                    val j = JSONObject(httpGet("https://api.mapbox.com/search/geocode/v6/forward?q=$q&limit=1$prox&access_token=$tok"))
                    val f = j.getJSONArray("features").getJSONObject(0)
                    val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                    val pr = f.optJSONObject("properties")
                    val nm = (pr?.optString("full_address") ?: "").ifBlank { pr?.optString("name") ?: "" }.ifBlank { query }
                    Triple(c.getDouble(1), c.getDouble(0), nm)
                } catch (e: Exception) {            // dự phòng: Geocoding v5
                    val j = JSONObject(httpGet("https://api.mapbox.com/geocoding/v5/mapbox.places/$q.json?limit=1$prox&access_token=$tok"))
                    val f = j.getJSONArray("features").getJSONObject(0)
                    val c = f.getJSONArray("center")
                    Triple(c.getDouble(1), c.getDouble(0), f.optString("place_name", query))
                }
            }
        } catch (t: Throwable) { null }
    }

    /** Quãng đường còn lại (m) từ vị trí hiện tại tới điểm đến theo tuyến đang có; NaN nếu chưa có tuyến. */
    fun remaining(lat: Double, lon: Double): Double {
        val pts = points
        if (pts.size < 2) return Double.NaN
        val near = Polyline.nearest(pts, lat, lon) ?: return Double.NaN
        val a = pts[near.index]
        val b = pts[near.index + 1]
        var rem = Polyline.dist(a[0], a[1], b[0], b[1]) * (1 - near.t)
        for (i in near.index + 1 until pts.size - 1) {
            rem += Polyline.dist(pts[i][0], pts[i][1], pts[i + 1][0], pts[i + 1][1])
        }
        return rem
    }

    /** Tìm tối đa `limit` địa điểm khớp tên. */
    fun geocodeMany(ctx: Context, query: String, nearLat: Double, nearLon: Double, limit: Int = 5): List<Triple<Double, Double, String>> {
        parseCoords(query)?.let { return listOf(Triple(it.first, it.second, "Tọa độ")) }
        val out = ArrayList<Triple<Double, Double, String>>()
        val q = URLEncoder.encode(query, "UTF-8")
        try {
            if (Prefs.str(ctx, "provider", "mapbox") == "google") {
                val key = Prefs.str(ctx, "gkey")
                val arr = JSONObject(httpGet("https://maps.googleapis.com/maps/api/geocode/json?address=$q&key=$key")).getJSONArray("results")
                for (i in 0 until min(arr.length(), limit)) {
                    val r = arr.getJSONObject(i)
                    val loc = r.getJSONObject("geometry").getJSONObject("location")
                    out.add(Triple(loc.getDouble("lat"), loc.getDouble("lng"), r.optString("formatted_address", query)))
                }
            } else {
                val tok = Prefs.str(ctx, "mbtoken")
                val prox = if (!nearLat.isNaN()) String.format(java.util.Locale.US, "&proximity=%.5f,%.5f", nearLon, nearLat) else ""
                try {
                    val arr = JSONObject(httpGet("https://api.mapbox.com/search/geocode/v6/forward?q=$q&limit=$limit$prox&access_token=$tok")).getJSONArray("features")
                    for (i in 0 until arr.length()) {
                        val f = arr.getJSONObject(i)
                        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
                        val pr = f.optJSONObject("properties")
                        val nm = (pr?.optString("full_address") ?: "").ifBlank { pr?.optString("name") ?: "" }.ifBlank { query }
                        out.add(Triple(c.getDouble(1), c.getDouble(0), nm))
                    }
                } catch (e: Exception) {
                    val arr = JSONObject(httpGet("https://api.mapbox.com/geocoding/v5/mapbox.places/$q.json?limit=$limit$prox&access_token=$tok")).getJSONArray("features")
                    for (i in 0 until arr.length()) {
                        val f = arr.getJSONObject(i)
                        val c = f.getJSONArray("center")
                        out.add(Triple(c.getDouble(1), c.getDouble(0), f.optString("place_name", query)))
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /**
     * Chọn điểm đến hợp lý nhất trong các kết quả tìm kiếm: quãng đường Google Maps báo còn lại (remainingM)
     * phải nằm trong khoảng hợp lý so với khoảng cách chim bay. Trả null nếu không có kết quả nào khớp.
     */
    fun pickDestination(ctx: Context, query: String, nearLat: Double, nearLon: Double, remainingM: Double): Triple<Double, Double, String>? {
        val cands = geocodeMany(ctx, query, nearLat, nearLon, 5)
        if (cands.isEmpty()) return null
        if (remainingM.isNaN() || remainingM <= 0) return cands[0]
        var best: Triple<Double, Double, String>? = null
        var bestErr = Double.MAX_VALUE
        for (c in cands) {
            val air = Polyline.dist(nearLat, nearLon, c.first, c.second)
            if (air > remainingM * 1.05 || air < remainingM * 0.3) continue      // đường thực tế thường dài 1,0–2,2 lần chim bay
            val err = abs(air * 1.35 - remainingM)
            if (err < bestErr) { bestErr = err; best = c }
        }
        return best
    }

    private val coordPatterns = listOf(
        Regex("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)"),
        Regex("[?&](?:q|query|destination|daddr|ll|center)=(-?\\d+\\.\\d+),\\s*(-?\\d+\\.\\d+)"),
        Regex("@(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)"),
        Regex("(-?\\d{1,3}\\.\\d{3,})\\s*,\\s*(-?\\d{1,3}\\.\\d{3,})")
    )

    fun parseCoords(raw: String): Pair<Double, Double>? {
        val s = try { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { raw }
        // Waze "Chia sẻ": https://waze.com/ul/h<geohash>
        Regex("waze\\.com/ul/h([0-9b-hjkmnp-z]{5,12})").find(s)?.let { geohash(it.groupValues[1])?.let { p -> return p } }
        for (re in coordPatterns) {
            val m = re.find(s) ?: continue
            val a = m.groupValues[1].toDoubleOrNull()
            val b = m.groupValues[2].toDoubleOrNull()
            if (a != null && b != null && abs(a) <= 90 && abs(b) <= 180) return a to b
        }
        return null
    }

    /** Giải mã geohash (Waze dùng trong link chia sẻ) => tâm ô (lat, lon). */
    private fun geohash(h: String): Pair<Double, Double>? {
        val al = "0123456789bcdefghjkmnpqrstuvwxyz"
        var la0 = -90.0; var la1 = 90.0; var lo0 = -180.0; var lo1 = 180.0
        var even = true
        for (c in h) {
            val v = al.indexOf(c); if (v < 0) return null
            for (b in 4 downTo 0) {
                val bit = (v shr b) and 1
                if (even) { val m = (lo0 + lo1) / 2; if (bit == 1) lo0 = m else lo1 = m }
                else { val m = (la0 + la1) / 2; if (bit == 1) la0 = m else la1 = m }
                even = !even
            }
        }
        return (la0 + la1) / 2 to (lo0 + lo1) / 2
    }

    /** Đọc nội dung "Chia sẻ" từ Google Maps (link maps.app.goo.gl/... hoặc link đầy đủ) => (lat, lon, tên). */
    fun resolveShared(text: String): Triple<Double, Double, String>? {
        val name = text.lines().firstOrNull { it.isNotBlank() && !it.trim().startsWith("http") }?.trim() ?: "Điểm đã chia sẻ"
        parseCoords(text)?.let { return Triple(it.first, it.second, name) }
        val url = Regex("https?://\\S+").find(text)?.value ?: return null
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = true
            c.connectTimeout = 10000
            c.readTimeout = 10000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            try {
                c.responseCode
                val finalUrl = c.url.toString()
                parseCoords(finalUrl)?.let { return Triple(it.first, it.second, name) }
                val body = c.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(300_000)
                    val n = r.read(buf)
                    if (n > 0) String(buf, 0, n) else ""
                }
                parseCoords(body)?.let { return Triple(it.first, it.second, name) }
                Regex("\\[null,null,(-?\\d+\\.\\d+),(-?\\d+\\.\\d+)\\]").find(body)?.let {
                    return Triple(it.groupValues[1].toDouble(), it.groupValues[2].toDouble(), name)
                }
                null
            } finally {
                c.disconnect()
            }
        } catch (t: Throwable) { null }
    }

    // ---------------------------------------------------------------- vẽ lên ảnh bản đồ
    /** Polyline (đã đơn giản hóa) để chèn vào yêu cầu ảnh bản đồ. mppM = mét / pixel của ảnh. */
    fun overlay(curLat: Double, curLon: Double, mppM: Double, overview: Boolean): MapFetcher.Overlay? {
        val pts = points
        if (pts.size < 2) return null
        val sel: List<DoubleArray> = if (overview) pts else {
            val near = Polyline.nearest(pts, curLat, curLon) ?: return null
            val ahead = mppM * 720.0             // ~ đường chéo ảnh * 1.2: dư để nét vẽ ra khỏi mép ảnh
            var acc = 0.0
            val out = ArrayList<DoubleArray>()
            out.add(doubleArrayOf(curLat, curLon))
            var i = near.index + 1
            while (i < pts.size) {
                val prev = out.last()
                acc += Polyline.dist(prev[0], prev[1], pts[i][0], pts[i][1])
                out.add(pts[i])
                if (acc > ahead) break
                i++
            }
            out
        }
        var tol = max(0.5, mppM * 0.6)
        var simp = Polyline.simplify(sel, tol)
        var enc = Polyline.encode(simp, 5)
        var guard = 0
        while ((URLEncoder.encode(enc, "UTF-8").length > 5200 || simp.size > 260) && guard++ < 10) {
            tol *= 1.7
            simp = Polyline.simplify(sel, tol)
            enc = Polyline.encode(simp, 5)
        }
        return MapFetcher.Overlay(enc, destLat, destLon, hasDest())
    }

    private fun mercY(lat: Double): Double {
        val s = sin(Math.toRadians(lat.coerceIn(-85.0, 85.0)))
        return 0.5 - ln((1 + s) / (1 - s)) / (4 * PI)
    }

    /** Toàn cảnh: tâm + zoom để thấy hết tuyến, điểm đến và vị trí hiện tại trong ảnh wCss x hCss (css px). */
    fun fitView(curLat: Double, curLon: Double, wCss: Int, hCss: Int, google: Boolean): Triple<Double, Double, Double> {
        var minLat = curLat; var maxLat = curLat; var minLon = curLon; var maxLon = curLon
        for (p in points) {
            minLat = min(minLat, p[0]); maxLat = max(maxLat, p[0])
            minLon = min(minLon, p[1]); maxLon = max(maxLon, p[1])
        }
        if (hasDest()) {
            minLat = min(minLat, destLat); maxLat = max(maxLat, destLat)
            minLon = min(minLon, destLon); maxLon = max(maxLon, destLon)
        }
        val pad = 24.0
        val tile = if (google) 256.0 else 512.0
        val xSpan = max(1e-9, (maxLon - minLon) / 360.0)
        val ySpan = max(1e-9, mercY(minLat) - mercY(maxLat))
        val zx = ln((wCss - 2 * pad) / (xSpan * tile)) / ln(2.0)
        val zy = ln((hCss - 2 * pad) / (ySpan * tile)) / ln(2.0)
        var z = min(zx, zy).coerceIn(5.0, 17.0)
        if (google) z = floor(z)
        val cLon = (minLon + maxLon) / 2
        val cy = (mercY(minLat) + mercY(maxLat)) / 2
        val cLat = Math.toDegrees(2 * atan(exp((0.5 - cy) * 2 * PI)) - PI / 2)
        return Triple(cLat, cLon, z)
    }
}
