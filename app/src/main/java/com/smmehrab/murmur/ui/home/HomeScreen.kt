package com.smmehrab.murmur.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smmehrab.murmur.recording.RecState
import com.smmehrab.murmur.recording.RecorderState
import com.smmehrab.murmur.recording.RecordingService
import com.smmehrab.murmur.ui.formatDuration
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenEntries: () -> Unit) {
    val context = LocalContext.current
    val state by RecorderState.state.collectAsStateWithLifecycle()
    var micDenied by rememberSaveable { mutableStateOf(false) }

    val requestMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micDenied = !granted
        if (granted) RecordingService.start(context)
    }

    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    fun start() {
        if (hasMic()) {
            micDenied = false
            RecordingService.start(context)
        } else {
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // Show "Saved" briefly, then return to idle.
    LaunchedEffect(state) {
        if (state == RecState.Saved) {
            delay(1_500)
            RecorderState.acknowledgeSaved()
        }
    }

    val mode = when (state) {
        is RecState.Recording -> CircleMode.Recording
        is RecState.Paused -> CircleMode.Paused
        else -> CircleMode.Idle
    }
    val active = mode != CircleMode.Idle

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Murmur") },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
        bottomBar = { MurmursBar(onClick = onOpenEntries) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            RecordCircle(
                mode = mode,
                level = (state as? RecState.Recording)?.level ?: 0f,
                onTap = {
                    when (state) {
                        is RecState.Recording -> RecordingService.pause(context)
                        is RecState.Paused -> RecordingService.resume(context)
                        RecState.Saving -> Unit
                        RecState.Idle, RecState.Saved -> start()
                    }
                },
                onHoldComplete = if (active) ({ RecordingService.stop(context) }) else null,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = when (val s = state) {
                    is RecState.Recording -> formatDuration(s.elapsedMs)
                    is RecState.Paused -> formatDuration(s.elapsedMs)
                    RecState.Saving -> "Saving…"
                    RecState.Saved -> "Saved"
                    RecState.Idle -> "Tap to start"
                },
                style = MaterialTheme.typography.titleMedium,
                color = if (mode == CircleMode.Paused) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Spacer(Modifier.height(8.dp))
            // Fixed height so the circle doesn't jump between states.
            Box(Modifier.height(96.dp), contentAlignment = Alignment.TopCenter) {
                when (mode) {
                    CircleMode.Recording -> Hint("Tap to pause · Hold to finish")
                    CircleMode.Paused -> PausedControls(
                        onStop = { RecordingService.stop(context) },
                        onResume = { RecordingService.resume(context) },
                    )
                    CircleMode.Idle -> if (micDenied) MicDenied(onOpenSettings = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    })
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PausedControls(onStop: () -> Unit, onResume: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Hint("Paused")
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            OutlinedIconButton(onClick = onStop, border = border, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop and save")
            }
            OutlinedIconButton(onClick = onResume, border = border, modifier = Modifier.size(56.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume")
            }
        }
    }
}

@Composable
private fun MicDenied(onOpenSettings: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "Murmur needs microphone access to record.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onOpenSettings) { Text("Open settings") }
    }
}

/** Thumb-reachable entry to the list of past murmurs. */
@Composable
private fun MurmursBar(onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        TextButton(onClick = onClick) {
            Icon(
                Icons.AutoMirrored.Rounded.List,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text("Murmurs", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
