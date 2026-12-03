package com.flivewp

import android.content.Context
import android.content.SharedPreferences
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

class WallpaperSvc : WallpaperService() {
    override fun onCreateEngine(): Engine = E()

    inner class E : Engine() {
        private val c: Context get() = this@WallpaperSvc
        private val hd = Handler(Looper.getMainLooper())
        private lateinit var r: Renderer
        private var vis = false
        private var video: ExoPlayer? = null
        private var music: ExoPlayer? = null
        private var playing: Uri? = null
        private val tick = Runnable { step() }
        private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
            when (k) { "audio" -> setupMusic(); "fit", "vsound" -> { playing = null; if (vis) step() }; else -> {} }
        }

        override fun onCreate(sh: SurfaceHolder) {
            super.onCreate(sh)
            r = Renderer(c)
            Prefs.sp(c).registerOnSharedPreferenceChangeListener(listener)
            setupMusic()
        }

        override fun onVisibilityChanged(v: Boolean) {
            vis = v
            r.setActive(v); video?.playWhenReady = v; music?.playWhenReady = v
            if (v) step() else hd.removeCallbacks(tick)
        }

        override fun onSurfaceChanged(sh: SurfaceHolder, f: Int, w: Int, h: Int) { if (vis) step() }
        override fun onSurfaceDestroyed(sh: SurfaceHolder) { hd.removeCallbacks(tick); video?.clearVideoSurface(); playing = null }
        override fun onDestroy() {
            hd.removeCallbacks(tick); stopVideo(); music?.release(); r.release()
            Prefs.sp(c).unregisterOnSharedPreferenceChangeListener(listener)
        }

        private fun step() {
            hd.removeCallbacks(tick)
            if (!vis) return
            val now = SystemClock.uptimeMillis()
            r.tick(now)
            val vu = r.curVideo
            if (vu != playing) { if (vu == null) stopVideo() else playVideo(vu); playing = vu }
            if (vu == null) {
                val cv = try { surfaceHolder.lockCanvas() } catch (e: Exception) { null }
                if (cv != null) try { r.draw(cv, cv.width.toFloat(), cv.height.toFloat(), now) } finally { surfaceHolder.unlockCanvasAndPost(cv) }
            }
            hd.postDelayed(tick, if (r.animating()) 33L else 1000L)
        }

        private fun playVideo(u: Uri) {
            stopVideo()
            video = ExoPlayer.Builder(c).build().apply {
                setVideoSurfaceHolder(surfaceHolder)
                videoScalingMode = if (Prefs.int(c, "fit") == 0) C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING else C.VIDEO_SCALING_MODE_SCALE_TO_FIT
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
    }
}
