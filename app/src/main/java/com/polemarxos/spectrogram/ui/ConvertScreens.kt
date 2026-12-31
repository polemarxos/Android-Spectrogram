package com.polemarxos.spectrogram.ui

import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.spectrogram.audio.Files
import com.polemarxos.spectrogram.dsp.ColorMap
import com.polemarxos.spectrogram.dsp.FreqScale
import kotlin.math.roundToInt

fun displayName(context: android.content.Context, uri: Uri, fallback: String): String =
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/') ?: fallback
    } catch (_: Exception) { fallback }

/** A picture with a moving play-head line while it plays. */
@Composable
fun PicturePreview(bmp: Bitmap, playing: Boolean, position: () -> Float, modifier: Modifier = Modifier) {
    var pos by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) { if (playing) while (true) withFrameNanos { pos = position() } else pos = 0f }
    val ratio = (bmp.width.toFloat() / bmp.height).coerceIn(0.5f, 4f)
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
        Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(ratio).heightIn(max = 320.dp),
            contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium)
        if (playing) Canvas(Modifier.matchParentSize()) {
            val x = size.width * pos
            drawLine(Color(0xFFFFC94A), Offset(x, 0f), Offset(x, size.height), strokeWidth = 4f)
        }
    }
}

@Composable
private fun Placeholder(icon: ImageVector, text: String) {
    Column(
        Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
    }
}

@Composable
private fun Progress(busy: Boolean, progress: Float, label: String) {
    if (!busy) return
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        if (progress > 0f) LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun IconLabel(icon: ImageVector, text: String) {
    Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ============================ Image >> Sound ============================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ImageToSoundScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.loadImage(uri, displayName(context, uri, "Picture"))
    }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) vm.loadImage(u, "Photo_${Files.stamp()}.jpg")
    }
    var askText by remember { mutableStateOf(false) }
    val song = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.pickSongToHide(uri, displayName(context, uri, "Song"))
    }
    val o = vm.itsOptions
    val upToDate = vm.generated != null && vm.generatedFor == o
    val playing = vm.playingWhat == Tab.ImageToSound

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val img = vm.sourceImage
        if (img == null) Placeholder(Icons.Filled.Image, "Pick a picture, take a photo or type some text. It becomes a sound whose spectrogram shows the picture.")
        else {
            PicturePreview(img, playing, { vm.player.position })
            Text(vm.sourceName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                IconLabel(Icons.Filled.PhotoLibrary, "Gallery")
            }
            FilledTonalButton(onClick = {
                try { Files.cameraTarget(context).also { cameraUri = it; camera.launch(it) } }
                catch (_: android.content.ActivityNotFoundException) { vm.say("No camera app was found on this phone.") }
            }) {
                IconLabel(Icons.Filled.PhotoCamera, "Camera")
            }
            FilledTonalButton(onClick = { askText = true }) { IconLabel(Icons.Filled.TextFields, "Text") }
        }

        if (img != null) {
            Progress(vm.itsBusy, vm.itsProgress, "Making the sound…")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    vm.itsBusy -> OutlinedButton(onClick = { vm.cancelMakeSound() }) { Text("Cancel") }
                    playing -> Button(onClick = { vm.stopPlayback() }) { IconLabel(Icons.Filled.Stop, "Stop") }
                    upToDate -> Button(onClick = { vm.playGenerated() }) { IconLabel(Icons.Filled.PlayArrow, "Play") }
                    else -> Button(onClick = { vm.makeSound() }) { IconLabel(Icons.Filled.GraphicEq, "Make sound & play") }
                }
                vm.generated?.let { Text(secondsText(it.seconds.roundToInt().toDouble()) + " · ${it.sampleRate / 1000.0} kHz",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (vm.generated != null && !vm.itsBusy) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.saveGenerated() }) { IconLabel(Icons.Filled.Save, "Save WAV") }
                    OutlinedButton(onClick = { vm.shareGenerated() }) { IconLabel(Icons.Filled.Share, "Share") }
                    OutlinedButton(onClick = { vm.showGeneratedSpectrogram() }) { IconLabel(Icons.AutoMirrored.Filled.ArrowForward, "See its spectrogram") }
                    OutlinedButton(onClick = {
                        try { song.launch(arrayOf("audio/*", "application/ogg")) }
                        catch (_: android.content.ActivityNotFoundException) { vm.say("No file picker was found on this phone.") }
                    }) { IconLabel(Icons.Filled.MusicNote, "Hide in song") }
                }
                vm.hiddenIn?.let { name ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("The picture is hidden in “$name”.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary)
                        TextButton(onClick = { vm.makeSound(thenPlay = false) }) { Text("Picture only") }
                    }
                }
                if (!upToDate) Text("Settings changed: press Make sound to hear them.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
        }

        Section("Sound") {
            Choice("Sample rate", RATES, o.sampleRate, { "${it / 1000.0} kHz".replace(".0 ", " ") }) { vm.updateIts(o.copy(sampleRate = it)) }
            StepSlider("Duration", listOf(1.0, 2.0, 3.0, 5.0, 8.0, 10.0, 15.0, 20.0, 30.0, 45.0, 60.0, 90.0, 120.0, 180.0, 300.0, 600.0),
                o.seconds, ::secondsText) { vm.updateIts(o.copy(seconds = it)) }
            FrequencyRange("Frequencies", o.minHz, o.maxHz, max = minOf(20000.0, o.sampleRate / 2.0 - 100)) { lo, hi -> vm.updateIts(o.copy(minHz = lo, maxHz = hi)) }
            Choice("Frequency scale", FreqScale.entries, o.scale, { if (it == FreqScale.Log) "Musical (log)" else "Linear" }) {
                vm.updateIts(o.copy(scale = it))
            }
            Choice("Detail (frequency bands)", listOf(64, 128, 256, 512), o.rows) { vm.updateIts(o.copy(rows = it)) }
            SwitchRow("Invert", "Dark parts make sound instead of bright parts (for black text on white).", o.invert) { vm.updateIts(o.copy(invert = it)) }
            SwitchRow("Colour (RGB)", "Stores red, green and blue in three frequency bands, so Sound → Image can bring the colours back.",
                o.colorMode) { vm.updateIts(o.copy(colorMode = it)) }
        }
        Text("Tip: open the sound in Sound → Image with the same frequencies and scale to see the picture again (See its spectrogram does this for you).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    vm.hideSong?.let { (s, name) -> HideDialog(vm, s.seconds, name) }

    if (askText) TextDialog(onDismiss = { askText = false }) { t, font, size, bold, italic ->
        askText = false
        vm.setImage(Files.textBitmap(t, font, size, bold, italic), t.take(20).ifBlank { "Text" } + ".png")
        // White text on black is ready to play; make sure Invert is off for it.
        if (vm.itsOptions.invert) vm.updateIts(vm.itsOptions.copy(invert = false))
    }
}

/** Choices for hiding the picture in a song (same as the Windows app). */
@Composable
private fun HideDialog(vm: AppViewModel, songSec: Double, name: String) {
    val picSec = vm.generated?.seconds ?: 0.0
    val differs = kotlin.math.abs(songSec - picSec) > 0.5
    var stretch by remember { mutableStateOf(differs) }
    var level by remember { mutableFloatStateOf(35f) }
    AlertDialog(
        onDismissRequest = { vm.cancelHide() },
        title = { Text("Hide in song") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("“$name” is ${secondsText(songSec.roundToInt().toDouble())} long and the picture sound is ${secondsText(picSec.roundToInt().toDouble())}.")
                if (differs) {
                    for (opt in listOf(true, false)) Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { stretch = opt }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = stretch == opt, onClick = { stretch = opt })
                        Text(if (opt) "Stretch the picture over the whole song" else "Keep the picture length and loop or cut the song")
                    }
                    if (stretch && songSec > com.polemarxos.spectrogram.dsp.Converters.MAX_SECONDS)
                        Text("The picture sound is limited to 10 minutes, so only the first 10 minutes of the song are used.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
                LabelRow("Loudness of the picture", "${level.roundToInt()} %")
                androidx.compose.material3.Slider(level, { level = it }, valueRange = 1f..100f)
                Text("Lower is harder to hear, but also fainter in a spectrogram.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { vm.hideInSong(differs && stretch, level.roundToInt()) }) { Text("Hide") } },
        dismissButton = { TextButton(onClick = { vm.cancelHide() }) { Text("Cancel") } },
    )
}

@Composable
private fun TextDialog(onDismiss: () -> Unit, onOk: (String, String, Float, Boolean, Boolean) -> Unit) {
    var text by remember { mutableStateOf("") }
    var font by remember { mutableStateOf(Files.FONTS[0].second) }
    var size by remember { mutableFloatStateOf(120f) }
    var bold by remember { mutableStateOf(true) }
    var italic by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Text to sound") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it.take(200) }, label = { Text("Text") }, minLines = 1, maxLines = 4, modifier = Modifier.fillMaxWidth())
                Choice("Font", Files.FONTS.map { it.second }, font, { f -> Files.FONTS.first { it.second == f }.first }) { font = it }
                LabelRow("Size", "${size.roundToInt()} px")
                androidx.compose.material3.Slider(size, { size = it }, valueRange = 32f..300f)
                SwitchRow("Bold", null, bold) { bold = it }
                SwitchRow("Italic", null, italic) { italic = it }
            }
        },
        confirmButton = { TextButton(onClick = { onOk(text, font, size, bold, italic) }, enabled = text.isNotBlank()) { Text("Make picture") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ============================ Sound >> Image ============================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundToImageScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.loadSound(uri, displayName(context, uri, "Sound"))
    }
    val o = vm.stiOptions
    val playing = vm.playingWhat == Tab.SoundToImage

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val pic = vm.spectrogram
        when {
            pic != null -> PicturePreview(pic, playing, { vm.player.position })
            vm.sound != null -> Placeholder(Icons.Filled.GraphicEq, "Drawing the spectrogram…")
            else -> Placeholder(Icons.Filled.AudioFile, "Open a sound (MP3, M4A, OGG, FLAC, WAV…) or a recording to see its spectrogram.")
        }
        vm.sound?.let { s ->
            Text("${vm.soundName} · ${secondsText(s.seconds.roundToInt().toDouble())} · ${s.sampleRate} Hz",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Progress(vm.stiBusy, vm.stiProgress, if (vm.sound == null) "Opening the sound…" else "Drawing…")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                try { open.launch(arrayOf("audio/*", "video/*", "application/ogg")) }
                catch (_: android.content.ActivityNotFoundException) { vm.say("No file picker was found on this phone.") }
            }) { IconLabel(Icons.Filled.AudioFile, "Open sound") }
            if (vm.lastRecording != null) FilledTonalButton(onClick = { vm.openRecordingInSoundToImage() }) { IconLabel(Icons.Filled.Mic, "Last recording") }
            if (vm.sound != null) {
                if (playing) Button(onClick = { vm.stopPlayback() }) { IconLabel(Icons.Filled.Stop, "Stop") }
                else Button(onClick = { vm.playSound() }) { IconLabel(Icons.Filled.PlayArrow, "Play") }
            }
        }
        if (pic != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.saveSpectrogram() }) { IconLabel(Icons.Filled.Save, "Save PNG") }
            OutlinedButton(onClick = { vm.shareSpectrogram() }) { IconLabel(Icons.Filled.Share, "Share") }
            OutlinedButton(onClick = { vm.spectrogramToImageToSound() }) { IconLabel(Icons.AutoMirrored.Filled.ArrowForward, "Turn into sound") }
            OutlinedButton(onClick = { vm.editorFromSound() }) { IconLabel(Icons.Filled.Brush, "Edit") }
        }

        Section("Picture") {
            Choice("Colours", ColorMap.entries, o.colorMap) { vm.updateSti(o.copy(colorMap = it)) }
            FrequencyRange("Frequencies", o.minHz, o.maxHz, max = 24000.0) { lo, hi -> vm.updateSti(o.copy(minHz = lo, maxHz = hi)) }
            Choice("Frequency scale", FreqScale.entries, o.scale, { if (it == FreqScale.Log) "Musical (log)" else "Linear" }) {
                vm.updateSti(o.copy(scale = it))
            }
            SwitchRow("Decibels", "Shows quiet sounds too. Turn off to see pictures hidden with Image → Sound clearly.", o.decibel) {
                vm.updateSti(o.copy(decibel = it))
            }
            if (o.decibel) StepSlider("Contrast", listOf(120.0, 100.0, 90.0, 80.0, 70.0, 60.0, 50.0, 40.0), o.rangeDb, { "${it.toInt()} dB range" }) {
                vm.updateSti(o.copy(rangeDb = it))
            }
            Choice("Detail", listOf(512, 1024, 2048, 4096, 8192), o.fftSize, { "FFT $it" }) { vm.updateSti(o.copy(fftSize = it)) }
            SwitchRow("Colour (RGB)", "Reads a colour picture made with Colour (RGB) in Image → Sound.", o.colorMode) {
                vm.updateSti(o.copy(colorMode = it))
            }
        }
        Section("Saving and sharing") {
            SwitchRow("Axes and legend", "Adds frequency and time axes and a colour legend around the picture.", vm.saveAxes) {
                vm.setSaveFormat(it, vm.saveJpeg)
            }
            Choice("Format", listOf(false, true), vm.saveJpeg, { if (it) "JPEG" else "PNG" }) { vm.setSaveFormat(vm.saveAxes, it) }
        }
    }
}
