package com.polemarxos.spectrogram.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.polemarxos.spectrogram.audio.Axes
import com.polemarxos.spectrogram.audio.CaptureService
import com.polemarxos.spectrogram.audio.Decoder
import com.polemarxos.spectrogram.audio.Files
import com.polemarxos.spectrogram.audio.LiveEngine
import com.polemarxos.spectrogram.audio.Player
import com.polemarxos.spectrogram.dsp.AudioTools
import com.polemarxos.spectrogram.dsp.CancelledException
import com.polemarxos.spectrogram.dsp.ColorMap
import com.polemarxos.spectrogram.dsp.Converters
import com.polemarxos.spectrogram.dsp.FreqScale
import com.polemarxos.spectrogram.dsp.ImageToSoundOptions
import com.polemarxos.spectrogram.dsp.LiveOptions
import com.polemarxos.spectrogram.dsp.Sound
import com.polemarxos.spectrogram.dsp.SoundToImageOptions
import com.polemarxos.spectrogram.dsp.Wav
import com.polemarxos.spectrogram.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Tab { Live, ImageToSound, SoundToImage, Editor, Batch }

enum class BatchMode { ImagesToSounds, SoundsToImages }

/** Sample rates offered in Image → Sound (as in the Windows app). */
val RATES = listOf(22050, 44100, 48000)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var tab by mutableStateOf(Tab.Live)
    /** Messages for the snackbar, each shown once, in order. */
    val messages = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)
    fun say(m: String) { messages.trySend(m) }

    // ---------------- Live ----------------
    val live = LiveEngine(app)
    var liveOptions by mutableStateOf(loadLive()); private set
    var rawMic by mutableStateOf(prefs.getBoolean("rawMic", true)); private set
    var livePaused by mutableStateOf(false)
    var recording by mutableStateOf(false); private set
    var lastRecording by mutableStateOf<File?>(null); internal set

    init { live.setOptions(liveOptions) }

    private fun loadLive() = LiveOptions(
        fftSize = prefs.getInt("l.fft", 4096),
        minHz = prefs.getFloat("l.min", 30f).toDouble(),
        maxHz = prefs.getFloat("l.max", 16000f).toDouble(),
        scale = FreqScale.valueOf(prefs.getString("l.scale", "Log")!!),
        colorMap = runCatching { ColorMap.valueOf(prefs.getString("l.map", "Magma")!!) }.getOrDefault(ColorMap.Magma),
        topDb = prefs.getFloat("l.top", -20f).toDouble(),
        rangeDb = prefs.getFloat("l.range", 80f).toDouble(),
        columnsPerSecond = prefs.getInt("l.speed", 60),
    )

    fun updateLive(o: LiveOptions) {
        liveOptions = o
        live.setOptions(o)
        prefs.edit().putInt("l.fft", o.fftSize).putFloat("l.min", o.minHz.toFloat()).putFloat("l.max", o.maxHz.toFloat())
            .putString("l.scale", o.scale.name).putString("l.map", o.colorMap.name).putFloat("l.top", o.topDb.toFloat())
            .putFloat("l.range", o.rangeDb.toFloat()).putInt("l.speed", o.columnsPerSecond).apply()
    }

    fun setRawMicOption(v: Boolean) {
        rawMic = v
        prefs.edit().putBoolean("rawMic", v).apply()
        if (live.isRunning) { live.stop(); live.start(v) }
    }

    /** Phone sound (what other apps play) is the live input instead of the microphone. */
    var phoneSound by mutableStateOf(false); private set
    private var liveVisible = false

    init {
        // Listening may still be on from before the app was closed.
        phoneSound = CaptureService.projection != null
        live.phoneSound = phoneSound
        CaptureService.onChange = {
            val has = CaptureService.projection != null
            if (has != phoneSound) {
                phoneSound = has
                live.phoneSound = has
                restartLive()
                if (!has) say("Phone sound stopped: back to the microphone.")
            }
        }
    }

    private fun restartLive() {
        if (recording) toggleRecording()
        live.stop()
        live.clear()
        if (liveVisible && !livePaused) live.start(rawMic)
    }

    /** The user allowed listening to the phone sound (result of the system's capture dialog). */
    fun phoneSoundAllowed(resultCode: Int, data: android.content.Intent) = CaptureService.start(ctx, resultCode, data)

    fun useMicrophone() {
        if (!phoneSound) return
        CaptureService.stop(ctx) // onChange switches back to the microphone
    }

    fun startLive() { liveVisible = true; if (!livePaused) live.start(rawMic) }
    fun stopLive() {
        liveVisible = false
        if (recording) toggleRecording()
        live.stop()
    }

    fun saveLiveImage() {
        val b = live.snapshot()
        viewModelScope.launch {
            try {
                val name = "Live_${Files.stamp()}.png"
                withContext(Dispatchers.IO) { Files.save(ctx, name, "image/png") { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                say("Saved to ${Files.SAVE_FOLDER}/$name")
            } catch (e: Exception) { say("Could not save: ${e.message}") }
        }
    }

    fun togglePause() {
        livePaused = !livePaused
        if (livePaused) { if (recording) toggleRecording(); live.stop() } else live.start(rawMic)
    }

    fun toggleRecording() {
        if (!recording) {
            if (livePaused) { livePaused = false; live.start(rawMic) }
            live.startRecording()
            recording = true
        } else {
            recording = false
            val wav = live.stopRecording()
            lastRecording = wav
            if (wav != null) saveRecording(wav)
        }
    }

    private fun saveRecording(wav: File) = viewModelScope.launch {
        try {
            val name = (if (phoneSound) "PhoneSound_" else "Recording_") + "${Files.stamp()}.wav"
            withContext(Dispatchers.IO) { Files.save(ctx, name, Files.WAV_MIME) { out -> wav.inputStream().use { it.copyTo(out) } } }
            say("Saved to ${Files.SAVE_FOLDER}/$name")
        } catch (e: Exception) {
            say("Could not save the recording: ${e.message}")
        }
    }

    fun openRecordingInSoundToImage() {
        val f = lastRecording ?: return
        tab = Tab.SoundToImage
        loadSound(Uri.fromFile(f), "Recording")
    }

    // ---------------- Image >> Sound ----------------
    var sourceImage by mutableStateOf<Bitmap?>(null); private set
    var sourceName by mutableStateOf("")
    var itsOptions by mutableStateOf(ImageToSoundOptions(
        seconds = prefs.getFloat("i.sec", 10f).toDouble(),
        minHz = prefs.getFloat("i.min", 200f).toDouble(),
        maxHz = prefs.getFloat("i.max", 12000f).toDouble(),
        rows = prefs.getInt("i.rows", 256),
        sampleRate = prefs.getInt("i.rate", 44100),
        scale = FreqScale.valueOf(prefs.getString("i.scale", "Linear")!!),
        invert = prefs.getBoolean("i.inv", false),
        colorMode = prefs.getBoolean("i.color", false),
    )); private set
    var generated by mutableStateOf<Sound?>(null); internal set
    var generatedFor by mutableStateOf<ImageToSoundOptions?>(null); internal set
    var itsBusy by mutableStateOf(false); private set
    var itsProgress by mutableFloatStateOf(0f); private set
    private var itsJob: Job? = null

    fun updateIts(o0: ImageToSoundOptions) {
        // The highest frequency must stay below half the sample rate.
        val top = o0.sampleRate / 2.0 - 100
        val o = if (o0.maxHz <= top) o0 else o0.copy(maxHz = top, minHz = o0.minHz.coerceAtMost(top / 2))
        itsOptions = o
        prefs.edit().putInt("i.rate", o.sampleRate).putFloat("i.sec", o.seconds.toFloat()).putFloat("i.min", o.minHz.toFloat()).putFloat("i.max", o.maxHz.toFloat())
            .putInt("i.rows", o.rows).putString("i.scale", o.scale.name).putBoolean("i.inv", o.invert)
            .putBoolean("i.color", o.colorMode).apply()
    }

    fun loadImage(uri: Uri, name: String) = viewModelScope.launch {
        try {
            val bmp = withContext(Dispatchers.IO) { Files.loadBitmap(ctx, uri) }
            setImage(bmp, name)
        } catch (e: Exception) {
            say("Could not open this picture: ${e.message}")
        }
    }

    fun setImage(bmp: Bitmap, name: String) {
        stopPlayback()
        sourceImage = bmp
        sourceName = name
        generated = null
        hiddenIn = null
    }

    fun makeSound(thenPlay: Boolean = true) {
        val bmp = sourceImage ?: return
        itsJob?.cancel()
        stopPlayback()
        val o = itsOptions
        itsBusy = true
        itsProgress = 0f
        itsJob = viewModelScope.launch {
            try {
                val samples = withContext(Dispatchers.Default) { synth(bmp, o) { !isActive } }
                generated = Sound(samples, o.sampleRate)
                generatedFor = o
                hiddenIn = null
                if (thenPlay) playGenerated()
            } catch (_: CancelledException) {
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                say(if (e is OutOfMemoryError) "Not enough memory: try a shorter duration" else e.message ?: "Error")
            } finally {
                itsBusy = false
            }
        }
    }

    private fun synth(bmp: Bitmap, o: ImageToSoundOptions, cancelled: () -> Boolean): FloatArray {
        val pic = Files.picture(bmp, bmp.width.coerceIn(2, 4096), o.rows)
        return Converters.imageToSound(pic, o, { itsProgress = it / 100f }, cancelled)
    }

    fun cancelMakeSound() { itsJob?.cancel(); itsBusy = false }

    // Hide the picture in a song (like the Windows app's "Hide in song...")
    /** Song chosen to hide the picture in, waiting for the user's choices. */
    var hideSong by mutableStateOf<Pair<Sound, String>?>(null); internal set
    /** Name of the song the current sound hides the picture in, or null. */
    var hiddenIn by mutableStateOf<String?>(null); internal set

    fun pickSongToHide(uri: Uri, name: String) {
        if (generated == null) return
        stopPlayback()
        itsBusy = true
        itsProgress = 0f
        itsJob = viewModelScope.launch {
            try {
                val song = withContext(Dispatchers.IO) { Decoder.decode(ctx, uri) { !isActive } }
                hideSong = song to name
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: CancelledException) {
            } catch (e: Throwable) {
                say(if (e is OutOfMemoryError) "This song is too long to open" else "Could not read the song: ${e.message}")
            } finally {
                itsBusy = false
            }
        }
    }

    fun cancelHide() { hideSong = null }

    /** [stretch]: make the picture as long as the song; otherwise the song is looped or cut to the picture. */
    fun hideInSong(stretch: Boolean, levelPercent: Int) {
        val (song, songName) = hideSong ?: return
        hideSong = null
        val current = generated ?: return
        val base = generatedFor ?: itsOptions
        val bmp = sourceImage
        if (stretch && bmp == null) { say("The picture is not available any more. Make the sound again, then try once more."); return }
        stopPlayback()
        itsBusy = true
        itsProgress = 0f
        itsJob = viewModelScope.launch {
            try {
                val newO = if (stretch) base.copy(seconds = song.seconds.coerceIn(1.0, Converters.MAX_SECONDS.toDouble())) else base
                val mixed = withContext(Dispatchers.Default) {
                    val pic = if (stretch) synth(bmp!!, newO) { !isActive } else current.samples
                    val fitted = AudioTools.resample(song.samples, song.sampleRate, current.sampleRate)
                    AudioTools.mixPictureIntoMusic(pic, fitted, levelPercent / 100.0)
                }
                if (stretch) updateIts(newO)
                generated = Sound(mixed, current.sampleRate)
                generatedFor = if (stretch) itsOptions else base
                hiddenIn = songName
                say(if (stretch) "Picture stretched over the whole song (${secondsText(mixed.size.toDouble() / current.sampleRate)})."
                    else "Picture hidden in the song (song looped or cut to ${secondsText(mixed.size.toDouble() / current.sampleRate)}).")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: CancelledException) {
            } catch (e: Throwable) {
                say(if (e is OutOfMemoryError) "Not enough memory: try a shorter song" else "Could not mix: ${e.message}")
            } finally {
                itsBusy = false
            }
        }
    }

    // Playback shared by both converter screens
    val player = Player()
    var playingWhat by mutableStateOf<Tab?>(null); private set

    fun playGenerated() {
        val s = generated ?: return
        play(s, Tab.ImageToSound)
    }

    private fun play(s: Sound, what: Tab) {
        playingWhat = what
        player.play(s.samples, s.sampleRate) { playingWhat = null }
    }

    fun stopPlayback() { player.stop(); playingWhat = null }

    private fun baseName() = clean(sourceName, "Picture") + (hiddenIn?.let { "_in_" + clean(it, "song") } ?: "")

    private fun clean(name: String, fallback: String) =
        name.substringBeforeLast('.').ifBlank { fallback }.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60)

    fun saveGenerated() {
        val s = generated ?: return
        viewModelScope.launch {
            try {
                val name = "${baseName()}_${Files.stamp()}.wav"
                withContext(Dispatchers.IO) { Files.save(ctx, name, Files.WAV_MIME) { Wav.write(it, s.samples, s.sampleRate) } }
                say("Saved to ${Files.SAVE_FOLDER}/$name")
            } catch (e: Exception) { say("Could not save: ${e.message}") }
        }
    }

    fun shareGenerated() {
        val s = generated ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    Files.share(ctx, "${baseName()}.wav", Files.WAV_MIME) { Wav.write(it, s.samples, s.sampleRate) }
                }
            } catch (e: Exception) { say("Could not share: ${e.message}") }
        }
    }

    /** Opens the generated sound in Sound >> Image with matching settings, so the picture comes back. */
    fun showGeneratedSpectrogram() {
        val s = generated ?: return
        val o = generatedFor ?: itsOptions
        stopPlayback()
        stiOptions = stiOptions.copy(minHz = o.minHz, maxHz = o.maxHz, scale = o.scale, colorMode = o.colorMode,
            decibel = false, colorMap = if (o.colorMode) stiOptions.colorMap else ColorMap.Grayscale)
        tab = Tab.SoundToImage
        setSound(s, baseName() + ".wav")
    }

    // ---------------- Sound >> Image ----------------
    var sound by mutableStateOf<Sound?>(null); internal set
    var soundName by mutableStateOf("")
    var stiOptions by mutableStateOf(SoundToImageOptions(
        fftSize = prefs.getInt("s.fft", 2048),
        minHz = prefs.getFloat("s.min", 20f).toDouble(),
        maxHz = prefs.getFloat("s.max", 16000f).toDouble(),
        scale = FreqScale.valueOf(prefs.getString("s.scale", "Log")!!),
        decibel = prefs.getBoolean("s.db", true),
        rangeDb = prefs.getFloat("s.range", 70f).toDouble(),
        colorMap = runCatching { ColorMap.valueOf(prefs.getString("s.map", "Magma")!!) }.getOrDefault(ColorMap.Magma),
        colorMode = prefs.getBoolean("s.color", false),
    )); private set
    var spectrogram by mutableStateOf<Bitmap?>(null); internal set
    var stiBusy by mutableStateOf(false); private set
    var stiProgress by mutableFloatStateOf(0f); private set
    private var stiJob: Job? = null
    private var decodeJob: Job? = null
    private var renderedWith: SoundToImageOptions? = null
    var saveAxes by mutableStateOf(prefs.getBoolean("s.axes", true)); private set
    var saveJpeg by mutableStateOf(prefs.getBoolean("s.jpeg", false)); private set
    fun setSaveFormat(axes: Boolean, jpeg: Boolean) {
        saveAxes = axes; saveJpeg = jpeg
        prefs.edit().putBoolean("s.axes", axes).putBoolean("s.jpeg", jpeg).apply()
    }

    /** The picture as it is saved: with axes and legend when chosen. */
    private fun exportSpectrogram(): Bitmap? {
        val b = spectrogram ?: return null
        val o = renderedWith ?: return b
        val s = sound ?: return b
        return if (saveAxes) Axes.compose(b, o, s.seconds) else b
    }

    private fun writeImage(b: Bitmap, out: java.io.OutputStream) {
        if (saveJpeg) b.compress(Bitmap.CompressFormat.JPEG, 92, out) else b.compress(Bitmap.CompressFormat.PNG, 100, out)
    }

    fun updateSti(o: SoundToImageOptions) {
        stiOptions = o
        prefs.edit().putInt("s.fft", o.fftSize).putFloat("s.min", o.minHz.toFloat()).putFloat("s.max", o.maxHz.toFloat())
            .putString("s.scale", o.scale.name).putBoolean("s.db", o.decibel).putFloat("s.range", o.rangeDb.toFloat())
            .putString("s.map", o.colorMap.name).putBoolean("s.color", o.colorMode).apply()
        render(debounce = true)
    }

    fun loadSound(uri: Uri, name: String) {
        decodeJob?.cancel()
        stopPlayback()
        stiBusy = true
        stiProgress = 0f
        decodeJob = viewModelScope.launch {
            try {
                val s = withContext(Dispatchers.IO) { Decoder.decode(ctx, uri) { !isActive } }
                setSound(s, name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: CancelledException) {
            } catch (e: Throwable) {
                stiBusy = false
                say(if (e is OutOfMemoryError) "This sound is too long to open" else "Could not open this sound: ${e.message}")
            }
        }
    }

    internal fun setSound(s: Sound, name: String) {
        sound = s
        soundName = name
        spectrogram = null
        render(debounce = false)
    }

    private fun render(debounce: Boolean) {
        val s = sound ?: return
        stiJob?.cancel()
        val o = stiOptions.copy(maxHz = stiOptions.maxHz.coerceAtMost(s.sampleRate / 2.0))
        stiBusy = true
        stiJob = viewModelScope.launch {
            if (debounce) delay(250)
            try {
                val pic = withContext(Dispatchers.Default) {
                    Converters.soundToImage(s, o, { stiProgress = it / 100f }, { !isActive })
                }
                spectrogram = Files.toBitmap(pic)
                renderedWith = o
            } catch (_: CancelledException) {
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                say(e.message ?: "Error")
            } finally {
                if (stiJob == coroutineContext[Job]) stiBusy = false
            }
        }
    }

    fun playSound() { sound?.let { play(it, Tab.SoundToImage) } }

    private fun picName() = clean(soundName, "Sound")

    fun saveSpectrogram() {
        viewModelScope.launch {
            try {
                val b = withContext(Dispatchers.Default) { exportSpectrogram() } ?: return@launch
                val name = "${picName()}_spectrogram_${Files.stamp()}" + if (saveJpeg) ".jpg" else ".png"
                withContext(Dispatchers.IO) { Files.save(ctx, name, if (saveJpeg) "image/jpeg" else "image/png") { writeImage(b, it) } }
                say("Saved to ${Files.SAVE_FOLDER}/$name")
            } catch (e: Exception) { say("Could not save: ${e.message}") }
        }
    }

    fun shareSpectrogram() {
        viewModelScope.launch {
            try {
                val b = withContext(Dispatchers.Default) { exportSpectrogram() } ?: return@launch
                withContext(Dispatchers.IO) {
                    Files.share(ctx, "${picName()}_spectrogram" + if (saveJpeg) ".jpg" else ".png", if (saveJpeg) "image/jpeg" else "image/png") { writeImage(b, it) }
                }
            } catch (e: Exception) { say("Could not share: ${e.message}") }
        }
    }

    /** Uses the spectrogram picture as the source for Image >> Sound. */
    fun spectrogramToImageToSound() {
        val b = spectrogram ?: return
        stopPlayback()
        setImage(b, picName() + "_spectrogram.png")
        tab = Tab.ImageToSound
    }

    // ---------------- Spectrogram editor ----------------
    var editorImage by mutableStateOf<Bitmap?>(null); private set
    var editorName by mutableStateOf("")
    /** Grows with every stroke, so the screen redraws the bitmap. */
    var editorVersion by mutableIntStateOf(0); private set
    var editorErase by mutableStateOf(false)
    /** Brush diameter in picture pixels. */
    var editorBrush by mutableFloatStateOf(prefs.getFloat("e.brush", 14f)); private set
    /** Brightness of the paint, 1..100 %. */
    var editorLevel by mutableFloatStateOf(prefs.getFloat("e.level", 100f)); private set
    var editorBusy by mutableStateOf(false); private set
    var canUndo by mutableStateOf(false); private set
    private val undo = ArrayDeque<Bitmap>()
    /** When the picture is a spectrogram: the settings, length and sample rate it was made with, so it sounds right. */
    private var editorBase: Triple<SoundToImageOptions, Double, Int>? = null
    private val brushPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = android.graphics.Paint.Cap.ROUND; style = android.graphics.Paint.Style.STROKE
    }

    fun setEditorBrush(size: Float, level: Float) {
        editorBrush = size; editorLevel = level
        prefs.edit().putFloat("e.brush", size).putFloat("e.level", level).apply()
    }

    internal fun setEditorImage(b: Bitmap, name: String, base: Triple<SoundToImageOptions, Double, Int>?) {
        val copy = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(copy).apply { drawColor(android.graphics.Color.BLACK); drawBitmap(b, 0f, 0f, null) }
        undo.clear(); canUndo = false
        editorImage = copy
        editorName = name
        editorBase = base
        editorVersion++
        tab = Tab.Editor
    }

    fun editorOpenImage(uri: Uri, name: String) = viewModelScope.launch {
        try {
            val bmp = withContext(Dispatchers.IO) { Files.loadBitmap(ctx, uri, maxSide = 2048) }
            setEditorImage(bmp, name, null)
        } catch (e: Exception) { say("Could not open this picture: ${e.message}") }
    }

    /** The spectrogram of the sound on the Sound → Image tab, in plain grey with linear brightness: exactly what Image → Sound reads back. */
    fun editorFromSound() {
        val s = sound ?: run { say("Open or record a sound first (Sound → Image tab, or record on the Live tab)."); return }
        val o = stiOptions.copy(maxHz = stiOptions.maxHz.coerceAtMost(s.sampleRate / 2.0 - 100), colorMap = ColorMap.Grayscale,
            colorMode = false, decibel = false, width = 1024, height = 512)
        editorBusy = true
        viewModelScope.launch {
            try {
                val pic = withContext(Dispatchers.Default) { Converters.soundToImage(s, o) }
                setEditorImage(Files.toBitmap(pic), picName() + "_edit.png", Triple(o, s.seconds, s.sampleRate))
            } catch (e: Throwable) {
                say(if (e is OutOfMemoryError) "Not enough memory" else e.message ?: "Error")
            } finally { editorBusy = false }
        }
    }

    /** Call when a finger touches the picture: keeps a copy for Undo (up to 20). */
    fun editorBeginStroke() {
        val b = editorImage ?: return
        undo.addLast(b.copy(Bitmap.Config.ARGB_8888, true))
        while (undo.size > 20) undo.removeFirst()
        canUndo = true
    }

    /** Paints (or erases) a line in picture pixels. */
    fun editorStroke(x0: Float, y0: Float, x1: Float, y1: Float) {
        val b = editorImage ?: return
        val v = if (editorErase) 0 else (editorLevel / 100f * 255).toInt().coerceIn(0, 255)
        brushPaint.color = android.graphics.Color.rgb(v, v, v)
        brushPaint.strokeWidth = editorBrush
        android.graphics.Canvas(b).drawLine(x0, y0, x1, y1, brushPaint)
        editorVersion++
    }

    fun editorUndo() {
        val prev = undo.removeLastOrNull() ?: return
        editorImage = prev
        canUndo = undo.isNotEmpty()
        editorVersion++
    }

    fun editorClear() {
        val b = editorImage ?: return
        editorBeginStroke()
        b.eraseColor(android.graphics.Color.BLACK)
        editorVersion++
    }

    fun editorSave() {
        val b = editorImage ?: return
        viewModelScope.launch {
            try {
                val name = clean(editorName, "Edited") + "_${Files.stamp()}.png"
                withContext(Dispatchers.IO) { Files.save(ctx, name, "image/png") { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                say("Saved to ${Files.SAVE_FOLDER}/$name")
            } catch (e: Exception) { say("Could not save: ${e.message}") }
        }
    }

    /** Sends the edited picture to Image → Sound. A spectrogram keeps the frequencies and length it was made with. */
    fun editorSendToSound() {
        val b = editorImage ?: return
        setImage(b.copy(Bitmap.Config.ARGB_8888, false), editorName)
        var o = itsOptions.copy(invert = false, colorMode = false)
        editorBase?.let { (so, dur, rate) ->
            val r = if (rate in RATES) rate else o.sampleRate
            o = o.copy(scale = so.scale, minHz = so.minHz, maxHz = so.maxHz, rows = b.height.coerceAtMost(512),
                seconds = dur.coerceIn(1.0, Converters.MAX_SECONDS.toDouble()), sampleRate = r)
        }
        updateIts(o)
        tab = Tab.ImageToSound
        say("Edited picture loaded. Press Make sound to hear it.")
    }

    // ---------------- Batch ----------------
    var batchMode by mutableStateOf(BatchMode.ImagesToSounds)
    var batchFolder by mutableStateOf<Uri?>(null); internal set
    var batchFolderName by mutableStateOf(""); internal set
    var batchAxes by mutableStateOf(prefs.getBoolean("b.axes", true)); private set
    var batchRunning by mutableStateOf(false); private set
    var batchDone by mutableIntStateOf(0); private set
    var batchTotal by mutableIntStateOf(0); private set
    var batchCurrent by mutableStateOf(""); private set
    var batchLog by mutableStateOf<List<String>>(emptyList()); private set
    var batchOutput by mutableStateOf<String?>(null); private set
    private var batchJob: Job? = null

    fun setBatchAxesOption(v: Boolean) { batchAxes = v; prefs.edit().putBoolean("b.axes", v).apply() }

    fun chooseBatchFolder(tree: Uri) {
        batchFolder = tree
        batchFolderName = try {
            android.provider.DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').ifBlank { "Internal storage" }
        } catch (_: Exception) { "Folder" }
        batchLog = emptyList(); batchOutput = null
    }

    private data class Item(val uri: Uri, val name: String, val mime: String)

    private fun listFolder(tree: Uri): List<Item> {
        val id = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val cols = arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME, android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
        val out = ArrayList<Item>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(2) ?: ""
                out.add(Item(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), c.getString(1) ?: "file", mime))
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    fun startBatch() {
        val tree = batchFolder ?: return
        if (batchRunning) return
        stopPlayback()
        val mode = batchMode
        val io = itsOptions
        val so = stiOptions
        val axes = batchAxes
        val sub = "Batch_" + Files.stamp()
        batchRunning = true
        batchDone = 0; batchTotal = 0; batchLog = emptyList(); batchOutput = null
        batchJob = viewModelScope.launch {
            val log = ArrayList<String>()
            var ok = 0
            try {
                val all = withContext(Dispatchers.IO) { listFolder(tree) }
                val items = all.filter {
                    if (mode == BatchMode.ImagesToSounds) it.mime.startsWith("image/")
                    else it.mime.startsWith("audio/") || it.mime == "application/ogg" || it.mime.startsWith("video/")
                }
                batchTotal = items.size
                if (items.isEmpty()) {
                    say(if (mode == BatchMode.ImagesToSounds) "There are no pictures in this folder." else "There are no sound files in this folder.")
                    return@launch
                }
                for (item in items) {
                    batchCurrent = item.name
                    try {
                        withContext(Dispatchers.Default) {
                            if (mode == BatchMode.ImagesToSounds) {
                                val bmp = Files.loadBitmap(ctx, item.uri)
                                val pic = Files.picture(bmp, bmp.width.coerceIn(2, 4096), io.rows)
                                bmp.recycle()
                                val samples = Converters.imageToSound(pic, io, {}, { !isActive })
                                Files.save(ctx, clean(item.name, "Picture") + ".wav", Files.WAV_MIME, sub) { o -> Wav.write(o, samples, io.sampleRate) }
                            } else {
                                val snd = Decoder.decode(ctx, item.uri) { !isActive }
                                val o = so.copy(maxHz = so.maxHz.coerceAtMost(snd.sampleRate / 2.0))
                                var bmp = Files.toBitmap(Converters.soundToImage(snd, o, {}, { !isActive }))
                                if (axes) bmp = Axes.compose(bmp, o, snd.seconds)
                                Files.save(ctx, clean(item.name, "Sound") + "_spectrogram.png", "image/png", sub) { o2 ->
                                    bmp.compress(Bitmap.CompressFormat.PNG, 100, o2)
                                }
                            }
                        }
                        ok++
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: CancelledException) {
                        throw kotlinx.coroutines.CancellationException()
                    } catch (e: Throwable) {
                        log.add("${item.name}: " + (if (e is OutOfMemoryError) "not enough memory" else e.message ?: "error"))
                        batchLog = log.toList()
                    }
                    batchDone++
                }
                batchOutput = "${Files.SAVE_FOLDER}/$sub"
                say("Done: $ok of ${items.size} saved to ${Files.SAVE_FOLDER}/$sub")
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (ok > 0) batchOutput = "${Files.SAVE_FOLDER}/$sub"
                say("Cancelled after $ok files.")
            } catch (e: Exception) {
                say("Could not read the folder: ${e.message}")
            } finally {
                batchRunning = false
                batchCurrent = ""
            }
        }
    }

    fun cancelBatch() { batchJob?.cancel() }

    // ---------------- Updates ----------------
    var update by mutableStateOf<Updater.Update?>(null)
    var updateProgress by mutableStateOf<Float?>(null); private set
    var checkUpdates by mutableStateOf(prefs.getBoolean("checkUpdates", true)); private set
    private var checkedAtStart = false

    fun setCheckUpdatesOption(v: Boolean) { checkUpdates = v; prefs.edit().putBoolean("checkUpdates", v).apply() }

    fun checkForUpdate(manual: Boolean) {
        if (!manual && (checkedAtStart || !checkUpdates)) return
        checkedAtStart = true
        viewModelScope.launch {
            try {
                val u = Updater.check()
                if (u != null) update = u else if (manual) say("You have the newest version (${Updater.currentVersion})")
            } catch (e: Exception) {
                if (manual) say("Could not check for updates: ${e.message}")
            }
        }
    }

    fun installUpdate() {
        val u = update ?: return
        if (!Updater.canInstall(ctx)) { Updater.openInstallPermission(ctx); return }
        viewModelScope.launch {
            try {
                updateProgress = 0f
                val apk = Updater.download(ctx, u) { updateProgress = it }
                Updater.install(ctx, apk)
                update = null
            } catch (e: Exception) {
                say("Update failed: ${e.message}")
            } finally {
                updateProgress = null
            }
        }
    }

    override fun onCleared() {
        CaptureService.onChange = null
        live.stop()
        player.stop()
    }
}
