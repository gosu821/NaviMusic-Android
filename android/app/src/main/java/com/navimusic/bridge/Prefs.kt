package com.navimusic.bridge

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("navi", Context.MODE_PRIVATE)
    fun str(c: Context, k: String, d: String = ""): String = sp(c).getString(k, d) ?: d
    fun putStr(c: Context, k: String, v: String) = sp(c).edit().putString(k, v).apply()
    /** Ghi đồng bộ (dùng khi sắp crash). */
    fun putStrNow(c: Context, k: String, v: String) { sp(c).edit().putString(k, v).commit() }
    fun bool(c: Context, k: String, d: Boolean): Boolean = sp(c).getBoolean(k, d)
    fun putBool(c: Context, k: String, v: Boolean) = sp(c).edit().putBoolean(k, v).apply()
    fun int(c: Context, k: String, d: Int): Int = sp(c).getInt(k, d)
    fun putInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
    fun long(c: Context, k: String, d: Long = 0L): Long = sp(c).getLong(k, d)
    fun putLong(c: Context, k: String, v: Long) = sp(c).edit().putLong(k, v).apply()
}
