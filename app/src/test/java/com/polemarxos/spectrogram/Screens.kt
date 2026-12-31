package com.polemarxos.spectrogram

import android.Manifest
import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.polemarxos.spectrogram.audio.Files
import com.polemarxos.spectrogram.dsp.ColorMap
import com.polemarxos.spectrogram.dsp.Converters
import com.polemarxos.spectrogram.dsp.FreqScale
import com.polemarxos.spectrogram.dsp.ImageToSoundOptions
import com.polemarxos.spectrogram.dsp.Sound
import com.polemarxos.spectrogram.ui.App
import com.polemarxos.spectrogram.ui.AppColors
import com.polemarxos.spectrogram.ui.AppViewModel
import com.polemarxos.spectrogram.ui.Tab
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.sin

/**
 * Renders the real screens: store screenshots (store/screenshots/1-3.png) and a layout check at 320 dp with big text
 * (build/layout/). `./gradlew testDebugUnitTest -Pscreenshots --tests '*Screens*'`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-night-xxhdpi")
class Screens {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val storeDir = System.getProperty("screenshots.dir") ?: "build/screenshots"

    private fun sample() = BitmapFactory.decodeStream(javaClass.getResourceAsStream("/sample.png"))!!

    /** Something like a whistled tune over a hum, for the live view. */
    private fun liveSound(rate: Int): FloatArray {
        val notes = listOf(523.0, 587.0, 659.0, 784.0, 659.0, 880.0, 784.0, 659.0)
        val secs = 12.5
        val n = (rate * secs).toInt()
        var ph = 0.0
        return FloatArray(n) { i ->
            val t = i.toDouble() / rate
            val k = (t / secs * notes.size).toInt().coerceAtMost(notes.size - 1)
            val f = notes[k] * (1 + 0.01 * sin(2 * PI * 5.5 * t))
            ph += 2 * PI * f / rate
            val env = (t * notes.size / secs % 1.0).let { p -> kotlin.math.sin(PI * p).let { kotlin.math.sqrt(it) } }
            val voice = env * (0.3 * sin(ph) + 0.12 * sin(2 * ph) + 0.06 * sin(3 * ph) + 0.03 * sin(4 * ph))
            val hum = 0.02 * sin(2 * PI * 100 * t) + 0.01 * sin(2 * PI * 200 * t)
            val noise = (Math.random() - 0.5) * 0.004
            (voice + hum + noise).toFloat()
        }
    }

    private fun vm(): AppViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        return AppViewModel(app).also { it.live.previewOnly = true; it.setCheckUpdatesOption(false) }
    }

    private fun shoot(file: String, fontScale: Float = 1f, setup: (AppViewModel) -> Unit) {
        val vm = vm()
        setup(vm)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                MaterialTheme(colorScheme = AppColors) { App(vm) }
            }
        }
        repeat(10) { compose.mainClock.advanceTimeByFrame() }
        compose.onRoot().captureRoboImage(file)
    }

    private fun live(vm: AppViewModel) {
        vm.tab = Tab.Live
        vm.live.paintPreview(liveSound(48000), 48000)
    }

    private fun imageToSound(vm: AppViewModel) {
        vm.tab = Tab.ImageToSound
        vm.setImage(sample(), "Smiley.png")
        val o = ImageToSoundOptions(seconds = 10.0, minHz = 200.0, maxHz = 12000.0, rows = 256, colorMode = true)
        vm.updateIts(o)
        vm.generated = Sound(FloatArray(441000), 44100)
        vm.generatedFor = o
    }

    private fun soundToImage(vm: AppViewModel) {
        vm.tab = Tab.SoundToImage
        val io = ImageToSoundOptions(seconds = 8.0, sampleRate = 44100, minHz = 200.0, maxHz = 12000.0, rows = 128, colorMode = true)
        val pic = Files.picture(sample(), 300, 128)
        val snd = Sound(Converters.imageToSound(pic, io), 44100)
        vm.updateSti(vm.stiOptions.copy(minHz = 200.0, maxHz = 12000.0, scale = FreqScale.Linear, colorMode = true, decibel = false,
            colorMap = ColorMap.Magma, fftSize = 2048))
        vm.sound = snd
        vm.soundName = "Smiley.wav"
        val o = vm.stiOptions.copy(width = 1024, height = 400)
        vm.spectrogram = Files.toBitmap(Converters.soundToImage(snd, o))
    }

    private fun smileySound(): Sound {
        val io = ImageToSoundOptions(seconds = 8.0, sampleRate = 44100, minHz = 200.0, maxHz = 12000.0, rows = 128, colorMode = false)
        return Sound(Converters.imageToSound(Files.picture(sample(), 300, 128), io), 44100)
    }

    private fun editor(vm: AppViewModel) {
        val snd = smileySound()
        vm.sound = snd; vm.soundName = "Smiley.wav"
        val o = vm.stiOptions.copy(minHz = 200.0, maxHz = 12000.0, scale = FreqScale.Linear, colorMode = false, decibel = false,
            colorMap = ColorMap.Grayscale, width = 1024, height = 512)
        vm.setEditorImage(Files.toBitmap(Converters.soundToImage(snd, o)), "Smiley_edit.png", Triple(o, snd.seconds, 44100))
        vm.editorBeginStroke()
        var x = 120f
        while (x < 900f) { val y = 420f - 300f * kotlin.math.sin((x - 120f) / 780f * PI).toFloat(); vm.editorStroke(x, y, x + 6f, y); x += 6f }
    }

    private fun batch(vm: AppViewModel) {
        vm.tab = Tab.Batch
        vm.batchMode = com.polemarxos.spectrogram.ui.BatchMode.SoundsToImages
        vm.batchFolderName = "Music/Recordings"
        vm.batchFolder = android.net.Uri.parse("content://example/tree/primary%3AMusic%2FRecordings")
    }

    private fun hide(vm: AppViewModel) {
        imageToSound(vm)
        vm.hideSong = Sound(FloatArray(44100 * 30), 44100) to "My song.mp3"
    }

    /** A spectrogram saved with axes and legend (dB and linear). */
    @Test fun c6_axes() {
        val snd = smileySound()
        for ((name, db) in listOf("axes-db" to true, "axes-linear" to false)) {
            val o = com.polemarxos.spectrogram.dsp.SoundToImageOptions(minHz = 200.0, maxHz = 12000.0, scale = FreqScale.Log,
                decibel = db, colorMap = ColorMap.Magma, width = 1024, height = 512)
            val b = com.polemarxos.spectrogram.audio.Axes.compose(Files.toBitmap(Converters.soundToImage(snd, o)), o, snd.seconds)
            java.io.File("build/review").mkdirs()
            java.io.FileOutputStream("build/review/$name.png").use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun a1_live() = shoot("$storeDir/1.png") { live(it) }
    @Test fun a2_imageToSound() = shoot("$storeDir/2.png") { imageToSound(it) }
    @Test fun a3_soundToImage() = shoot("$storeDir/3.png") { soundToImage(it) }

    // Layout check: narrow phone with large text
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    @Test fun b1_live() = shoot("build/layout/live.png", 1.3f) { live(it) }
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    @Test fun b2_imageToSound() = shoot("build/layout/image.png", 1.3f) { imageToSound(it) }
    // Full-length pages for checking every section
    @Config(qualifiers = "w360dp-h2000dp-night-xxhdpi")
    @Test fun c1_imageToSound() = shoot("build/review/image-full.png") { imageToSound(it) }
    @Config(qualifiers = "w360dp-h2000dp-night-xxhdpi")
    @Test fun c2_soundToImage() = shoot("build/review/sound-full.png") { soundToImage(it) }
    @Config(qualifiers = "w360dp-h1300dp-night-xxhdpi")
    @Test fun c3_editor() = shoot("build/review/editor.png") { editor(it) }
    @Test fun c4_batch() = shoot("build/review/batch.png") { batch(it) }
    @Test fun c5_hide() = shoot("build/review/hide.png") { hide(it) }
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    @Test fun b4_editor() = shoot("build/layout/editor.png", 1.3f) { editor(it) }
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    @Test fun b5_batch() = shoot("build/layout/batch.png", 1.3f) { batch(it) }
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    @Test fun b3_soundToImage() = shoot("build/layout/sound.png", 1.3f) { soundToImage(it) }
}
