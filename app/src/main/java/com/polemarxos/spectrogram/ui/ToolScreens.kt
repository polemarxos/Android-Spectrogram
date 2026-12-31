package com.polemarxos.spectrogram.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.spectrogram.audio.Files
import kotlin.math.min
import kotlin.math.roundToInt

// ============================ Spectrogram editor ============================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.editorOpenImage(uri, displayName(context, uri, "Picture"))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val img = vm.editorImage
        if (img == null) {
            Column(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                androidx.compose.material3.Icon(Icons.Filled.Brush, null, Modifier.padding(8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Paint and erase on a spectrogram or any picture, then hear your edit in Image → Sound.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        } else {
            EditCanvas(vm)
            Text("Draw with one finger. Bright = loud, black = silent.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (vm.editorBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { vm.editorFromSound() }, enabled = !vm.editorBusy) { IconText(Icons.Filled.GraphicEq, "Spectrogram of the sound") }
            FilledTonalButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                IconText(Icons.Filled.PhotoLibrary, "Picture")
            }
        }
        if (img != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.editorUndo() }, enabled = vm.canUndo) { IconText(Icons.AutoMirrored.Filled.Undo, "Undo") }
                OutlinedButton(onClick = { vm.editorClear() }) { IconText(Icons.Filled.ClearAll, "Clear") }
                OutlinedButton(onClick = { vm.editorSave() }) { IconText(Icons.Filled.Save, "Save PNG") }
            }
            Button(onClick = { vm.editorSendToSound() }) { IconText(Icons.AutoMirrored.Filled.ArrowForward, "Send to Image → Sound") }
            Section("Brush") {
                Choice(null, listOf(false, true), vm.editorErase, { if (it) "Erase" else "Paint" }) { vm.editorErase = it }
                LabelRow("Size", "${vm.editorBrush.roundToInt()} px")
                Slider(vm.editorBrush, { vm.setEditorBrush(it, vm.editorLevel) }, valueRange = 1f..80f)
                if (!vm.editorErase) {
                    LabelRow("Brightness (loudness)", "${vm.editorLevel.roundToInt()} %")
                    Slider(vm.editorLevel, { vm.setEditorBrush(vm.editorBrush, it) }, valueRange = 5f..100f)
                }
            }
        }
    }
}

@Composable
private fun EditCanvas(vm: AppViewModel) {
    val img = vm.editorImage ?: return
    val ratio = (img.width.toFloat() / img.height).coerceIn(0.4f, 4f)
    val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
    var size by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.Black)) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(ratio).heightIn(max = 420.dp).pointerInput(img) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun toImg(p: Offset): Offset {
                        val s = min(this.size.width.toFloat() / img.width, this.size.height.toFloat() / img.height)
                        val ox = (this.size.width - img.width * s) / 2; val oy = (this.size.height - img.height * s) / 2
                        return Offset((p.x - ox) / s, (p.y - oy) / s)
                    }
                    vm.editorBeginStroke()
                    var last = toImg(down.position)
                    vm.editorStroke(last.x, last.y, last.x, last.y)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull() ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        val p = toImg(ch.position)
                        vm.editorStroke(last.x, last.y, p.x, p.y)
                        last = p
                    }
                }
            }
        ) {
            @Suppress("UNUSED_EXPRESSION") vm.editorVersion
            size = this.size
            val bmp = vm.editorImage ?: return@Canvas
            val s = min(this.size.width / bmp.width, this.size.height / bmp.height)
            val w = bmp.width * s; val h = bmp.height * s
            val ox = (this.size.width - w) / 2; val oy = (this.size.height - h) / 2
            drawIntoCanvas { c ->
                c.nativeCanvas.drawBitmap(bmp, null, android.graphics.RectF(ox, oy, ox + w, oy + h), paint)
            }
        }
    }
}

@Composable
private fun IconText(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    androidx.compose.material3.Icon(icon, null, Modifier.padding(end = 6.dp).heightIn(max = 18.dp))
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ============================ Batch ============================

@Composable
fun BatchScreen(vm: AppViewModel) {
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseBatchFolder(uri)
    }
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(vm.batchRunning) {
        view.keepScreenOn = vm.batchRunning
        onDispose { view.keepScreenOn = false }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section("Convert a whole folder") {
            Choice("What to make", BatchMode.entries, vm.batchMode, {
                if (it == BatchMode.ImagesToSounds) "Pictures → WAV sounds" else "Sounds → spectrogram pictures"
            }) { if (!vm.batchRunning) vm.batchMode = it }
            LabelRow("Folder", vm.batchFolderName.ifBlank { "none chosen" })
            FilledTonalButton(onClick = { try { pickFolder.launch(null) } catch (_: android.content.ActivityNotFoundException) { vm.say("No folder picker was found on this phone.") } },
                enabled = !vm.batchRunning) { IconText(Icons.Filled.Folder, "Choose folder") }
            if (vm.batchMode == BatchMode.SoundsToImages)
                SwitchRow("Axes and legend", "Draws frequency and time axes and a colour legend on every picture.", vm.batchAxes) { vm.setBatchAxesOption(it) }
            Text(
                (if (vm.batchMode == BatchMode.ImagesToSounds) "Every picture uses the settings of the Image → Sound tab."
                else "Every sound uses the settings of the Sound → Image tab.") +
                    " The results go to a new folder inside ${Files.SAVE_FOLDER}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (vm.batchRunning) {
            Text("${vm.batchDone} of ${vm.batchTotal}: ${vm.batchCurrent}", maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (vm.batchTotal > 0) LinearProgressIndicator(progress = { vm.batchDone / vm.batchTotal.toFloat() }, Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = { vm.cancelBatch() }) { Text("Cancel") }
        } else {
            Button(onClick = { vm.startBatch() }, enabled = vm.batchFolder != null) { IconText(Icons.Filled.PlayArrow, "Start") }
        }
        vm.batchOutput?.let { Text("Saved in $it", color = MaterialTheme.colorScheme.secondary) }
        if (vm.batchLog.isNotEmpty()) Section("Not converted") {
            vm.batchLog.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        Spacer(Modifier.height(8.dp))
    }
}
