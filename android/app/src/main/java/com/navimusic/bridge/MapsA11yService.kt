package com.navimusic.bridge

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/** Chỉ lắng nghe app Google Maps, chỉ đọc chữ để đoán điểm đến (xem DestCapture). Không ghi hình, không gửi đi đâu. */
class MapsA11yService : AccessibilityService() {
    companion object {
        @Volatile var running = false
    }

    private var last = 0L

    override fun onServiceConnected() {
        running = true
        AppLog.add("TRỢ NĂNG", "Dịch vụ Trợ năng đã bật")
        QuickToggle.refreshAll(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = false
        AppLog.add("TRỢ NĂNG", "Dịch vụ Trợ năng đã tắt")
        QuickToggle.refreshAll(this)
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.packageName?.toString() == "com.google.android.apps.maps")
            try { WazeAuto.onMapsOpened(this) } catch (_: Throwable) {}     // mở Google Maps => đánh thức Waze Mod chạy nền
        val now = System.currentTimeMillis()
        if (now - last < 700) return
        last = now
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != "com.google.android.apps.maps") return
            DestCapture.process(root)
        } catch (_: Throwable) {
        }
    }
}
