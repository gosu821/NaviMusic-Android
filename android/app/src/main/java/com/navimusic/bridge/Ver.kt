package com.navimusic.bridge

/** So phiên bản ("v8.43" / "8.10") và đóng gói firmware gửi qua BLE (giao thức OTA của ESP32). Không dùng API Android (thử được trên JVM). */
object Ver {
    private fun parts(v: String): List<Int>? {
        val s = v.trim().removePrefix("v").removePrefix("V")
        if (!Regex("^\\d+(\\.\\d+)*$").matches(s)) return null
        return s.split('.').map { it.toInt() }
    }

    /** latest mới hơn current? Không đọc được số nào thì coi là không mới. */
    fun newer(latest: String, current: String): Boolean {
        val a = parts(latest) ?: return false
        val b = parts(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Phiên bản ESP32 để so với bản mới: số ESP32 báo; nếu chưa báo mà có kênh OTA thì là 8.36 (bản OTA đầu tiên, gửi FWV quá sớm nên hay mất). */
    fun espVersion(reported: String, connected: Boolean, hasOta: Boolean): String = when {
        reported.isNotBlank() -> reported.trim()
        connected && hasOta -> "8.36"
        else -> ""
    }

    private fun le32(b: ByteArray, at: Int, v: Int) { b[at] = v.toByte(); b[at + 1] = (v shr 8).toByte(); b[at + 2] = (v shr 16).toByte(); b[at + 3] = (v shr 24).toByte() }

    /** 0x01 | size (LE) | md5 32 ký tự hex. */
    fun otaBegin(size: Int, md5Hex: String): ByteArray {
        val b = ByteArray(37)
        b[0] = 1; le32(b, 1, size)
        md5Hex.toByteArray(Charsets.US_ASCII).copyInto(b, 5, 0, minOf(32, md5Hex.length))
        return b
    }

    /** 0x02 | offset (LE) | dữ liệu từ offset, dài tối đa (mtu - 3 - 5). */
    fun otaData(bin: ByteArray, off: Int, mtu: Int): ByteArray {
        val pay = maxOf(15, mtu - 3 - 5)
        val n = minOf(pay, bin.size - off)
        val b = ByteArray(5 + n)
        b[0] = 2; le32(b, 1, off)
        bin.copyInto(b, 5, off, off + n)
        return b
    }
}
