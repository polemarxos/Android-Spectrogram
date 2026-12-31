package com.polemarxos.spectrogram.dsp

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Combining sounds: used to hide a picture inside a song (same as the Windows app). */
object AudioTools {
    /** Linear-interpolation sample rate conversion. */
    fun resample(src: FloatArray, srcRate: Int, dstRate: Int): FloatArray {
        if (srcRate == dstRate || src.size < 2) return src.copyOf()
        val n = max(1L, src.size.toLong() * dstRate / srcRate).toInt()
        val ratio = srcRate / dstRate.toDouble()
        return FloatArray(n) { i ->
            val p = i * ratio
            val i0 = min(floor(p).toInt(), src.size - 1)
            val i1 = min(i0 + 1, src.size - 1)
            val f = p - floor(p)
            (src[i0] * (1.0 - f) + src[i1] * f).toFloat()
        }
    }

    /**
     * Mixes the picture sound over the music. The music is looped or cut to the picture's length.
     * [pictureLevel] 0..1 is the loudness of the picture sound relative to the music.
     */
    fun mixPictureIntoMusic(picture: FloatArray, music: FloatArray, pictureLevel: Double): FloatArray {
        val n = picture.size
        var peakMusic = 0f
        for (i in 0 until min(n, music.size)) peakMusic = max(peakMusic, abs(music[i]))
        val musicGain = if (peakMusic > 1e-6f) 0.7f / peakMusic else 0f
        val out = FloatArray(n)
        var peak = 0f
        for (i in 0 until n) {
            val m = if (music.isNotEmpty()) music[i % music.size] * musicGain else 0f
            val v = m + picture[i] * pictureLevel.toFloat()
            out[i] = v
            peak = max(peak, abs(v))
        }
        if (peak > 1e-6f) { val g = 0.9f / peak; for (i in 0 until n) out[i] *= g }
        return out
    }
}
