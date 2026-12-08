@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package dev.ohaiibuzzle.polygons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp

/** App-wide options; per-agent ones live in the agent sheet, per-model ones on the Models screen. */
@Composable
fun SettingsScreen(vm: ChatViewModel, onBack: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    val rows = listOf(
        Triple("Auto-title chats", "Rename the chat based on context from the first reply.", vm.autoTitle to vm::updateAutoTitle),
        Triple("Group chats by agent", "Group chats in the sidebar by agent.", vm.groupByAgent to vm::updateGroupByAgent),
        Triple("Open blocked pages", "When a page needs a captcha or JavaScript, open it so you can get through and share it with the model.", vm.browserFallback to vm::updateBrowserFallback),
    )
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Settings") },
                navigationIcon = { BackButton(onBack) },
                scrollBehavior = scroll,
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item {
                SectionTitle("Chats", Modifier.padding(start = 16.dp, top = 8.dp, bottom = 10.dp))
            }
            rows.forEachIndexed { i, (title, hint, state) ->
                item {
                    val (on, set) = state
                    Surface(onClick = { set(!on) }, shape = groupShape(i, rows.size), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        SwitchItem(title, hint, on, set)
                    }
                }
            }
            item {
                SectionTitle("Linux sandbox", Modifier.padding(start = 16.dp, top = 24.dp, bottom = 10.dp))
            }
            item {
                Surface(
                    onClick = { confirmReset = true },
                    enabled = !vm.generating && !vm.resettingSandbox,
                    shape = groupShape(0, 1),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ListItem(
                        headlineContent = { Text(if (vm.resettingSandbox) "Resetting…" else "Reset Linux environment") },
                        supportingContent = { Text("Remove everything installed in the sandbox and start from a clean Alpine. Agent workspaces are kept.") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        }
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Reset Linux environment?") },
        text = { Text("Installed packages and any changes outside the agents' workspaces will be deleted.") },
        confirmButton = { TextButton(onClick = { vm.resetSandbox(); confirmReset = false }) { Text("Reset") } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
    )
}

@Composable
internal fun BackButton(onBack: () -> Unit) = IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }

@Composable
internal fun SectionTitle(text: String, modifier: Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
internal fun SwitchItem(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(hint) },
    trailingContent = { Switch(checked, onChange) },
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
)
