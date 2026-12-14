package com.polemarxos.spectrogram.audio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import com.polemarxos.spectrogram.dsp.LiveOptions
import com.polemarxos.spectrogram.dsp.LiveSpectrum
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads the microphone on its own thread and paints a scrolling spectrogram into [bitmap]
 * (a ring of columns: [writeColumn] is the next column to be written, the newest is just before it).
 */
class LiveEngine(private val context: Context) {
    companion object {
        const val COLUMNS = 720
        const val HEIGHT = 512
    }

    val bitmap: Bitmap = Bitmap.createBitmap(COLUMNS, HEIGHT, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000004.toInt()) }
    @Volatile var writeColumn = 0; private set
    @Volatile var sampleRate = 48000; private set
    @Volatile var peakHz = 0.0; private set
    @Volatile var peakDb = -200.0; private set
    @Volatile var levelDb = -200.0; private set
    /** Grows with every new column, so the screen knows when to redraw. */
    @Volatile var frame = 0L; private set
    @Volatile var error: String? = null; private set

    @Volatile private var options = LiveOptions()
    @Volatile private var optionsChanged = false
    @Volatile private var running = false
    private var thread: Thread? = null

    // Recording (raw 16-bit PCM to a temp file, made into a WAV when stopped)
    private val recLock = Any()
    private var recOut: BufferedOutputStream? = null
    private var recFile: File? = null
    @Volatile var recordedSamples = 0L; private set
    val isRecording: Boolean get() = recOut != null

    fun setOptions(o: LiveOptions) { options = o; optionsChanged = true }

    val isRunning get() = running

    /** For store screenshots: the microphone is never opened. */
    internal var previewOnly = false

    /** Paints [samples] as if they came from the microphone (store screenshots). */
    internal fun paintPreview(samples: FloatArray, rate: Int) {
        sampleRate = rate
        val spec = LiveSpectrum(options, rate, HEIGHT)
        spec.push(samples, samples.size) {
            bitmap.setPixels(spec.column, 0, 1, writeColumn, 0, 1, HEIGHT)
            writeColumn = (writeColumn + 1) % COLUMNS
            peakHz = spec.peakHz; peakDb = spec.peakDb; levelDb = spec.levelDb
            frame++
        }
    }

    fun start(rawMic: Boolean) {
        if (running || previewOnly) return
        running = true
        error = null
        thread = Thread({ loop(rawMic) }, "live-mic").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(1000)
        thread = null
    }

    fun clear() {
        bitmap.eraseColor(0xFF000004.toInt())
        frame++
    }

    @SuppressLint("MissingPermission")
    private fun loop(rawMic: Boolean) {
        val unprocessed = rawMic && (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        val rates = intArrayOf(48000, 44100)
        var rec: AudioRecord? = null
        for (r in rates) {
            val min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            try {
                val a = AudioRecord(source, r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, r / 5))
                if (a.state == AudioRecord.STATE_INITIALIZED) { rec = a; sampleRate = r; break }
                a.release()
            } catch (_: Exception) {
            }
        }
        if (rec == null) {
            error = "The microphone could not be opened. Another app may be using it."
            running = false
            return
        }
        val shorts = ShortArray(sampleRate / 50)
        val floats = FloatArray(shorts.size)
        val bytes = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var spec = LiveSpectrum(options, sampleRate, HEIGHT)
        try {
            rec.startRecording()
            while (running) {
                val got = rec.read(shorts, 0, shorts.size)
                if (got <= 0) { if (got < 0) { error = "The microphone stopped (error $got)."; break }; continue }
                if (optionsChanged) { optionsChanged = false; spec = LiveSpectrum(options, sampleRate, HEIGHT) }
                for (i in 0 until got) floats[i] = shorts[i] / 32768f
                synchronized(recLock) {
                    recOut?.let { out ->
                        bytes.clear()
                        for (i in 0 until got) bytes.putShort(shorts[i])
                        out.write(bytes.array(), 0, got * 2)
                        recordedSamples += got
                    }
                }
                spec.push(floats, got) {
                    val col = writeColumn
                    bitmap.setPixels(spec.column, 0, 1, col, 0, 1, HEIGHT)
                    writeColumn = (col + 1) % COLUMNS
                    peakHz = spec.peakHz
                    peakDb = spec.peakDb
                    levelDb = spec.levelDb
                    frame++
                }
            }
        } catch (e: Exception) {
            error = "Microphone error: ${e.message}"
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            running = false
        }
    }

    fun startRecording() {
        synchronized(recLock) {
            if (recOut != null) return
            val f = File(context.cacheDir, "recording.pcm")
            recFile = f
            recordedSamples = 0
            recOut = BufferedOutputStream(FileOutputStream(f), 1 shl 16)
        }
    }

    /** Stops recording and returns the WAV file (in the cache), or null if nothing was recorded. */
    fun stopRecording(): File? {
        val pcm: File
        val samples: Long
        synchronized(recLock) {
            val out = recOut ?: return null
            out.close()
            recOut = null
            pcm = recFile ?: return null
            samples = recordedSamples
        }
        if (samples <= 0) { pcm.delete(); return null }
        val wav = File(context.cacheDir, "recording.wav")
        FileOutputStream(wav).use { o ->
            o.write(com.polemarxos.spectrogram.dsp.Wav.header((samples * 2).toInt(), sampleRate))
            pcm.inputStream().use { it.copyTo(o, 1 shl 16) }
        }
        pcm.delete()
        return wav
    }
}
