package com.flivewp

import android.content.Context
import android.graphics.Color
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

val PAL = intArrayOf(Color.WHITE, Color.BLACK, 0xFF6C5CE7.toInt(), 0xFF00CEC9.toInt(), 0xFFFD79A8.toInt(), 0xFFFFD166.toInt(), 0xFFFF6B6B.toInt(), 0xFF636E72.toInt())

object Prefs {
    fun sp(c: Context) = c.getSharedPreferences("flivewp", Context.MODE_PRIVATE)
    fun int(c: Context, k: String, d: Int = 0) = sp(c).getInt(k, d)
    fun str(c: Context, k: String) = sp(c).getString(k, "") ?: ""
    fun put(c: Context, k: String, v: Any) {
        val e = sp(c).edit()
        if (v is Int) e.putInt(k, v) else e.putString(k, v.toString())
        e.apply()
    }
    fun list(c: Context, k: String) = str(c, k).split("\n").filter { it.isNotBlank() }
    fun add(c: Context, k: String, u: Uri) = put(c, k, (list(c, k) + u.toString()).distinct().joinToString("\n"))

    fun media(c: Context): List<Uri> {
        val out = ArrayList<Uri>()
        list(c, "files").forEach { out += Uri.parse(it) }
        list(c, "folders").forEach { f ->
            DocumentFile.fromTreeUri(c, Uri.parse(f))?.listFiles()?.sortedBy { it.name }?.forEach { d ->
                val t = d.type ?: ""
                if (t.startsWith("image/") || t.startsWith("video/")) out += d.uri
            }
        }
        return out
    }
}
