@file:OptIn(ExperimentalMaterial3Api::class)

package dev.ohaiibuzzle.polygons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** One command at a time in the agent's sandbox, for fixing up what the agent left behind. Each command starts in /root. */
@Composable
fun ShellScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val log = remember { mutableStateListOf<Pair<String, String>>() }
    var cmd by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(log.size) { if (log.isNotEmpty()) list.animateScrollToItem(log.lastIndex) }

    fun run() {
        val c = cmd.trim().takeIf { it.isNotEmpty() && !running } ?: return
        cmd = ""; running = true
        scope.launch { log += c to vm.shell(c); running = false }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Shell · ${vm.agent.label}") }, navigationIcon = { BackButton(onBack) }) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().navigationBarsPadding()) {
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (log.isEmpty()) item { Text("Runs in ${vm.agent.label}'s sandbox, starting in /root each time. No interactive programs.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(log) { (c, out) ->
                        Column {
                            Text("# $c", fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                            Text(out.trimEnd(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = cmd,
                    onValueChange = { cmd = it },
                    placeholder = { Text("Command") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { run() }),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.weight(1f),
                )
                if (running) CircularProgressIndicator(Modifier.padding(12.dp))
                else IconButton(onClick = ::run, enabled = cmd.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Run") }
            }
        }
    }
}
