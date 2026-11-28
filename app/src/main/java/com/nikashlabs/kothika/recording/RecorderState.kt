package com.nikashlabs.kothika.recording

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RecState {
    data object Idle : RecState
    data class Recording(val elapsedMs: Long, val level: Float) : RecState
    data class Paused(val elapsedMs: Long) : RecState

    /** A paused recording saved when the app was closed; nothing is running. Tap resumes it. */
    data class Draft(val elapsedMs: Long) : RecState
    data object Saving : RecState
    data object Saved : RecState
}

/** Process-wide recorder state: written by [RecordingService], observed by the UI. */
object RecorderState {
    private val _state = MutableStateFlow<RecState>(RecState.Idle)
    val state: StateFlow<RecState> = _state.asStateFlow()

    internal fun set(value: RecState) {
        _state.value = value
    }

    /** Shows a draft found at launch, unless something has already started. */
    internal fun showDraft(elapsedMs: Long) {
        _state.compareAndSet(RecState.Idle, RecState.Draft(elapsedMs))
    }

    /** UI calls this after showing the "saved" confirmation. */
    fun acknowledgeSaved() {
        _state.compareAndSet(RecState.Saved, RecState.Idle)
    }
}
