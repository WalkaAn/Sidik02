import com.example.sidiksuara.*
import kotlin.math.*

fun check(name: String, ok: Boolean, info: String = "") { println((if (ok) "OK   " else "GAGAL") + " $name $info"); if (!ok) failed++ }
var failed = 0

fun main() {
    val fs = 48000
    // 1) sinyal uji: derau putih dibentuk dua puncak (800 Hz +9 dB, 2500 Hz +6 dB) lewat filter biquad yang sama
    val rnd = java.util.Random(1)
    val n = fs * 12
    val bandsTrue = listOf(Triple(800f, 2.0f, 9f), Triple(2500f, 3.0f, 6f))
    val co = bandsTrue.map { Resp.coefs(it.first, it.second, it.third, fs.toFloat()) }
    val z = Array(co.size) { DoubleArray(2) }
    val data = ShortArray(n)
    for (i in 0 until n) {
        var x = rnd.nextGaussian() * 0.05
        for (k in co.indices) {
            val c = co[k]; val y = c[0] * x + z[k][0]
            z[k][0] = c[1] * x - c[3] * y + z[k][1]; z[k][1] = c[2] * x - c[4] * y; x = y
        }
        data[i] = (x * 32767).roundToInt().coerceIn(-32768, 32767).toShort()
    }
    val cap = Capture.run(data, 1, fs, 0, n)!!
    check("capture frame dipakai", cap.framesUsed > 100, "${cap.framesUsed}/${cap.framesTotal}")
    // puncak di 800: dB di 800 dibanding 200 harus ~ +9 dB
    fun at(a: FloatArray, hz: Float) = a[Grid.indexOf(hz).roundToInt()]
    val d800 = at(cap.db, 800f) - at(cap.db, 150f)
    val d2500 = at(cap.db, 2500f) - at(cap.db, 150f)
    check("puncak 800 ~ +9 dB", abs(d800 - 9f) < 1.5f, "%.2f".format(d800))
    check("puncak 2500 ~ +6 dB", abs(d2500 - 6f) < 1.5f, "%.2f".format(d2500))

    // 2) penyesuaian pita pada jendela 200..6000
    val sm = Smooth.run(cap.db, 1f / 3f)
    val lo = Grid.indexOf(200f).roundToInt(); val hi = Grid.indexOf(6000f).roundToInt()
    val t = Fitter.target(sm, lo, hi)
    val t0 = System.nanoTime()
    val bands = Fitter.fit(t, lo, hi, fs.toFloat(), 1.5f, 24)
    val ms = (System.nanoTime() - t0) / 1e6
    val resp = Resp(fs.toFloat())
    val st = Fitter.stats(t, bands, true, resp, lo, hi)
    println("pita: " + bands.joinToString { "%.0fHz Q%.1f %+.1fdB".format(it.f, it.q, it.g) } + "  waktu %.0f ms".format(ms))
    check("selisih maks <= toleransi", st.maxAbs <= 1.5f + 1e-3f, "maks %.2f rms %.2f".format(st.maxAbs, st.rms))
    check("jumlah pita wajar (<=8)", bands.size in 2..8, "${bands.size}")
    check("ada pita dekat 800", bands.any { abs(ln(it.f / 800f)) < 0.2f })
    check("ada pita dekat 2500", bands.any { abs(ln(it.f / 2500f)) < 0.25f })

    // 3) toleransi lebih longgar -> pita lebih sedikit
    val loose = Fitter.fit(t, lo, hi, fs.toFloat(), 4f, 24)
    check("toleransi longgar = pita lebih sedikit/sama", loose.size <= bands.size, "${loose.size}")

    // 4) rantai EQ: tanpa geseran kosong; setelah geser, respons = selisih kurva
    check("tanpa geseran rantai kosong", Curves.chain(bands, fs.toFloat()).isEmpty())
    val b = bands[0]; b.g += 6f; b.f *= 1.2f
    val ch = Curves.chain(bands, fs.toFloat())
    val delta = FloatArray(Grid.N); Curves.delta(bands, resp, delta)
    // hitung respons rantai nyata langsung dari koefisien
    var maxd = 0f
    for (i in 0 until Grid.N) {
        val w = 2 * PI * Grid.freqs[i] / fs
        var db = 0.0
        for (c in ch) {
            val nr = c[0] + c[1] * cos(w) + c[2] * cos(2 * w); val ni = c[1] * sin(w) + c[2] * sin(2 * w)
            val dr = 1 + c[3] * cos(w) + c[4] * cos(2 * w); val di = c[3] * sin(w) + c[4] * sin(2 * w)
            db += 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
        }
        maxd = max(maxd, abs(db.toFloat() - delta[i]))
    }
    check("rantai nyata = selisih kurva", maxd < 0.01f, "%.4f".format(maxd))
    b.reset()
    check("reset mengembalikan rantai kosong", Curves.chain(bands, fs.toFloat()).isEmpty())

    // 5) pembaca WAV: 16 bit stereo, 24 bit mono, float32
    fun wavBytes(tag: Int, chn: Int, bits: Int, frames: Int, gen: (Int, Int) -> Double): ByteArray {
        val bps = bits / 8; val dataLen = frames * chn * bps
        val bb = java.nio.ByteBuffer.allocate(44 + dataLen).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + dataLen); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(tag.toShort()); bb.putShort(chn.toShort())
        bb.putInt(44100); bb.putInt(44100 * chn * bps); bb.putShort((chn * bps).toShort()); bb.putShort(bits.toShort())
        bb.put("data".toByteArray()); bb.putInt(dataLen)
        for (i in 0 until frames) for (c in 0 until chn) {
            val v = gen(i, c)
            when {
                tag == 3 -> bb.putFloat(v.toFloat())
                bits == 16 -> bb.putShort((v * 32767).roundToInt().toShort())
                bits == 24 -> { val q = (v * 8388607).roundToInt(); bb.put(q.toByte()); bb.put((q shr 8).toByte()); bb.put((q shr 16).toByte()) }
            }
        }
        return bb.array()
    }
    val g = { i: Int, c: Int -> 0.5 * sin(2 * PI * 440 * i / 44100.0) * (if (c == 0) 1.0 else 0.5) }
    for ((tag, chn, bits) in listOf(Triple(1, 2, 16), Triple(1, 1, 24), Triple(3, 2, 32))) {
        val w = WavReader.read(java.io.ByteArrayInputStream(wavBytes(tag, chn, bits, 4410, g)))
        var mx = 0
        for (i in 0 until w.frames) mx = max(mx, abs(w.data[i * w.ch].toInt()))
        check("WAV tag$tag ${chn}ch ${bits}bit", w.fs == 44100 && w.ch == chn && w.frames == 4410 && abs(mx - 16384) < 60, "mx=$mx")
    }

    // 6) spektrogram: harmonik 200 Hz tampil sebagai garis di kelipatan 200; EQ mengubah terang, bukan letak
    run {
        val fsx = 48000; val len = fsx * 3
        val dt = ShortArray(len)
        for (i in 0 until len) {
            var v = 0.0
            for (k in 1..15) v += (0.3 / k) * sin(2 * PI * 200.0 * k * i / fsx)
            dt[i] = (v * 32767).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        val a = Spectrogram.compute(dt, 1, fsx, 0, len, 5000f, null)!!
        val bnd = listOf(Band(600f, 3f, 9f, 600f, 3f, 0f))   // pita manual +9 dB di 600 (g0=0, jadi dipasang)
        val ch2 = Curves.chain(bnd, fsx.toFloat())
        val b = Spectrogram.compute(dt, 1, fsx, 0, len, 5000f, ch2)!!
        fun peakBin(sp: Spectro, f: Int, hz: Float): Int {
            val c = (hz / sp.binHz).roundToInt(); var best = c; var bv = -1e9f
            for (k in c - 3..c + 3) { val v = sp.db[f * sp.bins + k]; if (v > bv) { bv = v; best = k } }
            return best
        }
        var okPos = true
        for (k in 1..10) { val pk = peakBin(a, 5, 200f * k); if (abs(pk * a.binHz - 200f * k) > a.binHz * 1.01f) okPos = false }
        check("garis harmonik di kelipatan 200 Hz", okPos)
        var okPos2 = true
        for (k in 1..10) { val pk = peakBin(b, 5, 200f * k); if (abs(pk * b.binHz - 200f * k) > b.binHz * 1.01f) okPos2 = false }
        check("setelah EQ letak garis tidak bergeser", okPos2)
        val l1 = a.db[5 * a.bins + peakBin(a, 5, 600f)]; val l2 = b.db[5 * b.bins + peakBin(b, 5, 600f)]
        check("EQ menerangkan garis 600 Hz sekitar +9 dB", abs((l2 - l1) - 9f) < 1f, "%.2f".format(l2 - l1))
        val l3 = a.db[5 * a.bins + peakBin(a, 5, 1400f)]; val l4 = b.db[5 * b.bins + peakBin(b, 5, 1400f)]
        check("garis jauh dari pita nyaris tak berubah", abs(l4 - l3) < 1.5f, "%.2f".format(l4 - l3))
    }
    println(if (failed == 0) "SEMUA LULUS" else "GAGAL: $failed")
}
