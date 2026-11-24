package com.smmehrab.murmur.ui.entries

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.smmehrab.murmur.MurmurApp
import com.smmehrab.murmur.data.Entry
import com.smmehrab.murmur.ui.formatDuration
import com.smmehrab.murmur.ui.formatTimestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class EntriesViewModel(private val app: MurmurApp) : ViewModel() {
    private val dao = app.database.entryDao()

    /** Swiped away but still undoable: hidden from view, not yet removed from disk. */
    private val pendingDeletes = MutableStateFlow<Map<Long, Entry>>(emptyMap())

    /** Null until the first database read, so the empty state doesn't flash. */
    val entries: StateFlow<List<Entry>?> = combine(dao.observeCompleted(), pendingDeletes) { all, pending ->
        all.filterNot { it.id in pending }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(entry: Entry, title: String) {
        val clean = title.trim().ifEmpty { formatTimestamp(entry.createdAt) }
        if (clean == entry.title) return
        viewModelScope.launch { dao.rename(entry.id, clean, System.currentTimeMillis()) }
    }

    fun delete(entry: Entry) = pendingDeletes.update { it + (entry.id to entry) }

    fun undoDelete(id: Long) = pendingDeletes.update { it - id }

    fun commitDelete(id: Long) {
        val entry = pendingDeletes.value[id] ?: return
        pendingDeletes.update { it - id }
        app.appScope.launch {
            File(app.filesDir, entry.audioPath).delete()
            dao.delete(id)
        }
    }

    override fun onCleared() {
        // Leaving the screen before the Undo snackbar times out still deletes.
        pendingDeletes.value.keys.toList().forEach(::commitDelete)
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { EntriesViewModel(this[APPLICATION_KEY] as MurmurApp) }
        }
    }
}

@Composable
fun EntriesScreen(
    onOpenEntry: (Long) -> Unit,
    viewModel: EntriesViewModel = viewModel(factory = EntriesViewModel.Factory),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = editingId != null) { editingId = null }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        val list = entries
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "No murmurs yet",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(list, key = { it.id }) { entry ->
                    SwipeToDelete(onDelete = {
                        viewModel.delete(entry)
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val result = snackbar.showSnackbar(
                                message = "Murmur deleted",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                viewModel.undoDelete(entry.id)
                            } else {
                                viewModel.commitDelete(entry.id)
                            }
                        }
                    }) {
                        EntryRow(
                            entry = entry,
                            editing = editingId == entry.id,
                            onClick = { if (editingId == null) onOpenEntry(entry.id) else editingId = null },
                            onLongClick = { editingId = entry.id },
                            onRename = { title ->
                                viewModel.rename(entry, title)
                                editingId = null
                            },
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) onDelete()
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.background)
            }
        },
    ) {
        Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: Entry,
    editing: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: (String) -> Unit,
) {
    val timestamp = formatTimestamp(entry.createdAt)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Rename")
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            if (editing) {
                TitleEditor(entry.title, onDone = onRename)
            } else {
                Text(entry.title, style = MaterialTheme.typography.bodyLarge)
            }
            // The default title is the timestamp; don't show it twice.
            if (entry.title != timestamp || editing) {
                Text(
                    timestamp,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            formatDuration(entry.durationMs),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TitleEditor(initial: String, onDone: (String) -> Unit) {
    val state = rememberTextFieldState(initial, TextRange(0, initial.length))
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onBackground),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Done,
        ),
        onKeyboardAction = { onDone(state.text.toString()) },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged {
                // Tapping elsewhere also saves.
                if (it.isFocused) hadFocus = true else if (hadFocus) onDone(state.text.toString())
            },
    )
}
