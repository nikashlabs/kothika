package com.nikashlabs.kothika.ui.home

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.nikashlabs.kothika.ui.entries.EntriesList
import kotlinx.coroutines.launch
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.nikashlabs.kothika.KothikaApp
import com.nikashlabs.kothika.recording.Discard
import com.nikashlabs.kothika.recording.RecState
import com.nikashlabs.kothika.storage.KothikaStorage
import com.nikashlabs.kothika.recording.RecorderState
import com.nikashlabs.kothika.recording.RecordingService
import com.nikashlabs.kothika.ui.formatDuration
import com.nikashlabs.kothika.ui.theme.KothikaTheme
import kotlinx.coroutines.delay

/** Handle bar and spacing around the "Kothika" label; the label's own height is added at runtime. */
private val PANEL_HEADER_CHROME = 46.dp

/** Grows with the system text size so the label is never clipped. */
@Composable
private fun panelHeaderHeight() =
    PANEL_HEADER_CHROME + with(LocalDensity.current) { KothikaTheme.type.heading.lineHeight.toDp() }
private const val SWIPE_UP_DP = 48
private const val EXIT_SAVE_TIMEOUT_MS = 10_000L

/**
 * One screen: the recorder, with the entries list in a pull-up panel.
 * Swipe up (or tap the handle) to expand the list over the recorder; swipe down or Back to return.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpenEntry: (Long) -> Unit) {
    val scaffoldState = rememberBottomSheetScaffoldState(
        bottomSheetState = rememberStandardBottomSheetState(
            initialValue = SheetValue.PartiallyExpanded,
            skipHiddenState = true,
        ),
    )
    val sheet = scaffoldState.bottomSheetState
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val expanded = sheet.currentValue == SheetValue.Expanded
    val expanding = sheet.targetValue == SheetValue.Expanded

    fun expand() = scope.launch { sheet.expand() }
    fun collapse() = scope.launch { sheet.partialExpand() }

    // Back, in order: the info sheet closes itself (its own window); an open list collapses;
    // otherwise keep any recording in progress as a draft and close the app.
    val context = LocalContext.current
    val activity = LocalActivity.current
    var exiting by remember { mutableStateOf(false) }
    BackHandler(enabled = !exiting) {
        exiting = true
        scope.launch {
            val s = RecorderState.state.value
            if (s is RecState.Recording || s is RecState.Paused) RecordingService.saveDraft(context)
            // Leave only once the audio is safely written, so closing can't cut it short.
            withTimeoutOrNull(EXIT_SAVE_TIMEOUT_MS) {
                RecorderState.state.first { it == RecState.Idle || it == RecState.Saved || it is RecState.Draft }
            }
            RecorderState.acknowledgeSaved()
            // Closes the activity and removes it from recents. Not System.exit: the service must finish cleanly.
            activity?.finishAndRemoveTask()
        }
    }
    // "Entry discarded · Undo". When it goes away, including because a new recording started,
    // the discarded audio is deleted for good.
    val app = context.applicationContext as KothikaApp
    val discarded by Discard.pending.collectAsStateWithLifecycle()
    val recState by RecorderState.state.collectAsStateWithLifecycle()
    LaunchedEffect(discarded) {
        if (discarded == null) return@LaunchedEffect
        var undo = false
        try {
            undo = snackbar.showSnackbar("Entry discarded", actionLabel = "Undo", duration = SnackbarDuration.Long) ==
                SnackbarResult.ActionPerformed
        } finally {
            // Also when the screen goes away (app closed): the process may live on, but the chance to undo doesn't.
            if (undo) app.appScope.launch { Discard.undo(app, app.database.entryDao()) } else Discard.purge(app)
        }
    }
    // Also when the list opens: the Undo belongs to the recorder.
    LaunchedEffect(recState, expanding) {
        if ((recState != RecState.Idle || expanding) && discarded != null) snackbar.currentSnackbarData?.dismiss()
    }

    // Registered later, so it takes priority while the list is open (or opening).
    BackHandler(enabled = expanded || expanding) { collapse() }

    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Hide the list while collapsed so it doesn't peek out behind the navigation bar.
    val listAlpha by animateFloatAsState(if (expanded || expanding) 1f else 0f, label = "listAlpha")
    val swipeUpPx = with(LocalDensity.current) { SWIPE_UP_DP.dp.toPx() }

    BoxWithConstraints {
        val fullHeight = maxHeight
        BottomSheetScaffold(
            scaffoldState = scaffoldState,
            sheetPeekHeight = panelHeaderHeight() + navBar,
            sheetContainerColor = KothikaTheme.colors.surface,
            sheetContentColor = KothikaTheme.colors.text,
            sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            sheetShadowElevation = 0.dp,
            sheetDragHandle = null,
            // Keep the snackbar above the system navigation buttons so Undo can be tapped.
            snackbarHost = { SnackbarHost(snackbar, Modifier.navigationBarsPadding().padding(bottom = 8.dp)) },
            sheetContent = {
                Column(Modifier.fillMaxWidth().height(fullHeight - statusBar)) {
                    PanelHeader(expanded = expanded, onClick = { if (expanded) collapse() else expand() })
                    EntriesList(
                        onOpenEntry = onOpenEntry,
                        snackbar = snackbar,
                        modifier = Modifier.weight(1f).alpha(listAlpha).navigationBarsPadding(),
                    )
                }
            },
        ) { padding ->
            Recorder(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    // Swipe up anywhere on the recorder to open the list.
                    .pointerInput(Unit) {
                        var dragged = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragged = 0f },
                            onDragEnd = { if (dragged < -swipeUpPx) expand() },
                        ) { change, dy ->
                            dragged += dy
                            change.consume()
                        }
                    },
            )
        }
    }
}

@Composable
private fun PanelHeader(expanded: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(panelHeaderHeight())
            .clickable(onClickLabel = if (expanded) "Hide entries" else "Show entries", onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .size(width = 32.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(KothikaTheme.colors.border),
        )
        Spacer(Modifier.height(16.dp))
        // Doubles as the app's name and the way into the list.
        Text(
            "Kothika",
            style = KothikaTheme.type.heading,
            color = KothikaTheme.colors.text,
        )
    }
}

/** The circle, its status line and hints. */
@Composable
private fun Recorder(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by RecorderState.state.collectAsStateWithLifecycle()
    var micDenied by rememberSaveable { mutableStateOf(false) }
    var showInfo by rememberSaveable { mutableStateOf(false) }

    val requestPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val mic = results[Manifest.permission.RECORD_AUDIO] ?: hasMic(context)
        micDenied = !mic
        // Without storage access (Android 8–9 only) entries are kept inside the app instead.
        if (mic) RecordingService.start(context)
    }

    /** Starts a new recording or carries on the draft. */
    fun start() {
        val needed = buildList {
            if (!hasMic(context)) add(Manifest.permission.RECORD_AUDIO)
            if (!KothikaStorage.canWrite(context)) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (needed.isEmpty()) {
            micDenied = false
            RecordingService.start(context)
        } else {
            requestPermissions.launch(needed.toTypedArray())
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
        is RecState.Paused, is RecState.Draft -> CircleMode.Paused
        else -> CircleMode.Idle
    }
    val active = mode != CircleMode.Idle
    val hold = rememberHoldState()

    // The whole screen is the record button; the circle just shows the state.
    Box(
        modifier.recordGestures(
            mode = mode,
            hold = hold,
            onTap = {
                when (state) {
                    is RecState.Recording -> RecordingService.pause(context)
                    is RecState.Paused -> RecordingService.resume(context)
                    is RecState.Draft -> start()
                    RecState.Saving -> Unit
                    RecState.Idle, RecState.Saved -> start()
                }
            },
            onHoldComplete = if (active) ({ RecordingService.stop(context) }) else null,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            RecordCircle(
                mode = mode,
                level = (state as? RecState.Recording)?.level ?: 0f,
                hold = hold,
            )
            Spacer(Modifier.height(24.dp))
            // As tall as the timer, so switching between timer and "Tap to start" doesn't move the circle.
            val timerHeight = with(LocalDensity.current) { KothikaTheme.type.timer.lineHeight.toDp() }
            Box(Modifier.height(timerHeight), contentAlignment = Alignment.Center) {
                Text(
                    text = when (val s = state) {
                        is RecState.Recording -> formatDuration(s.elapsedMs)
                        is RecState.Paused -> formatDuration(s.elapsedMs)
                        is RecState.Draft -> formatDuration(s.elapsedMs)
                        RecState.Saving -> "Saving…"
                        RecState.Saved -> "Saved"
                        RecState.Idle -> "Tap anywhere to start"
                    },
                    style = if (active) KothikaTheme.type.timer else KothikaTheme.type.title,
                    color = if (mode == CircleMode.Paused) KothikaTheme.colors.textMuted else Color.Unspecified,
                )
            }
            Spacer(Modifier.height(8.dp))
            // Fixed height so the circle doesn't jump between states.
            Box(Modifier.height(96.dp), contentAlignment = Alignment.TopCenter) {
                when (mode) {
                    CircleMode.Recording -> Hint("Tap to pause · Hold to finish")
                    CircleMode.Paused -> Hint(
                        if (state is RecState.Draft) {
                            "Unfinished · Tap to resume · Hold to finish"
                        } else {
                            "Paused · Tap to resume · Hold to finish"
                        },
                    )
                    CircleMode.Idle -> if (micDenied) {
                        MicDenied(onOpenSettings = {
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
        // Consumes its own taps, so it never starts a recording.
        IconButton(
            onClick = { showInfo = true },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
        ) {
            Icon(Icons.Outlined.Info, contentDescription = "About Kothika", tint = KothikaTheme.colors.textMuted)
        }
        // Only while paused, so a stray tap during recording can't throw anything away.
        if (mode == CircleMode.Paused) {
            TextButton(
                onClick = { RecordingService.discard(context) },
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(8.dp),
            ) {
                Text("Discard", style = KothikaTheme.type.caption, color = KothikaTheme.colors.textMuted)
            }
        }
    }
    if (showInfo) InfoSheet(onDismiss = { showInfo = false })
}

private fun hasMic(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = KothikaTheme.type.caption,
        color = KothikaTheme.colors.textMuted,
    )
}

@Composable
private fun MicDenied(onOpenSettings: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "Kothika needs microphone access to record.",
            style = KothikaTheme.type.body,
            color = KothikaTheme.colors.textMuted,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onOpenSettings) { Text("Open settings") }
    }
}
