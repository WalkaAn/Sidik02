package com.example.sidiksuara

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Spektrogram potongan: waktu ke samping, frekuensi ke atas (linear, supaya harmonik tampil sebagai garis sejajar),
 * terang = kuat. Ulir (garis harmonik) terlihat; EQ hanya mengubah terang-gelapnya.
 */
class SpecView(context: Context) : View(context) {
    private var spec: Spectro? = null
    private var bmp: Bitmap? = null
    private var bmpBins = 0
    private var maxDb = -20f

    var viewMaxHz = 4000f
        set(v) { field = v; rebuild() }
    var spanDb = 70f
        set(v) { field = v; rebuild() }
    var shiftDb = 0f
        set(v) { field = v; rebuild() }

    /** Posisi putar di dalam potongan, 0..1; di luar itu = tidak digambar. */
    var playFrac = -1f
        set(v) { field = v; invalidate() }
    var bandFreqs = FloatArray(0)
    var message = "Belum ada potongan. Lakukan Capture dulu."
    var onSeekFrac: ((Float) -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val sd = resources.displayMetrics.scaledDensity
    private val padL = 40f * d
    private val padR = 8f * d
    private val padT = 8f * d
    private val padB = 20f * d
    private val bg = Paint().apply { color = Color.rgb(8, 11, 14) }
    private val bmpPaint = Paint().apply { isFilterBitmap = true }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(150, 160, 170); textSize = 9.5f * sd }
    private val gridP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255); strokeWidth = 1f * d }
    private val bandP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 255, 190, 80); strokeWidth = 1.2f * d }
    private val playP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 225, 130); strokeWidth = 2f * d }
    private val msgP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(170, 180, 190); textSize = 13f * sd; textAlign = Paint.Align.CENTER
    }

    fun setSpectro(s: Spectro?) {
        spec = s
        if (s != null) {
            var m = -200f
            for (v in s.db) if (v > m) m = v
            maxDb = m
        }
        rebuild()
    }

    fun hasData() = spec != null

    private fun color(t: Float): Int {
        // hitam -> biru tua -> ungu -> oranye -> putih
        val a = t.coerceIn(0f, 1f)
        val r: Float
        val g: Float
        val b: Float
        when {
            a < 0.25f -> { val u = a / 0.25f; r = 0f; g = 0f; b = 0.45f * u }
            a < 0.5f -> { val u = (a - 0.25f) / 0.25f; r = 0.6f * u; g = 0f; b = 0.45f + 0.15f * u }
            a < 0.75f -> { val u = (a - 0.5f) / 0.25f; r = 0.6f + 0.4f * u; g = 0.55f * u; b = 0.6f - 0.6f * u }
            else -> { val u = (a - 0.75f) / 0.25f; r = 1f; g = 0.55f + 0.45f * u; b = u }
        }
        return Color.rgb((r * 255).roundToInt(), (g * 255).roundToInt(), (b * 255).roundToInt())
    }

    private fun rebuild() {
        val s = spec
        if (s == null) { bmp = null; invalidate(); return }
        val vb = min(s.bins, max(8, (viewMaxHz / s.binHz).toInt()))
        val w = s.frames
        val px = IntArray(w * vb)
        val ceil = maxDb + shiftDb
        for (f in 0 until w) {
            for (k in 0 until vb) {
                val t = (s.db[f * s.bins + k] - (ceil - spanDb)) / spanDb
                px[(vb - 1 - k) * w + f] = color(t)
            }
        }
        val b = Bitmap.createBitmap(w, vb, Bitmap.Config.ARGB_8888)
        b.setPixels(px, 0, w, 0, 0, w, vb)
        bmp = b
        bmpBins = vb
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        val s = spec
        val b = bmp
        if (s == null || b == null) {
            c.drawText(message, width / 2f, height / 2f, msgP)
            return
        }
        val plotW = width - padL - padR
        val plotH = height - padT - padB
        c.drawBitmap(b, Rect(0, 0, b.width, b.height), RectF(padL, padT, padL + plotW, padT + plotH), bmpPaint)
        val hzMax = bmpBins * s.binHz
        // garis frekuensi
        val step = when {
            hzMax <= 1500f -> 250f
            hzMax <= 3000f -> 500f
            hzMax <= 6000f -> 1000f
            else -> 2000f
        }
        var f = 0f
        while (f <= hzMax) {
            val y = padT + plotH * (1f - f / hzMax)
            c.drawLine(padL, y, padL + plotW, y, gridP)
            c.drawText(if (f >= 1000f) "%.1fk".format(f / 1000f).replace(',', '.') else "${f.roundToInt()}", 2f * d, y + 4f * d, txt)
            f += step
        }
        // garis waktu (detik)
        val dur = s.frames * s.hopSec
        val tStep = if (dur > 20f) 5f else if (dur > 8f) 2f else if (dur > 3f) 1f else 0.5f
        var t = 0f
        while (t <= dur) {
            val x = padL + plotW * (t / dur)
            c.drawLine(x, padT + plotH, x, padT + plotH + 4f * d, gridP)
            c.drawText("%.1fs".format(t).replace(',', '.'), x, height - 4f * d, txt)
            t += tStep
        }
        // pita EQ (posisi frekuensi tengahnya)
        for (bf in bandFreqs) {
            if (bf > hzMax) continue
            val y = padT + plotH * (1f - bf / hzMax)
            c.drawLine(padL, y, padL + 10f * d, y, bandP)
        }
        if (playFrac in 0f..1f) {
            val x = padL + plotW * playFrac
            c.drawLine(x, padT, x, padT + plotH, playP)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (spec == null) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            val plotW = width - padL - padR
            val frac = ((e.x - padL) / plotW).coerceIn(0f, 1f)
            onSeekFrac?.invoke(frac)
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}
