package com.flivewp

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var count: TextView
    private lateinit var kfInfo: TextView

    private fun keep(u: Uri) = try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { l ->
        l.forEach { keep(it); Prefs.add(this, "files", it) }; refresh()
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) { keep(u); Prefs.add(this, "folders", u); refresh() }
    }
    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) { keep(u); Prefs.put(this, "audio", u.toString()); toast("Background audio set") }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 80) }
        setContentView(ScrollView(this).apply { addView(root) })
        root.apply {
            label("FLiveWp — no ads, no tracking")
            count = TextView(context); addView(count)
            btn("Add images / GIFs / videos") { pickFiles.launch(arrayOf("image/*", "video/*")) }
            btn("Add a whole folder") { pickFolder.launch(null) }
            btn("Clear list") { Prefs.put(context, "files", ""); Prefs.put(context, "folders", ""); refresh() }
            spin("Switch files by", "sched", listOf("Every N minutes", "Time of day (list spread over 24h)"))
            seek("Interval (minutes)", "interval", 120, 1, 15)
            spin("Resize", "fit", listOf("Fill (crop)", "Fit", "Stretch (images/GIFs)"))
            seek("Zoom %", "zoom", 200, 100, 100)
            spin("Effect", "effect", listOf("None", "Grayscale", "Sepia", "Invert", "Warm"))
            seek("Enhance overlay (contrast, color, vignette)", "enhance", 100)
            spin("Transition", "trans", listOf("None", "Fade", "Slide"))
            label("Text")
            addView(EditText(context).apply {
                hint = "Text on wallpaper"; setText(Prefs.str(context, "text"))
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(s: Editable?) = Prefs.put(context, "text", s.toString())
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                })
            })
            spin("Text effect", "teffect", listOf("None", "Shadow", "Glow", "Outline"))
            spin("Text animation", "tanim", listOf("None", "Pulse", "Scroll", "Bounce", "Typewriter", "Rainbow"))
            seek("Text size", "tsize", 120, 12, 48)
            label("Keyframes (animate zoom + pan on images/GIFs, loops)")
            seek("Loop duration (seconds)", "kfdur", 60, 2, 10)
            val kt = slider("Keyframe time %", 0, 100, 0)
            val kz = slider("Keyframe zoom %", 100, 300, 100)
            val kx = slider("Keyframe pan X %", -50, 50, 0)
            val ky = slider("Keyframe pan Y %", -50, 50, 0)
            kfInfo = TextView(context); addView(kfInfo)
            btn("Add keyframe") {
                val line = "${kt() / 100f},${kz() / 100f},${kx() / 100f},${ky() / 100f}"
                Prefs.put(context, "kf", (Prefs.list(context, "kf") + line).joinToString("\n")); refresh()
            }
            btn("Clear keyframes") { Prefs.put(context, "kf", ""); refresh() }
            label("Audio")
            addView(CheckBox(context).apply {
                text = "Play video's own sound"; isChecked = Prefs.int(context, "vsound") == 1
                setOnCheckedChangeListener { _, on -> Prefs.put(context, "vsound", if (on) 1 else 0) }
            })
            btn("Pick background audio") { pickAudio.launch(arrayOf("audio/*")) }
            btn("Remove background audio") { Prefs.put(context, "audio", "") }
            btn("Set as wallpaper") {
                startActivity(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(context, WallpaperSvc::class.java)))
            }
        }
        refresh()
    }

    private fun LinearLayout.slider(t: String, minV: Int, maxV: Int, def: Int): () -> Int {
        label(t)
        val s = SeekBar(context).apply { max = maxV - minV; progress = def - minV }
        addView(s)
        return { s.progress + minV }
    }

    private fun refresh() {
        kfInfo.text = "${Prefs.list(this, "kf").size} keyframes (need 2+ to animate)"; count.text = "${Prefs.list(this, "files").size} files, ${Prefs.list(this, "folders").size} folders selected" }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun LinearLayout.label(t: String) = addView(TextView(context).apply { text = t; setPadding(0, 28, 0, 4) })
    private fun LinearLayout.btn(t: String, f: () -> Unit) = addView(Button(context).apply { text = t; setOnClickListener { f() } })

    private fun LinearLayout.spin(t: String, key: String, opts: List<String>) {
        label(t)
        addView(Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, opts)
            setSelection(Prefs.int(context, key))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    if (Prefs.int(context, key) != pos) Prefs.put(context, key, pos)
                }
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
    }

    private fun LinearLayout.seek(t: String, key: String, maxV: Int, minV: Int = 0, def: Int = 0) {
        label(t)
        addView(SeekBar(context).apply {
            max = maxV - minV; progress = Prefs.int(context, key, def) - minV
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) Prefs.put(context, key, p + minV) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }
}
