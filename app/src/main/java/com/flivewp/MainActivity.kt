package com.flivewp

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private lateinit var r: Renderer
    private lateinit var count: TextView
    private lateinit var kfv: KfView
    private var freeHost: LinearLayout? = null
    private var pt = 0; private var pz = 100; private var pxv = 0; private var pyv = 0

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun col(id: Int) = resources.getColor(id, theme)
    private fun rounded(color: Int, rad: Int) = GradientDrawable().apply { setColor(color); cornerRadius = rad * d }
    private fun keep(u: android.net.Uri) = try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l -> l.forEach { keep(it); Prefs.add(this, "files", it) }; refresh() }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) { keep(u); Prefs.add(this, "folders", u); refresh() } }
    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) { keep(u); Prefs.put(this, "audio", u.toString()); Toast.makeText(this, "Audio set", Toast.LENGTH_SHORT).show() } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        r = Renderer(this); r.showSel = true
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(col(R.color.bg)) }
        root.setOnApplyWindowInsetsListener { v, i -> v.setPadding(0, i.systemWindowInsetTop, 0, i.systemWindowInsetBottom); i }
        setContentView(root)

        // live preview
        val dm = resources.displayMetrics
        val ph = (dm.heightPixels * .36f).toInt(); val pw = (ph * dm.widthPixels / dm.heightPixels.toFloat()).toInt()
        val pv = PreviewView(this, r).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, 18 * d) } }
            onSelect = { freeHost?.let { if (it.isAttachedToWindow && it.childCount > 0) rebuild() } }
        }
        val top = FrameLayout(this).apply { setPadding(0, dp(8), 0, dp(8)) }
        top.addView(pv, FrameLayout.LayoutParams(pw, ph, Gravity.CENTER_HORIZONTAL))
        top.addView(chip("Next ▶", true).apply { setOnClickListener { r.skip++ } },
            FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(16), dp(16)) })
        root.addView(top)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), dp(8)) }
        root.addView(ScrollView(this).apply { addView(body); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, 0, 1f))
        val set = chip("Set as wallpaper", true).apply {
            textSize = 16f; gravity = Gravity.CENTER; setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener {
                startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this@MainActivity, WallpaperSvc::class.java)))
            }
        }
        root.addView(set, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(6), dp(12), dp(10)) })

        body.addView(section("Media & timing", true) {
            count = TextView(context).apply { setTextColor(col(R.color.sub)); textSize = 13f; setPadding(0, 0, 0, dp(8)) }; addView(count)
            actions(act("＋ Files") { pickFiles.launch(arrayOf("image/*", "video/*")) }, act("＋ Folder") { pickFolder.launch(null) },
                act("Clear") { Prefs.put(context, "files", ""); Prefs.put(context, "folders", ""); refresh() })
            tools(
                tool("Switch every") { p -> p.input("Number (minimum 1)", "ival", true, "15"); p.choice("iunit", listOf("Seconds", "Minutes", "Hours", "Days", "Weeks"), 1) },
                tool("Mode") { p -> p.choice("sched", listOf("Every interval", "Time of day")) },
                tool("Order") { p -> p.choice("shuf", listOf("In order", "Shuffled")) })
        })
        body.addView(section("Display") {
            tools(
                tool("Resize") { p -> p.choice("fit", listOf("Fill", "Fit", "Stretch")); p.seek("Zoom", "zoom", 100, 300, 100, "%") },
                tool("Effect") { p -> p.choice("effect", Renderer.EFFECTS) },
                tool("Enhance") { p -> p.seek("Enhance overlay (contrast, colour, vignette)", "enhance", 0, 100, 0, "%") })
        })
        body.addView(section("Transitions") {
            tools(tool("Style") { p -> p.choice("trans", Renderer.TRANS, 0) }, tool("Duration") { p -> p.seek("Duration", "tdur", 100, 5000, 800, " ms") })
        })
        body.addView(section("Collage") {
            tools(
                tool("Layout") { p -> p.choice("collage", listOf("Off") + Collages.names + "Freeform") },
                tool("Spacing") { p -> p.seek("Gap", "cgap", 0, 60, 8, " dp") },
                tool("Corners") { p -> p.seek("Roundness (100 = circle)", "crad", 0, 100, 0, "%") },
                tool("Border") { p -> p.seek("Width", "cbw", 0, 20, 0, " dp"); p.colors("cbc", 0) },
                tool("Background") { p -> p.colors("cbg", 1) },
                tool("Freeform") { p -> freePanel(p) })
        })
        body.addView(section("Text") {
            tools(
                tool("Text") { p -> p.input("Text — separate several with |", "text"); p.seek("Seconds per text", "ttime", 1, 60, 4, " s") },
                tool("Font") { p -> p.choice("tfont", TextFx.FONTS) },
                tool("Style") { p -> p.choice("tfx", TextFx.FX) },
                tool("Animation") { p -> p.choice("tanim", TextFx.ANIM); p.seek("Speed", "tspeed", 20, 300, 100, "%") },
                tool("Size") { p -> p.seek("Size", "tsize", 12, 160, 48) },
                tool("Colour") { p -> p.colors("tcol", 0) },
                tool("Position") { p -> p.seek("Horizontal", "tx", 0, 100, 50, "%"); p.seek("Vertical", "ty", 0, 100, 80, "%") })
        })
        body.addView(section("Keyframes") {
            kfv = KfView(context).apply { load() }
            addView(kfv, LinearLayout.LayoutParams(-1, dp(84)))
            actions(act("＋ Add") { kfv.list.add(floatArrayOf(pt / 100f, pz / 100f, pxv / 100f, pyv / 100f)); kfv.list.sortBy { it[0] }; kfv.save(); kfv.invalidate() },
                act("Undo") { if (kfv.list.isNotEmpty()) { kfv.list.removeAt(kfv.list.size - 1); kfv.save(); kfv.invalidate() } },
                act("Clear") { kfv.list.clear(); kfv.save(); kfv.invalidate() }, act("▶ Live") { r.scrub = -1f })
            tools(
                tool("Pose") { p ->
                    p.slider("Time in loop", 0, 100, pt, "%") { pt = it }; p.slider("Zoom", 100, 300, pz, "%") { pz = it }
                    p.slider("Pan X", -50, 50, pxv, "%") { pxv = it }; p.slider("Pan Y", -50, 50, pyv, "%") { pyv = it } },
                tool("Loop") { p -> p.seek("Loop length", "kfdur", 2, 120, 10, " s") },
                tool("Scrub") { p -> p.slider("Scrub preview", 0, 100, 0, "%") { r.scrub = it / 100f } })
        })
        body.addView(section("Audio") {
            actions(act("Pick audio") { pickAudio.launch(arrayOf("audio/*")) }, act("Remove audio") { Prefs.put(context, "audio", "") })
            tools(tool("Video sound") { p -> p.choice("vsound", listOf("Muted", "Sound on")) })
        })
        refresh()
    }

    override fun onDestroy() { r.release(); super.onDestroy() }

    private fun refresh() { count.text = "${Prefs.list(this, "files").size} files · ${Prefs.list(this, "folders").size} folders" }

    // ---- freeform collage controls ----
    private fun freeList() = Collages.cellsFor(Prefs.str(this, "ff")).map { it.copyOf() }.toMutableList()
    private fun saveFree(l: List<FloatArray>) = Prefs.put(this, "ff", Collages.ser(l))
    private fun rebuild() { freeHost?.let { it.removeAllViews(); freePanel(it) } }
    private fun freePanel(p: LinearLayout) {
        freeHost = p
        val l = freeList(); val s = Prefs.int(this, "fsel").coerceIn(0, l.size - 1); val cl = l[s]
        p.addView(TextView(this).apply { text = "Choose layout 'Freeform', then drag cells in the preview. Selected: ${s + 1}/${l.size}"; setTextColor(col(R.color.sub)); textSize = 12f })
        p.actions(act("＋ Cell") { l.add(floatArrayOf(.3f, .3f, .4f, .3f, 0f)); saveFree(l); Prefs.put(this, "fsel", l.size - 1); rebuild() },
            act("－ Remove") { if (l.size > 1) { l.removeAt(s); saveFree(l); Prefs.put(this, "fsel", 0); rebuild() } })
        p.slider("Width", 10, 100, (cl[2] * 100).toInt(), "%") { cl[2] = it / 100f; saveFree(l) }
        p.slider("Height", 10, 100, (cl[3] * 100).toInt(), "%") { cl[3] = it / 100f; saveFree(l) }
        p.slider("Rotation", -45, 45, cl[4].toInt(), "°") { cl[4] = it.toFloat(); saveFree(l) }
    }

    // ---- UI building blocks ----
    private fun style(v: TextView, on: Boolean) { v.background = rounded(if (on) col(R.color.accent) else col(R.color.chip), 16); v.setTextColor(if (on) Color.WHITE else col(R.color.text)) }
    private fun chip(t: String, on: Boolean) = TextView(this).apply { text = t; textSize = 13f; setPadding(dp(12), dp(7), dp(12), dp(7)); style(this, on) }
    private fun tool(n: String, f: (LinearLayout) -> Unit) = n to f
    private fun act(n: String, f: () -> Unit) = n to f

    private fun section(title: String, open: Boolean = false, build: LinearLayout.() -> Unit): View {
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rounded(col(R.color.card), 18); setPadding(dp(16), dp(14), dp(16), dp(14)) }
        val head = TextView(this).apply { text = "$title   ${if (open) "▾" else "▸"}"; textSize = 16f; setTypeface(typeface, Typeface.BOLD); setTextColor(col(R.color.text)) }
        val bodyV = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = if (open) View.VISIBLE else View.GONE; setPadding(0, dp(10), 0, 0); build() }
        head.setOnClickListener { val o = bodyV.visibility == View.GONE; bodyV.visibility = if (o) View.VISIBLE else View.GONE; head.text = "$title   ${if (o) "▾" else "▸"}" }
        card.addView(head); card.addView(bodyV)
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
        return card
    }

    private fun LinearLayout.tools(vararg t: Pair<String, (LinearLayout) -> Unit>) {
        val flow = Flow(context, dp(8)); val chips = ArrayList<TextView>()
        val panel = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }
        for ((name, f) in t) {
            val ch = chip(name, false); chips += ch
            ch.setOnClickListener {
                val was = ch.isSelected
                chips.forEach { it.isSelected = false; style(it, false) }
                panel.removeAllViews()
                if (!was) { ch.isSelected = true; style(ch, true); f(panel) }
            }
            flow.addView(ch)
        }
        addView(flow); addView(panel)
    }

    private fun LinearLayout.actions(vararg t: Pair<String, () -> Unit>) {
        val flow = Flow(context, dp(8))
        for ((n, f) in t) flow.addView(chip(n, true).apply { setOnClickListener { f() } })
        addView(flow); addView(View(context), LinearLayout.LayoutParams(1, dp(8)))
    }

    private fun LinearLayout.choice(key: String, names: List<String>, def: Int = 0) {
        val flow = Flow(context, dp(8)); val chips = ArrayList<TextView>()
        names.forEachIndexed { i, n ->
            val ch = chip(n, i == Prefs.int(context, key, def)); chips += ch
            ch.setOnClickListener { Prefs.put(context, key, i); chips.forEachIndexed { j, v -> style(v, j == i) } }
            flow.addView(ch)
        }
        addView(flow)
    }

    private fun LinearLayout.slider(label: String, min: Int, max: Int, cur: Int, unit: String = "", set: (Int) -> Unit) {
        val tv = TextView(context).apply { text = "$label: $cur$unit"; setTextColor(col(R.color.sub)); textSize = 12f; setPadding(0, dp(8), 0, 0) }
        val sb = SeekBar(context).apply {
            this.max = max - min; progress = cur - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { tv.text = "$label: ${p + min}$unit"; if (u) set(p + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        addView(tv); addView(sb)
    }

    private fun LinearLayout.seek(label: String, key: String, min: Int, max: Int, def: Int, unit: String = "") =
        slider(label, min, max, Prefs.int(context, key, def), unit) { Prefs.put(context, key, it) }

    private fun LinearLayout.colors(key: String, def: Int) {
        val flow = Flow(context, dp(10)); val views = ArrayList<View>()
        fun paintAll() = views.forEachIndexed { j, w ->
            val sel = j == Prefs.int(context, key, def)
            w.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PAL[j]); setStroke(dp(if (sel) 3 else 1), col(if (sel) R.color.accent else R.color.sub)) }
        }
        PAL.indices.forEach { i ->
            val v = View(context).apply { layoutParams = ViewGroup.LayoutParams(dp(30), dp(30)); setOnClickListener { Prefs.put(context, key, i); paintAll() } }
            views += v; flow.addView(v)
        }
        paintAll(); addView(flow)
    }

    private fun LinearLayout.input(hint: String, key: String, number: Boolean = false, def: String = "") {
        addView(EditText(context).apply {
            this.hint = hint; textSize = 15f; setTextColor(col(R.color.text)); setHintTextColor(col(R.color.sub))
            if (number) { inputType = InputType.TYPE_CLASS_NUMBER; setText(Prefs.int(context, key, def.toIntOrNull() ?: 0).toString()) } else setText(Prefs.str(context, key))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { if (number) s.toString().toIntOrNull()?.let { Prefs.put(context, key, it) } else Prefs.put(context, key, s.toString()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        })
    }
}

/** Wrapping row of chips. */
class Flow(ctx: Context, private val gap: Int) : ViewGroup(ctx) {
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws); var x = 0; var y = 0; var rh = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i); measureChild(v, MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + v.measuredWidth > w) { x = 0; y += rh + gap; rh = 0 }
            x += v.measuredWidth + gap; rh = maxOf(rh, v.measuredHeight)
        }
        setMeasuredDimension(w, y + rh)
    }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; var x = 0; var y = 0; var rh = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (x > 0 && x + v.measuredWidth > w) { x = 0; y += rh + gap; rh = 0 }
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight); x += v.measuredWidth + gap; rh = maxOf(rh, v.measuredHeight)
        }
    }
}

/** Real-time preview using the same Renderer as the wallpaper. Drag cells here in Freeform mode. */
class PreviewView(ctx: Context, private val r: Renderer) : View(ctx) {
    var onSelect: (() -> Unit)? = null
    private var dragI = -1; private var offX = 0f; private var offY = 0f

    override fun onDraw(cv: Canvas) {
        val now = SystemClock.uptimeMillis()
        r.tick(now); r.draw(cv, width.toFloat(), height.toFloat(), now)
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (Prefs.int(context, "collage") != Collages.FREE) return false
        val x = e.x / width; val y = e.y / height
        val l = Collages.cellsFor(Prefs.str(context, "ff")).map { it.copyOf() }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragI = l.indexOfLast { x >= it[0] && x <= it[0] + it[2] && y >= it[1] && y <= it[1] + it[3] }
                if (dragI >= 0) { offX = x - l[dragI][0]; offY = y - l[dragI][1]; Prefs.put(context, "fsel", dragI); onSelect?.invoke() }
            }
            MotionEvent.ACTION_MOVE -> if (dragI >= 0) { l[dragI][0] = x - offX; l[dragI][1] = y - offY; Prefs.put(context, "ff", Collages.ser(l)) }
            else -> dragI = -1
        }
        return true
    }
}

/** Keyframe timeline: drag a marker to move it in time, hold to delete. */
class KfView(ctx: Context) : View(ctx) {
    var list = ArrayList<FloatArray>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var drag = -1; private var downX = 0f
    private val del = Runnable { if (drag >= 0) { list.removeAt(drag); drag = -1; save(); invalidate() } }
    private val dn = resources.displayMetrics.density

    fun load() { list = ArrayList(Prefs.list(context, "kf").mapNotNull { l -> l.split(",").mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 4 }?.toFloatArray() }); invalidate() }
    fun save() { Prefs.put(context, "kf", list.joinToString("\n") { it.joinToString(",") }) }

    override fun onDraw(cv: Canvas) {
        val pad = 24 * dn; val w = width - 2 * pad; val y = height * .6f
        p.style = Paint.Style.STROKE; p.strokeWidth = 4 * dn; p.strokeCap = Paint.Cap.ROUND; p.color = context.getColor(R.color.chip)
        cv.drawLine(pad, y, pad + w, y, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.textSize = 11 * dn
        if (list.isEmpty()) { p.color = context.getColor(R.color.sub); cv.drawText("Add keyframes · drag to move · hold to delete", width / 2f, y - 12 * dn, p) }
        for (k in list) {
            val x = pad + k[0] * w
            p.color = context.getColor(R.color.accent); cv.drawCircle(x, y, 9 * dn, p)
            p.color = context.getColor(R.color.sub); cv.drawText("${(k[1] * 100).toInt()}%", x, y - 16 * dn, p)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pad = 24 * dn; val w = width - 2 * pad
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x
                drag = list.indices.minByOrNull { abs(pad + list[it][0] * w - e.x) } ?: -1
                if (drag >= 0 && abs(pad + list[drag][0] * w - e.x) > pad) drag = -1
                if (drag >= 0) postDelayed(del, 800)
            }
            MotionEvent.ACTION_MOVE -> if (drag >= 0) {
                if (abs(e.x - downX) > 10 * dn) removeCallbacks(del)
                list[drag][0] = ((e.x - pad) / w).coerceIn(0f, 1f); save(); invalidate()
            }
            else -> { removeCallbacks(del); if (drag >= 0) { list.sortBy { it[0] }; save() }; drag = -1; invalidate() }
        }
        return true
    }
}
