package com.polemarxos.spectrogram.dsp

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** Settings of the live view. */
data class LiveOptions(
    val fftSize: Int = 4096,
    val minHz: Double = 30.0,
    val maxHz: Double = 16000.0,
    val scale: FreqScale = FreqScale.Log,
    val colorMap: ColorMap = ColorMap.Magma,
    /** Level shown with the brightest colour, in dBFS. Lower = more sensitive. */
    val topDb: Double = -20.0,
    val rangeDb: Double = 80.0,
    /** Columns per second (scroll speed). */
    val columnsPerSecond: Int = 60,
)

/**
 * Turns a stream of microphone samples into spectrogram columns. Pure Kotlin (unit tested).
 * Each column is [height] ARGB pixels, top = highest frequency.
 */
class LiveSpectrum(val o: LiveOptions, val sampleRate: Int, val height: Int) {
    private val n = o.fftSize
    private val fft = Fft(n)
    private val window = Fft.hann(n)
    private val ring = FloatArray(n)
    private var ringPos = 0
    private var filled = 0
    private val hop = max(64, sampleRate / o.columnsPerSecond)
    private var sinceLast = 0
    private val re = DoubleArray(n)
    private val im = DoubleArray(n)
    private val mag = DoubleArray(n / 2 + 1)
    private val rows = FloatArray(height)
    private val map = Converters.BinMap(height, n, sampleRate, o.minHz, o.maxHz.coerceAtMost(sampleRate / 2.0), o.scale, false)
    private val palette = ColorMaps.palette(o.colorMap)
    private val loBin = (o.minHz * n / sampleRate).toInt().coerceIn(1, n / 2)
    private val hiBin = (o.maxHz * n / sampleRate).toInt().coerceIn(loBin, n / 2 - 1)
    val column = IntArray(height)
    /** Colour index 0..255 of each row of the last column (0 = at or below the floor). */
    val levels = IntArray(height)

    /** Loudest frequency of the last column (Hz) and its level (dBFS). */
    var peakHz = 0.0; private set
    var peakDb = -200.0; private set
    /** Overall level of the last column (dBFS, RMS of the window). */
    var levelDb = -200.0; private set

    /** Adds samples (-1..1); calls [onColumn] for every finished column ([column] holds the pixels). */
    fun push(samples: FloatArray, count: Int, onColumn: () -> Unit) {
        for (i in 0 until count) {
            ring[ringPos] = samples[i]
            ringPos = (ringPos + 1) % n
            if (filled < n) filled++
            if (++sinceLast >= hop && filled == n) {
                sinceLast = 0
                analyse()
                onColumn()
            }
        }
    }

    /** Magnitude (linear) → 0..255 colour index. */
    fun levelIndex(m: Double): Int {
        val db = 20 * log10(max(m * 4.0 / n, 1e-12))
        val lv = 1.0 - (o.topDb - db) / o.rangeDb
        return (lv.coerceIn(0.0, 1.0) * 255).roundToInt()
    }

    private fun analyse() {
        var sumSq = 0.0
        for (k in 0 until n) {
            val s = ring[(ringPos + k) % n].toDouble()
            sumSq += s * s
            re[k] = s * window[k]
            im[k] = 0.0
        }
        levelDb = 10 * log10(max(sumSq / n, 1e-20))
        fft.transform(re, im)
        for (k in 0..n / 2) mag[k] = kotlin.math.sqrt(re[k] * re[k] + im[k] * im[k])
        map.sample(mag, rows)
        for (r in 0 until height) { val li = levelIndex(rows[r].toDouble()); levels[r] = li; column[r] = palette[li] }

        var best = loBin
        for (k in loBin..hiBin) if (mag[k] > mag[best]) best = k
        val a = mag[best - 1]; val b = mag[best]; val c = mag[best + 1]
        val den = a - 2 * b + c
        val shift = if (den != 0.0) (0.5 * (a - c) / den).coerceIn(-0.5, 0.5) else 0.0
        peakHz = (best + shift) * sampleRate / n
        peakDb = 20 * log10(max(b * 4.0 / n, 1e-12))
    }
}
