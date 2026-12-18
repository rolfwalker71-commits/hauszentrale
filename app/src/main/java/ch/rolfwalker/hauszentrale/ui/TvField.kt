package ch.rolfwalker.hauszentrale.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import ch.rolfwalker.hauszentrale.system.Device
import ch.rolfwalker.hauszentrale.ui.theme.Hz

/**
 * Text field. On a TV the arrow keys only pass over it: the keyboard opens when OK is pressed on the field,
 * and «Fertig» or Back on the keyboard returns to moving between fields. Elsewhere a normal field.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HzField(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth(),
    secret: Boolean = false, placeholder: String? = null, keyboardType: KeyboardType = if (secret) KeyboardType.Password else KeyboardType.Uri,
) {
    val ctx = LocalContext.current
    val tv = remember { Device.isTv(ctx) }
    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Hz.accent, unfocusedBorderColor = Color(0xFF3A4452))
    val visual = if (secret) PasswordVisualTransformation() else VisualTransformation.None
    if (!tv) {
        OutlinedTextField(
            value, onChange, modifier, singleLine = true, label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } },
            visualTransformation = visual, keyboardOptions = KeyboardOptions(keyboardType = keyboardType), colors = colors,
        )
        return
    }
    var editing by remember { mutableStateOf(false) }
    var boxFocused by remember { mutableStateOf(false) }
    val box = remember { FocusRequester() }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    fun stop() { editing = false; keyboard?.hide(); runCatching { box.requestFocus() } }
    LaunchedEffect(editing) { if (editing) { runCatching { field.requestFocus() }; keyboard?.show() } }
    // The TV keyboard swallows Back itself and only hides: notice that, or the field stays in edit mode and the
    // arrow keys never reach the buttons below it.
    val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible
    var imeSeen by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, editing) {
        if (!editing) { imeSeen = false; return@LaunchedEffect }
        if (imeVisible) imeSeen = true
        else if (imeSeen) { kotlinx.coroutines.delay(150); stop() }   // restarts (and cancels) if the keyboard comes back
    }
    Box(
        modifier
            .focusRequester(box)
            .onFocusChanged { boxFocused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (!editing && boxFocused && e.type == KeyEventType.KeyUp && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) { editing = true; true }
                else if (!editing && boxFocused && e.type == KeyEventType.KeyDown && (e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter)) true
                else false
            }
            .focusable()
            .border(if (boxFocused) 2.dp else 0.dp, if (boxFocused) Hz.accent else Color.Transparent, RoundedCornerShape(6.dp)),
    ) {
        OutlinedTextField(
            value, onChange,
            Modifier.fillMaxWidth().focusRequester(field)
                .focusProperties { canFocus = editing }
                // keyboard closed: the arrow keys leave the field, Back returns to the field without leaving the page
                .onPreviewKeyEvent { e ->
                    if (!editing || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> { stop(); focus.moveFocus(FocusDirection.Down); true }
                        Key.DirectionUp -> { stop(); focus.moveFocus(FocusDirection.Up); true }
                        Key.Back -> { stop(); true }
                        else -> false
                    }
                }
                .onFocusChanged { if (!it.isFocused && editing) { editing = false; keyboard?.hide() } },
            singleLine = true, readOnly = !editing,
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it) } },
            trailingIcon = if (boxFocused && !editing) { { Text("OK = bearbeiten", color = Hz.muted, modifier = Modifier.padding(end = 12.dp)) } } else null,
            visualTransformation = visual,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
            // «Fertig» goes straight on to what follows (usually the save button)
            keyboardActions = KeyboardActions(onDone = { stop(); focus.moveFocus(FocusDirection.Down) }),
            colors = colors,
        )
    }
}
