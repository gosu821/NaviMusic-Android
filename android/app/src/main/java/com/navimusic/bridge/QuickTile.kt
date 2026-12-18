package com.navimusic.bridge

import com.navimusic.ytm.R
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Ô cài đặt nhanh. Lưu ý: Android tô icon của ô theo màu hệ thống nên không hiện xanh/đỏ; màu xanh/đỏ nằm ở widget. */
class QuickTile : TileService() {
    override fun onStartListening() { refresh() }

    override fun onClick() {
        val wasOff = !QuickToggle.flag(this)
        QuickToggle.toggle(this)
        refresh()
        if (wasOff && !QuickToggle.serviceGranted(this)) {        // vừa bật nhưng chưa cấp Trợ năng: mở app
            val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    private fun refresh() {
        val t = qsTile ?: return
        val on = QuickToggle.effectiveOn(this)
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = I18n.tr(this, "Trợ năng NaviMusic")
        t.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = I18n.tr(this, if (on) "BẬT" else if (QuickToggle.flag(this)) "CHƯA CẤP QUYỀN" else "TẮT")
        t.updateTile()
    }
}
