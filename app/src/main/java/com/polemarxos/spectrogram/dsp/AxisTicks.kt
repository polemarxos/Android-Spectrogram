package com.polemarxos.spectrogram.dsp

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Tick positions and labels for the axes of a saved spectrogram (same rules as the Windows app). */
object AxisTicks {
    fun niceStep(raw: Double): Double {
        if (raw <= 0) return 1.0
        val mag = 10.0.pow(floor(log10(raw)))
        val f = raw / mag
        val n = when { f <= 1 -> 1.0; f <= 2 -> 2.0; f <= 5 -> 5.0; else -> 10.0 }
        return n * mag
    }

    fun frequencies(fMin: Double, fMax: Double, scale: FreqScale, heightPx: Int): List<Double> {
        val res = ArrayList<Double>()
        if (fMax <= fMin) return res
        if (scale == FreqScale.Log) {
            var p = floor(log10(fMin))
            while (10.0.pow(p) <= fMax) {
                for (m in doubleArrayOf(1.0, 2.0, 5.0)) {
                    val f = m * 10.0.pow(p)
                    if (f in fMin..fMax) res.add(f)
                }
                p += 1
            }
        } else {
            val step = niceStep((fMax - fMin) / max(2.0, heightPx / 48.0))
            var f = ceil(fMin / step) * step
            while (f <= fMax + step * 0.001) { res.add(f); f += step }
        }
        return res
    }

    fun times(duration: Double, widthPx: Int): List<Double> {
        val dur = max(duration, 0.001)
        val step = niceStep(dur / max(2.0, widthPx / 100.0))
        val res = ArrayList<Double>()
        var t = 0.0
        while (t <= dur + step * 0.001) { res.add(t); t += step }
        return res
    }

    fun freqLabel(f: Double): String =
        if (f >= 1000) trim(f / 1000) + " kHz" else trim(f) + " Hz"

    fun timeLabel(t: Double, total: Double): String {
        if (total >= 120) { val s = t.roundToInt(); return String.format(Locale.US, "%d:%02d", s / 60, s % 60) }
        return trim(t)
    }

    private fun trim(v: Double): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
}
