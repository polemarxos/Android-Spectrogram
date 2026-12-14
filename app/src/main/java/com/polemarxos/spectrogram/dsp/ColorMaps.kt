package com.polemarxos.spectrogram.dsp

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

enum class ColorMap { Magma, Inferno, Viridis, Fire, Rainbow, Grayscale }

/** 256-entry ARGB palettes, the same as the Windows Spectrogram app. */
object ColorMaps {
    private val viridis = intArrayOf(68, 1, 84, 71, 44, 122, 59, 81, 139, 44, 113, 142, 33, 144, 141, 39, 173, 129, 92, 200, 99, 170, 220, 50, 253, 231, 37)
    private val magma = intArrayOf(0, 0, 4, 28, 16, 68, 79, 18, 123, 129, 37, 129, 181, 54, 122, 229, 80, 100, 251, 135, 97, 254, 194, 135, 252, 253, 191)
    private val inferno = intArrayOf(0, 0, 4, 31, 12, 72, 85, 15, 109, 136, 34, 106, 186, 54, 85, 227, 89, 51, 249, 140, 10, 249, 201, 50, 252, 255, 164)

    private val cache = HashMap<ColorMap, IntArray>()

    fun argb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    @Synchronized
    fun palette(kind: ColorMap): IntArray = cache.getOrPut(kind) { build(kind) }

    private fun stops(s: IntArray): IntArray {
        val n = s.size / 3
        return IntArray(256) { i ->
            val p = i / 255.0 * (n - 1)
            val k = min(floor(p).toInt(), n - 2)
            val f = p - k
            fun c(o: Int) = (s[3 * k + o] + (s[3 * k + 3 + o] - s[3 * k + o]) * f).roundToInt()
            argb(c(0), c(1), c(2))
        }
    }

    private fun build(kind: ColorMap): IntArray = when (kind) {
        ColorMap.Viridis -> stops(viridis)
        ColorMap.Magma -> stops(magma)
        ColorMap.Inferno -> stops(inferno)
        ColorMap.Grayscale -> IntArray(256) { argb(it, it, it) }
        ColorMap.Fire -> IntArray(256) {
            val v = it / 255.0
            argb((v * 3).coerceIn(0.0, 1.0).times(255).toInt(), (v * 3 - 1).coerceIn(0.0, 1.0).times(255).toInt(),
                (v * 3 - 2).coerceIn(0.0, 1.0).times(255).toInt())
        }
        ColorMap.Rainbow -> IntArray(256) { val v = it / 255.0; hsv((1 - v) * 240, 1.0, min(1.0, v * 4)) }
    }

    private fun hsv(h: Double, s: Double, v: Double): Int {
        val c = v * s
        val x = c * (1 - abs((h / 60) % 2 - 1))
        val m = v - c
        val (r, g, b) = when (floor(h / 60).toInt() % 6) {
            0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
        }
        return argb(((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt())
    }
}
