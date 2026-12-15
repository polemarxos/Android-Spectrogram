package com.polemarxos.spectrogram.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.polemarxos.spectrogram.audio.Decoder
import com.polemarxos.spectrogram.audio.Files
import com.polemarxos.spectrogram.audio.LiveEngine
import com.polemarxos.spectrogram.audio.Player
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

enum class Tab { Live, ImageToSound, SoundToImage }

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

    fun startLive() { if (!livePaused) live.start(rawMic) }
    fun stopLive() {
        if (recording) toggleRecording()
        live.stop()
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
            val name = "Recording_${Files.stamp()}.wav"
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
        scale = FreqScale.valueOf(prefs.getString("i.scale", "Linear")!!),
        invert = prefs.getBoolean("i.inv", false),
        colorMode = prefs.getBoolean("i.color", false),
    )); private set
    var generated by mutableStateOf<Sound?>(null); internal set
    var generatedFor by mutableStateOf<ImageToSoundOptions?>(null); internal set
    var itsBusy by mutableStateOf(false); private set
    var itsProgress by mutableFloatStateOf(0f); private set
    private var itsJob: Job? = null

    fun updateIts(o: ImageToSoundOptions) {
        itsOptions = o
        prefs.edit().putFloat("i.sec", o.seconds.toFloat()).putFloat("i.min", o.minHz.toFloat()).putFloat("i.max", o.maxHz.toFloat())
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
                val samples = withContext(Dispatchers.Default) {
                    val cols = bmp.width.coerceIn(2, 4096)
                    val pic = Files.picture(bmp, cols, o.rows)
                    Converters.imageToSound(pic, o, { itsProgress = it / 100f }, { !isActive })
                }
                generated = Sound(samples, o.sampleRate)
                generatedFor = o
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

    fun cancelMakeSound() { itsJob?.cancel(); itsBusy = false }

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

    private fun baseName() = sourceName.substringBeforeLast('.').ifBlank { "Picture" }.replace(Regex("[^\\p{L}\\p{N} _-]"), "_")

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

    private fun picName() = soundName.substringBeforeLast('.').ifBlank { "Sound" }.replace(Regex("[^\\p{L}\\p{N} _-]"), "_")

    fun saveSpectrogram() {
        val b = spectrogram ?: return
        viewModelScope.launch {
            try {
                val name = "${picName()}_spectrogram_${Files.stamp()}.png"
                withContext(Dispatchers.IO) { Files.save(ctx, name, "image/png") { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                say("Saved to ${Files.SAVE_FOLDER}/$name")
            } catch (e: Exception) { say("Could not save: ${e.message}") }
        }
    }

    fun shareSpectrogram() {
        val b = spectrogram ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { Files.share(ctx, "${picName()}_spectrogram.png", "image/png") { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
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
        live.stop()
        player.stop()
    }
}
