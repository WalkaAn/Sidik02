package com.example.sidiksuara

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.max
import kotlin.math.min

/**
 * Pemutar WAV dengan EQ parametrik nyata (rantai biquad). Rantai bisa diganti saat memutar (geser pita = langsung terdengar).
 * v0.2: bisa memutar satu potongan berulang (rentang) dan kecepatan putar 0.5x - 2x
 * (nada dan waktu berubah bersamaan; pembacaan dengan interpolasi linear, sebelum EQ).
 * Menyediakan cuplikan terakhir sebelum dan sesudah EQ untuk grafik langsung.
 */
class Player(private val onEnded: () -> Unit) {
    @Volatile var wav: Wav? = null
        private set
    @Volatile var posFrames = 0
    @Volatile var loop = false
    @Volatile var eqOn = true
    @Volatile var rate = 1.0f
    @Volatile var rangeStart = -1
    @Volatile var rangeEnd = -1
    @Volatile var playing = false
        private set

    val rangeOn: Boolean get() = rangeStart >= 0 && rangeEnd > rangeStart

    private class Chain(val coefs: List<DoubleArray>)
    @Volatile private var chain = Chain(emptyList())
    @Volatile private var chainVersion = 0

    val tapN = Spec.FFT_N
    private val tapPre = FloatArray(tapN)
    private val tapPost = FloatArray(tapN)
    @Volatile private var tapPos = 0

    private var thread: Thread? = null
    @Volatile private var stopFlag = false

    fun load(w: Wav) {
        stop()
        wav = w
        posFrames = 0
        rangeStart = -1
        rangeEnd = -1
    }

    fun setRange(a: Int, b: Int) {
        rangeStart = a
        rangeEnd = b
    }

    fun clearRange() {
        rangeStart = -1
        rangeEnd = -1
    }

    fun setChain(c: List<DoubleArray>) {
        chain = Chain(c)
        chainVersion++
    }

    /** Salinan cuplikan terakhir (urut waktu). */
    fun snapshot(pre: FloatArray, post: FloatArray) {
        val p = tapPos
        for (i in 0 until tapN) {
            val idx = (p + i) % tapN
            pre[i] = tapPre[idx]
            post[i] = tapPost[idx]
        }
    }

    fun play() {
        val w = wav ?: return
        if (playing) return
        if (rangeOn) {
            if (posFrames < rangeStart || posFrames >= rangeEnd) posFrames = rangeStart
        } else if (posFrames >= w.frames) posFrames = 0
        stopFlag = false
        playing = true
        thread = Thread({ run(w) }, "pemutar").also { it.start() }
    }

    fun pause() {
        stopFlag = true
        thread?.join(1500)
        thread = null
        playing = false
    }

    fun stop() {
        pause()
    }

    private fun run(w: Wav) {
        val chOut = w.ch
        val mask = if (chOut == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(w.fs, mask, AudioFormat.ENCODING_PCM_16BIT)
        val block = 1024
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(w.fs).setChannelMask(mask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                )
                .setBufferSizeInBytes(max(minBuf, block * chOut * 2 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            playing = false
            return
        }
        track.play()

        var ver = -1
        var states = emptyArray<DoubleArray>() // per biquad per kanal: z1,z2
        var cf = emptyList<DoubleArray>()
        val out = ShortArray(block * chOut)
        val x = DoubleArray(chOut)
        var ended = false
        var pd = posFrames.toDouble()
        var lastWritten = posFrames

        while (!stopFlag) {
            if (posFrames != lastWritten) { pd = posFrames.toDouble(); lastWritten = posFrames }
            if (ver != chainVersion) {
                val c = chain
                // kalau jumlah biquad sama, state dipertahankan (tanpa klik); kalau beda, mulai bersih
                if (c.coefs.size != cf.size) states = Array(c.coefs.size * chOut) { DoubleArray(2) }
                cf = c.coefs
                ver = chainVersion
            }
            val useEq = eqOn && cf.isNotEmpty()
            val step = rate.toDouble().coerceIn(0.25, 4.0)
            val rs = rangeStart
            val re = rangeEnd
            val ranged = rs >= 0 && re > rs
            val endF = if (ranged) min(re, w.frames) else w.frames
            val startF = if (ranged) rs else 0
            val wrap = loop || ranged
            var n = 0
            while (n < block) {
                if (pd >= endF - 1) {
                    if (wrap) pd = startF.toDouble() else { ended = true; break }
                }
                val i0 = pd.toInt()
                val fr = pd - i0
                val i1 = min(i0 + 1, w.frames - 1)
                var mono = 0.0
                for (c in 0 until chOut) {
                    val a = w.data[i0 * chOut + c].toDouble()
                    val b = w.data[i1 * chOut + c].toDouble()
                    val v = (a + (b - a) * fr) / 32768.0
                    x[c] = v
                    mono += v
                }
                val tp = tapPos
                tapPre[tp] = (mono / chOut).toFloat()
                var mo = 0.0
                for (c in 0 until chOut) {
                    var y = x[c]
                    if (useEq) {
                        for (k in cf.indices) {
                            val co = cf[k]
                            val st = states[k * chOut + c]
                            val o = co[0] * y + st[0]
                            st[0] = co[1] * y - co[3] * o + st[1]
                            st[1] = co[2] * y - co[4] * o
                            y = o
                        }
                    }
                    mo += y
                    out[n * chOut + c] = (y * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                }
                tapPost[tp] = (mo / chOut).toFloat()
                tapPos = (tp + 1) % tapN
                pd += step
                n++
            }
            if (n > 0) track.write(out, 0, n * chOut)
            val np = min(pd.toInt(), w.frames)
            posFrames = np
            lastWritten = np
            if (ended) break
        }
        try { track.stop() } catch (_: Exception) {}
        track.release()
        playing = false
        if (ended) {
            posFrames = 0
            onEnded()
        }
    }
}
