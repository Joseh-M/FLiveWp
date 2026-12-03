package com.flivewp

import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.Calendar
import java.util.Random
import java.util.concurrent.Executors
import kotlin.math.hypot

class Frm(val bmp: Bitmap?, val gif: AnimatedImageDrawable?) {
    val w get() = bmp?.width ?: gif?.intrinsicWidth ?: 1
    val h get() = bmp?.height ?: gif?.intrinsicHeight ?: 1
}

private val SEPIA = floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
private val INVERT = floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
private val WARM = floatArrayOf(1.1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, .85f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
private val COOL = floatArrayOf(.9f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1.15f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

/** Draws the whole wallpaper (media, collage, effects, transitions, text). Shared by the live wallpaper and the in-app preview. */
class Renderer(private val c: Context) {
    companion object {
        val EFFECTS = listOf("None", "Grayscale", "Sepia", "Invert", "Warm", "Cool")
        val TRANS = listOf("None", "Fade", "Slide ←", "Slide →", "Slide ↑", "Slide ↓", "Zoom in", "Zoom out", "Rotate", "Flip", "Wipe", "Circle", "Blinds")
    }
    var items = emptyList<Uri>(); private set
    var skip = 0
    var scrub = -1f
    var showSel = false
    private var cmArr = FloatArray(20)
    val pose: FloatArray get() = kv
    val cm: FloatArray get() = cmArr
    private val nocb = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {}
        override fun scheduleDrawable(who: Drawable, what: Runnable, at: Long) {}
        override fun unscheduleDrawable(who: Drawable, what: Runnable) {}
    }
    private val hd = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private val cache = LinkedHashMap<Uri, Frm>(16, .75f, true)
    private val loading = HashSet<Uri>()
    private val bad = HashSet<Uri>()
    private val vid = HashMap<Uri, Boolean>()
    private val videos = HashMap<Uri, VideoSrc>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val hp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFF9A9EB3.toInt() }
    private val vp = Paint()
    private val path = Path()
    private var curUri: Uri? = null
    private var prevUri: Uri? = null
    private var lastIdx = -1
    private var switchAt = 0L
    private var kfs = emptyList<FloatArray>()
    private var kv = floatArrayOf(1f, 0f, 0f)
    private var flt = ColorMatrixColorFilter(ColorMatrix())
    private var active = true
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        when (k) { "files", "folders", "shuf" -> reload(); "kf" -> parseKf(); else -> {} }
    }

    init { Prefs.sp(c).registerOnSharedPreferenceChangeListener(listener); parseKf(); reload() }

    fun release() {
        Prefs.sp(c).unregisterOnSharedPreferenceChangeListener(listener)
        io.shutdown(); cache.values.forEach { it.gif?.stop() }; videos.values.forEach { it.release() }; videos.clear()
    }

    fun setActive(a: Boolean) { active = a; videos.values.forEach { it.pause(!a) }; cache.values.forEach { g -> g.gif?.let { if (a) it.start() else it.stop() } } }

    fun reload() = io.execute {
        val l = Prefs.media(c).let { if (Prefs.int(c, "shuf") == 1) it.shuffled(Random(7)) else it }
        hd.post { items = l; lastIdx = -1; prevUri = null; curUri = null }
    }

    private fun parseKf() {
        kfs = Prefs.list(c, "kf").mapNotNull { l -> l.split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 4 }?.toFloatArray() }.sortedBy { it[0] }
    }

    // ---- scheduling ----
    private fun intervalMs(): Long {
        val v = maxOf(1, Prefs.int(c, "ival", 15)).toLong()
        return v * longArrayOf(1, 60, 3600, 86400, 604800)[Prefs.int(c, "iunit", 1).coerceIn(0, 4)] * 1000
    }
    private fun target(n: Int): Int {
        val base = if (Prefs.int(c, "sched") == 1) {
            val k = Calendar.getInstance(); (k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE)) * n / 1440
        } else ((System.currentTimeMillis() / intervalMs()) % n).toInt()
        return ((base + skip) % n + n) % n
    }
    private fun dur() = maxOf(100, Prefs.int(c, "tdur", 800))
    private fun isVideo(u: Uri) = vid.getOrPut(u) { try { (c.contentResolver.getType(u) ?: "").startsWith("video/") } catch (e: Exception) { false } }

    /** Advance schedule/transition state. Call before draw(). */
    fun tick(now: Long) {
        val n = items.size; if (n == 0) return
        val lay = Prefs.int(c, "collage")
        val i = target(n)
        if (i != lastIdx) {
            prevUri = if (lastIdx >= 0 && lay == 0) curUri else null
            curUri = items[i]; lastIdx = i; switchAt = now
        }
        if (prevUri != null && (Prefs.int(c, "trans") == 0 || now - switchAt >= dur())) prevUri = null
        manageVideos(lay, n)
    }

    fun animating(): Boolean {
        val tx = Prefs.str(c, "text")
        return prevUri != null || kfs.size > 1 || videos.isNotEmpty() || cache.values.any { it.gif != null } ||
            (tx.isNotBlank() && (Prefs.int(c, "tanim") > 0 || tx.contains("|")))
    }

    private fun cellsOf(lay: Int) = if (lay == Collages.FREE) Collages.cellsFor(Prefs.str(c, "ff")) else Collages.cells[(lay - 1).coerceIn(0, Collages.cells.size - 1)]

    /** Keeps up to 2 live video decoders for what is on screen; other videos show a still thumbnail. */
    private fun manageVideos(lay: Int, n: Int) {
        val want = ArrayList<Uri>()
        if (lay == 0) { prevUri?.let { if (isVideo(it)) want += it }; curUri?.let { if (isVideo(it)) want += it } }
        else {
            val off = lastIdx.coerceAtLeast(0) % n
            for (i in cellsOf(lay).indices) { val u = items[(off + i) % n]; if (isVideo(u) && u !in want) want += u; if (want.size >= 2) break }
        }
        videos.keys.filter { it !in want }.forEach { videos.remove(it)?.release() }
        want.take(2).forEach { if (it !in videos) videos[it] = VideoSrc(c, it).also { v -> v.start() } }
        val sound = lay == 0 && Prefs.int(c, "vsound") == 1
        videos.forEach { (u, v) -> v.setVolume(if (sound && u == curUri) 1f else 0f); v.pause(!active) }
    }

    // ---- media loading ----
    private fun frm(u: Uri): Frm? {
        videos[u]?.frame?.let { return Frm(it, null) }
        cache[u]?.let { return it }
        if (u !in bad && loading.add(u)) io.execute {
            val f = try { decode(u) } catch (e: Throwable) { null }
            hd.post {
                loading.remove(u)
                if (f == null) bad += u else {
                    val mx = if (Prefs.int(c, "collage") == 0) 4 else 20
                    while (cache.size >= mx) { val k = cache.keys.first(); cache.remove(k)?.gif?.stop() }
                    cache[u] = f; if (active) f.gif?.start()
                }
            }
        }
        return null
    }

    private fun decode(u: Uri): Frm {
        if (isVideo(u)) {
            val m = MediaMetadataRetriever()
            try { m.setDataSource(c, u); return Frm(m.getFrameAtTime(0) ?: throw Exception("no frame"), null) } finally { m.release() }
        }
        val dm = c.resources.displayMetrics
        val lim = maxOf(dm.widthPixels, dm.heightPixels) / (if (Prefs.int(c, "collage") == 0) 1 else 2)
        val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(c.contentResolver, u)) { dec, info, _ ->
            val m = maxOf(info.size.width, info.size.height)
            if (m > lim) { val k = lim.toFloat() / m; dec.setTargetSize(maxOf(1, (info.size.width * k).toInt()), maxOf(1, (info.size.height * k).toInt())) }
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return if (d is AnimatedImageDrawable) { d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; d.callback = nocb; Frm(null, d) }
        else Frm((d as BitmapDrawable).bitmap, null)
    }

    // ---- drawing ----
    fun draw(cv: Canvas, W: Float, H: Float, now: Long) {
        val lay = Prefs.int(c, "collage")
        kv = kfNow(now); flt = filter()
        cv.drawColor(if (lay == 0) Color.BLACK else PAL[Prefs.int(c, "cbg", 1).coerceIn(0, PAL.size - 1)])
        if (items.isEmpty()) {
            hp.textSize = 15 * c.resources.displayMetrics.density
            cv.drawText("Add images, GIFs or videos", W / 2, H / 2, hp)
        } else {
            if (lay == 0) single(cv, W, H, now) else collage(cv, W, H, lay)
            vignette(cv, W, H)
        }
        TextFx.draw(cv, c, W, H, now)
    }

    private fun kfNow(now: Long): FloatArray {
        val l = kfs
        if (l.isEmpty()) return floatArrayOf(1f, 0f, 0f)
        if (l.size == 1) return floatArrayOf(l[0][1], l[0][2], l[0][3])
        val dur = maxOf(2, Prefs.int(c, "kfdur", 10)) * 1000L
        val p = if (scrub >= 0f) scrub else (now % dur) / dur.toFloat()
        var a = l.last(); var ta = a[0] - 1f; var b = l.first(); var tb = b[0]
        for (i in l.indices) if (l[i][0] <= p) {
            a = l[i]; ta = a[0]
            if (i + 1 < l.size) { b = l[i + 1]; tb = b[0] } else { b = l.first(); tb = b[0] + 1f }
        }
        val f = ((p - ta) / (tb - ta).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
        val e = f * f * (3f - 2f * f)
        return FloatArray(3) { a[it + 1] + (b[it + 1] - a[it + 1]) * e }
    }

    private fun filter(): ColorMatrixColorFilter {
        val m = ColorMatrix()
        when (Prefs.int(c, "effect")) { 1 -> m.setSaturation(0f); 2 -> m.set(SEPIA); 3 -> m.set(INVERT); 4 -> m.set(WARM); 5 -> m.set(COOL) }
        val e = Prefs.int(c, "enhance") / 100f
        if (e > 0) {
            m.postConcat(ColorMatrix().apply { setSaturation(1f + .4f * e) })
            val k = 1f + .25f * e; val o = (1f - k) * 127.5f
            m.postConcat(ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)))
        }
        cmArr = m.array.copyOf()
        return ColorMatrixColorFilter(m)
    }

    private fun vignette(cv: Canvas, W: Float, H: Float) {
        val e = Prefs.int(c, "enhance"); if (e <= 0) return
        vp.shader = RadialGradient(W / 2, H / 2, maxOf(W, H) * .75f, intArrayOf(0, 0, Color.argb(e * 2, 0, 0, 0)), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, W, H, vp)
    }

    private fun drawIn(cv: Canvas, f: Frm, area: RectF, a: Int, z: Float, ox: Float, oy: Float) {
        val sx = area.width() / f.w; val sy = area.height() / f.h
        val (kx, ky) = when (Prefs.int(c, "fit")) { 0 -> maxOf(sx, sy).let { it to it }; 1 -> minOf(sx, sy).let { it to it }; else -> sx to sy }
        val dw = f.w * kx * z; val dh = f.h * ky * z
        val cx = area.centerX() + ox; val cy = area.centerY() + oy
        val r = RectF(cx - dw / 2, cy - dh / 2, cx + dw / 2, cy + dh / 2)
        if (f.bmp != null) { paint.alpha = a; paint.colorFilter = flt; cv.drawBitmap(f.bmp, null, r, paint) }
        else f.gif?.let { it.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()); it.alpha = a; it.colorFilter = flt; it.draw(cv) }
    }

    private fun single(cv: Canvas, W: Float, H: Float, now: Long) {
        val u = curUri ?: return
        val f = frm(u); val pf = prevUri?.let { frm(it) }
        val tr = Prefs.int(c, "trans")
        val raw = if (prevUri != null && tr > 0) ((now - switchAt) / dur().toFloat()).coerceIn(0f, 1f) else 1f
        val t = raw * raw * (3 - 2 * raw)
        val area = RectF(0f, 0f, W, H)
        val z = Prefs.int(c, "zoom", 100) / 100f * kv[0]
        fun d(fr: Frm, a: Int = 255) = drawIn(cv, fr, area, a, z, kv[1] * W, kv[2] * H)
        if (t >= 1f || pf == null || f == null) { (f ?: pf)?.let { d(it) }; return }
        when (tr) {
            1 -> { d(pf); d(f, (t * 255).toInt()) }
            2, 3 -> { val s = if (tr == 2) 1f else -1f
                cv.save(); cv.translate(-s * t * W, 0f); d(pf); cv.restore()
                cv.save(); cv.translate(s * (1 - t) * W, 0f); d(f); cv.restore() }
            4, 5 -> { val s = if (tr == 4) 1f else -1f
                cv.save(); cv.translate(0f, -s * t * H); d(pf); cv.restore()
                cv.save(); cv.translate(0f, s * (1 - t) * H); d(f); cv.restore() }
            6 -> { d(pf); cv.save(); val s = .3f + .7f * t; cv.scale(s, s, W / 2, H / 2); d(f, (t * 255).toInt()); cv.restore() }
            7 -> { d(f); cv.save(); val s = 1f + .6f * t; cv.scale(s, s, W / 2, H / 2); d(pf, ((1 - t) * 255).toInt()); cv.restore() }
            8 -> { d(pf); cv.save(); cv.rotate(-90f * (1 - t), W / 2, H / 2); d(f, (t * 255).toInt()); cv.restore() }
            9 -> { cv.save(); if (t < .5f) { cv.scale(1 - 2 * t, 1f, W / 2, H / 2); d(pf) } else { cv.scale(2 * t - 1, 1f, W / 2, H / 2); d(f) }; cv.restore() }
            10 -> { d(pf); cv.save(); cv.clipRect(0f, 0f, t * W, H); d(f); cv.restore() }
            11 -> { d(pf); cv.save(); path.reset(); path.addCircle(W / 2, H / 2, t * hypot(W, H) / 2, Path.Direction.CW); cv.clipPath(path); d(f); cv.restore() }
            12 -> { d(pf); cv.save(); path.reset(); val sh = H / 8
                for (i in 0 until 8) path.addRect(0f, i * sh, W, i * sh + sh * t, Path.Direction.CW)
                cv.clipPath(path); d(f); cv.restore() }
            else -> d(f)
        }
    }

    private fun collage(cv: Canvas, W: Float, H: Float, lay: Int) {
        val cells = cellsOf(lay)
        val dn = c.resources.displayMetrics.density
        val gap = Prefs.int(c, "cgap", 8) * dn; val rad = Prefs.int(c, "crad") / 100f; val bw = Prefs.int(c, "cbw") * dn
        val n = items.size; val off = ((lastIdx.coerceAtLeast(0)) % n)
        bp.strokeWidth = bw; bp.color = PAL[Prefs.int(c, "cbc").coerceIn(0, PAL.size - 1)]
        cells.forEachIndexed { i, ce ->
            val rc = RectF(ce[0] * W + gap / 2, ce[1] * H + gap / 2, (ce[0] + ce[2]) * W - gap / 2, (ce[1] + ce[3]) * H - gap / 2)
            if (rc.width() < 4f || rc.height() < 4f) return@forEachIndexed
            val rr = rad * minOf(rc.width(), rc.height()) / 2
            cv.save()
            if (ce[4] != 0f) cv.rotate(ce[4], rc.centerX(), rc.centerY())
            path.reset(); path.addRoundRect(rc, rr, rr, Path.Direction.CW)
            cv.save(); cv.clipPath(path)
            frm(items[(off + i) % n])?.let { drawIn(cv, it, rc, 255, 1f, 0f, 0f) }
            cv.restore()
            if (bw > 0f) cv.drawRoundRect(rc, rr, rr, bp)
            cv.restore()
        }
        if (showSel && lay == Collages.FREE) {
            val ce = cells[Prefs.int(c, "fsel").coerceIn(0, cells.size - 1)]
            bp.strokeWidth = 3 * dn; bp.color = 0xFFFFD166.toInt()
            cv.save(); if (ce[4] != 0f) cv.rotate(ce[4], (ce[0] + ce[2] / 2) * W, (ce[1] + ce[3] / 2) * H)
            cv.drawRect(ce[0] * W, ce[1] * H, (ce[0] + ce[2]) * W, (ce[1] + ce[3]) * H, bp); cv.restore()
        }
    }
}
