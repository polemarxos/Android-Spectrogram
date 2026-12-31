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
    /** Level (0..255) of every pixel of [bitmap], column-major, for the touch read-out. */
    private val levels = ByteArray(COLUMNS * HEIGHT)
    /** Settings the columns now on screen were made with (for the read-out). */
    @Volatile var shownOptions = LiveOptions(); private set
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
        shownOptions = options
        spec.push(samples, samples.size) {
            store(spec, writeColumn)
            writeColumn = (writeColumn + 1) % COLUMNS
            peakHz = spec.peakHz; peakDb = spec.peakDb; levelDb = spec.levelDb
            frame++
        }
    }

    /** Phone sound (what other apps play) instead of the microphone; needs [CaptureService.projection]. */
    @Volatile var phoneSound = false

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
        levels.fill(0)
        frame++
    }

    /** Level in dB at column [colsAgo] columns before the newest one and picture row [row] (0 = top), or null below the floor. */
    fun levelAt(colsAgo: Int, row: Int): Double? {
        val col = ((writeColumn - 1 - colsAgo) % COLUMNS + COLUMNS) % COLUMNS
        val lv = levels[col * HEIGHT + row.coerceIn(0, HEIGHT - 1)].toInt() and 0xff
        if (lv == 0) return null
        val o = shownOptions
        return o.topDb - o.rangeDb + lv / 255.0 * o.rangeDb
    }

    /** The picture on screen, oldest sound on the left. */
    fun snapshot(): Bitmap {
        val wc = writeColumn
        val out = Bitmap.createBitmap(COLUMNS, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val left = COLUMNS - wc
        c.drawBitmap(bitmap, android.graphics.Rect(wc, 0, COLUMNS, HEIGHT), android.graphics.Rect(0, 0, left, HEIGHT), null)
        if (wc > 0) c.drawBitmap(bitmap, android.graphics.Rect(0, 0, wc, HEIGHT), android.graphics.Rect(left, 0, COLUMNS, HEIGHT), null)
        return out
    }

    private fun store(spec: LiveSpectrum, col: Int) {
        bitmap.setPixels(spec.column, 0, 1, col, 0, 1, HEIGHT)
        val base = col * HEIGHT
        for (r in 0 until HEIGHT) levels[base + r] = spec.levels[r].toByte()
    }

    @SuppressLint("MissingPermission")
    private fun loop(rawMic: Boolean) {
        val unprocessed = rawMic && (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
        val rates = intArrayOf(48000, 44100)
        var rec: AudioRecord? = null
        val projection = if (phoneSound) CaptureService.projection else null
        if (phoneSound && projection == null) {
            error = "Phone sound is not allowed yet: choose Phone sound again."
            running = false
            return
        }
        if (projection != null) for (r in rates) {
            try {
                val cfg = android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val a = AudioRecord.Builder()
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(r)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setBufferSizeInBytes(maxOf(min * 2, r / 5))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
                if (a.state == AudioRecord.STATE_INITIALIZED) { rec = a; sampleRate = r; break }
                a.release()
            } catch (_: Exception) {
            }
        }
        else for (r in rates) {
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
            error = if (phoneSound) "The phone sound could not be opened. Choose Phone sound again."
            else "The microphone could not be opened. Another app may be using it."
            running = false
            return
        }
        val shorts = ShortArray(sampleRate / 50)
        val floats = FloatArray(shorts.size)
        val bytes = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        var spec = LiveSpectrum(options, sampleRate, HEIGHT)
        shownOptions = options
        try {
            rec.startRecording()
            while (running) {
                val got = rec.read(shorts, 0, shorts.size)
                if (got <= 0) { if (got < 0) { error = (if (phoneSound) "The phone sound stopped" else "The microphone stopped") + " (error $got)."; break }; continue }
                if (optionsChanged) { optionsChanged = false; spec = LiveSpectrum(options, sampleRate, HEIGHT); shownOptions = options }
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
                    store(spec, col)
                    writeColumn = (col + 1) % COLUMNS
                    peakHz = spec.peakHz
                    peakDb = spec.peakDb
                    levelDb = spec.levelDb
                    frame++
                }
            }
        } catch (e: Exception) {
            error = (if (phoneSound) "Phone sound error: " else "Microphone error: ") + e.message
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
