package com.flivewp

import android.content.Context
import android.graphics.*
import kotlin.math.abs
import kotlin.math.sin

/** 30 text styles (6 fills x 5 edges) and 50 animations (10 motions x 5 variants). */
object TextFx {
    val FILLS = listOf("Classic", "Gold", "Fire", "Ice", "Neon", "Rainbow")
    val EDGES = listOf("Clean", "Shadow", "Glow", "Outline", "Double")
    val FX = List(30) { "${FILLS[it % 6]} · ${EDGES[it / 6]}" }
    val FAM = listOf("Pulse", "Bounce", "Wave", "Shake", "Swing", "Zoom", "Scroll", "Typewriter", "Rainbow", "Cascade")
    val ANIM = listOf("None") + List(50) { "${FAM[it % 10]} ${it / 10 + 1}" }
    val FONTS = listOf("Sans", "Serif", "Mono", "Bold", "Script")
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun face(i: Int): Typeface = when (i) { 1 -> Typeface.SERIF; 2 -> Typeface.MONOSPACE; 3 -> Typeface.DEFAULT_BOLD; 4 -> Typeface.create("cursive", Typeface.BOLD); else -> Typeface.SANS_SERIF }

    fun draw(cv: Canvas, c: Context, W: Float, H: Float, now: Long) {
        val seq = Prefs.str(c, "text").split("|").map { it.trim() }.filter { it.isNotEmpty() }
        if (seq.isEmpty()) return
        val d = c.resources.displayMetrics.density
        val per = maxOf(1, Prefs.int(c, "ttime", 4)) * 1000L
        val s = seq[((now / per) % seq.size).toInt()]
        val t = now / 1000f * Prefs.int(c, "tspeed", 100) / 100f
        val a = Prefs.int(c, "tanim") - 1
        val f = if (a >= 0) a % 10 else -1
        val v = if (a >= 0) a / 10 else 0
        val sp = 1f + v * .5f; val am = 1f + v * .6f; val ph = .35f * (1 + v % 3)
        p.typeface = face(Prefs.int(c, "tfont")); p.textSize = Prefs.int(c, "tsize", 48) * d
        val size = p.textSize
        val n = s.length
        val ws = FloatArray(n) { p.measureText(s, it, it + 1) }
        val tw = ws.sum()
        val cx = W * Prefs.int(c, "tx", 50) / 100f; val cy = H * Prefs.int(c, "ty", 80) / 100f
        var x0 = cx - tw / 2
        var alphaAll = 1f; var scale = 1f; var shown = n
        when (f) {
            0 -> alphaAll = .55f + .45f * sin(t * sp * 3)
            5 -> scale = 1f + .25f * am * sin(t * sp * 2.5f)
            6 -> { val span = W + tw; val m = (t * sp * 90 * d) % span; x0 = if (v % 2 == 0) W - m else m - tw }
            7 -> shown = ((t * sp * 5) % (n + 5)).toInt().coerceAtMost(n)
        }
        val fe = Prefs.int(c, "tfx").coerceIn(0, 29); val fill = fe % 6; val edge = fe / 6
        val base = PAL[Prefs.int(c, "tcol").coerceIn(0, PAL.size - 1)]
        val sh: Shader? = when (fill) {
            1 -> LinearGradient(0f, -size * .8f, 0f, 0f, 0xFFFFF3A0.toInt(), 0xFFD4A017.toInt(), Shader.TileMode.CLAMP)
            2 -> LinearGradient(0f, -size * .8f, 0f, 0f, 0xFFFFE259.toInt(), 0xFFFF3B30.toInt(), Shader.TileMode.CLAMP)
            3 -> LinearGradient(0f, -size * .8f, 0f, 0f, Color.WHITE, 0xFF4DA3FF.toInt(), Shader.TileMode.CLAMP)
            else -> null
        }
        cv.save(); if (scale != 1f) cv.scale(scale, scale, cx, cy)
        var gx = x0
        for (i in 0 until shown) {
            var dy = 0f; var dx = 0f; var rot = 0f; var al = alphaAll; var hue = -1f
            when (f) {
                1 -> dy = -abs(sin(t * sp * 3 + i * ph)) * am * .06f * H
                2 -> dy = sin(t * sp * 3 + i * .6f) * am * .03f * H
                3 -> dx = sin(t * sp * 20 + i * 1.7f) * am * .008f * W
                4 -> rot = sin(t * sp * 2.5f + i * ph) * 14f * am
                8 -> hue = (t * sp * 90 + i * 25f * am) % 360f
                9 -> al = (.5f + .5f * sin(t * sp * 3 - i * .5f * am)).coerceIn(.08f, 1f) * alphaAll
            }
            cv.save(); cv.translate(gx + dx, cy + dy); if (rot != 0f) cv.rotate(rot, ws[i] / 2, -size / 3)
            glyph(cv, s.substring(i, i + 1), size, d, edge, fill, base, hue, i, n, al, sh)
            cv.restore(); gx += ws[i]
        }
        cv.restore()
    }

    private fun glyph(cv: Canvas, ch: String, size: Float, d: Float, edge: Int, fill: Int, base: Int, hue: Float, i: Int, n: Int, al: Float, sh: Shader?) {
        val a = (al * 255).toInt().coerceIn(0, 255)
        val color = when {
            hue >= 0 -> Color.HSVToColor(floatArrayOf(hue, .75f, 1f))
            fill == 5 -> Color.HSVToColor(floatArrayOf(i * 360f / maxOf(n, 1), .75f, 1f))
            fill == 4 -> Color.WHITE
            else -> base
        }
        val glow = if (fill == 4 && base == Color.WHITE) 0xFF00E5FF.toInt() else base
        p.clearShadowLayer()
        fun stroke(w: Float, col: Int) { p.shader = null; p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = w; p.color = col; p.alpha = a; cv.drawText(ch, 0f, 0f, p) }
        if (edge == 4) stroke(size * .24f, glow)
        if (edge >= 3) stroke(size * .1f, Color.BLACK)
        p.style = Paint.Style.FILL; p.shader = sh; p.color = color; p.alpha = a
        val glowing = edge == 2 || (fill == 4 && edge < 3)
        if (edge == 1) p.setShadowLayer(6 * d, 4 * d, 4 * d, 0xAA000000.toInt()) else if (glowing) p.setShadowLayer(size * .35f, 0f, 0f, glow)
        cv.drawText(ch, 0f, 0f, p)
        if (glowing) cv.drawText(ch, 0f, 0f, p)
        p.clearShadowLayer(); p.shader = null
    }
}
