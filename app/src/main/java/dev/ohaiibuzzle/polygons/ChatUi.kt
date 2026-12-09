@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package dev.ohaiibuzzle.polygons

import android.Manifest
import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.rememberMarkdownState
import kotlinx.coroutines.launch
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight

private val quickActions = listOf(
    "Summarize" to "Summarize this.",
    "Explain" to "Explain this simply.",
    "Translate" to "Translate this into English.",
    "Proofread" to "Proofread this. Reply with the corrected text only.",
)
@Composable
private fun bareFieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
)

private val suggestions = listOf("Explain how an NPU works", "Write a haiku about the sea", "Plan a cosy weekend", "Give me a quick pasta recipe")

@Composable
fun ChatApp(vm: ChatViewModel = viewModel()) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var showModels by rememberSaveable { mutableStateOf(false) }
    var showMemory by rememberSaveable { mutableStateOf(false) }
    var showAgents by rememberSaveable { mutableStateOf(false) }
    var showAppSettings by rememberSaveable { mutableStateOf(false) }
    var showShell by rememberSaveable { mutableStateOf(false) }
    fun closeDrawer() = scope.launch { drawer.close() }
    fun openModels() { showModels = true; vm.refreshDevice() }
    fun openMemory() { showMemory = true; vm.refreshMemory(keepIndex = true) }

    BackHandler(showModels) { if (vm.detail != null) vm.closeDetail() else showModels = false }
    BackHandler(showMemory) { showMemory = false }
    BackHandler(drawer.isOpen) { closeDrawer() }
    BackHandler(showAgents) { showAgents = false }
    BackHandler(showAppSettings) { showAppSettings = false }
    BackHandler(showShell) { showShell = false }
    vm.browsing?.let {
        BrowserScreen(it, vm::finishBrowsing)
        return
    }
    if (showShell) {
        ShellScreen(vm) { showShell = false }
        return
    }
    if (showAppSettings) {
        SettingsScreen(vm) { showAppSettings = false }
        return
    }
    if (showAgents) {
        AgentsScreen(vm, onBack = { showAgents = false }, onEdit = { showAgents = false; showSettings = true })
        return
    }
    if (showMemory) {
        MemoryScreen(vm) { showMemory = false }
        return
    }
    if (showModels) {
        val d = vm.detail
        if (d != null) ModelDetailScreen(vm, d, vm::closeDetail) else ModelsScreen(vm) { showModels = false }
        return
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ChatDrawer(
                vm,
                open = drawer.currentValue == DrawerValue.Open,
                onPick = { vm.openChat(it); input = ""; closeDrawer() },
                onMemory = { openMemory(); closeDrawer() },
                onAgents = { showAgents = true; closeDrawer() },
                onSettings = { showAppSettings = true; closeDrawer() },
                onModels = { openModels(); closeDrawer() },
            )
        },
    ) {
        Scaffold(
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                vm.chats.firstOrNull { it.id == vm.chatId }?.title ?: "Polygons",
                                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            AgentModelPill(vm, onManage = { showAgents = true }, onModels = ::openModels)
                            Text(
                                vm.status,
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = { IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Filled.Menu, "Chats") } },
                    actions = {
                        IconButton(onClick = { vm.newChat(); input = "" }, enabled = !vm.generating && vm.messages.isNotEmpty()) {
                            Icon(Icons.Filled.Add, "New chat")
                        }
                    },
                    expandedHeight = 112.dp,
                )
            },
            bottomBar = {
                if (vm.ready) Composer(
                    vm, input, { input = it },
                    onSend = { vm.send(input); input = "" },
                    onCancelEdit = { vm.cancelEdit(); input = "" },
                    onTune = { showSettings = true },
                )
            },
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when {
                    !vm.ready -> LoadingPane(vm, ::openModels)
                    vm.attachment != null -> SharedText(vm.attachment!!, vm.ready && !vm.generating, vm::send) { vm.attachment = null }
                    vm.messages.isEmpty() -> EmptyState(vm::send)
                    else -> MessageList(vm, onEdit = { i -> vm.startEdit(i)?.let { input = it } }, onMemory = ::openMemory)
                }
            }
        }
    }
    if (showSettings) AgentSheet(vm, onShell = { showSettings = false; showShell = true }) { showSettings = false }
}

@Composable
private fun ChatDrawer(vm: ChatViewModel, open: Boolean, onPick: (String) -> Unit, onMemory: () -> Unit, onAgents: () -> Unit, onSettings: () -> Unit, onModels: () -> Unit) {
    ModalDrawerSheet {
        var searching by rememberSaveable { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(open) { if (!open) { searching = false; query = "" } }
        // The search field exists only while searching, so opening the drawer has nothing to pull keyboard focus into.
        Row(Modifier.fillMaxWidth().height(72.dp).padding(start = 28.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("Search chats") },
                    singleLine = true,
                    colors = bareFieldColors(),
                )
                IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Filled.Close, "Close search") }
            } else {
                Text("Polygons", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search chats") }
            }
        }
        val q = query.trim()
        // shortcut: scans every message on each keystroke, fine for hundreds of chats; index them if it lags.
        val shown = if (q.isEmpty()) vm.chats.map { it to null } else vm.chats.mapNotNull { c ->
            if (c.title.contains(q, ignoreCase = true)) c to null else matchSnippet(c, q)?.let { c to it }
        }
        fun agentOf(c: Chat) = vm.agents.firstOrNull { it.id == c.agent } ?: vm.agents.first()
        val grouped = vm.groupByAgent && q.isEmpty()
        val sections = if (grouped) vm.agents.mapNotNull { a -> shown.filter { agentOf(it.first).id == a.id }.takeIf { it.isNotEmpty() }?.let { a.label to it } }
        else listOf((if (q.isEmpty()) "Recent" else if (shown.isEmpty()) "No chats mention “$q”" else "${shown.size} found") to shown)
        LazyColumn(Modifier.weight(1f)) {
            sections.forEachIndexed { i, (header, rows) ->
                item(key = "h:$i") {
                    Text(
                        header,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 8.dp).animateItem(),
                    )
                }
                items(rows, key = { it.first.id }) { (c, snippet) ->
                    NavigationDrawerItem(
                        label = {
                            Column {
                                Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (snippet != null || (!grouped && vm.agents.size > 1)) Text(
                                    snippet ?: agentOf(c).label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        selected = c.id == vm.chatId,
                        onClick = { onPick(c.id) },
                        badge = {
                            IconButton(onClick = { vm.deleteChat(c.id) }, enabled = !(vm.generating && c.id == vm.chatId)) {
                                Icon(Icons.Filled.Delete, "Delete chat")
                            }
                        },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding).animateItem(),
                    )
                }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 28.dp))
        DrawerLink("Models", { Icon(painterResource(R.drawable.ic_sparkle), null) }, onModels, Modifier.padding(top = 12.dp), displayName(vm.activeRepo))
        DrawerLink("Agents", { Icon(Icons.Filled.Person, null) }, onAgents, badge = vm.agent.label)
        DrawerLink("Memory", { Icon(Icons.Filled.Star, null) }, onMemory)
        DrawerLink("Settings", { Icon(Icons.Filled.Settings, null) }, onSettings, Modifier.padding(bottom = 12.dp))
    }
}

@Composable
private fun DrawerLink(label: String, icon: @Composable () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier, badge: String? = null) =
    NavigationDrawerItem(
        label = { Text(label) },
        badge = badge?.let { { Text(it, style = MaterialTheme.typography.labelMedium) } },
        icon = icon,
        selected = false,
        onClick = onClick,
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding).then(modifier),
    )

@Composable
private fun LoadingPane(vm: ChatViewModel, onChooseModel: () -> Unit) {
    val d = vm.download
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        if (vm.failed) {
            Icon(Icons.Filled.Warning, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error)
        } else {
            ContainedLoadingIndicator(Modifier.size(96.dp))
        }
        Spacer(Modifier.height(28.dp))
        Text(
            when {
                vm.failed -> "Couldn't start the model"
                d != null -> "Getting ${displayName(d.repo)} ready"
                else -> "Waking up the NPU"
            },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(vm.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (d != null) {
            Spacer(Modifier.height(28.dp))
            Progress(d.progress)
        }
        if (vm.failed || d != null) {
            Spacer(Modifier.height(24.dp))
            FilledTonalButton(onClick = onChooseModel) { Text(if (vm.failed) "Choose a model" else "Models") }
        }
    }
}

@Composable
private fun SharedText(text: String, enabled: Boolean, onAction: (String) -> Unit, onDiscard: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        Arrangement.Bottom,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("From another app", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            TextButton(onClick = onDiscard) { Text("Discard") }
        }
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Text(text, Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 12, overflow = TextOverflow.Ellipsis)
        }
        Text(
            "What should I do with it?",
            Modifier.padding(start = 4.dp, top = 20.dp, bottom = 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            quickActions.forEach { (label, prompt) -> SuggestionChip(onClick = { onAction(prompt) }, label = { Text(label) }, enabled = enabled) }
        }
    }
}

@Composable
private fun EmptyState(onPick: (String) -> Unit) {
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(20_000, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    )
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(120.dp)
                    .graphicsLayer { rotationZ = spin }
                    .clip(MaterialShapes.Cookie9Sided.toShape())
                    .background(MaterialTheme.colorScheme.primaryContainer),
            )
            Icon(painterResource(R.drawable.ic_sparkle), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(28.dp))
        Text("What's on your mind?", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(24.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            suggestions.forEach { SuggestionChip(onClick = { onPick(it) }, label = { Text(it) }, shape = RoundedCornerShape(16.dp)) }
        }
    }
}

@Composable
private fun MessageList(vm: ChatViewModel, onEdit: (Int) -> Unit, onMemory: () -> Unit) {
    val list = rememberLazyListState()
    // One snapshot so item count and indexing agree when the list shrinks mid-measure.
    val messages = vm.messages.toList()
    val last = messages.lastIndex
    LaunchedEffect(messages.size) { list.animateScrollToItem(0) }
    // reverseLayout keeps the newest message pinned to the bottom while it streams.
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (vm.summary.isNotEmpty() && vm.summaryAt == messages.size) item(key = "summary") { SummaryDivider(vm.summary) }
        items(messages.size, key = { last - it }) { r ->
            val i = last - r
            val m = messages[i]
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (m.role == "user") {
                    UserBubble(m, editing = vm.editing == i, canEdit = !vm.generating && i >= vm.summaryAt, onEdit = { onEdit(i) })
                } else if (m.role == "tool") {
                    ToolResult(m.content)
                } else {
                    AssistantMessage(m, streaming = vm.generating && i == last, canRegenerate = !vm.generating && i == last && i >= vm.summaryAt, onRegenerate = vm::regenerate, onMemory = onMemory)
                }
                if (vm.summary.isNotEmpty() && i == vm.summaryAt - 1) SummaryDivider(vm.summary)
            }
        }
    }
}

@Composable
private fun SummaryDivider(summary: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f))
            TextButton(onClick = { open = !open }) {
                Text("Earlier messages summarized", style = MaterialTheme.typography.labelLarge)
                Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp))
            }
            HorizontalDivider(Modifier.weight(1f))
        }
        AnimatedVisibility(open) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "The messages above were replaced with this summary:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(summary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun UserBubble(m: Msg, editing: Boolean, canEdit: Boolean, onEdit: () -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp, 28.dp, 8.dp, 28.dp)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Box {
            Surface(
                shape = shape,
                color = if (editing) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 300.dp).clip(shape).combinedClickable(onClick = {}, onLongClick = { menu = true }),
            ) {
                Text(m.content, Modifier.padding(horizontal = 18.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
            DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp)) {
                DropdownMenuItem(
                    text = { Text("Copy") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_copy), null) },
                    onClick = { copy(ctx, m.content); menu = false },
                )
                if (canEdit) DropdownMenuItem(
                    text = { Text("Edit & resend") },
                    leadingIcon = { Icon(Icons.Filled.Edit, null) },
                    onClick = { onEdit(); menu = false },
                )
            }
        }
    }
}

// The library cuts every table cell to one ellipsized line; wrap instead, the table already scrolls sideways.
private val wrappingTables = markdownComponents(table = {
    MarkdownTable(
        it.content, it.node, style = it.typography.table,
        headerBlock = { c, n, w, s -> MarkdownTableHeader(c, n, w, s, Alignment.Top, maxLines = Int.MAX_VALUE) },
        rowBlock = { c, n, w, s -> MarkdownTableRow(c, n, w, s, verticalAlignment = Alignment.Top, maxLines = Int.MAX_VALUE) },
    )
})

@Composable
private fun AssistantMessage(m: Msg, streaming: Boolean, canRegenerate: Boolean, onRegenerate: () -> Unit, onMemory: () -> Unit) {
    val ctx = LocalContext.current
    val text = m.content
    val calls = m.calls
    Column(Modifier.fillMaxWidth().animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
        if (m.thinking.isNotEmpty()) ThinkingBlock(m, active = streaming && m.content.isEmpty())
        when {
            // shortcut: re-parses the whole reply per token, fine at this model's reply lengths; switch to rememberStreamingMarkdownState if long replies stutter.
            text.isNotEmpty() -> Markdown(
                rememberMarkdownState(text, retainState = true),
                typography = with(MaterialTheme.typography) {
                    fun bold(t: TextStyle) = t.copy(fontWeight = FontWeight.Bold)
                    markdownTypography(h1 = bold(headlineSmall), h2 = bold(titleLarge), h3 = bold(titleMedium), h4 = bold(titleMedium), h5 = bold(titleSmall), h6 = bold(titleSmall))
                },
                components = wrappingTables,
            )
            streaming && m.thinking.isEmpty() && calls.isEmpty() -> LoadingIndicator(Modifier.size(40.dp))
        }
        calls.forEach { c ->
            AssistChip(
                onClick = { if (c.name in setOf("remember", "forget", "search_memory")) onMemory() },
                label = { Text(c.label(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_sparkle), null, Modifier.size(16.dp)) },
                shape = RoundedCornerShape(16.dp),
            )
        }
        if (!streaming && text.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { copy(ctx, text) }) {
                    Icon(painterResource(R.drawable.ic_copy), "Copy", Modifier.size(18.dp))
                }
                if (canRegenerate) IconButton(onClick = onRegenerate) {
                    Icon(Icons.Filled.Refresh, "Regenerate", Modifier.size(20.dp))
                }
                if (m.tps > 0) Text(
                    "%.1f tok/s".format(m.tps),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ToolResult(content: String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.clickable { open = !open }) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tool result", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (open) "Hide result" else "Show result", Modifier.size(18.dp))
            }
            if (open) Text(content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ThinkingBlock(m: Msg, active: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.padding(bottom = 8.dp).animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
    ) {
        Column {
            Row(
                Modifier.clickable { open = !open }.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (active) {
                    LoadingIndicator(Modifier.size(28.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_sparkle), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (active) "Thinking…" else "Thought for %.1fs".format(m.thinkMs / 1000.0), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(4.dp))
                Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (open) "Hide reasoning" else "Show reasoning", Modifier.size(20.dp))
            }
            if (open) Text(
                m.thinking,
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Composer(vm: ChatViewModel, value: String, onValue: (String) -> Unit, onSend: () -> Unit, onCancelEdit: () -> Unit, onTune: () -> Unit) {
    val voice = rememberVoice(onValue)
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) voice.start(value) else voice.denied() }
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
        CommandNotice(vm.pendingCommand, vm::answerCommand)
        AnimatedVisibility(vm.summarizing || (vm.nearLimit && !vm.generating)) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (vm.summarizing) "Summarizing your chat…" else "This chat is almost full. Summarize it to continue.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    if (vm.summarizing) LoadingIndicator(Modifier.size(40.dp))
                    else FilledTonalButton(onClick = vm::summarize, shapes = ButtonDefaults.shapes()) { Text("Summarize") }
                }
            }
        }
        AnimatedVisibility(vm.editing != null) {
            InputChip(
                selected = true,
                onClick = onCancelEdit,
                label = { Text("Editing message") },
                trailingIcon = { Icon(Icons.Filled.Close, "Cancel edit", Modifier.size(18.dp)) },
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
            )
        }
        Surface(shape = RoundedCornerShape(32.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onTune) { Icon(painterResource(R.drawable.ic_tune), "Agent settings") }
                TextField(
                    value = value,
                    onValueChange = onValue,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(if (voice.listening) "Listening…" else voice.error ?: if (vm.attachment != null) "Or ask about it…" else "Ask ${if (vm.agent.id == DEFAULT_AGENT) displayName(vm.activeRepo) else vm.agent.label}") },
                    maxLines = 6,
                    colors = bareFieldColors(),
                )
                val mic = !vm.generating && (voice.listening || (value.isBlank() && voice.available))
                FilledIconButton(
                    onClick = when {
                        vm.generating -> vm::stop
                        voice.listening -> { -> voice.stop() }
                        mic -> { ->
                            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) voice.start(value)
                            else askMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                        else -> onSend
                    },
                    shapes = IconButtonDefaults.shapes(),
                    enabled = vm.generating || mic || value.isNotBlank(),
                    modifier = Modifier.size(52.dp),
                ) {
                    when {
                        vm.generating -> Icon(painterResource(R.drawable.ic_stop), "Stop")
                        voice.listening -> LoadingIndicator(Modifier.size(28.dp), color = MaterialTheme.colorScheme.onPrimary)
                        mic -> Icon(painterResource(R.drawable.ic_mic), "Voice input")
                        else -> Icon(painterResource(R.drawable.ic_arrow_up), "Send")
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentSheet(vm: ChatViewModel, onShell: () -> Unit, onDismiss: () -> Unit) {
    val s = vm.settings
    val onChange = vm::updateSettings
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.imePadding().padding(horizontal = 24.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState())) {
            Text("Agent", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = vm.agent.name,
                onValueChange = vm::renameAgent,
                label = { Text("Name") },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = s.systemPrompt,
                onValueChange = { onChange(s.copy(systemPrompt = it)) },
                label = { Text("System prompt") },
                placeholder = { Text("e.g. You are a concise, friendly assistant.") },
                minLines = 3,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            ModelItem(vm, s, onChange)
            SheetHeading("Replies")
            SwitchItem("Thinking", "Think before replying, if the model supports it. Slower, but usually more accurate.", s.thinking) { onChange(s.copy(thinking = it)) }
            SwitchItem(
                "Custom temperature",
                s.temperature?.let { "%.1f · higher is more creative".format(it) } ?: "Using the model's recommended sampling",
                s.temperature != null,
            ) { onChange(s.copy(temperature = if (it) 0.7f else null)) }
            s.temperature?.let { t ->
                Slider(value = t, onValueChange = { onChange(s.copy(temperature = it)) }, valueRange = 0f..1.5f, steps = 14)
            }
            SheetHeading("Tools")
            SwitchItem("Tools & memory", "Allow the model to save memories and search the web. Uses some of the context length.", s.tools) { onChange(s.copy(tools = it)) }
            if (s.tools) SwitchItem("Linux shell", "Let the model run commands in an Alpine sandbox with its own workspace. You approve each command.", s.shell) { onChange(s.copy(shell = it)) }
            if (s.tools && s.shell) Column(Modifier.padding(start = 16.dp)) {
                SwitchItem(
                    "Run commands without asking",
                    "Dangerous. The model, or a web page it reads, can run anything in the sandbox, use the network and send away your workspace files without you seeing it first.",
                    s.autoRun,
                ) { onChange(s.copy(autoRun = it)) }
                ListItem(
                    headlineContent = { Text("Open shell") },
                    supportingContent = { Text("Run commands in this agent's sandbox yourself, to fix what went wrong.") },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable(onClick = onShell),
                )
            }
        }
    }
}

@Composable
private fun SheetHeading(text: String) =
    Text(text, Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun ModelItem(vm: ChatViewModel, s: Settings, onChange: (Settings) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val own = s.model?.takeIf { r -> vm.localModels.any { it.repo == r } }
    Box {
        ListItem(
            headlineContent = { Text("Model") },
            supportingContent = {
                Text(own?.let { "${displayName(it)} · switching to this agent reloads the model, which takes a moment" } ?: "App default · ${displayName(vm.defaultRepo)}")
            },
            trailingContent = { Icon(Icons.Filled.ArrowDropDown, null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable(enabled = !vm.generating) { open = true },
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(
                text = { Text("App default · ${displayName(vm.defaultRepo)}") },
                onClick = { open = false; onChange(s.copy(model = null)) },
                trailingIcon = if (own == null) ({ Icon(Icons.Filled.Check, "Current") }) else null,
            )
            vm.localModels.forEach { m ->
                DropdownMenuItem(
                    text = { Text(displayName(m.repo)) },
                    onClick = { open = false; onChange(s.copy(model = m.repo)) },
                    trailingIcon = if (own == m.repo) ({ Icon(Icons.Filled.Check, "Current") }) else null,
                )
            }
        }
    }
}

/** Agent and model in one pill: switching agent is one tap; managing agents or changing model is in its menu. */
@Composable
private fun AgentModelPill(vm: ChatViewModel, onManage: () -> Unit, onModels: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(vertical = 4.dp)) {
        Surface(
            onClick = { open = true },
            enabled = !vm.generating,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${vm.agent.label} · ${displayName(vm.activeRepo)}",
                    Modifier.widthIn(max = 220.dp),
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Filled.ArrowDropDown, "Choose agent or model", Modifier.size(20.dp))
            }
        }
        DropdownMenu(open, { open = false }) {
            vm.agents.forEach { a ->
                DropdownMenuItem(
                    text = { Text(a.label) },
                    onClick = { open = false; vm.selectAgent(a.id) },
                    trailingIcon = if (a.id == vm.agent.id) ({ Icon(Icons.Filled.Check, "Current") }) else null,
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Manage agents") }, leadingIcon = { Icon(Icons.Filled.Person, null) }, onClick = { open = false; onManage() })
            DropdownMenuItem(text = { Text("Change model") }, leadingIcon = { Icon(painterResource(R.drawable.ic_sparkle), null) }, onClick = { open = false; onModels() })
        }
    }
}

private fun copy(ctx: Context, text: String) =
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", text))
