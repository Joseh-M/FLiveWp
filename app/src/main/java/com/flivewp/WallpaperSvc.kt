package com.flivewp

import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.sin
import java.util.concurrent.Executors

private val SEPIA = floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
private val INVERT = floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)
private val WARM = floatArrayOf(1.1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, .85f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

class Frm(val bmp: Bitmap?, val gif: AnimatedImageDrawable?, val video: Boolean = false) {
    val w get() = bmp?.width ?: gif?.intrinsicWidth ?: 1
    val h get() = bmp?.height ?: gif?.intrinsicHeight ?: 1
}

class WallpaperSvc : WallpaperService() {
    override fun onCreateEngine(): Engine = E()

    inner class E : Engine(), SharedPreferences.OnSharedPreferenceChangeListener {
        private val c: Context get() = this@WallpaperSvc
        private val hd = Handler(Looper.getMainLooper())
        private val io = Executors.newSingleThreadExecutor()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val vp = Paint()
        private var items = emptyList<Uri>()
        private var idx = -1
        private var pending = -1
        private var cur: Frm? = null
        private var prev: Frm? = null
        private var switchAt = 0L
        private var vis = false
        private var video: ExoPlayer? = null
        private var music: ExoPlayer? = null
        private val tick = Runnable { step() }
        private var kfs = emptyList<FloatArray>()
        private var kv = floatArrayOf(1f, 0f, 0f)

        private fun parseKf() {
            kfs = Prefs.list(c, "kf").mapNotNull { l ->
                try { l.split(",").map { it.toFloat() }.takeIf { it.size == 4 } } catch (e: Exception) { null }
            }.sortedBy { it[0] }.map { it.toFloatArray() }
        }

        /** Keyframes: [t(0..1), zoom, panX, panY]; smooth interpolation, looping over the chosen duration. */
        private fun kfNow(): FloatArray {
            val l = kfs
            if (l.isEmpty()) return floatArrayOf(1f, 0f, 0f)
            if (l.size == 1) return floatArrayOf(l[0][1], l[0][2], l[0][3])
            val dur = maxOf(2, Prefs.int(c, "kfdur", 10)) * 1000f
            val p = (SystemClock.uptimeMillis() % dur.toLong()) / dur
            var a = l.last(); var ta = a[0] - 1f; var b = l.first(); var tb = b[0]
            for (i in l.indices) if (l[i][0] <= p) {
                a = l[i]; ta = a[0]
                if (i + 1 < l.size) { b = l[i + 1]; tb = b[0] } else { b = l.first(); tb = b[0] + 1f }
            }
            val f = ((p - ta) / (tb - ta).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
            val e = f * f * (3f - 2f * f)
            return FloatArray(3) { a[it + 1] + (b[it + 1] - a[it + 1]) * e }
        }

        override fun onCreate(sh: SurfaceHolder) {
            super.onCreate(sh)
            Prefs.sp(c).registerOnSharedPreferenceChangeListener(this)
            parseKf(); scan(); setupMusic()
        }

        override fun onSharedPreferenceChanged(sp: SharedPreferences?, key: String?) {
            when (key) {
                "files", "folders" -> scan()
                "audio" -> setupMusic()
                "kf" -> parseKf()
                "fit", "vsound" -> { val u = items.getOrNull(idx); if (cur?.video == true && u != null) playVideo(u) }
            }
        }

        private fun scan() = io.execute {
            val l = Prefs.media(c)
            hd.post { items = l; idx = -1; pending = -1 }
        }

        override fun onVisibilityChanged(v: Boolean) {
            vis = v
            video?.playWhenReady = v
            music?.playWhenReady = v
            if (v) { cur?.gif?.start(); step() } else { hd.removeCallbacks(tick); cur?.gif?.stop() }
        }

        override fun onSurfaceChanged(sh: SurfaceHolder, f: Int, w: Int, h: Int) { if (vis) step() }
        override fun onSurfaceDestroyed(sh: SurfaceHolder) { hd.removeCallbacks(tick); video?.clearVideoSurface() }
        override fun onDestroy() {
            hd.removeCallbacks(tick); stopVideo(); music?.release(); io.shutdown()
            Prefs.sp(c).unregisterOnSharedPreferenceChangeListener(this)
        }

        // ---- scheduling: interval rotation or time-of-day slots ----
        private fun target(n: Int): Int {
            if (Prefs.int(c, "sched") == 1) {
                val cal = Calendar.getInstance()
                return (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)) * n / 1440
            }
            val m = maxOf(1, Prefs.int(c, "interval", 15))
            return ((System.currentTimeMillis() / 60000 / m) % n).toInt()
        }

        private fun step() {
            hd.removeCallbacks(tick)
            if (!vis) return
            if (items.isNotEmpty()) {
                val want = target(items.size)
                if (want != idx && want != pending) load(want)
            }
            var delay = 1000L
            val f = cur
            if (f != null && !f.video) {
                draw()
                val animText = Prefs.str(c, "text").isNotBlank() && Prefs.int(c, "tanim") > 0
                if (f.gif != null || prev != null || animText || kfs.size > 1) delay = 33L
            }
            hd.postDelayed(tick, delay)
        }

        private fun load(i: Int) {
            pending = i
            val u = items[i]
            val type = c.contentResolver.getType(u) ?: ""
            if (type.startsWith("video/")) { apply(i, Frm(null, null, true)); playVideo(u); return }
            io.execute {
                val f = try { decode(u) } catch (e: Exception) { null }
                hd.post { if (pending == i) apply(i, f) }
            }
        }

        private fun decode(u: Uri): Frm {
            val src = ImageDecoder.createSource(c.contentResolver, u)
            val d = ImageDecoder.decodeDrawable(src) { dec, info, _ ->
                val s = maxOf(info.size.width, info.size.height) / 2400
                if (s > 1) dec.setTargetSampleSize(s)
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            return if (d is AnimatedImageDrawable) { d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; Frm(null, d) }
            else Frm((d as BitmapDrawable).bitmap, null)
        }

        private fun apply(i: Int, f: Frm?) {
            pending = -1; idx = i
            if (f == null) return
            if (!f.video) stopVideo()
            prev = if (cur?.video == true || f.video) null else cur
            cur?.gif?.stop()
            cur = f
            f.gif?.start()
            switchAt = SystemClock.uptimeMillis()
        }

        // ---- video + audio ----
        private fun playVideo(u: Uri) {
            stopVideo()
            video = ExoPlayer.Builder(c).build().apply {
                setVideoSurfaceHolder(surfaceHolder)
                videoScalingMode = if (Prefs.int(c, "fit") == 0) C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                else C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                volume = if (Prefs.int(c, "vsound") == 1) 1f else 0f
                repeatMode = Player.REPEAT_MODE_ONE
                setMediaItem(MediaItem.fromUri(u)); prepare(); playWhenReady = vis
            }
        }
        private fun stopVideo() { video?.release(); video = null }

        private fun setupMusic() {
            music?.release(); music = null
            val u = Prefs.str(c, "audio")
            if (u.isNotBlank()) music = ExoPlayer.Builder(c).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(u))); repeatMode = Player.REPEAT_MODE_ALL
                prepare(); playWhenReady = vis
            }
        }

        // ---- drawing ----
        private fun draw() {
            val cv = try { surfaceHolder.lockCanvas() } catch (e: Exception) { null } ?: return
            try { frame(cv) } finally { surfaceHolder.unlockCanvasAndPost(cv) }
        }

        private fun frame(cv: Canvas) {
            val w = cv.width.toFloat(); val h = cv.height.toFloat()
            cv.drawColor(Color.BLACK)
            val cu = cur ?: return
            kv = kfNow()
            val tr = Prefs.int(c, "trans")
            val t = if (tr > 0 && prev != null) ((SystemClock.uptimeMillis() - switchAt) / 900f).coerceIn(0f, 1f) else 1f
            if (t >= 1f) prev = null
            if (t < 1f && tr == 2) { // slide
                prev?.let { cv.save(); cv.translate(-t * w, 0f); drawF(cv, it, w, h, 255); cv.restore() }
                cv.save(); cv.translate((1 - t) * w, 0f); drawF(cv, cu, w, h, 255); cv.restore()
            } else { // none / fade
                prev?.let { drawF(cv, it, w, h, 255) }
                drawF(cv, cu, w, h, (t * 255).toInt())
            }
            overlay(cv, w, h); text(cv, w, h)
        }

        private fun drawF(cv: Canvas, f: Frm, W: Float, H: Float, a: Int) {
            val z = Prefs.int(c, "zoom", 100) / 100f * kv[0]
            val ox = kv[1] * W; val oy = kv[2] * H
            val sx = W / f.w; val sy = H / f.h
            val (kx, ky) = when (Prefs.int(c, "fit")) { 0 -> maxOf(sx, sy).let { it to it }; 1 -> minOf(sx, sy).let { it to it }; else -> sx to sy }
            val dw = f.w * kx * z; val dh = f.h * ky * z
            val r = RectF((W - dw) / 2 + ox, (H - dh) / 2 + oy, (W + dw) / 2 + ox, (H + dh) / 2 + oy)
            val cf = filter()
            if (f.bmp != null) { paint.alpha = a; paint.colorFilter = cf; cv.drawBitmap(f.bmp, null, r, paint) }
            else f.gif?.let {
                it.setBounds(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                it.alpha = a; it.colorFilter = cf; it.draw(cv)
            }
        }

        private fun filter(): ColorMatrixColorFilter {
            val m = ColorMatrix()
            when (Prefs.int(c, "effect")) { 1 -> m.setSaturation(0f); 2 -> m.set(SEPIA); 3 -> m.set(INVERT); 4 -> m.set(WARM) }
            val e = Prefs.int(c, "enhance") / 100f
            if (e > 0) { // quality boost: more saturation + contrast
                m.postConcat(ColorMatrix().apply { setSaturation(1f + .4f * e) })
                val k = 1f + .25f * e; val o = (1f - k) * 127.5f
                m.postConcat(ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)))
            }
            return ColorMatrixColorFilter(m)
        }

        private fun overlay(cv: Canvas, W: Float, H: Float) { // vignette overlay scales with Enhance
            val e = Prefs.int(c, "enhance"); if (e <= 0) return
            vp.shader = RadialGradient(W / 2, H / 2, maxOf(W, H) * .75f,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(e * 2, 0, 0, 0)), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, W, H, vp)
        }

        private fun text(cv: Canvas, W: Float, H: Float) {
            val s = Prefs.str(c, "text"); if (s.isBlank()) return
            val t = SystemClock.uptimeMillis()
            val anim = Prefs.int(c, "tanim")
            tp.textSize = Prefs.int(c, "tsize", 48) * c.resources.displayMetrics.density
            tp.clearShadowLayer(); tp.style = Paint.Style.FILL; tp.textAlign = Paint.Align.CENTER
            var x = W / 2; var y = H * .8f; var shown = s; var a = 255
            var fill = Color.WHITE
            val tw = tp.measureText(s)
            when (anim) {
                1 -> a = (155 + 100 * sin(t / 500.0)).toInt()                       // pulse
                2 -> { tp.textAlign = Paint.Align.LEFT; x = W - (t * 0.15f) % (W + tw) } // scroll
                3 -> y -= abs(sin(t / 400.0)).toFloat() * H * .04f                   // bounce
                4 -> { tp.textAlign = Paint.Align.LEFT; x = (W - tw) / 2             // typewriter
                       shown = s.take(((t / 150) % (s.length + 8)).toInt().coerceAtMost(s.length)) }
                5 -> fill = Color.HSVToColor(floatArrayOf((t / 10f) % 360f, .8f, 1f)) // rainbow
            }
            when (Prefs.int(c, "teffect")) {
                1 -> tp.setShadowLayer(10f, 5f, 5f, Color.BLACK)
                2 -> tp.setShadowLayer(30f, 0f, 0f, Color.CYAN)
                3 -> { tp.style = Paint.Style.STROKE; tp.strokeWidth = 6f; tp.color = Color.BLACK; tp.alpha = a; cv.drawText(shown, x, y, tp); tp.style = Paint.Style.FILL }
            }
            tp.color = fill; tp.alpha = a
            cv.drawText(shown, x, y, tp)
        }
    }
}
