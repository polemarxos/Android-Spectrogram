package com.polemarxos.spectrogram.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.polemarxos.spectrogram.update.Updater

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            MaterialTheme(colorScheme = AppColors) { App(vm) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Pictures and sounds shared to the app from other apps. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        @Suppress("DEPRECATION")
        val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
        val type = intent.type ?: contentResolver.getType(uri) ?: ""
        val name = displayName(this, uri, "Shared")
        if (type.startsWith("image/")) { vm.tab = Tab.ImageToSound; vm.loadImage(uri, name) }
        else { vm.tab = Tab.SoundToImage; vm.loadSound(uri, name) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel) {
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { for (m in vm.messages) snack.showSnackbar(m) }
    LaunchedEffect(Unit) { vm.checkForUpdate(manual = false) }
    var about by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(when (vm.tab) {
                    Tab.Live -> "Live spectrogram"; Tab.ImageToSound -> "Image → Sound"; Tab.SoundToImage -> "Sound → Image"
                    Tab.Editor -> "Spectrogram editor"; Tab.Batch -> "Batch"
                }) },
                actions = { IconButton(onClick = { about = true }) { Icon(Icons.Filled.Info, "About") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            )
        },
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    Triple(Tab.Live, Icons.Filled.Mic, "Live"),
                    Triple(Tab.ImageToSound, Icons.Filled.Image, "To sound"),
                    Triple(Tab.SoundToImage, Icons.Filled.GraphicEq, "To image"),
                    Triple(Tab.Editor, Icons.Filled.Brush, "Editor"),
                    Triple(Tab.Batch, Icons.Filled.FolderCopy, "Batch"),
                )
                for ((t, icon, label) in items) NavigationBarItem(vm.tab == t, { vm.tab = t }, { Icon(icon, null) },
                    label = { Text(label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)) })
            }
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            when (vm.tab) {
                Tab.Live -> LiveScreen(vm)
                Tab.ImageToSound -> ImageToSoundScreen(vm)
                Tab.SoundToImage -> SoundToImageScreen(vm)
                Tab.Editor -> EditorScreen(vm)
                Tab.Batch -> BatchScreen(vm)
            }
        }
    }

    if (about) AboutDialog(vm) { about = false }
    vm.update?.let { u -> UpdateDialog(vm, u) }
}

@Composable
private fun AboutDialog(vm: AppViewModel, onClose: () -> Unit) {
    val uri = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Spectrogram ${Updater.currentVersion}") },
        text = {
            Column {
                Text("See sound and hear pictures. Live: a scrolling spectrogram of the microphone or of the phone's sound. Image → Sound: a picture " +
                    "becomes a sound whose spectrogram shows the picture, also hidden in a song. Sound → Image: the spectrogram of any sound file. " +
                    "Editor: paint on a spectrogram. Batch: convert a whole folder.")
                Spacer(Modifier.height(12.dp))
                SwitchRow("Check for updates at start", null, vm.checkUpdates) { vm.setCheckUpdatesOption(it) }
                TextButton(onClick = { vm.checkForUpdate(manual = true) }) { Text("Check for updates now") }
                TextButton(onClick = { uri.openUri("https://github.com/${Updater.REPO}") }) { Text("github.com/${Updater.REPO}") }
                Text("Sounds, recordings and pictures are saved in ${com.polemarxos.spectrogram.audio.Files.SAVE_FOLDER}.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun UpdateDialog(vm: AppViewModel, u: Updater.Update) {
    val p = vm.updateProgress
    AlertDialog(
        onDismissRequest = { if (p == null) vm.update = null },
        title = { Text("Spectrogram ${u.version} is available") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(u.notes)
                if (p != null) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.installUpdate() }, enabled = p == null) { Text("Update now") } },
        dismissButton = { TextButton(onClick = { vm.update = null }, enabled = p == null) { Text("Later") } },
    )
}
