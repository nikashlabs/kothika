package com.smmehrab.murmur.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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

    // Show "Saved" briefly, then return to idle.
    LaunchedEffect(state) {
        if (state == RecState.Saved) {
            delay(1_500)
            RecorderState.acknowledgeSaved()
        }
    }

    val recording = state as? RecState.Recording

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Murmur") },
                actions = {
                    IconButton(onClick = onOpenEntries) {
                        Icon(Icons.AutoMirrored.Rounded.List, contentDescription = "Murmurs")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            RecordCircle(
                recording = recording != null,
                level = recording?.level ?: 0f,
                onClick = {
                    when {
                        state is RecState.Recording -> RecordingService.stop(context)
                        state == RecState.Saving -> Unit
                        hasMic() -> { micDenied = false; RecordingService.start(context) }
                        else -> requestMic.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
            )
            Spacer(Modifier.height(24.dp))
            Text(
                text = when (state) {
                    is RecState.Recording -> formatDuration(recording!!.elapsedMs)
                    RecState.Saving -> "Saving…"
                    RecState.Saved -> "Saved"
                    RecState.Idle -> "Tap to start"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            if (micDenied) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = "Murmur needs microphone access to record.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null),
                        ),
                    )
                }) { Text("Open settings") }
            }
        }
    }
}
