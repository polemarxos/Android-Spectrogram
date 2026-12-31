package com.polemarxos.spectrogram.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.polemarxos.spectrogram.dsp.AxisTicks
import com.polemarxos.spectrogram.dsp.ColorMaps
import com.polemarxos.spectrogram.dsp.Converters
import com.polemarxos.spectrogram.dsp.SoundToImageOptions
import kotlin.math.max

/** Adds frequency and time axes and a colour legend around a spectrogram, for saving (like the Windows app). */
object Axes {
    fun compose(src: Bitmap, o: SoundToImageOptions, durationSec: Double): Bitmap {
        val showBar = !o.colorMode
        val mL = 92; val mT = 30; val mB = 62; val mR = if (showBar) 124 else 28
        val w = src.width; val h = src.height
        val dur = max(durationSec, 0.001)
        val out = Bitmap.createBitmap(w + mL + mR, h + mT + mB, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        c.drawBitmap(src, mL.toFloat(), mT.toFloat(), null)

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 15f }
        val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 16f; typeface = Typeface.DEFAULT_BOLD }
        val line = Paint().apply { color = Color.BLACK; strokeWidth = 1.5f; style = Paint.Style.STROKE }
        c.drawRect(mL - 1f, mT - 1f, mL + w + 0.5f, mT + h + 0.5f, line)

        // Time axis
        for (t in AxisTicks.times(dur, w)) {
            val x = (mL + t / dur * w).toFloat().coerceAtMost((mL + w).toFloat())
            c.drawLine(x, (mT + h).toFloat(), x, mT + h + 6f, line)
            val s = AxisTicks.timeLabel(t, dur)
            c.drawText(s, x - text.measureText(s) / 2, mT + h + 24f, text)
        }
        val timeTitle = if (dur >= 120) "Time (minutes:seconds)" else "Time (seconds)"
        c.drawText(timeTitle, mL + (w - title.measureText(timeTitle)) / 2, mT + h + 50f, title)

        // Frequency axis
        if (!o.colorMode) {
            for (f in AxisTicks.frequencies(o.minHz, o.maxHz, o.scale, h)) {
                val y = (mT + (1 - Converters.tOf(f, o.minHz, o.maxHz, o.scale)) * (h - 1) + 0.5).toFloat()
                c.drawLine(mL - 6f, y, mL.toFloat(), y, line)
                val s = AxisTicks.freqLabel(f)
                c.drawText(s, mL - 10f - text.measureText(s), y + text.textSize * 0.35f, text)
            }
        }
        rotated(c, if (o.colorMode) "Image rows (RGB colour mode)" else "Frequency", title, 20f, mT + h / 2f)

        // Colour legend
        if (showBar) {
            val pal = ColorMaps.palette(o.colorMap)
            val x = mL + w + 22; val barW = 20
            val p = Paint()
            for (i in 0 until h) {
                val level = 1.0 - i / max(1.0, (h - 1).toDouble())
                p.color = pal[(level * 255).toInt().coerceIn(0, 255)]
                c.drawRect(x.toFloat(), (mT + i).toFloat(), (x + barW).toFloat(), (mT + i + 1).toFloat(), p)
            }
            c.drawRect(x - 1f, mT - 1f, x + barW + 0.5f, mT + h + 0.5f, line)
            c.drawText("Level", x - 2f, mT - 9f, title)
            if (o.decibel) {
                val range = max(1.0, o.rangeDb)
                val step = if (range <= 30) 5 else if (range <= 60) 10 else 20
                var db = 0
                while (db >= -range) {
                    val y = (mT + (1 - (1 + db / range)) * (h - 1) + 0.5).toFloat()
                    c.drawLine((x + barW).toFloat(), y, x + barW + 5f, y, line)
                    c.drawText("$db dB", x + barW + 8f, y + 5f, text)
                    db -= step
                }
            } else for (v in doubleArrayOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
                val y = (mT + (1 - v) * (h - 1) + 0.5).toFloat()
                c.drawLine((x + barW).toFloat(), y, x + barW + 5f, y, line)
                c.drawText(String.format(java.util.Locale.US, "%.2f", v), x + barW + 8f, y + 5f, text)
            }
        }
        return out
    }

    private fun rotated(c: Canvas, s: String, p: Paint, x: Float, yCenter: Float) {
        c.save()
        c.translate(x, yCenter + p.measureText(s) / 2)
        c.rotate(-90f)
        c.drawText(s, 0f, 0f, p)
        c.restore()
    }
}
