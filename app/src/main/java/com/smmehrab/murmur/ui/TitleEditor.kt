package com.smmehrab.murmur.ui

import com.smmehrab.murmur.ui.theme.MurmurTheme
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.smmehrab.murmur.data.Entry

/** An empty title falls back to the default (the timestamp). */
fun titleOrDefault(entry: Entry, raw: String): String =
    raw.trim().ifEmpty { formatTimestamp(entry.createdAt) }

/** Inline title editor: focuses itself with the text selected; Done or tapping away saves. */
@Composable
fun TitleEditor(
    initial: String,
    onDone: (String) -> Unit,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val state = rememberTextFieldState(initial, TextRange(0, initial.length))
    val focus = remember { FocusRequester() }
    var hadFocus by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    fun finish() {
        if (!finished) {
            finished = true
            // Drop focus so the Enter key doesn't land on the next control (e.g. Play).
            focusManager.clearFocus(force = true)
            onDone(state.text.toString())
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = textStyle.copy(color = MurmurTheme.colors.text),
        cursorBrush = SolidColor(MurmurTheme.colors.primary),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Done,
        ),
        onKeyboardAction = { finish() },
        modifier = modifier
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) hadFocus = true else if (hadFocus) finish() },
    )
}
