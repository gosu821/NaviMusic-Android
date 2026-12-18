package com.navimusic.bridge

import android.app.Application
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ghi lại lỗi làm app thoát (crash) gần nhất để xem ở tab Debug. */
open class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                Prefs.putStrNow(this, "last_crash", "$stamp [${t.name}]\n" + Log.getStackTraceString(e))
            } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
        AppLog.add("APP", "Ứng dụng khởi động")
        // Bản 8.39: nút "Dùng nguồn này" ở thẻ YouTube làm nguồn bản đồ thành "youtube" => trả về Mapbox
        // Bản 8.45: bỏ chế độ Bàn cũ (Bing / thời tiết) => xóa ảnh trong ngày khỏi danh sách AOD
        if (Prefs.bool(this, "desk_on", false) || AodStore.list(this).any { it.id.startsWith("daily") }) {
            Prefs.putBool(this, "desk_on", false)
            try { AodStore.removeDaily(this) } catch (_: Throwable) {}
        }
        if (Prefs.str(this, "provider", "mapbox") == "youtube") { Prefs.putStr(this, "provider", "mapbox"); AppLog.add("APP", "Sửa nguồn bản đồ: youtube -> mapbox") }
    }
}
