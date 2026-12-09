package dev.ohaiibuzzle.polygons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** A tinted box above the chat bar asking the user something. With a [body] the actions go below it, otherwise beside the text. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Notice(visible: Boolean, text: String, body: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit) {
    AnimatedVisibility(visible) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(bottom = 8.dp),
        ) {
            if (body == null) Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                actions()
            } else Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Text(text, style = MaterialTheme.typography.labelLarge)
                body()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End), content = actions)
            }
        }
    }
}

/** A no/yes pair for a [Notice]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun NoticeChoice(no: String, yes: String, onAnswer: (Boolean) -> Unit) {
    TextButton(onClick = { onAnswer(false) }, shapes = ButtonDefaults.shapes(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) { Text(no) }
    FilledTonalButton(onClick = { onAnswer(true) }, shapes = ButtonDefaults.shapes()) { Text(yes) }
}

/** Above the chat bar while a run_command waits for the user's yes or no. */
@Composable
fun CommandNotice(cmd: String?, onAnswer: (Boolean) -> Unit) {
    // Keeps the last command on screen while the notice animates out.
    var shown by remember { mutableStateOf("") }
    if (cmd != null) shown = cmd
    Notice(cmd != null, "Run this command?", body = {
        SelectionContainer(Modifier.padding(top = 4.dp, end = 8.dp).heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
            Text(shown, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
    }) { NoticeChoice("Deny", "Run", onAnswer) }
}
