package com.example.sidiksuara

import java.io.InputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/** Kisi frekuensi log 20 Hz - 20 kHz yang dipakai pola, grafik, dan penangkap. Tanpa kelas Android (bisa diuji di JVM). */
object Grid {
    const val N = 320
    const val F_MIN = 20f
    const val F_MAX = 20000f
    val octStep: Float = (ln(F_MAX / F_MIN) / ln(2f)) / (N - 1)
    val freqs = FloatArray(N) { F_MIN * (F_MAX / F_MIN).pow(it / (N - 1f)) }

    fun indexOf(hz: Float): Float = ln(hz / F_MIN) / ln(F_MAX / F_MIN) * (N - 1)
    fun clampIdx(i: Int) = i.coerceIn(0, N - 1)
}

/** Tanggapan magnitudo filter peaking (RBJ) pada kisi, untuk grafik dan penyesuaian pita. */
class Resp(val fs: Float) {
    private val c1 = DoubleArray(Grid.N)
    private val s1 = DoubleArray(Grid.N)
    private val c2 = DoubleArray(Grid.N)
    private val s2 = DoubleArray(Grid.N)

    init {
        for (i in 0 until Grid.N) {
            val w = 2.0 * PI * Grid.freqs[i] / fs
            c1[i] = cos(w); s1[i] = sin(w); c2[i] = cos(2 * w); s2[i] = sin(2 * w)
        }
    }

    /** Isi out dari indeks lo sampai hi dengan dB filter peaking (f, q, g). */
    fun curve(f: Float, q: Float, g: Float, out: FloatArray, lo: Int = 0, hi: Int = Grid.N - 1) {
        if (g == 0f) {
            for (i in lo..hi) out[i] = 0f
            return
        }
        val co = coefs(f, q, g, fs)
        for (i in lo..hi) {
            val nr = co[0] + co[1] * c1[i] + co[2] * c2[i]
            val ni = co[1] * s1[i] + co[2] * s2[i]
            val dr = 1.0 + co[3] * c1[i] + co[4] * c2[i]
            val di = co[3] * s1[i] + co[4] * s2[i]
            out[i] = (10.0 * log10((nr * nr + ni * ni) / (dr * dr + di * di))).toFloat()
        }
    }

    companion object {
        /** b0,b1,b2,a1,a2 (sudah dinormalkan dengan a0). */
        fun coefs(f: Float, q: Float, g: Float, fs: Float): DoubleArray {
            val ff = f.coerceIn(10f, fs * 0.45f).toDouble()
            val a = 10.0.pow(g / 40.0)
            val w0 = 2.0 * PI * ff / fs
            val alpha = sin(w0) / (2.0 * q.coerceIn(0.2f, 30f))
            val cw = cos(w0)
            val a0 = 1.0 + alpha / a
            return doubleArrayOf(
                (1.0 + alpha * a) / a0,
                (-2.0 * cw) / a0,
                (1.0 - alpha * a) / a0,
                (-2.0 * cw) / a0,
                (1.0 - alpha / a) / a0
            )
        }
    }
}

/** Satu pita parametrik. f0/q0/g0 = bentuk awal hasil tangkapan; f/q/g = bentuk sekarang (yang digeser). */
class Band(
    var f: Float, var q: Float, var g: Float,
    val f0: Float, val q0: Float, val g0: Float
) {
    val manual: Boolean get() = g0 == 0f
    val changed: Boolean get() = f != f0 || q != q0 || g != g0
    fun reset() { f = f0; q = q0; g = g0 }
    fun copy() = Band(f, q, g, f0, q0, g0)
}

object Curves {
    /** Jumlah kurva (dB) semua pita: bentuk sekarang (useOrig=false) atau bentuk awal tiruan (useOrig=true). */
    fun sum(bands: List<Band>, useOrig: Boolean, resp: Resp, out: FloatArray) {
        out.fill(0f)
        val tmp = FloatArray(Grid.N)
        for (b in bands) {
            if (useOrig) {
                if (b.g0 == 0f) continue
                resp.curve(b.f0, b.q0, b.g0, tmp)
            } else {
                if (b.g == 0f) continue
                resp.curve(b.f, b.q, b.g, tmp)
            }
            for (i in 0 until Grid.N) out[i] += tmp[i]
        }
    }

    /** Selisih (dB) yang benar-benar didengar: bentuk sekarang dikurangi bentuk awal. */
    fun delta(bands: List<Band>, resp: Resp, out: FloatArray) {
        val a = FloatArray(Grid.N)
        sum(bands, false, resp, out)
        sum(bands, true, resp, a)
        for (i in 0 until Grid.N) out[i] -= a[i]
    }

    /**
     * Daftar koefisien EQ nyata: peaking(sekarang) lalu kebalikan peaking(awal) untuk tiap pita yang digeser.
     * Pita yang tidak digeser saling meniadakan, jadi tidak dipasang sama sekali (audio asli utuh).
     */
    fun chain(bands: List<Band>, fs: Float): List<DoubleArray> {
        val r = ArrayList<DoubleArray>()
        for (b in bands) {
            if (!b.changed) continue
            if (b.g != 0f) r.add(Resp.coefs(b.f, b.q, b.g, fs))
            if (b.g0 != 0f) r.add(Resp.coefs(b.f0, b.q0, -b.g0, fs))
        }
        return r
    }
}

/** FFT radix-2 sederhana. */
class Fft(val n: Int) {
    private val cosT = DoubleArray(n / 2) { cos(2.0 * PI * it / n) }
    private val sinT = DoubleArray(n / 2) { -sin(2.0 * PI * it / n) }
    private val rev = IntArray(n)

    init {
        var bits = 0
        while ((1 shl bits) < n) bits++
        for (i in 0 until n) {
            var x = i
            var r = 0
            for (b in 0 until bits) { r = (r shl 1) or (x and 1); x = x shr 1 }
            rev[i] = r
        }
    }

    fun run(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var start = 0
            while (start < n) {
                var k = 0
                for (j in start until start + half) {
                    val wr = cosT[k]; val wi = sinT[k]
                    val xr = re[j + half] * wr - im[j + half] * wi
                    val xi = re[j + half] * wi + im[j + half] * wr
                    re[j + half] = re[j] - xr; im[j + half] = im[j] - xi
                    re[j] += xr; im[j] += xi
                    k += step
                }
                start += size
            }
            size *= 2
        }
    }
}

/** Spektrum -> kisi log (dB), dipakai penangkap dan grafik langsung. */
object Spec {
    const val FFT_N = 4096
    private val fft = object : ThreadLocal<Fft>() {
        override fun initialValue(): Fft = Fft(FFT_N)
    }
    private val win = DoubleArray(FFT_N) { 0.5 - 0.5 * cos(2.0 * PI * it / FFT_N) }
    val winSum: Double = win.sum()

    /** Daya per bin (dBFS: sinus penuh = 0 dB di binnya). x harus panjang FFT_N, nilai -1..1. */
    fun powerBins(x: FloatArray, off: Int, out: DoubleArray) {
        val re = DoubleArray(FFT_N) { x[off + it] * win[it] }
        val im = DoubleArray(FFT_N)
        fft.get()!!.run(re, im)
        val sc = 2.0 / winSum
        for (k in 0..FFT_N / 2) {
            val a = sqrt(re[k] * re[k] + im[k] * im[k]) * sc
            out[k] = a * a
        }
    }

    /** Daya per bin -> kisi log, lebar tiap titik 1/6 oktaf (interpolasi bila lebih sempit dari satu bin). Hasil dB. */
    fun toGrid(p: DoubleArray, fs: Float, out: FloatArray) {
        val binHz = fs / FFT_N
        val half = 2.0.pow(1.0 / 12.0)
        for (i in 0 until Grid.N) {
            val f = Grid.freqs[i].toDouble()
            val lo = f / half / binHz
            val hi = f * half / binHz
            val maxBin = FFT_N / 2
            val v: Double
            val a = kotlin.math.ceil(lo).toInt()
            val b = kotlin.math.floor(hi).toInt().coerceAtMost(maxBin)
            if (b - a < 1) {
                val pos = (f / binHz).coerceIn(0.0, maxBin - 1.0)
                val k = pos.toInt()
                val fr = pos - k
                v = p[k] * (1 - fr) + p[k + 1] * fr
            } else {
                var s = 0.0
                for (k in a..b) s += p[k]
                v = s / (b - a + 1)
            }
            out[i] = (10.0 * log10(v + 1e-12)).toFloat()
        }
    }
}

class CaptureResult(val db: FloatArray, val framesTotal: Int, val framesUsed: Int)

object Capture {
    /** Rata-rata spektrum pada rentang frame mulai sampai akhir (akhir tidak ikut) dari data 16-bit bersisip. Frame yang hampir hening dibuang. */
    fun run(data: ShortArray, ch: Int, fs: Int, start: Int, end: Int, floorDb: Float = -70f): CaptureResult? {
        val n = Spec.FFT_N
        val hop = n / 2
        if (end - start < n) return null
        val buf = FloatArray(n)
        val acc = DoubleArray(n / 2 + 1)
        val pb = DoubleArray(n / 2 + 1)
        var total = 0
        var used = 0
        var pos = start
        while (pos + n <= end) {
            var ss = 0.0
            for (i in 0 until n) {
                var m = 0f
                for (c in 0 until ch) m += data[(pos + i) * ch + c]
                val v = m / ch / 32768f
                buf[i] = v
                ss += v * v
            }
            total++
            val rmsDb = 10.0 * log10(ss / n + 1e-12)
            if (rmsDb >= floorDb) {
                Spec.powerBins(buf, 0, pb)
                for (k in acc.indices) acc[k] += pb[k]
                used++
            }
            pos += hop
        }
        if (used == 0) return null
        for (k in acc.indices) acc[k] /= used.toDouble()
        val out = FloatArray(Grid.N)
        Spec.toGrid(acc, fs.toFloat(), out)
        return CaptureResult(out, total, used)
    }
}

object Smooth {
    /** Rata-rata bergulir di ranah daya, lebar dalam oktaf. */
    fun run(db: FloatArray, octWidth: Float): FloatArray {
        val r = max(0, (octWidth / 2f / Grid.octStep).roundToInt())
        if (r == 0) return db.copyOf()
        val n = db.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + 10.0.pow(db[i] / 10.0)
        return FloatArray(n) {
            val a = max(0, it - r)
            val b = min(n - 1, it + r)
            (10.0 * log10((pre[b + 1] - pre[a]) / (b - a + 1) + 1e-12)).toFloat()
        }
    }
}

object Fitter {
    class Stats(val maxAbs: Float, val rms: Float)

    /** Target relatif: pola dikurangi rata-rata di jendela. Nilai di luar jendela lo sampai hi tidak dipakai. */
    fun target(pat: FloatArray, lo: Int, hi: Int): FloatArray {
        var s = 0.0
        for (i in lo..hi) s += pat[i]
        val m = (s / (hi - lo + 1)).toFloat()
        return FloatArray(Grid.N) { pat[it] - m }
    }

    fun stats(t: FloatArray, bands: List<Band>, useOrig: Boolean, resp: Resp, lo: Int, hi: Int): Stats {
        val c = FloatArray(Grid.N)
        Curves.sum(bands, useOrig, resp, c)
        var mx = 0f
        var ss = 0.0
        for (i in lo..hi) {
            val e = t[i] - c[i]
            mx = max(mx, abs(e))
            ss += e * e
        }
        return Stats(mx, sqrt(ss / (hi - lo + 1)).toFloat())
    }

    /**
     * Pasang pita satu per satu di puncak selisih terbesar sampai selisih maksimum <= tol atau jumlah pita habis.
     * Tiap pita dihaluskan posisi, lebar, dan tingginya supaya tiruannya sedekat mungkin.
     */
    fun fit(t: FloatArray, lo: Int, hi: Int, fs: Float, tol: Float, maxBands: Int): List<Band> {
        val resp = Resp(fs)
        val w = hi - lo + 1
        val fq = ArrayList<FloatArray>()      // [f, q, g]
        val cur = ArrayList<FloatArray>()     // kurva tiap pita
        val sum = FloatArray(Grid.N)
        val tmp = FloatArray(Grid.N)

        fun err(s: FloatArray): Double {
            var e = 0.0
            for (i in lo..hi) { val d = t[i] - s[i]; e += d * d }
            return e
        }

        fun refine(k: Int, iters: Int) {
            var df = 0.12f   // oktaf
            var dg = 1.0f
            var dq = 1.3f
            for (it in 0 until iters) {
                for (p in 0 until 3) {
                    for (dir in intArrayOf(1, -1)) {
                        val old = fq[k].copyOf()
                        when (p) {
                            0 -> old[0] = (old[0] * 2f.pow(dir * df)).coerceIn(Grid.F_MIN, Grid.F_MAX)
                            1 -> old[2] = (old[2] + dir * dg).coerceIn(-30f, 30f)
                            else -> old[1] = (if (dir > 0) old[1] * dq else old[1] / dq).coerceIn(0.4f, 16f)
                        }
                        val base = err(sum)
                        resp.curve(old[0], old[1], old[2], tmp, lo, hi)
                        var e = 0.0
                        for (i in lo..hi) {
                            val s = sum[i] - cur[k][i] + tmp[i]
                            val d = t[i] - s
                            e += d * d
                        }
                        if (e < base - 1e-9) {
                            for (i in lo..hi) { sum[i] += tmp[i] - cur[k][i]; cur[k][i] = tmp[i] }
                            fq[k] = old
                        }
                    }
                }
                df *= 0.6f; dg *= 0.6f; dq = 1f + (dq - 1f) * 0.6f
            }
        }

        while (fq.size < maxBands) {
            var bi = lo
            var bv = 0f
            for (i in lo..hi) {
                val r = t[i] - sum[i]
                if (abs(r) > abs(bv)) { bv = r; bi = i }
            }
            if (abs(bv) <= tol) break
            // lebar awal dari daerah di mana selisih masih >= setengah puncak dan searah
            var l = bi
            var r = bi
            while (l > lo && (t[l - 1] - sum[l - 1]) * bv > 0 && abs(t[l - 1] - sum[l - 1]) >= abs(bv) * 0.5f) l--
            while (r < hi && (t[r + 1] - sum[r + 1]) * bv > 0 && abs(t[r + 1] - sum[r + 1]) >= abs(bv) * 0.5f) r++
            val bwOct = max(2, r - l + 1) * Grid.octStep
            val q0 = (1.0 / (2.0 * sinh(ln(2.0) / 2.0 * bwOct))).toFloat().coerceIn(0.5f, 12f)
            fq.add(floatArrayOf(Grid.freqs[bi], q0, bv.coerceIn(-30f, 30f)))
            val c = FloatArray(Grid.N)
            resp.curve(fq.last()[0], fq.last()[1], fq.last()[2], c, lo, hi)
            cur.add(c)
            for (i in lo..hi) sum[i] += c[i]
            refine(fq.size - 1, 6)
            for (g in 0 until 2) for (k in fq.indices) refine(k, 3)
        }
        val out = fq.map { Band(it[0], it[1], it[2], it[0], it[1], it[2]) }.sortedBy { it.f }
        return out
    }
}

class Wav(val fs: Int, val ch: Int, val data: ShortArray, val frames: Int, val truncated: Boolean)

object WavReader {
    private fun le16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, o: Int) = le16(b, o).toLong() or (le16(b, o + 2).toLong() shl 16)

    private fun readFully(ins: InputStream, b: ByteArray, len: Int): Boolean {
        var n = 0
        while (n < len) {
            val r = ins.read(b, n, len - n)
            if (r < 0) return false
            n += r
        }
        return true
    }

    private fun skipFully(ins: InputStream, count: Long) {
        var left = count
        val junk = ByteArray(8192)
        while (left > 0) {
            val r = ins.read(junk, 0, min(junk.size.toLong(), left).toInt())
            if (r < 0) return
            left -= r
        }
    }

    /** Membaca WAV PCM 8/16/24/32 bit dan float 32 bit; stereo atau mono (kanal lebih dari dua: dua pertama). Hasil 16 bit. */
    fun read(ins: InputStream, maxSeconds: Int = 480): Wav {
        val h = ByteArray(12)
        require(readFully(ins, h, 12) && String(h, 0, 4) == "RIFF" && String(h, 8, 4) == "WAVE") { "Bukan berkas WAV" }
        var fmtTag = 0; var chIn = 0; var fs = 0; var bits = 0
        val c = ByteArray(8)
        while (true) {
            require(readFully(ins, c, 8)) { "WAV tidak punya bagian data" }
            val id = String(c, 0, 4)
            var size = le32(c, 4)
            if (id == "fmt ") {
                val f = ByteArray(size.toInt())
                require(readFully(ins, f, f.size)) { "Bagian fmt rusak" }
                fmtTag = le16(f, 0); chIn = le16(f, 2); fs = le32(f, 4).toInt(); bits = le16(f, 14)
                if (fmtTag == 0xFFFE && f.size >= 26) fmtTag = le16(f, 24)
                if (size % 2L == 1L) skipFully(ins, 1)
            } else if (id == "data") {
                require(fmtTag == 1 || fmtTag == 3) { "Format WAV ini belum didukung" }
                require(chIn >= 1 && fs > 0) { "Bagian fmt tidak ada" }
                val bps = bits / 8
                require(bps in 1..4) { "Kedalaman bit tidak didukung" }
                val chOut = min(chIn, 2)
                val frameBytes = bps * chIn
                val cap = maxSeconds.toLong() * fs
                var frames = if (size == 0L || size == 0xFFFFFFFFL) cap else size / frameBytes
                var truncated = false
                if (frames > cap) { frames = cap; truncated = true }
                val out = ShortArray((frames * chOut).toInt())
                val buf = ByteArray(frameBytes * 2048)
                var done = 0L
                while (done < frames) {
                    val want = min(2048L, frames - done).toInt()
                    val got = readUpTo(ins, buf, want * frameBytes) / frameBytes
                    if (got <= 0) break
                    for (i in 0 until got) {
                        for (k in 0 until chOut) {
                            val o = i * frameBytes + k * bps
                            val v: Int = when {
                                fmtTag == 3 && bps == 4 -> {
                                    val fl = java.lang.Float.intBitsToFloat(le32(buf, o).toInt())
                                    (fl * 32767f).roundToInt().coerceIn(-32768, 32767)
                                }
                                bps == 1 -> ((buf[o].toInt() and 0xFF) - 128) shl 8
                                bps == 2 -> le16(buf, o).toShort().toInt()
                                bps == 3 -> (le16(buf, o + 1).toShort().toInt())
                                else -> (le16(buf, o + 2).toShort().toInt())
                            }
                            out[((done + i) * chOut + k).toInt()] = v.toShort()
                        }
                    }
                    done += got
                    if (got < want) break
                }
                return Wav(fs, chOut, out, done.toInt(), truncated)
            } else {
                skipFully(ins, size + (size and 1L))
            }
        }
    }

    private fun readUpTo(ins: InputStream, b: ByteArray, len: Int): Int {
        var n = 0
        while (n < len) {
            val r = ins.read(b, n, len - n)
            if (r < 0) break
            n += r
        }
        return n
    }
}

/** Spektrogram sempit: db diindeks frame * bins + bin, bin 0 = 0 Hz, jarak binHz. */
class Spectro(val frames: Int, val bins: Int, val binHz: Float, val hopSec: Float, val db: FloatArray)

object Spectrogram {
    const val N = 8192
    const val HOP = 2048
    const val MAX_SECONDS = 60
    private val win = DoubleArray(N) { 0.5 - 0.5 * cos(2.0 * PI * it / N) }
    private val winSum = win.sum()

    /**
     * Spektrogram potongan dari frame start sampai end (end tidak ikut). chain != null: EQ dipasang dulu (apa yang terdengar).
     * Selalu dihitung sampai maxHz supaya tampilan bisa diganti rentangnya tanpa hitung ulang.
     */
    fun compute(data: ShortArray, ch: Int, fs: Int, start: Int, end: Int, maxHz: Float, chain: List<DoubleArray>?): Spectro? {
        var e = end
        val cap = start.toLong() + MAX_SECONDS.toLong() * fs
        if (e > cap) e = cap.toInt()
        val len = e - start
        if (len < 2048) return null
        val x = DoubleArray(max(len, N))
        for (i in 0 until len) {
            var m = 0.0
            for (c in 0 until ch) m += data[(start + i) * ch + c]
            x[i] = m / ch / 32768.0
        }
        if (chain != null) {
            for (co in chain) {
                var z1 = 0.0
                var z2 = 0.0
                for (i in 0 until len) {
                    val v = x[i]
                    val o = co[0] * v + z1
                    z1 = co[1] * v - co[3] * o + z2
                    z2 = co[2] * v - co[4] * o
                    x[i] = o
                }
            }
        }
        val total = max(len, N)
        val frames = (total - N) / HOP + 1
        val binHz = fs.toFloat() / N
        val bins = min(N / 2, (maxHz / binHz).toInt())
        val out = FloatArray(frames * bins)
        val fft = Fft(N)
        val re = DoubleArray(N)
        val im = DoubleArray(N)
        val sc = 2.0 / winSum
        for (f in 0 until frames) {
            val o = f * HOP
            for (i in 0 until N) { re[i] = x[o + i] * win[i]; im[i] = 0.0 }
            fft.run(re, im)
            for (k in 0 until bins) {
                val a = sqrt(re[k] * re[k] + im[k] * im[k]) * sc
                out[f * bins + k] = (20.0 * log10(a + 1e-9)).toFloat()
            }
        }
        return Spectro(frames, bins, binHz, HOP.toFloat() / fs, out)
    }
}
