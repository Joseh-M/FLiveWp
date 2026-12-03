package com.flivewp

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

class WallpaperSvc : WallpaperService() {
    override fun onCreateEngine(): Engine = E()

    inner class E : Engine() {
        private val c: Context get() = this@WallpaperSvc
        private val hd = Handler(Looper.getMainLooper())
        private lateinit var r: Renderer
        private var vis = false
        private var music: ExoPlayer? = null
        private val tick = Runnable { step() }
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == "audio") setupMusic() }

        override fun onCreate(sh: SurfaceHolder) {
            super.onCreate(sh)
            r = Renderer(c)
            Prefs.sp(c).registerOnSharedPreferenceChangeListener(listener)
            setupMusic()
        }

        override fun onVisibilityChanged(v: Boolean) {
            vis = v
            r.setActive(v); music?.playWhenReady = v
            if (v) step() else hd.removeCallbacks(tick)
        }

        override fun onSurfaceChanged(sh: SurfaceHolder, f: Int, w: Int, h: Int) { if (vis) step() }
        override fun onSurfaceDestroyed(sh: SurfaceHolder) { hd.removeCallbacks(tick) }
        override fun onDestroy() {
            hd.removeCallbacks(tick); music?.release(); r.release()
            Prefs.sp(c).unregisterOnSharedPreferenceChangeListener(listener)
        }

        /** One frame. Never lets an exception kill the loop. */
        private fun step() {
            hd.removeCallbacks(tick)
            if (!vis) return
            var delay = 1000L
            try {
                val now = SystemClock.uptimeMillis()
                r.tick(now)
                val cv = try { surfaceHolder.lockCanvas() } catch (e: Exception) { null }
                if (cv != null) try { r.draw(cv, cv.width.toFloat(), cv.height.toFloat(), now) } catch (e: Throwable) {} finally {
                    try { surfaceHolder.unlockCanvasAndPost(cv) } catch (e: Exception) {}
                }
                if (r.animating()) delay = 33L
            } catch (e: Throwable) {}
            hd.postDelayed(tick, delay)
        }

        private fun setupMusic() {
            music?.release(); music = null
            val u = Prefs.str(c, "audio")
            if (u.isNotBlank()) music = ExoPlayer.Builder(c).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.parse(u))); repeatMode = Player.REPEAT_MODE_ALL
                prepare(); playWhenReady = vis
            }
        }
    }
}
