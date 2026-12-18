package com.navimusic.bridge

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nhật ký sự kiện trong bộ nhớ (tối đa 400 dòng) để xem ở tab Debug. */
object AppLog {
    private val lines = java.util.ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(tag: String, msg: String) {
        lines.addLast("${fmt.format(Date())} [$tag] $msg")
        while (lines.size > 400) lines.removeFirst()
    }

    /** Mới nhất ở trên cùng. */
    @Synchronized
    fun text(max: Int = 200): String = lines.toList().asReversed().take(max).joinToString("\n")

    @Synchronized
    fun clear() { lines.clear() }
}
