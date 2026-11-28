package com.nikashlabs.kothika.ui.entry

import com.nikashlabs.kothika.ui.theme.KothikaTheme
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import com.nikashlabs.kothika.ui.TitleEditor
import com.nikashlabs.kothika.ui.titleOrDefault
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.nikashlabs.kothika.KothikaApp
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.data.TranscriptSection
import com.nikashlabs.kothika.data.TranscriptStatus
import androidx.compose.ui.text.font.FontStyle
import com.nikashlabs.kothika.transcription.Languages
import com.nikashlabs.kothika.transcription.Transcription
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import com.nikashlabs.kothika.ui.formatDuration
import com.nikashlabs.kothika.ui.formatTimestamp
import kotlinx.coroutines.delay
import com.nikashlabs.kothika.storage.KothikaStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState

private const val SKIP_MS = 10_000L

@Composable
fun EntryScreen(entryId: Long, onDeleted: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as KothikaApp
    val entryFlow = remember(entryId) { app.database.entryDao().observe(entryId) }
    val entry by entryFlow.collectAsStateWithLifecycle(initialValue = null)

    val player = remember {
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .build()
    }
    var isPlaying by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var editingTitle by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = editingTitle) { editingTitle = false }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (player.duration > 0) duration = player.duration
                if (state == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(0)
                    position = 0
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    val audioPath = entry?.audioPath
    // Entries live in a shared folder, so the file can be deleted or moved outside the app.
    val fileMissing by produceState(false, audioPath) {
        value = audioPath != null && withContext(Dispatchers.IO) { !KothikaStorage.exists(context, audioPath) }
    }
    LaunchedEffect(audioPath) {
        if (audioPath == null) return@LaunchedEffect
        player.setMediaItem(MediaItem.fromUri(KothikaStorage.uri(context, audioPath)))
        player.prepare()
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            position = player.currentPosition
            delay(100)
        }
        position = player.currentPosition
    }

    val current = entry ?: return
    val total = if (duration > 0) duration else current.durationMs
    val fraction = if (dragging) dragFraction else if (total > 0) position.toFloat() / total else 0f

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            TitleBlock(
                title = current.title,
                timestamp = formatTimestamp(current.createdAt),
                editing = editingTitle,
                onStartEditing = { editingTitle = true },
                onDelete = { confirmDelete = true },
                onRename = { raw ->
                    editingTitle = false
                    val clean = titleOrDefault(current, raw)
                    if (clean != current.title) app.renameEntry(current, clean)
                },
            )

            Spacer(Modifier.height(48.dp))

            if (fileMissing) {
                Text(
                    "The audio file for this entry is missing. It may have been moved or deleted " +
                        "outside Kothika (Documents/${KothikaStorage.FOLDER}).",
                    style = KothikaTheme.type.body,
                    color = KothikaTheme.colors.error,
                )
                Spacer(Modifier.height(24.dp))
            }

            Slider(
                value = fraction.coerceIn(0f, 1f),
                onValueChange = {
                    dragging = true
                    dragFraction = it
                },
                onValueChangeFinished = {
                    val target = (dragFraction * total).toLong()
                    player.seekTo(target)
                    position = target
                    dragging = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = KothikaTheme.colors.primary,
                    activeTrackColor = KothikaTheme.colors.primary,
                    inactiveTrackColor = KothikaTheme.colors.surface,
                ),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val shown = if (dragging) (dragFraction * total).toLong() else position
                Text(formatDuration(shown), style = KothikaTheme.type.caption, color = KothikaTheme.colors.textMuted)
                Text(formatDuration(total), style = KothikaTheme.type.caption, color = KothikaTheme.colors.textMuted)
            }

            Spacer(Modifier.height(24.dp))

            fun skip(deltaMs: Long) {
                val target = (player.currentPosition + deltaMs).coerceIn(0L, total)
                player.seekTo(target)
                position = target
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { skip(-SKIP_MS) }, modifier = Modifier.size(56.dp)) {
                    Icon(
                        Icons.Rounded.Replay10,
                        contentDescription = "Back 10 seconds",
                        tint = KothikaTheme.colors.text,
                        modifier = Modifier.size(32.dp),
                    )
                }
                val label = if (isPlaying) "Pause" else "Play"
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(KothikaTheme.colors.primary)
                        .clickable(onClickLabel = label, role = Role.Button) {
                            if (isPlaying) player.pause() else player.play()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = label,
                        tint = KothikaTheme.colors.onPrimary,
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(onClick = { skip(SKIP_MS) }, modifier = Modifier.size(56.dp)) {
                    Icon(
                        Icons.Rounded.Forward10,
                        contentDescription = "Forward 10 seconds",
                        tint = KothikaTheme.colors.text,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }

            Spacer(Modifier.height(48.dp))

            val progress by Transcription.progress.collectAsStateWithLifecycle()
            val sections by remember(entryId) { app.database.entryDao().observeSections(entryId) }
                .collectAsStateWithLifecycle(initialValue = emptyList())
            TranscriptionSection(
                entry = current,
                sections = sections,
                percent = progress[current.id],
                onRetry = { app.appScope.launch { Transcription.retry(app, app.database.entryDao(), current.id) } },
                onChangeLanguage = { language ->
                    app.appScope.launch {
                        Transcription.chooseLanguage(app, app.database.entryDao(), current.id, language)
                    }
                },
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this entry?") },
            text = { Text("The recording will be permanently removed.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    player.stop()
                    app.deleteEntry(current)
                    onDeleted()
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TitleBlock(
    title: String,
    timestamp: String,
    editing: Boolean,
    onStartEditing: () -> Unit,
    onDelete: () -> Unit,
    onRename: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (editing) {
                TitleEditor(
                    initial = title,
                    onDone = onRename,
                    textStyle = KothikaTheme.type.heading,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(title, style = KothikaTheme.type.heading)
            }
            // The default title is the timestamp; don't show it twice.
            if (title != timestamp || editing) {
                Spacer(Modifier.height(4.dp))
                Text(
                    timestamp,
                    style = KothikaTheme.type.caption,
                    color = KothikaTheme.colors.textMuted,
                )
            }
        }
        // Rename and delete are infrequent, so they live behind a menu.
        if (!editing) {
            var menuOpen by remember { mutableStateOf(false) }
            // Centre the 48dp button on the title's first line instead of letting it push the timestamp down.
            val lineHeight = with(LocalDensity.current) { KothikaTheme.type.heading.lineHeight.toDp() }
            Box(Modifier.offset(y = (lineHeight - 48.dp) / 2)) {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = KothikaTheme.colors.textMuted,
                    )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onStartEditing()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        leadingIcon = {
                            Icon(Icons.Rounded.Delete, contentDescription = null)
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

/** Placeholder until transcription ships (Phase 2). */
/**
 * The transcript, or where it's at: waiting, in progress, nothing heard, failed, or in a language
 * Kothika can't transcribe yet. The language label lets the user correct a wrong detection.
 */
@Composable
private fun TranscriptionSection(
    entry: Entry,
    sections: List<TranscriptSection>,
    percent: Int?,
    onRetry: () -> Unit,
    onChangeLanguage: (String?) -> Unit,
) {
    val running = percent != null
    if (entry.transcriptStatus == TranscriptStatus.DONE && !running) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (sections.isEmpty()) {
                    // Transcribed before sections existed.
                    Text(entry.transcript.orEmpty(), style = KothikaTheme.type.body, modifier = Modifier.fillMaxWidth())
                }
                for (section in sections) {
                    if (section.text != null) {
                        Text(section.text, style = KothikaTheme.type.body, modifier = Modifier.fillMaxWidth())
                    } else if (section.language !in Languages.TRANSCRIBABLE) {
                        Text(
                            "${Languages.name(section.language)}, ${clock(section.startMs)}–${clock(section.endMs)}: " +
                                "transcription coming soon",
                            style = KothikaTheme.type.body.copy(fontStyle = FontStyle.Italic),
                            color = KothikaTheme.colors.textMuted,
                        )
                    }
                }
            }
        }
        LanguageLabel(entry, sections, onChangeLanguage)
        return
    }
    if (entry.transcriptStatus == TranscriptStatus.LANGUAGE_UNAVAILABLE && !running) {
        StatusBox {
            Text(
                "${Languages.name(entry.language)} transcription is coming soon.",
                style = KothikaTheme.type.body,
                color = KothikaTheme.colors.textMuted,
            )
            Spacer(Modifier.height(4.dp))
            val other = Languages.other(entry.language)
            TextButton(onClick = { onChangeLanguage(other) }) {
                Text("It's ${Languages.name(other)}: transcribe it", color = KothikaTheme.colors.primary)
            }
        }
        return
    }
    StatusBox {
        val status = if (running) TranscriptStatus.RUNNING else entry.transcriptStatus
        val message = when (status) {
            TranscriptStatus.RUNNING -> if (percent != null && percent > 0) "Transcribing… $percent%" else "Transcribing…"
            TranscriptStatus.EMPTY -> "No speech found in this entry."
            TranscriptStatus.FAILED -> "Couldn't transcribe this entry."
            else -> "Waiting to be transcribed"
        }
        Text(message, style = KothikaTheme.type.body, color = KothikaTheme.colors.textMuted)
        if (status == TranscriptStatus.RUNNING) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { (percent ?: 0) / 100f },
                modifier = Modifier.fillMaxWidth(0.6f),
                color = KothikaTheme.colors.primary,
                trackColor = KothikaTheme.colors.border,
                drawStopIndicator = {},
            )
        }
        if (status == TranscriptStatus.FAILED) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onRetry) { Text("Try again", color = KothikaTheme.colors.primary) }
        }
    }
}

@Composable
private fun StatusBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(KothikaTheme.colors.surface)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

/**
 * "English · Change" or "72% English, 28% Bengali · Change". Change redoes the transcript all in
 * one language, or back to detecting it section by section.
 */
@Composable
private fun LanguageLabel(entry: Entry, sections: List<TranscriptSection>, onChangeLanguage: (String?) -> Unit) {
    val byLanguage = sections.groupBy { it.language }.mapValues { (_, list) -> list.sumOf { it.endMs - it.startMs } }
    val total = byLanguage.values.sum()
    val summary = when {
        byLanguage.size > 1 && total > 0 -> {
            val sorted = byLanguage.entries.sortedByDescending { it.value }
            val percents = sorted.map { (it.value * 100 + total / 2) / total }.toMutableList()
            percents[percents.lastIndex] = 100 - percents.dropLast(1).sum() // so they add up to 100
            sorted.zip(percents).joinToString(", ") { (e, p) -> "$p% ${Languages.name(e.key)}" }
        }
        else -> Languages.name(entry.language ?: byLanguage.keys.firstOrNull() ?: return)
    } + if (entry.languageByUser) " (set by you)" else ""

    var menuOpen by remember { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(summary, style = KothikaTheme.type.caption, color = KothikaTheme.colors.textMuted)
        Text(" · ", style = KothikaTheme.type.caption, color = KothikaTheme.colors.textMuted)
        Box {
            Text(
                "Change",
                style = KothikaTheme.type.caption,
                color = KothikaTheme.colors.text,
                modifier = Modifier
                    .clickable(onClickLabel = "Change transcript language") { menuOpen = true }
                    .padding(vertical = 8.dp),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val choices = listOf<Pair<String?, String>>(null to "Detect automatically") +
                    Languages.SPOKEN.map { it to "All ${Languages.name(it)}" }
                for ((language, label) in choices) {
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            menuOpen = false
                            onChangeLanguage(language)
                        },
                    )
                }
            }
        }
    }
}

/** m:ss, or h:mm:ss for long entries. */
private fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
