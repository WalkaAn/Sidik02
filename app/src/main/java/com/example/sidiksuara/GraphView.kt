package com.example.sidiksuara

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Dua tampilan di satu kelas:
 *  UMUM = grafik umum 20 Hz - 20 kHz, -90..0 dB (sebelum/sesudah EQ langsung + pola tangkapan).
 *  ZOOM = jendela frekuensi dan dB yang bisa digeser/dicubit: pola, tiruan pita, selisih, dan penanda pita yang bisa diseret.
 */
class GraphView(context: Context) : View(context) {
    enum class Mode { UMUM, ZOOM }

    var mode = Mode.UMUM
        set(v) { field = v; invalidate() }

    // data langsung (UMUM)
    val live = FloatArray(Grid.N) { MIN_DB }
    val liveHold = FloatArray(Grid.N) { MIN_DB }
    val livePost = FloatArray(Grid.N) { MIN_DB }
    val livePostHold = FloatArray(Grid.N) { MIN_DB }

    // pola
    var patRaw: FloatArray? = null
    var patSmooth: FloatArray? = null
    var bands: List<Band> = emptyList()
    var selIdx = -1
    var fs = 48000f
        set(v) { field = v; resp = Resp(v) }
    private var resp = Resp(48000f)

    // jendela ZOOM
    var loHz = 300f
    var hiHz = 3500f
    var dbCenter = 0f
    var dbSpan = 24f

    /** Dipanggil saat pita diseret (untuk mengirim rantai EQ ke pemutar dan memperbarui teks). */
    var onBandsChanged: (() -> Unit)? = null
    var onSelectChanged: (() -> Unit)? = null
    var onWindowChanged: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity
    private val padL = 34f * d
    private val padR = 8f * d
    private val padT = 8f * d
    private val padB = 18f * d

    private val bg = Paint().apply { color = Color.rgb(8, 11, 14) }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 44, 52); strokeWidth = 1f * d }
    private val gridMid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 82, 94); strokeWidth = 1.2f * d }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(120, 132, 144); textSize = 9.5f * sd }
    private val preLine = line(Color.rgb(140, 168, 205), 1.2f)
    private val preFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 120, 150, 190); style = Paint.Style.FILL }
    private val postLine = line(Color.rgb(70, 225, 130), 2f)
    private val patLine = line(Color.rgb(200, 130, 255), 2f)
    private val rawLine = line(Color.argb(110, 200, 130, 255), 1f)
    private val origLine = line(Color.rgb(255, 190, 80), 1.6f).also { it.pathEffect = DashPathEffect(floatArrayOf(10f * d, 6f * d), 0f) }
    private val curLine = line(Color.rgb(70, 225, 130), 2.4f)
    private val resLine = line(Color.argb(200, 255, 90, 90), 1.2f)
    private val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.WHITE }
    private val msg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(170, 180, 190); textSize = 13f * sd; textAlign = Paint.Align.CENTER
    }
    private val path = Path()

    private fun line(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = c; style = Paint.Style.STROKE; strokeWidth = w * d; strokeJoin = Paint.Join.ROUND
    }

    private var dragBand = -1
    private var panning = false
    private var lastX = 0f
    private var lastY = 0f
    private var scaling = false

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean { scaling = true; return true }
        override fun onScale(det: ScaleGestureDetector): Boolean {
            if (mode != Mode.ZOOM) return true
            val px = det.previousSpanX
            val py = det.previousSpanY
            val cx = det.currentSpanX
            val cy = det.currentSpanY
            val sx = if (px > 12f * d && cx > 12f * d) px / cx else 1f
            val sy = if (py > 12f * d && cy > 12f * d) py / cy else 1f
            val fx = hzAtX(det.focusX)
            val ratioLo = ln(fx / loHz)
            val ratioHi = ln(hiHz / fx)
            val newLo = fx * kotlin.math.exp(-ratioLo * sx)
            val newHi = fx * kotlin.math.exp(ratioHi * sx)
            setWindow(newLo, newHi)
            dbSpan = (dbSpan * sy).coerceIn(2f, 80f)
            onWindowChanged?.invoke()
            invalidate()
            return true
        }
        override fun onScaleEnd(detector: ScaleGestureDetector) { scaling = false }
    })

    fun setWindow(lo: Float, hi: Float) {
        var a = lo.coerceIn(Grid.F_MIN, Grid.F_MAX)
        var b = hi.coerceIn(Grid.F_MIN, Grid.F_MAX)
        if (b / a < 1.25f) { // lebar minimum sekitar 1/3 oktaf
            val c = kotlin.math.sqrt(a * b)
            a = (c / 1.12f).coerceAtLeast(Grid.F_MIN)
            b = (c * 1.12f).coerceAtMost(Grid.F_MAX)
        }
        loHz = a; hiHz = b
    }

    // ---- pemetaan
    private fun wPlot() = width - padL - padR
    private fun hPlot() = height - padT - padB

    private fun xOf(hz: Float): Float {
        val a = if (mode == Mode.UMUM) Grid.F_MIN else loHz
        val b = if (mode == Mode.UMUM) Grid.F_MAX else hiHz
        return padL + ln(hz / a) / ln(b / a) * wPlot()
    }

    private fun hzAtX(x: Float): Float {
        val a = if (mode == Mode.UMUM) Grid.F_MIN else loHz
        val b = if (mode == Mode.UMUM) Grid.F_MAX else hiHz
        return a * (b / a).pow((x - padL) / wPlot())
    }

    private fun yOf(db: Float): Float {
        return if (mode == Mode.UMUM) {
            padT + (0f - db) / 90f * hPlot()
        } else {
            val top = dbCenter + dbSpan / 2f
            padT + (top - db) / dbSpan * hPlot()
        }
    }

    private fun dbAtY(y: Float): Float {
        return if (mode == Mode.UMUM) -(y - padT) / hPlot() * 90f
        else (dbCenter + dbSpan / 2f) - (y - padT) / hPlot() * dbSpan
    }

    // ---- gambar
    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        drawGrid(c)
        if (mode == Mode.UMUM) drawUmum(c) else drawZoom(c)
    }

    private val niceHz = floatArrayOf(
        20f, 30f, 40f, 50f, 60f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f, 800f, 1000f,
        1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
    )

    private fun fmtHz(f: Float) = if (f >= 1000f) {
        val k = f / 1000f
        if (k == k.roundToInt().toFloat()) "${k.roundToInt()}k" else "%.1fk".format(k).replace(',', '.')
    } else "${f.roundToInt()}"

    private fun drawGrid(c: Canvas) {
        val a = if (mode == Mode.UMUM) Grid.F_MIN else loHz
        val b = if (mode == Mode.UMUM) Grid.F_MAX else hiHz
        var lastLabelX = -1e9f
        for (f in niceHz) {
            if (f < a * 0.999f || f > b * 1.001f) continue
            val x = xOf(f)
            val major = f == 100f || f == 1000f || f == 10000f
            c.drawLine(x, padT, x, padT + hPlot(), if (major) gridMid else grid)
            if (x - lastLabelX > 30f * d) {
                c.drawText(fmtHz(f), x - 8f * d, height - 4f * d, txt)
                lastLabelX = x
            }
        }
        if (mode == Mode.UMUM) {
            var db = 0
            while (db >= -90) {
                val y = yOf(db.toFloat())
                c.drawLine(padL, y, padL + wPlot(), y, if (db == 0) gridMid else grid)
                c.drawText("$db", 2f * d, y + 4f * d, txt)
                db -= 15
            }
        } else {
            val step = when {
                dbSpan <= 6f -> 1f
                dbSpan <= 14f -> 2f
                dbSpan <= 30f -> 5f
                else -> 10f
            }
            val top = dbCenter + dbSpan / 2f
            val bot = dbCenter - dbSpan / 2f
            var v = kotlin.math.floor(bot / step) * step
            while (v <= top) {
                if (v >= bot) {
                    val y = yOf(v)
                    c.drawLine(padL, y, padL + wPlot(), y, if (v == 0f) gridMid else grid)
                    c.drawText(if (step < 1f) "%.1f".format(v) else "${v.roundToInt()}", 2f * d, y + 4f * d, txt)
                }
                v += step
            }
        }
    }

    private fun drawCurve(c: Canvas, v: FloatArray, p: Paint, offset: Float = 0f, fillTo: Paint? = null) {
        path.reset()
        var started = false
        var lastX = 0f
        for (i in 0 until Grid.N) {
            val hz = Grid.freqs[i]
            val x = xOf(hz)
            if (x < padL - 2f || x > padL + wPlot() + 2f) continue
            val y = yOf(v[i] + offset).coerceIn(padT - 40f, padT + hPlot() + 40f)
            if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
            lastX = x
        }
        if (!started) return
        if (fillTo != null) {
            val p2 = Path(path)
            p2.lineTo(lastX, padT + hPlot())
            p2.lineTo(padL, padT + hPlot())
            p2.close()
            c.save(); c.clipRect(padL, padT, padL + wPlot(), padT + hPlot())
            c.drawPath(p2, fillTo)
            c.restore()
        }
        c.save(); c.clipRect(padL, padT, padL + wPlot(), padT + hPlot())
        c.drawPath(path, p)
        c.restore()
    }

    private fun drawUmum(c: Canvas) {
        drawCurve(c, live, preLine, 0f, preFill)
        drawCurve(c, livePost, postLine)
        patSmooth?.let { drawCurve(c, it, patLine) }
        c.drawText("biru = sebelum EQ   hijau = sesudah EQ   ungu = pola tangkapan", padL + 4f * d, padT + 12f * d, txt)
    }

    /** Rentang indeks kisi untuk jendela ZOOM. */
    fun windowIdx(): Pair<Int, Int> {
        val lo = Grid.clampIdx(Grid.indexOf(loHz).roundToInt())
        val hi = Grid.clampIdx(Grid.indexOf(hiHz).roundToInt())
        return Pair(min(lo, hi - 4).coerceAtLeast(0), max(hi, lo + 4).coerceAtMost(Grid.N - 1))
    }

    private val tmpA = FloatArray(Grid.N)
    private val tmpB = FloatArray(Grid.N)
    private val tmpC = FloatArray(Grid.N)

    private fun drawZoom(c: Canvas) {
        val sm = patSmooth
        val raw = patRaw
        if (sm == null || raw == null) {
            c.drawText("Belum ada pola. Putar WAV, tekan Capture mulai lalu selesai.", width / 2f, height / 2f, msg)
            return
        }
        val (lo, hi) = windowIdx()
        var s = 0.0
        for (i in lo..hi) s += sm[i]
        val mean = (s / (hi - lo + 1)).toFloat()
        // pola mentah dan halus, dinyatakan relatif terhadap rata-rata jendela
        drawCurve(c, raw, rawLine, -mean)
        drawCurve(c, sm, patLine, -mean)
        if (bands.isNotEmpty()) {
            Curves.sum(bands, true, resp, tmpA)
            for (i in 0 until Grid.N) tmpC[i] = sm[i] - mean - tmpA[i]
            drawCurve(c, tmpC, resLine)
            drawCurve(c, tmpA, origLine)
            Curves.sum(bands, false, resp, tmpB)
            if (bands.any { it.changed }) drawCurve(c, tmpB, curLine)
            // penanda pita di atas kurva sekarang
            for ((k, b) in bands.withIndex()) {
                if (b.f < loHz * 0.98f || b.f > hiHz * 1.02f) continue
                val x = xOf(b.f)
                val idx = Grid.clampIdx(Grid.indexOf(b.f).roundToInt())
                val y = yOf(tmpB[idx])
                dotFill.color = if (b.changed) Color.rgb(70, 225, 130) else Color.rgb(255, 190, 80)
                val r = (if (k == selIdx) 9f else 6f) * d
                c.drawCircle(x, y, r, dotFill)
                if (k == selIdx) c.drawCircle(x, y, r + 2f * d, dotRing)
            }
        }
        c.drawText("ungu=pola  kuning putus=tiruan pita  merah=selisih  hijau=setelah digeser", padL + 4f * d, padT + 12f * d, txt)
    }

    // ---- sentuhan
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (mode != Mode.ZOOM) return false
        scaler.onTouchEvent(e)
        if (scaling || e.pointerCount > 1) { dragBand = -1; panning = false; return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = e.x; lastY = e.y
                dragBand = nearestBand(e.x, e.y)
                if (dragBand >= 0) {
                    selIdx = dragBand
                    onSelectChanged?.invoke()
                    invalidate()
                } else panning = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragBand >= 0) {
                    moveBand(dragBand, e.x, e.y)
                } else if (panning) {
                    val ratio = ln(hiHz / loHz) * (lastX - e.x) / wPlot()
                    val k = kotlin.math.exp(ratio)
                    val nlo = loHz * k
                    val nhi = hiHz * k
                    if (nlo >= Grid.F_MIN && nhi <= Grid.F_MAX) { loHz = nlo; hiHz = nhi }
                    dbCenter += (e.y - lastY) / hPlot() * dbSpan
                    onWindowChanged?.invoke()
                    invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragBand = -1; panning = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun nearestBand(x: Float, y: Float): Int {
        if (bands.isEmpty()) return -1
        Curves.sum(bands, false, resp, tmpB)
        var best = -1
        var bd = 34f * d
        for ((k, b) in bands.withIndex()) {
            if (b.f < loHz || b.f > hiHz) continue
            val bx = xOf(b.f)
            val by = yOf(tmpB[Grid.clampIdx(Grid.indexOf(b.f).roundToInt())])
            val dist = kotlin.math.hypot(bx - x, by - y)
            if (dist < bd) { bd = dist; best = k }
        }
        return best
    }

    private fun moveBand(k: Int, x: Float, y: Float) {
        val b = bands[k]
        val nf = hzAtX(x).coerceIn(Grid.F_MIN, Grid.F_MAX)
        // kurva pita lain (tanpa pita ini) di posisi baru; tinggi pita = target - itu
        val saved = b.g
        b.g = 0f
        Curves.sum(bands, false, resp, tmpB)
        b.g = saved
        val others = tmpB[Grid.clampIdx(Grid.indexOf(nf).roundToInt())]
        b.f = nf
        b.g = (dbAtY(y) - others).coerceIn(-30f, 30f)
        onBandsChanged?.invoke()
        invalidate()
    }

    /** Dipakai oleh kenop Q dan tombol di luar grafik. */
    fun refresh() = invalidate()

    companion object {
        const val MIN_DB = -120f
    }
}
