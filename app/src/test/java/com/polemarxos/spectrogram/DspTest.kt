package com.polemarxos.spectrogram

import com.polemarxos.spectrogram.dsp.ColorMap
import com.polemarxos.spectrogram.dsp.ColorMaps
import com.polemarxos.spectrogram.dsp.Converters
import com.polemarxos.spectrogram.dsp.Fft
import com.polemarxos.spectrogram.dsp.FreqScale
import com.polemarxos.spectrogram.dsp.ImageToSoundOptions
import com.polemarxos.spectrogram.dsp.LiveOptions
import com.polemarxos.spectrogram.dsp.LiveSpectrum
import com.polemarxos.spectrogram.dsp.Notes
import com.polemarxos.spectrogram.dsp.Picture
import com.polemarxos.spectrogram.dsp.Sound
import com.polemarxos.spectrogram.dsp.SoundToImageOptions
import com.polemarxos.spectrogram.dsp.Wav
import com.polemarxos.spectrogram.update.Versions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class DspTest {
    private fun sine(freq: Double, rate: Int, seconds: Double, amp: Double = 0.5) =
        FloatArray((rate * seconds).toInt()) { (amp * sin(2 * PI * freq * it / rate)).toFloat() }

    @Test fun fftFindsTheRightBin() {
        val n = 1024
        val fft = Fft(n)
        val re = DoubleArray(n) { sin(2 * PI * 37 * it / n) }
        val im = DoubleArray(n)
        fft.transform(re, im)
        val mags = (0..n / 2).map { hypot(re[it], im[it]) }
        assertEquals(37, mags.indices.maxBy { mags[it] })
        assertEquals(n / 2.0, mags[37], 1e-6)
    }

    @Test fun wavRoundTrip() {
        val s = sine(440.0, 8000, 0.25)
        val out = ByteArrayOutputStream()
        Wav.write(out, s, 8000)
        val back = Wav.read(out.toByteArray())
        assertNotNull(back)
        assertEquals(8000, back!!.sampleRate)
        assertEquals(s.size, back.samples.size)
        for (i in s.indices) assertEquals(s[i], back.samples[i], 1f / 16000)
    }

    /** 1.0.0 bug: Save WAV wrapped the file in a buffer that was never flushed, so the saved file stayed empty. */
    @Test fun wavWriteFlushesBufferedStreams() {
        val target = ByteArrayOutputStream()
        val s = sine(440.0, 8000, 0.5)
        Wav.write(target.buffered(), s, 8000) // the buffer itself is never flushed or closed here
        assertEquals(44 + s.size * 2, target.size())
        assertNotNull(Wav.read(target.toByteArray()))
    }

    @Test fun wavHeaderSizes() {
        val h = Wav.header(1000, 48000)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals("data", String(h, 36, 4))
    }

    @Test fun frequencyMappingIsInverse() {
        for (scale in FreqScale.entries) for (t in listOf(0.0, 0.25, 0.5, 1.0)) {
            val f = Converters.frequencyAt(t, 100.0, 10000.0, scale)
            assertEquals(t, Converters.tOf(f, 100.0, 10000.0, scale), 1e-9)
        }
    }

    /** A single bright row becomes a tone at that row's frequency. */
    @Test fun imageRowBecomesTone() {
        val rows = 64; val cols = 32
        val px = IntArray(rows * cols)
        val row = 20
        for (x in 0 until cols) px[row * cols + x] = ColorMaps.argb(255, 255, 255)
        val o = ImageToSoundOptions(seconds = 1.0, sampleRate = 16000, minHz = 200.0, maxHz = 6000.0, rows = rows)
        val samples = Converters.imageToSound(Picture(cols, rows, px), o)
        assertEquals(16000, samples.size)
        val expected = Converters.frequencyAt(Converters.rowToT(row, rows, false), 200.0, 6000.0, FreqScale.Linear)
        val n = 8192
        val fft = Fft(n)
        val re = DoubleArray(n) { samples[it + 4000].toDouble() * Fft.hann(n)[it] }
        val im = DoubleArray(n)
        fft.transform(re, im)
        val peakBin = (1 until n / 2).maxBy { hypot(re[it], im[it]) }
        assertEquals(expected, peakBin * 16000.0 / n, 16000.0 / n * 1.5)
    }

    @Test(expected = IllegalStateException::class)
    fun blackPictureIsRejected() {
        Converters.imageToSound(Picture(4, 8, IntArray(32) { ColorMaps.argb(0, 0, 0) }), ImageToSoundOptions(seconds = 0.1, rows = 8))
    }

    /** Picture → sound → picture brings the bright row back at the same height. */
    @Test fun roundTripKeepsThePicture() {
        val rows = 32; val cols = 16
        val px = IntArray(rows * cols)
        for (x in 0 until cols) px[10 * cols + x] = ColorMaps.argb(255, 255, 255)
        val io = ImageToSoundOptions(seconds = 2.0, sampleRate = 22050, minHz = 300.0, maxHz = 8000.0, rows = rows)
        val snd = Sound(Converters.imageToSound(Picture(cols, rows, px), io), io.sampleRate)
        val so = SoundToImageOptions(fftSize = 2048, minHz = 300.0, maxHz = 8000.0, width = 16, height = rows,
            decibel = false, colorMap = ColorMap.Grayscale)
        val pic = Converters.soundToImage(snd, so)
        val mid = cols / 2
        val brightest = (0 until rows).maxBy { pic.argb[it * pic.width + mid] and 0xff }
        assertEquals(10, brightest)
    }

    @Test fun liveSpectrumFindsPeak() {
        val rate = 48000
        val spec = LiveSpectrum(LiveOptions(fftSize = 4096, minHz = 50.0, maxHz = 10000.0), rate, 128)
        var columns = 0
        val s = sine(1000.0, rate, 0.5)
        spec.push(s, s.size) { columns++ }
        assertTrue(columns > 10)
        assertEquals(1000.0, spec.peakHz, 3.0)
        // 0.5 amplitude sine ≈ -6 dBFS
        assertEquals(-6.0, spec.peakDb, 1.5)
        assertTrue(spec.column.all { (it ushr 24) == 0xff })
    }

    @Test fun noteNames() {
        assertEquals("A4", Notes.name(440.0))
        assertEquals("C4", Notes.name(261.63))
        assertTrue(Notes.name(452.0)!!.startsWith("A4 +"))
        assertEquals("1.50 kHz", Notes.hz(1500.0))
    }

    @Test fun palettesHave256Colours() {
        for (m in ColorMap.entries) assertEquals(256, ColorMaps.palette(m).size)
        assertEquals(ColorMaps.argb(0, 0, 0), ColorMaps.palette(ColorMap.Grayscale)[0])
    }

    @Test fun resampleKeepsLengthRatio() {
        val s = sine(440.0, 22050, 1.0)
        val r = com.polemarxos.spectrogram.dsp.AudioTools.resample(s, 22050, 44100)
        assertEquals(44100, r.size)
        assertEquals(s[100], r[200], 1e-6f)
    }

    /** Hide in song: the result has the picture's length, the song is looped, and it never clips. */
    @Test fun mixLoopsTheSongAndKeepsThePicture() {
        val pic = sine(3000.0, 8000, 2.0, 0.9)
        val song = sine(200.0, 8000, 0.5, 0.3)
        val mixed = com.polemarxos.spectrogram.dsp.AudioTools.mixPictureIntoMusic(pic, song, 0.35)
        assertEquals(pic.size, mixed.size)
        assertTrue(mixed.all { abs(it) <= 0.9001f })
        // Both tones are in the mix
        val n = 4096; val fft = Fft(n)
        val re = DoubleArray(n) { mixed[it + 6000].toDouble() * Fft.hann(n)[it] }; val im = DoubleArray(n)
        fft.transform(re, im)
        fun mag(f: Double) = (f * n / 8000).toInt().let { hypot(re[it], im[it]) }
        assertTrue(mag(3000.0) > 50 * mag(1500.0))
        assertTrue(mag(200.0) > 50 * mag(1500.0))
    }

    @Test fun axisTicks() {
        assertEquals(listOf(100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0),
            com.polemarxos.spectrogram.dsp.AxisTicks.frequencies(100.0, 12000.0, FreqScale.Log, 512))
        val lin = com.polemarxos.spectrogram.dsp.AxisTicks.frequencies(0.0, 10000.0, FreqScale.Linear, 512)
        assertEquals(0.0, lin.first(), 0.0); assertEquals(10000.0, lin.last(), 0.0)
        assertEquals("12 kHz", com.polemarxos.spectrogram.dsp.AxisTicks.freqLabel(12000.0))
        assertEquals("2:05", com.polemarxos.spectrogram.dsp.AxisTicks.timeLabel(125.0, 300.0))
        assertEquals("1.5", com.polemarxos.spectrogram.dsp.AxisTicks.timeLabel(1.5, 10.0))
        assertEquals(0.0, com.polemarxos.spectrogram.dsp.AxisTicks.times(10.0, 1024).first(), 0.0)
    }

    @Test fun liveLevelsMatchColumn() {
        val spec = LiveSpectrum(LiveOptions(fftSize = 2048), 48000, 64)
        val s = sine(1000.0, 48000, 0.2)
        spec.push(s, s.size) {}
        assertTrue(spec.levels.any { it > 200 })
        val pal = ColorMaps.palette(ColorMap.Magma)
        for (r in 0 until 64) assertEquals(pal[spec.levels[r]], spec.column[r])
    }

    @Test fun updateChecksumIsFound() {
        val sums = "abc123  SHA256SUMS.txt\n0f9e8d7c  Spectrogram.apk\n"
        assertEquals("0f9e8d7c", com.polemarxos.spectrogram.update.Updater.expectedSha256(sums, "Spectrogram.apk"))
        assertEquals(null, com.polemarxos.spectrogram.update.Updater.expectedSha256(sums, "Other.apk"))
        val f = java.io.File.createTempFile("sha", ".bin"); f.writeText("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", com.polemarxos.spectrogram.update.Updater.sha256(f))
        f.delete()
    }

    @Test fun versionsCompareNumerically() {
        assertTrue(Versions.isNewer("1.10.0", "1.9.9"))
        assertTrue(!Versions.isNewer("1.0.0", "1.0.0"))
        assertEquals(0, Versions.compare("v1.2", "1.2.0"))
    }

    @Test fun changesMatchesVersion() {
        val gradle = java.io.File("build.gradle.kts").readText()
        val version = Regex("""val appVersion = "([0-9.]+)"""").find(gradle)!!.groupValues[1]
        val changes = java.io.File("../CHANGES.md").readText()
        val top = Regex("""^## ([0-9.]+)""", RegexOption.MULTILINE).find(changes)!!.groupValues[1]
        assertEquals("CHANGES.md must start with this version", version, top)
        assertTrue(abs(1) == 1)
    }
}
