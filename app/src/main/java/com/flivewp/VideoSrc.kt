package com.flivewp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Plays a video with ExoPlayer into an offscreen GL surface and exposes the newest frame as a Bitmap.
 * The wallpaper surface is then only ever drawn with a Canvas, so videos, GIFs and images can be mixed
 * and get the same effects, text, keyframes, transitions and collages.
 */
class VideoSrc(private val c: Context, private val u: Uri) {
    @Volatile var frame: Bitmap? = null
    @Volatile private var st: SurfaceTexture? = null
    private val main = Handler(Looper.getMainLooper())
    private val th = HandlerThread("flivewp-video").apply { start() }
    private val gh = Handler(th.looper)
    private var player: ExoPlayer? = null
    @Volatile private var dead = false
    private var paused = false
    private var vol = 0f
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var cfg: EGLConfig? = null
    private var tex = 0; private var prog = 0; private var aPos = 0; private var aTex = 0; private var uMat = 0
    private var ow = 0; private var oh = 0
    private var buf: ByteBuffer? = null
    private var bmps = arrayOfNulls<Bitmap>(2)
    private var bi = 0
    private val m = FloatArray(16)
    private fun fb(a: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }
    private val pos = fb(floatArrayOf(-1f, 1f, 1f, 1f, -1f, -1f, 1f, -1f)) // flipped so the Bitmap comes out upright
    private val tc = fb(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    fun start() { gh.post { try { initGl(); main.post { startPlayer() } } catch (e: Throwable) {} } }

    fun setVolume(v: Float) { if (v != vol) { vol = v; player?.volume = v } }
    fun pause(p: Boolean) { if (p != paused) { paused = p; player?.playWhenReady = !p } }

    fun release() {
        dead = true; player?.release(); player = null
        gh.post {
            try {
                st?.release()
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                EGL14.eglTerminate(dpy)
            } catch (e: Throwable) {}
            th.quitSafely()
        }
    }

    private fun startPlayer() {
        val s = st ?: return
        if (dead) return
        player = ExoPlayer.Builder(c).build().apply {
            setVideoSurface(Surface(s))
            repeatMode = Player.REPEAT_MODE_ONE
            volume = vol; playWhenReady = !paused
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) { gh.post { try { resize(videoSize.width, videoSize.height) } catch (e: Throwable) {} } }
            })
            setMediaItem(MediaItem.fromUri(u)); prepare()
        }
    }

    // ---- GL (runs on the video thread) ----
    private fun shader(type: Int, src: String): Int { val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s); return s }

    private fun makeSurface(w: Int, h: Int) {
        if (surf != EGL14.EGL_NO_SURFACE) { EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dpy, surf) }
        surf = EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
    }

    private fun initGl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2); EGL14.eglInitialize(dpy, v, 0, v, 1)
        val attr = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
        val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(dpy, attr, 0, cfgs, 0, 1, n, 0); cfg = cfgs[0]
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        makeSurface(16, 16)
        val vs = shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 aPos;attribute vec2 aTex;uniform mat4 uMat;varying vec2 vTex;void main(){gl_Position=aPos;vTex=(uMat*vec4(aTex,0.0,1.0)).xy;}")
        val fs = shader(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 vTex;uniform samplerExternalOES sTex;void main(){gl_FragColor=texture2D(sTex,vTex);}")
        prog = GLES20.glCreateProgram(); GLES20.glAttachShader(prog, vs); GLES20.glAttachShader(prog, fs); GLES20.glLinkProgram(prog)
        aPos = GLES20.glGetAttribLocation(prog, "aPos"); aTex = GLES20.glGetAttribLocation(prog, "aTex"); uMat = GLES20.glGetUniformLocation(prog, "uMat")
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); tex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val s = SurfaceTexture(tex)
        s.setOnFrameAvailableListener({ onFrameGl() }, gh)
        st = s
    }

    private fun resize(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || dead) return
        val k = minOf(1f, 1080f / maxOf(w, h))
        val nw = maxOf(2, (w * k).toInt()); val nh = maxOf(2, (h * k).toInt())
        makeSurface(nw, nh)
        buf = ByteBuffer.allocateDirect(nw * nh * 4).order(ByteOrder.nativeOrder())
        bmps = arrayOf<Bitmap?>(Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888), Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888))
        ow = nw; oh = nh
    }

    private fun onFrameGl() {
        if (dead) return
        try {
            val s = st ?: return
            s.updateTexImage(); s.getTransformMatrix(m)
            val b = buf ?: return
            val bm = bmps[bi] ?: return
            GLES20.glViewport(0, 0, ow, oh)
            GLES20.glUseProgram(prog)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glUniformMatrix4fv(uMat, 1, false, m, 0)
            GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, pos)
            GLES20.glEnableVertexAttribArray(aTex); GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, tc)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            b.rewind(); GLES20.glReadPixels(0, 0, ow, oh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
            b.rewind(); bm.copyPixelsFromBuffer(b)
            frame = bm; bi = bi xor 1
        } catch (e: Throwable) {}
    }
}
