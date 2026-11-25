package com.smmehrab.murmur.ui.home

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.smmehrab.murmur.BuildConfig
import com.smmehrab.murmur.storage.MurmurStorage
import com.smmehrab.murmur.ui.theme.MurmurTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val STEPS = listOf(
    "Tap anywhere to start recording.",
    "Tap again to pause, and once more to resume. Going back while recording keeps it as a draft to carry on later.",
    "Press and hold to finish. The murmur is saved right away.",
    "Swipe up, or tap Murmur at the bottom, to see your murmurs. Tap one to play it.",
    "Press and hold a murmur to rename it, or swipe it left to delete it. While playing one, the ⋮ menu does both.",
)

/** What Murmur is, how to use it, and where the recordings live. Back or swipe down closes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoSheet(onDismiss: () -> Unit) {
    // Read from the code that saves the files, so it can't drift from the real location.
    val path = remember { MurmurStorage.displayPath() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }

    val colors = MurmurTheme.colors
    val type = MurmurTheme.type
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.bg,
        contentColor = colors.text,
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
        ) {
            Text("Murmur: Voice Journal", style = type.heading)
            Spacer(Modifier.height(8.dp))
            Text(
                "Think out loud. Everything stays on your phone.",
                style = type.body,
            )

            Section("How it works")
            STEPS.forEachIndexed { i, step ->
                Row(Modifier.padding(vertical = 4.dp)) {
                    Text("${i + 1}.", style = type.body, color = colors.textMuted, modifier = Modifier.width(24.dp))
                    Text(step, style = type.body)
                }
            }

            Section("Where recordings are stored")
            Text(path, style = type.caption, color = colors.textMuted)
            Spacer(Modifier.height(4.dp))
            Text(
                "Finished murmurs are saved here, so you can open or back them up with any file manager.",
                style = type.caption,
                color = colors.textMuted,
            )
            Spacer(Modifier.height(12.dp))
            val context = LocalContext.current
            // No file manager that opens folders: copy the path instead, so it can be pasted into one.
            var noFileManager by remember { mutableStateOf(false) }
            OutlinedButton(onClick = {
                if (!noFileManager && MurmurStorage.openFolder(context)) return@OutlinedButton
                noFileManager = true
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Murmur recordings folder", path)))
                    copied = true
                }
            }) {
                Icon(
                    when {
                        copied -> Icons.Rounded.Check
                        noFileManager -> Icons.Rounded.ContentCopy
                        else -> Icons.Rounded.FolderOpen
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    when {
                        copied -> "Path copied"
                        noFileManager -> "Copy path"
                        else -> "Open in Files"
                    },
                )
            }
            if (noFileManager) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "No file manager here can open the folder directly. Paste the path into yours.",
                    style = type.caption,
                    color = colors.textMuted,
                )
            }

            Section("Version")
            Text(BuildConfig.VERSION_NAME, style = type.body)
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(24.dp))
    Text(title, style = MurmurTheme.type.title)
    Spacer(Modifier.height(8.dp))
}
