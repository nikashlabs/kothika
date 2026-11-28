package com.nikashlabs.kothika.ui.entries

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nikashlabs.kothika.KothikaApp
import com.nikashlabs.kothika.data.Entry
import com.nikashlabs.kothika.ui.TitleEditor
import com.nikashlabs.kothika.ui.formatDuration
import com.nikashlabs.kothika.ui.formatMonth
import com.nikashlabs.kothika.ui.formatTimestamp
import com.nikashlabs.kothika.ui.theme.KothikaTheme
import com.nikashlabs.kothika.ui.titleOrDefault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class EntriesViewModel(private val app: KothikaApp) : ViewModel() {
    private val dao = app.database.entryDao()

    /** Swiped away but still undoable: hidden from view, not yet removed from disk. */
    private val pendingDeletes = MutableStateFlow<Map<Long, Entry>>(emptyMap())

    /** Null until the first database read, so the empty state doesn't flash. */
    val entries: StateFlow<List<Entry>?> = combine(dao.observeCompleted(), pendingDeletes) { all, pending ->
        all.filterNot { it.id in pending }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun rename(entry: Entry, title: String) {
        val clean = titleOrDefault(entry, title)
        if (clean == entry.title) return
        app.renameEntry(entry, clean)
    }

    fun delete(entry: Entry) = pendingDeletes.update { it + (entry.id to entry) }

    fun undoDelete(id: Long) = pendingDeletes.update { it - id }

    fun commitDelete(id: Long) {
        val entry = pendingDeletes.value[id] ?: return
        pendingDeletes.update { it - id }
        app.deleteEntry(entry)
    }

    override fun onCleared() {
        // Leaving the screen before the Undo snackbar times out still deletes.
        pendingDeletes.value.keys.toList().forEach(::commitDelete)
    }

    companion object {
        val Factory = viewModelFactory {
            initializer { EntriesViewModel(this[APPLICATION_KEY] as KothikaApp) }
        }
    }
}

/** The entries list: month sections, tap to open, long-press to rename, swipe left to delete. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntriesList(
    onOpenEntry: (Long) -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    viewModel: EntriesViewModel = viewModel(factory = EntriesViewModel.Factory),
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = editingId != null) { editingId = null }

    Box(modifier) {
        val list = entries
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No entries yet",
                    style = KothikaTheme.type.body,
                    color = KothikaTheme.colors.textMuted,
                )
            }
            else -> LazyColumn(Modifier.fillMaxSize()) {
                // Newest first, so groupBy keeps months in reverse-chronological order.
                list.groupBy { formatMonth(it.createdAt) }.forEach { (month, monthEntries) ->
                stickyHeader(key = "month-$month") { MonthHeader(month) }
                items(monthEntries, key = { it.id }) { entry ->
                    SwipeToDelete(onDelete = {
                        viewModel.delete(entry)
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val result = snackbar.showSnackbar(
                                message = "Entry deleted",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long,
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
                    HorizontalDivider(color = KothikaTheme.colors.border.copy(alpha = 0.4f))
                }
                }
            }
        }
    }
}

@Composable
private fun SwipeToDelete(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        if (state.currentValue == SwipeToDismissBoxValue.EndToStart) {
            onDelete()
            // The list keeps this state for the row's key. Reset it, or a row brought back by
            // Undo would come back swiped away and delete itself again. (After onDelete: the
            // reset restarts this effect.)
            state.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(KothikaTheme.colors.border).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = KothikaTheme.colors.text)
            }
        },
    ) {
        Box(Modifier.background(KothikaTheme.colors.surface)) { content() }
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
                TitleEditor(
                    initial = entry.title,
                    onDone = onRename,
                    textStyle = KothikaTheme.type.body,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(entry.title, style = KothikaTheme.type.body)
            }
            // The default title is the timestamp; don't show it twice.
            if (entry.title != timestamp || editing) {
                Text(
                    timestamp,
                    style = KothikaTheme.type.caption,
                    color = KothikaTheme.colors.textMuted,
                )
            }
        }
        Text(
            formatDuration(entry.durationMs),
            style = KothikaTheme.type.caption,
            color = KothikaTheme.colors.textMuted,
        )
    }
}

@Composable
private fun MonthHeader(month: String) {
    Text(
        text = month,
        style = KothikaTheme.type.title,
        color = KothikaTheme.colors.textMuted,
        modifier = Modifier
            .fillMaxWidth()
            .background(KothikaTheme.colors.surface)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
    )
}
