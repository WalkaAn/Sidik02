package com.example.sidiksuara

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var graph: GraphView
    private lateinit var player: Player

    private lateinit var tvFile: TextView
    private lateinit var tvTime: TextView
    private lateinit var tvInfo: TextView
    private lateinit var tvBand: TextView
    private lateinit var tvTol: TextView
    private lateinit var tvSmooth: TextView
    private lateinit var btnPlay: Button
    private lateinit var btnLoop: Button
    private lateinit var btnCap: Button
    private lateinit var btnAB: Button
    private lateinit var seekPos: SeekBar
    private lateinit var seekQ: SeekBar
    private lateinit var tabUmum: Button
    private lateinit var tabZoom: Button
    private lateinit var tabSpek: Button
    private lateinit var specView: SpecView
    private lateinit var specBox: LinearLayout
    private lateinit var tvRate: TextView
    private lateinit var btnRange: Button
    private lateinit var btnSpecEq: Button
    private var tab = 0
    private var clipA = -1
    private var clipB = -1
    private var specAfterEq = true
    private var specDirty = false
    private var specRun = 0
    private lateinit var zoomBox: LinearLayout

    private var wav: Wav? = null
    private var fileName = ""
    private var fs = 48000f
    private var capStart = -1
    private var capturing = false
    private var rawPat: FloatArray? = null
    private var tol = 2f
    private val smoothSteps = floatArrayOf(1f / 12f, 1f / 6f, 1f / 3f, 1f / 2f, 1f)
    private var smoothIdx = 2
    private var userSeeking = false
    private var capInfo = ""
    private var busy = false

    private val bands = ArrayList<Band>()
    private val live = FloatArray(Spec.FFT_N)
    private val liveP = FloatArray(Spec.FFT_N)
    private val pb = DoubleArray(Spec.FFT_N / 2 + 1)
    private val tmpGrid = FloatArray(Grid.N)

    private val REQ_OPEN = 11

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        player = Player { ui.post { onEnded() } }
        buildUi()
        ui.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        if (player.playing) { player.pause(); btnPlay.text = "▶" }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        player.stop()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ UI
    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun btn(label: String, color: Int = Color.rgb(44, 56, 70), onClick: () -> Unit): Button {
        val bt = Button(this)
        bt.text = label
        bt.setTextColor(Color.WHITE)
        bt.isAllCaps = false
        bt.textSize = 13f
        bt.minHeight = dp(44); bt.minimumHeight = dp(44)
        bt.minWidth = dp(44); bt.minimumWidth = dp(44)
        bt.setPadding(dp(10), 0, dp(10), 0)
        setBtnColor(bt, color)
        bt.setOnClickListener { onClick() }
        return bt
    }

    private fun setBtnColor(bt: Button, color: Int) {
        fun shape(c: Int) = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(c) }
        val lighter = Color.rgb(
            min(255, Color.red(color) + 60), min(255, Color.green(color) + 60), min(255, Color.blue(color) + 60)
        )
        val sl = StateListDrawable()
        sl.addState(intArrayOf(android.R.attr.state_pressed), shape(lighter))
        sl.addState(intArrayOf(), shape(color))
        bt.background = sl
    }

    private fun label(t: String, size: Float = 13f, color: Int = Color.rgb(190, 200, 210)): TextView {
        val tv = TextView(this)
        tv.text = t
        tv.textSize = size
        tv.setTextColor(color)
        return tv
    }

    private fun row(vararg v: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        for (x in v) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            r.addView(x, lp)
        }
        return r
    }

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.rgb(14, 17, 21))
        root.setPadding(dp(10), dp(10), dp(10), dp(10))

        root.addView(label("Sidik Suara", 20f, Color.WHITE).also { it.setTypeface(null, Typeface.BOLD) })
        tvFile = label("Belum ada berkas. Ketuk Buka WAV.", 12f, Color.rgb(140, 152, 164))
        root.addView(tvFile)

        // berkas + Peta
        root.addView(row(
            btn("Buka WAV", Color.rgb(40, 90, 150)) { openWav() },
            btn("Simpan Peta") { savePeta() },
            btn("Muat Peta") { loadPeta() }
        ))

        // transport
        btnPlay = btn("▶", Color.rgb(30, 120, 70)) { togglePlay() }
        btnLoop = btn("Ulang: mati") { toggleLoop() }
        btnAB = btn("EQ: Edit") { toggleAB() }
        root.addView(row(btn("⏮") { seekTo(0) }, btnPlay, btnLoop, btnAB))
        seekPos = SeekBar(this)
        seekPos.max = 1000
        seekPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) wav?.let { player.posFrames = (it.frames.toLong() * p / 1000).toInt() }
            }
            override fun onStartTrackingTouch(s: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar) { userSeeking = false }
        })
        root.addView(seekPos)
        tvTime = label("0:00 / 0:00", 12f)
        root.addView(tvTime)

        // kecepatan putar: nada dan waktu berubah bersamaan (0.5x - 2x)
        tvRate = label("", 12f)
        root.addView(tvRate)
        val seekRate = SeekBar(this)
        seekRate.max = 100
        seekRate.progress = 50
        seekRate.setOnSeekBarChangeListener(simpleSeek { p, _ ->
            player.rate = 0.5f * 4f.pow(p / 100f)
            updateRateLabel()
        })
        root.addView(seekRate)
        btnRange = btn("Putar: semua") { toggleRange() }
        root.addView(row(btn("Kecepatan 1×") { seekRate.progress = 50 }, btnRange))
        updateRateLabel()

        // capture
        btnCap = btn("● Capture mulai", Color.rgb(150, 50, 50)) { toggleCapture() }
        root.addView(row(btnCap, btn("Pasang pita", Color.rgb(120, 90, 30)) { runFit() }))

        // tab grafik
        tabUmum = btn("Umum") { showTab(0) }
        tabZoom = btn("Zoom") { showTab(1) }
        tabSpek = btn("Spektrogram") { showTab(2) }
        root.addView(row(tabUmum, tabZoom, tabSpek))

        graph = GraphView(this)
        graph.bands = bands
        graph.onBandsChanged = { onBandsEdited() }
        graph.onSelectChanged = { updateBandPanel() }
        graph.onWindowChanged = { updateInfo() }
        root.addView(graph, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)))

        specView = SpecView(this)
        specView.onSeekFrac = { frac -> seekClip(frac) }
        root.addView(specView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)))

        tvInfo = label("", 12f, Color.rgb(170, 200, 170))
        root.addView(tvInfo)

        // panel Zoom
        zoomBox = LinearLayout(this)
        zoomBox.orientation = LinearLayout.VERTICAL

        zoomBox.addView(row(
            btn("300–3,5K") { setWin(300f, 3500f) },
            btn("100–1K") { setWin(100f, 1000f) },
            btn("1–10K") { setWin(1000f, 10000f) },
            btn("20–20K") { setWin(20f, 20000f) }
        ))

        tvTol = label("", 12f)
        zoomBox.addView(tvTol)
        val seekTol = SeekBar(this)
        seekTol.max = 11
        seekTol.progress = ((tol - 0.5f) / 0.5f).roundToInt()
        seekTol.setOnSeekBarChangeListener(simpleSeek { p, _ -> tol = 0.5f + 0.5f * p; updateLabels() })
        zoomBox.addView(seekTol)

        tvSmooth = label("", 12f)
        zoomBox.addView(tvSmooth)
        val seekSm = SeekBar(this)
        seekSm.max = smoothSteps.size - 1
        seekSm.progress = smoothIdx
        seekSm.setOnSeekBarChangeListener(simpleSeek { p, fromUser ->
            smoothIdx = p; updateLabels()
            if (fromUser) applySmoothing()
        })
        zoomBox.addView(seekSm)

        tvBand = label("Pita terpilih: -", 13f, Color.WHITE)
        zoomBox.addView(tvBand)
        seekQ = SeekBar(this)
        seekQ.max = 100
        seekQ.setOnSeekBarChangeListener(simpleSeek { p, fromUser ->
            if (fromUser) {
                val i = graph.selIdx
                if (i in bands.indices) {
                    bands[i].q = 0.4f * 40f.pow(p / 100f)
                    onBandsEdited()
                }
            }
        })
        zoomBox.addView(seekQ)
        zoomBox.addView(row(
            btn("−0,5 dB") { nudge(-0.5f) },
            btn("+0,5 dB") { nudge(0.5f) },
            btn("Nolkan") { zeroBand() },
            btn("Reset pita") { resetBand() }
        ))
        zoomBox.addView(row(
            btn("Tambah pita") { addBand() },
            btn("Hapus pita") { deleteBand() },
            btn("Reset semua") { resetAll() }
        ))
        root.addView(zoomBox)

        // panel Spektrogram
        specBox = LinearLayout(this)
        specBox.orientation = LinearLayout.VERTICAL
        specBox.addView(label("Garis sejajar = harmonik (ulir suara). Terang = kuat. Ketuk grafik untuk melompat ke posisi itu.", 12f))
        specBox.addView(row(
            btn("0–2K") { specView.viewMaxHz = 2000f },
            btn("0–4K") { specView.viewMaxHz = 4000f },
            btn("0–8K") { specView.viewMaxHz = 8000f }
        ))
        btnSpecEq = btn("Tampil: setelah EQ") { toggleSpecEq() }
        specBox.addView(row(btnSpecEq))
        specBox.addView(label("Kontras (rentang dB)", 12f))
        val seekCon = SeekBar(this)
        seekCon.max = 14
        seekCon.progress = 8
        seekCon.setOnSeekBarChangeListener(simpleSeek { p, _ -> specView.spanDb = 30f + 5f * p })
        specBox.addView(seekCon)
        specBox.addView(label("Terang (geser batas atas)", 12f))
        val seekBr = SeekBar(this)
        seekBr.max = 60
        seekBr.progress = 30
        seekBr.setOnSeekBarChangeListener(simpleSeek { p, _ -> specView.shiftDb = (p - 30).toFloat() })
        specBox.addView(seekBr)
        root.addView(specBox)

        val sv = ScrollView(this)
        sv.setBackgroundColor(Color.rgb(14, 17, 21))
        sv.addView(root)
        setContentView(sv)
        showTab(0)
        updateLabels()
        updateBandPanel()
    }

    private fun simpleSeek(cb: (Int, Boolean) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) = cb(p, fromUser)
        override fun onStartTrackingTouch(s: SeekBar) {}
        override fun onStopTrackingTouch(s: SeekBar) {}
    }

    private fun updateLabels() {
        tvTol.text = "Toleransi selisih: %.1f dB (pita bertambah sampai selisih sekecil ini)".format(tol).replace(',', '.')
        val w = smoothSteps[smoothIdx]
        tvSmooth.text = "Kehalusan pola: " + when (smoothIdx) {
            0 -> "1/12 oktaf"; 1 -> "1/6 oktaf"; 2 -> "1/3 oktaf"; 3 -> "1/2 oktaf"; else -> "1 oktaf"
        } + " (makin halus, makin sedikit pita)"
        if (w <= 0f) return
    }

    private fun showMode(m: GraphView.Mode) = showTab(if (m == GraphView.Mode.UMUM) 0 else 1)

    private fun showTab(t: Int) {
        tab = t
        val on = Color.rgb(40, 90, 150)
        val off = Color.rgb(44, 56, 70)
        graph.visibility = if (t == 2) View.GONE else View.VISIBLE
        specView.visibility = if (t == 2) View.VISIBLE else View.GONE
        if (t != 2) graph.mode = if (t == 0) GraphView.Mode.UMUM else GraphView.Mode.ZOOM
        zoomBox.visibility = if (t == 1) View.VISIBLE else View.GONE
        specBox.visibility = if (t == 2) View.VISIBLE else View.GONE
        setBtnColor(tabUmum, if (t == 0) on else off)
        setBtnColor(tabZoom, if (t == 1) on else off)
        setBtnColor(tabSpek, if (t == 2) on else off)
        if (t == 2 && (specDirty || !specView.hasData())) computeSpec()
        updateInfo()
    }

    private fun updateRateLabel() {
        tvRate.text = "Kecepatan putar: %.2f× (nada dan waktu ikut berubah bersamaan)".format(player.rate).replace(',', '.')
    }

    private fun toggleRange() {
        if (player.rangeOn) {
            player.clearRange()
            btnRange.text = "Putar: semua"
        } else if (clipA >= 0 && clipB > clipA) {
            player.setRange(clipA, clipB)
            btnRange.text = "Putar: potongan (berulang)"
        } else Toast.makeText(this, "Belum ada potongan. Lakukan Capture dulu.", Toast.LENGTH_SHORT).show()
    }

    private fun seekClip(frac: Float) {
        if (clipA < 0 || clipB <= clipA) return
        player.posFrames = clipA + ((clipB - clipA) * frac).toInt().coerceIn(0, clipB - clipA - 1)
    }

    private fun toggleSpecEq() {
        specAfterEq = !specAfterEq
        btnSpecEq.text = if (specAfterEq) "Tampil: setelah EQ" else "Tampil: asli (tanpa EQ)"
        computeSpec()
    }

    /** Hitung ulang spektrogram potongan (di latar), dengan atau tanpa EQ. */
    private fun computeSpec() {
        val w = wav
        if (w == null || clipA < 0 || clipB <= clipA) {
            specView.setSpectro(null)
            return
        }
        specDirty = false
        val run = ++specRun
        val chain = if (specAfterEq) Curves.chain(bands.map { it.copy() }, fs) else null
        val a = clipA
        val b = clipB
        specView.message = "Menghitung spektrogram…"
        specView.setSpectro(null)
        Thread {
            val sp = Spectrogram.compute(w.data, w.ch, w.fs, a, b, 10000f, chain)
            ui.post {
                if (run == specRun) {
                    specView.message = "Potongan terlalu pendek untuk spektrogram."
                    specView.setSpectro(sp)
                    syncSpecBands()
                }
            }
        }.start()
    }

    private fun syncSpecBands() {
        specView.bandFreqs = FloatArray(bands.size) { bands[it].f }
        specView.invalidate()
    }

    private fun setWin(lo: Float, hi: Float) {
        graph.setWindow(lo, hi)
        graph.dbCenter = 0f
        graph.refresh()
        updateInfo()
    }

    // ------------------------------------------------------------------ berkas
    private fun openWav() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave", "application/octet-stream"))
        startActivityForResult(i, REQ_OPEN)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_OPEN && res == RESULT_OK) {
            val uri = data?.data ?: return
            readWav(uri)
        }
    }

    private fun nameOf(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) return it.getString(0)
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment ?: "berkas.wav"
    }

    private fun readWav(uri: Uri) {
        if (busy) return
        busy = true
        player.stop()
        btnPlay.text = "▶"
        tvFile.text = "Membaca berkas…"
        Thread {
            try {
                val w = contentResolver.openInputStream(uri)!!.use { WavReader.read(it.buffered(1 shl 16)) }
                val n = nameOf(uri)
                ui.post {
                    wav = w; fileName = n; fs = w.fs.toFloat()
                    player.load(w)
                    graph.fs = fs
                    capStart = -1; capturing = false; btnCap.text = "● Capture mulai"
                    clipA = -1; clipB = -1; specDirty = false
                    btnRange.text = "Putar: semua"
                    specView.setSpectro(null)
                    tvFile.text = "$n  •  ${w.fs} Hz, ${if (w.ch == 1) "mono" else "stereo"}, ${fmtTime(w.frames, w.fs)}" +
                        (if (w.truncated) "  (dipotong di 8 menit)" else "")
                    // bila Peta lama sudah ada, rantai disusun ulang dengan laju sampel baru
                    pushChain()
                    busy = false
                    updateInfo()
                }
            } catch (e: Throwable) {
                ui.post {
                    busy = false
                    tvFile.text = "Gagal membaca: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }.start()
    }

    private fun fmtTime(frames: Int, fs: Int): String {
        val s = frames / fs
        return "%d:%02d".format(s / 60, s % 60)
    }

    // ------------------------------------------------------------------ pemutar
    private fun togglePlay() {
        if (wav == null) { Toast.makeText(this, "Buka WAV dulu", Toast.LENGTH_SHORT).show(); return }
        if (player.playing) { player.pause(); btnPlay.text = "▶" }
        else { player.play(); btnPlay.text = "⏸" }
    }

    private fun onEnded() { btnPlay.text = "▶" }

    private fun toggleLoop() {
        player.loop = !player.loop
        btnLoop.text = if (player.loop) "Ulang: hidup" else "Ulang: mati"
    }

    private fun toggleAB() {
        player.eqOn = !player.eqOn
        btnAB.text = if (player.eqOn) "EQ: Edit" else "EQ: Asli"
        setBtnColor(btnAB, if (player.eqOn) Color.rgb(44, 56, 70) else Color.rgb(150, 110, 30))
    }

    private fun seekTo(f: Int) { player.posFrames = f }

    private fun pushChain() {
        player.setChain(Curves.chain(bands, fs))
    }

    // ------------------------------------------------------------------ capture dan pita
    private fun toggleCapture() {
        val w = wav
        if (w == null) { Toast.makeText(this, "Buka WAV dulu", Toast.LENGTH_SHORT).show(); return }
        if (!capturing) {
            capStart = player.posFrames
            capturing = true
            btnCap.text = "■ Capture selesai"
            if (!player.playing) { player.play(); btnPlay.text = "⏸" }
        } else {
            capturing = false
            btnCap.text = "● Capture mulai"
            var a = capStart
            var b = player.posFrames
            if (b < a) { val t = a; a = b; b = t }
            if (b - a < Spec.FFT_N) {
                Toast.makeText(this, "Rentang terlalu pendek (kurang dari sekitar 0,1 detik)", Toast.LENGTH_LONG).show()
                return
            }
            if (busy) return
            busy = true
            tvInfo.text = "Menghitung pola…"
            val ww = w
            Thread {
                val r = Capture.run(ww.data, ww.ch, ww.fs, a, b)
                ui.post {
                    busy = false
                    if (r == null) {
                        tvInfo.text = "Rentang itu hampir hening; tidak ada pola."
                    } else {
                        rawPat = r.db
                        capInfo = "Capture ${fmtTime(b - a, ww.fs)} (${r.framesUsed} dari ${r.framesTotal} potongan dipakai)"
                        clipA = a; clipB = b
                        player.setRange(a, b)
                        btnRange.text = "Putar: potongan (berulang)"
                        specDirty = true
                        bands.clear(); graph.selIdx = -1
                        pushChain()
                        applySmoothing()
                        graph.patRaw = r.db
                        showMode(GraphView.Mode.ZOOM)
                        runFit()
                    }
                }
            }.start()
        }
    }

    private fun applySmoothing() {
        val r = rawPat ?: return
        graph.patRaw = r
        graph.patSmooth = Smooth.run(r, smoothSteps[smoothIdx])
        graph.refresh()
        updateInfo()
    }

    private fun runFit() {
        val sm = graph.patSmooth
        if (sm == null) { Toast.makeText(this, "Belum ada pola. Lakukan Capture dulu.", Toast.LENGTH_SHORT).show(); return }
        if (busy) return
        busy = true
        tvInfo.text = "Memasang pita…"
        val (lo, hi) = graph.windowIdx()
        val tolNow = tol
        val fsNow = fs
        Thread {
            val t = Fitter.target(sm, lo, hi)
            val res = Fitter.fit(t, lo, hi, fsNow, tolNow, 24)
            ui.post {
                busy = false
                bands.clear(); bands.addAll(res)
                graph.selIdx = if (bands.isEmpty()) -1 else 0
                specDirty = true
                syncSpecBands()
                pushChain()
                updateBandPanel()
                graph.refresh()
                updateInfo()
            }
        }.start()
    }

    private fun onBandsEdited() {
        specDirty = true
        syncSpecBands()
        pushChain()
        updateBandPanel()
        updateInfo()
    }

    private fun sel(): Band? = bands.getOrNull(graph.selIdx)

    private fun updateBandPanel() {
        val b = sel()
        if (b == null) {
            tvBand.text = "Pita terpilih: - (ketuk titik pada grafik; seret untuk menggeser)"
            return
        }
        tvBand.text = "Pita ${graph.selIdx + 1}/${bands.size}: %.0f Hz   Q %.1f   %+.1f dB".format(b.f, b.q, b.g) +
            (if (b.changed) "   (digeser)" else "") + (if (b.manual) "   (manual)" else "")
        val p = (kotlin.math.ln(b.q / 0.4f) / kotlin.math.ln(40f) * 100f).roundToInt().coerceIn(0, 100)
        if (seekQ.progress != p) seekQ.progress = p
    }

    private fun nudge(db: Float) {
        val b = sel() ?: return
        b.g = (b.g + db).coerceIn(-30f, 30f)
        onBandsEdited(); graph.refresh()
    }

    private fun zeroBand() {
        val b = sel() ?: return
        b.g = 0f
        onBandsEdited(); graph.refresh()
    }

    private fun resetBand() {
        val b = sel() ?: return
        b.reset()
        onBandsEdited(); graph.refresh()
    }

    private fun resetAll() {
        for (b in bands) b.reset()
        onBandsEdited(); graph.refresh()
    }

    private fun addBand() {
        val f = kotlin.math.sqrt(graph.loHz * graph.hiHz)
        bands.add(Band(f, 2f, 0f, f, 2f, 0f))
        graph.selIdx = bands.size - 1
        onBandsEdited(); graph.refresh()
    }

    private fun deleteBand() {
        val i = graph.selIdx
        val b = sel() ?: return
        if (!b.manual) {
            Toast.makeText(this, "Pita hasil tangkapan tidak dihapus; pakai Nolkan atau Reset pita", Toast.LENGTH_LONG).show()
            return
        }
        bands.removeAt(i)
        graph.selIdx = if (bands.isEmpty()) -1 else min(i, bands.size - 1)
        onBandsEdited(); graph.refresh()
    }

    // ------------------------------------------------------------------ Peta
    private fun savePeta() {
        val pat = rawPat
        if (pat == null) { Toast.makeText(this, "Belum ada pola untuk disimpan", Toast.LENGTH_SHORT).show(); return }
        val et = EditText(this)
        et.inputType = InputType.TYPE_CLASS_TEXT
        et.setText(fileName.substringBeforeLast('.').ifEmpty { "peta" })
        AlertDialog.Builder(this)
            .setTitle("Nama Peta")
            .setView(et)
            .setPositiveButton("Simpan") { _, _ ->
                try {
                    val name = et.text.toString().ifBlank { "peta" }
                    val f = PetaIO.save(
                        this,
                        PetaData(
                            name, fs, pat, bands.map { it.copy() }, tol, smoothSteps[smoothIdx],
                            graph.loHz, graph.hiHz, graph.dbCenter, graph.dbSpan
                        )
                    )
                    val ww = wav
                    val clipNote = if (ww != null && clipA >= 0 && clipB > clipA) {
                        PetaIO.saveClip(this, name, ww, clipA, clipB); " + potongan WAV"
                    } else ""
                    Toast.makeText(this, "Tersimpan: ${f.name}$clipNote", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun loadPeta() {
        val files = PetaIO.list(this)
        if (files.isEmpty()) {
            Toast.makeText(this, "Belum ada Peta tersimpan", Toast.LENGTH_LONG).show()
            return
        }
        val names = files.map { it.name.removeSuffix(".peta.json") }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Muat Peta")
            .setItems(names) { _, i ->
                try {
                    val p = PetaIO.load(files[i])
                    val cf = PetaIO.clipFileFor(files[i])
                    if (cf.exists()) {
                        val cw = java.io.FileInputStream(cf).use { WavReader.read(it.buffered(1 shl 16)) }
                        player.stop(); btnPlay.text = "▶"
                        wav = cw; fs = cw.fs.toFloat(); fileName = p.name + ".wav"
                        player.load(cw); graph.fs = fs
                        clipA = 0; clipB = cw.frames
                        player.setRange(0, cw.frames)
                        btnRange.text = "Putar: potongan (berulang)"
                        specDirty = true
                        tvFile.text = "Potongan ${p.name}  •  ${cw.fs} Hz, ${if (cw.ch == 1) "mono" else "stereo"}, ${fmtTime(cw.frames, cw.fs)}"
                    }
                    rawPat = p.pattern
                    tol = p.tol
                    smoothIdx = smoothSteps.indices.minByOrNull { k -> kotlin.math.abs(smoothSteps[k] - p.smoothOct) } ?: 2
                    bands.clear(); bands.addAll(p.bands)
                    graph.selIdx = if (bands.isEmpty()) -1 else 0
                    graph.loHz = p.loHz; graph.hiHz = p.hiHz; graph.dbCenter = p.dbCenter; graph.dbSpan = p.dbSpan
                    capInfo = "Peta: ${p.name}"
                    updateLabels()
                    applySmoothing()
                    pushChain()
                    updateBandPanel()
                    showMode(GraphView.Mode.ZOOM)
                } catch (e: Exception) {
                    Toast.makeText(this, "Gagal memuat: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    // ------------------------------------------------------------------ info dan pewaktu
    private fun updateInfo() {
        if (tab == 2) {
            tvInfo.text = (if (capInfo.isEmpty()) "" else capInfo + "\n") +
                if (clipA >= 0) "Potongan ${fmtTime(clipB - clipA, fs.toInt())}. Bandingkan Asli dan Setelah EQ: terangnya berubah, garisnya tidak. Ubah Kecepatan putar: letak dan jarak garis ikut bergeser."
                else "Belum ada potongan."
            return
        }
        if (graph.mode == GraphView.Mode.UMUM) {
            tvInfo.text = if (capInfo.isEmpty()) "Grafik umum: spektrum langsung saat diputar." else capInfo
            return
        }
        val sm = graph.patSmooth
        if (sm == null) { tvInfo.text = "Window ${fmtHz(graph.loHz)}–${fmtHz(graph.hiHz)} Hz"; return }
        val (lo, hi) = graph.windowIdx()
        val t = Fitter.target(sm, lo, hi)
        val resp = Resp(fs)
        val st = Fitter.stats(t, bands, true, resp, lo, hi)
        val moved = bands.count { it.changed }
        tvInfo.text = capInfo + "\nJendela ${fmtHz(graph.loHz)}–${fmtHz(graph.hiHz)} Hz, ${bands.size} pita" +
            (if (moved > 0) " ($moved digeser)" else "") +
            ".\nTiruan vs pola: selisih maks %.1f dB, rata-rata %.1f dB.".format(st.maxAbs, st.rms)
    }

    private fun fmtHz(f: Float) = if (f >= 1000f) "%.1fk".format(f / 1000f).replace(',', '.') else "${f.roundToInt()}"

    private val ticker = object : Runnable {
        override fun run() {
            val w = wav
            if (w != null) {
                val pos = player.posFrames
                if (!userSeeking) seekPos.progress = if (w.frames > 0) (pos.toLong() * 1000 / w.frames).toInt() else 0
                tvTime.text = fmtTime(pos, w.fs) + " / " + fmtTime(w.frames, w.fs) + (if (capturing) "   ● merekam rentang" else "")
                if (tab == 2 && clipB > clipA && clipA >= 0) {
                    specView.playFrac = if (pos in clipA until clipB) (pos - clipA).toFloat() / (clipB - clipA) else -1f
                }
                if (player.playing && tab == 0) updateLive()
            }
            ui.postDelayed(this, 50)
        }
    }

    private fun updateLive() {
        player.snapshot(live, liveP)
        Spec.powerBins(live, 0, pb)
        Spec.toGrid(pb, fs, tmpGrid)
        for (i in 0 until Grid.N) {
            graph.liveHold[i] = max(tmpGrid[i], graph.liveHold[i] - 1.2f)
            graph.live[i] = graph.liveHold[i]
        }
        Spec.powerBins(liveP, 0, pb)
        Spec.toGrid(pb, fs, tmpGrid)
        for (i in 0 until Grid.N) {
            graph.livePostHold[i] = max(tmpGrid[i], graph.livePostHold[i] - 1.2f)
            graph.livePost[i] = graph.livePostHold[i]
        }
        graph.refresh()
    }
}
