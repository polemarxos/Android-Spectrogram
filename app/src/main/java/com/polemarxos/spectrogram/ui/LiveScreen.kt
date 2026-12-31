package com.polemarxos.spectrogram.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Rect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.polemarxos.spectrogram.audio.LiveEngine
import com.polemarxos.spectrogram.dsp.ColorMap
import com.polemarxos.spectrogram.dsp.Converters
import com.polemarxos.spectrogram.dsp.FreqScale
import com.polemarxos.spectrogram.dsp.LiveOptions
import com.polemarxos.spectrogram.dsp.Notes
import kotlin.math.roundToInt

@Composable
fun LiveScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    // After "Don't allow" twice Android stops asking: then the button opens the app's settings instead.
    var blocked by remember { mutableStateOf(false) }
    val activity = context as? android.app.Activity
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        blocked = !ok && activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.RECORD_AUDIO) }
    // Coming back from the settings screen
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && !granted)
                granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    if (!granted) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Mic, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("The live spectrogram listens to your microphone. Sound is analysed on the phone and never sent anywhere.",
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            if (blocked) {
                Text("The microphone is turned off for this app. Turn it on in the app's settings under Permissions.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(onClick = {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", context.packageName, null)))
                }) { Text("Open app settings") }
            } else Button(onClick = { ask.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow microphone") }
        }
        return
    }

    // Run the microphone only while this screen is visible and the app is in front.
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> vm.startLive()
                Lifecycle.Event.ON_PAUSE -> vm.stopLive()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) vm.startLive()
        view.keepScreenOn = true
        onDispose {
            owner.lifecycle.removeObserver(obs)
            vm.stopLive()
            view.keepScreenOn = false
        }
    }

    var showSettings by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LiveSpectrogram(vm.live, vm.liveOptions, vm.livePaused)
        }
        LiveControls(vm, onSettings = { showSettings = true })
    }
    if (showSettings) LiveSettingsSheet(vm) { showSettings = false }
}

/** Frequencies with labels on the side axis. */
private fun axisTicks(o: LiveOptions): List<Double> {
    val all = listOf(20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 20000.0)
    if (o.scale == FreqScale.Log) return all.filter { it >= o.minHz && it <= o.maxHz }
    val span = o.maxHz - o.minHz
    val step = listOf(500.0, 1000.0, 2000.0, 4000.0, 5000.0).first { span / it <= 8 }
    return generateSequence(kotlin.math.ceil(o.minHz / step) * step) { it + step }.takeWhile { it <= o.maxHz }.toList()
}

@Composable
private fun LiveSpectrogram(engine: LiveEngine, o: LiveOptions, paused: Boolean) {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(engine) { while (true) withFrameNanos { tick = engine.frame } }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val touchY = touch?.y
    val density = LocalDensity.current
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(220, 255, 255, 255); setShadowLayer(4f, 0f, 0f, android.graphics.Color.BLACK) }
    }
    val bmpPaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val src = remember { Rect() }
    val dst = remember { Rect() }
    val maxHz = o.maxHz.coerceAtMost(engine.sampleRate / 2.0)

    Box(Modifier.fillMaxSize().background(Color(0xFF000004))) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    touch = down.position
                    while (true) {
                        val ev = awaitPointerEvent()
                        val p = ev.changes.firstOrNull() ?: break
                        if (!p.pressed) break
                        touch = p.position
                    }
                    touch = null
                }
            }
        ) {
            @Suppress("UNUSED_EXPRESSION") tick
            val w = size.width.toInt(); val h = size.height.toInt()
            val cols = LiveEngine.COLUMNS
            val wc = engine.writeColumn
            drawIntoCanvas { cv ->
                val c = cv.nativeCanvas
                // Oldest columns (wc..end) on the left, newest (0..wc) on the right.
                val leftW = ((cols - wc).toLong() * w / cols).toInt()
                src.set(wc, 0, cols, LiveEngine.HEIGHT); dst.set(0, 0, leftW, h)
                if (wc < cols) c.drawBitmap(engine.bitmap, src, dst, bmpPaint)
                if (wc > 0) { src.set(0, 0, wc, LiveEngine.HEIGHT); dst.set(leftW, 0, w, h); c.drawBitmap(engine.bitmap, src, dst, bmpPaint) }

                labelPaint.textSize = with(density) { 11.dp.toPx() }
                for (f in axisTicks(o.copy(maxHz = maxHz))) {
                    val y = ((1 - Converters.tOf(f, o.minHz, maxHz, o.scale)) * h).toFloat()
                    if (y < labelPaint.textSize || y > h - 4) continue
                    labelPaint.strokeWidth = 1f
                    labelPaint.alpha = 90
                    c.drawLine(0f, y, with(density) { 6.dp.toPx() }, y, labelPaint)
                    labelPaint.alpha = 220
                    c.drawText(Notes.hz(f).replace(".00", ""), with(density) { 8.dp.toPx() }, y + labelPaint.textSize * 0.35f, labelPaint)
                }
            }
            touchY?.let { y ->
                drawLine(Color.White.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), strokeWidth = 2f)
            }
        }

        // Read-out
        val peakHz = engine.peakHz
        val loud = engine.peakDb > -75 && !paused
        Column(
            Modifier.align(Alignment.TopEnd).padding(10.dp).background(Color(0xAA000000), RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            tick
            if (paused) Text("Paused", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            Text(if (loud) Notes.hz(peakHz) else "—", style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace,
                color = Color.White, fontWeight = FontWeight.Bold)
            Text(if (loud) Notes.name(peakHz) ?: "" else "listening…", color = MaterialTheme.colorScheme.secondary)
            Text("Level ${engine.levelDb.coerceAtLeast(-99.0).roundToInt()} dB", style = MaterialTheme.typography.bodySmall, color = Color(0xFFBBBBBB))
        }
        TouchReadout(touch, engine, o, maxHz)
    }
}

/** Frequency under the finger, shown just above the line. */
@Composable
private fun TouchReadout(touch: Offset?, engine: LiveEngine, o: LiveOptions, maxHz: Double) {
    touch ?: return
    val touchY = touch.y
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val t = (1 - touchY / heightPx).toDouble().coerceIn(0.0, 1.0)
        val f = Converters.frequencyAt(t, o.minHz, maxHz, o.scale)
        // Same as the Windows app: frequency, level and how long ago, under the finger.
        val colsAgo = (((widthPx - touch.x) / widthPx) * LiveEngine.COLUMNS).toInt().coerceIn(0, LiveEngine.COLUMNS - 1)
        val row = ((touchY / heightPx) * LiveEngine.HEIGHT).toInt().coerceIn(0, LiveEngine.HEIGHT - 1)
        val db = engine.levelAt(colsAgo, row)
        val ago = colsAgo / engine.shownOptions.columnsPerSecond.coerceAtLeast(1).toDouble()
        val level = if (db == null) "quiet" else "${db.roundToInt()} dB"
        val yDp = with(LocalDensity.current) { touchY.toDp() }
        Text(
            "${Notes.hz(f)}  ${Notes.name(f) ?: ""}".trim() + "\n$level · " + String.format(java.util.Locale.US, "%.1f s ago", ago),
            Modifier.align(Alignment.TopCenter).padding(top = (yDp - 56.dp).coerceAtLeast(0.dp))
                .background(Color(0xDD000000), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            color = Color.White, fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun LiveControls(vm: AppViewModel, onSettings: () -> Unit) {
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.recording) { while (vm.recording) { withFrameNanos { tick = vm.live.recordedSamples } } }
    val err = vm.live.error
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (err != null) Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        InputChoice(vm)
        if (!vm.recording && vm.lastRecording != null) {
            TextButton(onClick = { vm.openRecordingInSoundToImage() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Icon(Icons.Filled.Image, null); Spacer(Modifier.size(6.dp)); Text("Open the recording in Sound → Image")
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            FilledTonalIconButton(onClick = { vm.togglePause() }, Modifier.size(56.dp)) {
                Icon(if (vm.livePaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, if (vm.livePaused) "Resume" else "Pause")
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                LargeFloatingActionButton(
                    onClick = { vm.toggleRecording() }, shape = CircleShape,
                    containerColor = if (vm.recording) Color(0xFFE53935) else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(72.dp),
                ) {
                    Icon(if (vm.recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, if (vm.recording) "Stop recording" else "Record",
                        tint = if (vm.recording) Color.White else Color(0xFFFF5252), modifier = Modifier.size(34.dp))
                }
                val secs = (tick / vm.live.sampleRate.coerceAtLeast(1)).toInt()
                Text(if (vm.recording) "%d:%02d".format(secs / 60, secs % 60) else "Record",
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilledTonalIconButton(onClick = { vm.live.clear() }, Modifier.size(44.dp)) { Icon(Icons.Filled.DeleteSweep, "Clear") }
                FilledTonalIconButton(onClick = { vm.saveLiveImage() }, Modifier.size(44.dp)) { Icon(Icons.Filled.Save, "Save image") }
                FilledTonalIconButton(onClick = onSettings, Modifier.size(44.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors()) { Icon(Icons.Filled.Tune, "Settings") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveSettingsSheet(vm: AppViewModel, onClose: () -> Unit) {
    val o = vm.liveOptions
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Live view", style = MaterialTheme.typography.titleLarge)
            Choice("Colours", ColorMap.entries, o.colorMap) { vm.updateLive(o.copy(colorMap = it)) }
            Choice("Frequency scale", FreqScale.entries, o.scale, { if (it == FreqScale.Log) "Musical (log)" else "Linear" }) {
                vm.updateLive(o.copy(scale = it))
            }
            Column {
                FrequencyRange("Frequency range", o.minHz, o.maxHz, max = 24000.0) { lo, hi -> vm.updateLive(o.copy(minHz = lo, maxHz = hi)) }
            }
            Column {
                StepSlider("Sensitivity", (0..12).map { -60.0 + it * 5 }.reversed(), o.topDb,
                    { "${(-it - 0).toInt()} dB" }) { vm.updateLive(o.copy(topDb = it)) }
                Text("Higher shows quieter sounds.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column {
                StepSlider("Contrast", listOf(120.0, 100.0, 80.0, 60.0, 40.0), o.rangeDb, { "${it.toInt()} dB range" }) {
                    vm.updateLive(o.copy(rangeDb = it))
                }
            }
            Choice("Detail", listOf(1024, 2048, 4096, 8192), o.fftSize, {
                when (it) { 1024 -> "Fast"; 2048 -> "Normal"; 4096 -> "Fine"; else -> "Finest" }
            }) { vm.updateLive(o.copy(fftSize = it)) }
            Choice("Scroll speed", listOf(30, 60, 120), o.columnsPerSecond, {
                when (it) { 30 -> "Slow"; 60 -> "Normal"; else -> "Fast" }
            }) { vm.updateLive(o.copy(columnsPerSecond = it)) }
            SwitchRow("Raw microphone", "Turns off the phone's noise filtering when it allows it, for a truer picture.", vm.rawMic) { vm.setRawMicOption(it) }
        }
    }
}

/** Microphone or phone sound (what other apps are playing), like the Windows app's input source. */
@Composable
private fun InputChoice(vm: AppViewModel) {
    val context = LocalContext.current
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == android.app.Activity.RESULT_OK && data != null) vm.phoneSoundAllowed(r.resultCode, data)
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // The notification is only shown when allowed; listening works either way.
        capture.launch(context.getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent())
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        FilterChip(selected = !vm.phoneSound, onClick = { vm.useMicrophone() }, label = { Text("Microphone") },
            leadingIcon = { Icon(Icons.Filled.Mic, null, Modifier.size(18.dp)) })
        FilterChip(selected = vm.phoneSound, onClick = {
            if (vm.phoneSound) return@FilterChip
            val needAsk = android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            try {
                if (needAsk) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
                else capture.launch(context.getSystemService(android.media.projection.MediaProjectionManager::class.java).createScreenCaptureIntent())
            } catch (_: android.content.ActivityNotFoundException) {
                vm.say("This phone does not allow listening to its sound.")
            }
        }, label = { Text("Phone sound") }, leadingIcon = { Icon(Icons.Filled.PhoneAndroid, null, Modifier.size(18.dp)) })
    }
    if (vm.phoneSound) Text("Shows what other apps play. Some apps (calls, some music apps) do not allow it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}
