package com.polemarxos.spectrogram.dsp

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class FreqScale { Linear, Log }

class CancelledException : RuntimeException("Cancelled")

/** Image >> Sound settings (same meaning as in the Windows app). */
data class ImageToSoundOptions(
    val seconds: Double = 10.0,
    val sampleRate: Int = 44100,
    val minHz: Double = 100.0,
    val maxHz: Double = 12000.0,
    val rows: Int = 256,
    val scale: FreqScale = FreqScale.Linear,
    val invert: Boolean = false,
    val colorMode: Boolean = false,
)

/** Sound >> Image settings. */
data class SoundToImageOptions(
    val fftSize: Int = 2048,
    val minHz: Double = 20.0,
    val maxHz: Double = 12000.0,
    val width: Int = 1024,
    val height: Int = 512,
    val scale: FreqScale = FreqScale.Linear,
    val decibel: Boolean = true,
    val rangeDb: Double = 70.0,
    val colorMap: ColorMap = ColorMap.Magma,
    val colorMode: Boolean = false,
)

/** An ARGB picture (row-major, top row first). */
class Picture(val width: Int, val height: Int, val argb: IntArray)

object Converters {
    const val MAX_SECONDS = 600

    /** Row 0 = top of the picture. Returns 0 (lowest frequency) .. 1 (highest). */
    fun rowToT(v: Int, total: Int, cellCentered: Boolean): Double =
        if (cellCentered) 1.0 - (v + 0.5) / total else (total - 1 - v) / (total - 1).toDouble()

    fun frequencyAt(t: Double, fMin: Double, fMax: Double, scale: FreqScale): Double =
        if (scale == FreqScale.Linear) fMin + t * (fMax - fMin) else fMin * (fMax / fMin).pow(t)

    /** Inverse of [frequencyAt]. */
    fun tOf(f: Double, fMin: Double, fMax: Double, scale: FreqScale): Double =
        if (scale == FreqScale.Linear) (f - fMin) / (fMax - fMin) else ln(f / fMin) / ln(fMax / fMin)

    private fun threads() = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

    /**
     * IMAGE >> SOUND. [pic] must already be resized to (columns x o.rows).
     * X = time, Y = frequency (top = high), brightness = loudness.
     * Colour mode: three bands, top to bottom Blue, Green, Red.
     */
    fun imageToSound(
        pic: Picture, o: ImageToSoundOptions,
        progress: (Int) -> Unit = {}, cancelled: () -> Boolean = { false },
    ): FloatArray {
        val rate = o.sampleRate
        val total = (o.seconds * rate).roundToInt()
        require(total >= 1) { "The duration is too short." }
        require(o.seconds <= MAX_SECONDS) { "The duration is too long (the limit is $MAX_SECONDS seconds)." }
        val cols = pic.width
        val h = pic.height
        val rows = if (o.colorMode) h * 3 else h

        // Amplitude grid [row][col]
        val grid = Array(rows) { FloatArray(cols) }
        for (y in 0 until h) for (x in 0 until cols) {
            val p = pic.argb[y * cols + x]
            var r = ((p shr 16) and 0xff) / 255f
            var g = ((p shr 8) and 0xff) / 255f
            var b = (p and 0xff) / 255f
            if (o.invert) { r = 1 - r; g = 1 - g; b = 1 - b }
            if (o.colorMode) {
                grid[y][x] = b; grid[h + y][x] = g; grid[2 * h + y][x] = r
            } else grid[y][x] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Each worker keeps one full-length buffer: limit workers to ~256 MB of buffers.
        val workers = min(threads(), max(1, (256_000_000L / (total * 4L)).toInt()))
        val next = AtomicInteger(0)
        val done = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(workers)
        val parts = try {
            pool.invokeAll((0 until workers).map {
                Callable {
                    val local = FloatArray(total)
                    while (true) {
                        val r = next.getAndIncrement()
                        if (r >= rows) break
                        if (cancelled()) throw CancelledException()
                        synthRow(grid[r], local, total, frequencyAt(rowToT(r, rows, o.colorMode), o.minHz, o.maxHz, o.scale), rate, r)
                        progress(done.incrementAndGet() * 95 / rows)
                    }
                    local
                }
            }).map { f ->
                try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
            }
        } finally {
            pool.shutdownNow()
        }

        val mix = parts[0]
        for (p in 1 until parts.size) { val a = parts[p]; for (i in 0 until total) mix[i] += a[i] }
        var peak = 0f
        for (v in mix) peak = max(peak, abs(v))
        if (peak < 1e-9f) throw IllegalStateException("The picture is completely black, so there is nothing to play. Try Invert.")
        val gain = 0.9f / peak
        for (i in 0 until total) mix[i] *= gain
        progress(100)
        return mix
    }

    /** One frequency row: a sine whose loudness follows the row's brightness (linearly between columns). */
    private fun synthRow(lum: FloatArray, out: FloatArray, total: Int, freq: Double, rate: Int, seed: Int) {
        val cols = lum.size
        var rowMax = 0f
        for (v in lum) rowMax = max(rowMax, v)
        if (rowMax < 0.002f) return
        val dphi = 2 * PI * freq / rate
        val c = cos(dphi)
        val s = sin(dphi)
        val phase0 = java.util.Random(seed * 7919L + 13).nextDouble() * 2 * PI
        var x = cos(phase0)
        var y = sin(phase0)
        for (col in 0 until cols) {
            val s0 = (col.toLong() * total / cols).toInt()
            val s1 = ((col + 1).toLong() * total / cols).toInt()
            val len = s1 - s0
            if (len <= 0) continue
            val a0 = lum[col].toDouble()
            val a1 = lum[min(col + 1, cols - 1)].toDouble()
            if (a0 < 0.001 && a1 < 0.001) {
                val ang = dphi * len
                val ca = cos(ang); val sa = sin(ang)
                val nx = x * ca - y * sa; y = x * sa + y * ca; x = nx
            } else {
                val da = (a1 - a0) / len
                var a = a0
                for (i in s0 until s1) {
                    out[i] += (a * y).toFloat()
                    val nx = x * c - y * s; y = x * s + y * c; x = nx
                    a += da
                }
            }
            val k = 1.0 / sqrt(x * x + y * y) // keep the oscillator on the unit circle
            x *= k; y *= k
        }
    }

    /** SOUND >> IMAGE: short-time Fourier transform drawn as a picture. */
    fun soundToImage(
        sound: Sound, o: SoundToImageOptions,
        progress: (Int) -> Unit = {}, cancelled: () -> Boolean = { false },
    ): Picture {
        val n = o.fftSize
        val half = n / 2
        val cols = o.width
        val outH = o.height
        val rows = if (o.colorMode) outH * 3 else outH
        val samples = sound.samples
        val rate = sound.sampleRate
        val map = BinMap(rows, n, rate, o.minHz, o.maxHz, o.scale, o.colorMode)
        val window = Fft.hann(n)

        val mag = Array(cols) { FloatArray(rows) }
        val next = AtomicInteger(0)
        val done = AtomicInteger(0)
        val workers = threads()
        val pool = Executors.newFixedThreadPool(workers)
        try {
            pool.invokeAll((0 until workers).map {
                Callable {
                    val fft = Fft(n)
                    val re = DoubleArray(n); val im = DoubleArray(n); val m = DoubleArray(half + 1)
                    while (true) {
                        val c = next.getAndIncrement()
                        if (c >= cols) break
                        if (cancelled()) throw CancelledException()
                        val center = floor((c + 0.5) * samples.size / cols).toLong()
                        val start = center - half
                        for (k in 0 until n) {
                            val idx = start + k
                            re[k] = if (idx >= 0 && idx < samples.size) samples[idx.toInt()] * window[k] else 0.0
                            im[k] = 0.0
                        }
                        fft.transform(re, im)
                        for (k in 0..half) m[k] = sqrt(re[k] * re[k] + im[k] * im[k])
                        map.sample(m, mag[c])
                        progress(done.incrementAndGet() * 90 / cols)
                    }
                    Unit
                }
            }).forEach { f -> try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } }
        } finally {
            pool.shutdownNow()
        }

        var peak = 0f
        for (col in mag) for (v in col) peak = max(peak, v)
        if (peak <= 0f) peak = 1f
        fun level(v: Float): Int {
            val norm = v / peak
            val lv = if (o.decibel) 1.0 + 20.0 * log10(max(norm.toDouble(), 1e-12)) / o.rangeDb else norm.toDouble()
            return (lv.coerceIn(0.0, 1.0) * 255).roundToInt()
        }
        val pal = ColorMaps.palette(o.colorMap)
        val px = IntArray(cols * outH)
        for (y in 0 until outH) for (c in 0 until cols) {
            px[y * cols + c] = if (o.colorMode)
                ColorMaps.argb(level(mag[c][2 * outH + y]), level(mag[c][outH + y]), level(mag[c][y]))
            else pal[level(mag[c][y])]
        }
        progress(100)
        return Picture(cols, outH, px)
    }

    /** Which FFT bins feed each picture row (max of the bins, or interpolated when a row is narrower than a bin). */
    class BinMap(val rows: Int, n: Int, rate: Int, fMin: Double, fMax: Double, scale: FreqScale, cellCentered: Boolean) {
        private val half = n / 2
        private val i0 = IntArray(rows)
        private val i1 = IntArray(rows)
        private val pos = DoubleArray(rows)

        init {
            val dt = if (cellCentered) 0.5 / rows else 0.5 / (rows - 1)
            for (r in 0 until rows) {
                val t = rowToT(r, rows, cellCentered)
                val bLo = frequencyAt(max(0.0, t - dt), fMin, fMax, scale) * n / rate
                val bHi = frequencyAt(min(1.0, t + dt), fMin, fMax, scale) * n / rate
                i0[r] = ceil(bLo).toInt().coerceIn(0, half)
                i1[r] = floor(bHi).toInt().coerceIn(0, half)
                pos[r] = (bLo + bHi) / 2
            }
        }

        fun sample(m: DoubleArray, out: FloatArray) {
            for (r in 0 until rows) {
                var v: Double
                if (i1[r] >= i0[r]) {
                    v = 0.0
                    for (k in i0[r]..i1[r]) if (m[k] > v) v = m[k]
                } else {
                    val p = pos[r].coerceIn(0.0, half.toDouble())
                    val ip = floor(p).toInt().coerceIn(0, half)
                    val ip2 = min(ip + 1, half)
                    val fr = p - floor(p)
                    v = m[ip] * (1 - fr) + m[ip2] * fr
                }
                out[r] = v.toFloat()
            }
        }
    }
}

/** Musical note names for the live read-out. */
object Notes {
    private val names = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    /** 440 → "A4", 445 → "A4 +20¢". Null outside the piano-ish range. */
    fun name(freq: Double): String? {
        if (freq < 16 || freq > 20000) return null
        val midi = 69 + 12 * ln(freq / 440.0) / ln(2.0)
        val nearest = midi.roundToInt()
        val cents = ((midi - nearest) * 100).roundToInt()
        val base = names[((nearest % 12) + 12) % 12] + (nearest / 12 - 1)
        return if (abs(cents) < 5) base else base + (if (cents > 0) " +$cents¢" else " −${-cents}¢")
    }

    fun hz(f: Double): String = if (f >= 1000) String.format(java.util.Locale.US, "%.2f kHz", f / 1000) else "${f.roundToInt()} Hz"
}
