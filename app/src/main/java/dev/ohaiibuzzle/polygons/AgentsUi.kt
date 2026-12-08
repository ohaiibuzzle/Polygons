@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package dev.ohaiibuzzle.polygons

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Creating and deleting agents lives here; the top-bar picker only switches. [onEdit] opens the current agent's settings. */
@Composable
fun AgentsScreen(vm: ChatViewModel, onBack: () -> Unit, onEdit: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val agents = vm.agents.toList()
    val ctx = LocalContext.current

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Agents") },
                subtitle = { Text("An agent is a collection of independent memories and settings.") },
                navigationIcon = { BackButton(onBack) },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            if (!vm.generating) ExtendedFloatingActionButton(
                onClick = { vm.addAgent(); onEdit() },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New agent") },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(agents, key = { _, a -> a.id }) { i, a ->
                val current = a.id == vm.agent.id
                Surface(
                    onClick = { vm.selectAgent(a.id); onEdit() },
                    enabled = !vm.generating,
                    shape = groupShape(i, agents.size),
                    color = if (current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().animateItem(),
                ) {
                    Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label + if (current) " · in use" else "", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                a.settings.systemPrompt.trim().lineSequence().firstOrNull()?.ifBlank { null } ?: "No instructions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (a.settings.shell) IconButton(onClick = {
                            if (!WorkspaceProvider.browse(ctx, a.id)) Toast.makeText(ctx, "Open your Files app and look under Polygons.", Toast.LENGTH_LONG).show()
                        }) { Icon(painterResource(R.drawable.ic_folder), "Files of ${a.label}") }
                        if (a.id != DEFAULT_AGENT) IconButton(onClick = { deleting = a.id }, enabled = !vm.generating) {
                            Icon(Icons.Filled.Delete, "Delete ${a.label}")
                        }
                    }
                }
            }
        }
    }

    deleting?.let { id ->
        val a = agents.firstOrNull { it.id == id } ?: return@let
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${a.label}?") },
            text = { Text("Memories from ${a.label} will be deleted. Chats will be re-assigned to the Default agent.") },
            confirmButton = { TextButton(onClick = { vm.deleteAgent(id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
