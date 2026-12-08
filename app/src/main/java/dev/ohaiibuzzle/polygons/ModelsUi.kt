@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package dev.ohaiibuzzle.polygons

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.FilterChip

private fun <T> LazyListScope.group(title: String, list: List<T>, row: @Composable (T) -> Unit) {
    if (list.isEmpty()) return
    item(key = "h:$title") {
        Text(
            title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 8.dp),
        )
    }
    itemsIndexed(list, key = { _, it -> "$title:$it" }) { i, it ->
        Surface(
            shape = groupShape(i, list.size),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 1.dp),
        ) { row(it) }
    }
}

@Composable
fun ModelsScreen(vm: ChatViewModel, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val clear = ListItemDefaults.colors(containerColor = Color.Transparent)
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Models") },
                subtitle = { Text("This phone: ${formatGb(vm.totalRam)} RAM · ${formatGb(vm.freeStorage)} free") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                scrollBehavior = scroll,
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = pad.calculateTopPadding(), bottom = 32.dp)) {
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; if (it.isBlank()) vm.search("") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text("Search GGUF models on Hugging Face") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    shape = CircleShape,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
                )
            }
            vm.download?.let { d -> item(key = "dl") { DownloadBanner(d, vm::cancelDownload) } }
            if (vm.searching) item(key = "searching") {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            }
            vm.searchResults?.let { results ->
                if (results.isEmpty() && !vm.searching) item(key = "none") {
                    Text("No ungated GGUF repos found.", Modifier.padding(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                group("Search results", results) { m ->
                    ListItem(
                        headlineContent = { Text(m.repo, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("%,d downloads".format(m.downloads)) },
                        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                        colors = clear,
                        modifier = Modifier.clickableRow { vm.openDetail(m.repo) },
                    )
                }
            }
            group("On this phone", vm.localModels.toList()) { m ->
                val active = m.repo == vm.activeRepo
                ListItem(
                    headlineContent = { Text(displayName(m.repo)) },
                    supportingContent = { Text("${m.quant} · ${formatGb(m.bytes)}${if (active) " · in use" else ""}") },
                    leadingContent = { RadioButton(selected = active, onClick = { vm.useModel(m.repo, m.quant) }, enabled = !vm.generating) },
                    trailingContent = {
                        if (!active) IconButton(onClick = { vm.deleteModel(m.repo) }) { Icon(Icons.Filled.Delete, "Delete ${displayName(m.repo)}") }
                    },
                    colors = clear,
                    modifier = Modifier.clickableRow { vm.openDetail(m.repo) },
                )
            }
            if (vm.ready && vm.ctxOptions.isNotEmpty()) item(key = "ctx") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                ) {
                    Column(Modifier.padding(bottom = 16.dp)) {
                        ListItem(
                            headlineContent = { Text("Context length · ${displayName(vm.activeRepo)}") },
                            supportingContent = { Text("How much of the chat the model can keep in mind. Longer uses more memory; changing it reloads the model.") },
                            colors = clear,
                        )
                        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val kv = vm.activeInfo?.kvBytesPerToken
                            FilterChip(vm.ctxChoice == null, { vm.setContext(null) }, { Text("Auto") }, enabled = !vm.generating)
                            vm.ctxOptions.forEach { n ->
                                FilterChip(
                                    vm.ctxChoice == n,
                                    { vm.setContext(n) },
                                    { Text("${n / 1024}k" + (kv?.let { " · ${formatGb(it * n)}" } ?: "")) },
                                    enabled = !vm.generating,
                                )
                            }
                        }
                    }
                }
            }
            group("Recommended", catalog) { c ->
                val local = vm.localModels.any { it.repo == c.repo }
                ListItem(
                    headlineContent = { Text(c.name) },
                    supportingContent = { Text(c.blurb) },
                    trailingContent = {
                        if (local) Icon(Icons.Filled.CheckCircle, "Downloaded", tint = MaterialTheme.colorScheme.primary)
                        else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    },
                    colors = clear,
                    modifier = Modifier.clickableRow { vm.openDetail(c.repo) },
                )
            }
        }
    }
}

@Composable
private fun DownloadBanner(d: Download, onCancel: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Downloading ${displayName(d.repo)} ${d.quant}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                d.progress?.let { Text("${(it * 100).toInt()}%", style = MaterialTheme.typography.labelLarge) }
            }
            Spacer(Modifier.height(12.dp))
            if (d.progress != null) LinearWavyProgressIndicator(progress = { d.progress }, modifier = Modifier.fillMaxWidth())
            else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            OutlinedButton(onClick = onCancel, modifier = Modifier.align(Alignment.End).padding(top = 8.dp)) { Text("Cancel") }
        }
    }
}

@Composable
fun ModelDetailScreen(vm: ChatViewModel, d: ModelDetail, onBack: () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(displayName(d.repo), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                subtitle = { Text(d.repo, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                scrollBehavior = scroll,
            )
        },
    ) { pad ->
        val files = d.files
        when {
            d.error != null -> Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Icon(Icons.Filled.Warning, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(16.dp))
                Text(d.error, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = { vm.openDetail(d.repo) }) { Text("Try again") }
            }
            files == null -> Column(Modifier.padding(pad).fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                LoadingIndicator(Modifier.size(64.dp))
                Spacer(Modifier.height(16.dp))
                Text("Reading the model's files…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                val local = vm.localModels.firstOrNull { it.repo == d.repo }
                val estimates = files.map { estimate(it, d.info, vm.totalRam, vm.freeStorage, downloaded = local?.quant == it.quant) }
                    .sortedWith(compareBy({ !it.npu }, { it.bytes }))
                val rec = recommend(estimates)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = pad.calculateTopPadding() + 8.dp, bottom = 32.dp)) {
                    item(key = "summary") { Summary(d.info, estimates, rec) }
                    rec?.let { r ->
                        item(key = "rec") { QuantCard(vm, d.repo, r, recommended = true, local = local) }
                    }
                    item(key = "all") {
                        Text(
                            "All files", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 4.dp),
                        )
                    }
                    estimates.filter { it != rec }.forEach { e ->
                        item(key = e.quant) { QuantCard(vm, d.repo, e, recommended = false, local = local) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Summary(info: GgufInfo?, estimates: List<Estimate>, rec: Estimate?) {
    Column(Modifier.padding(horizontal = 28.dp, vertical = 4.dp)) {
        Text(
            info?.let { "${it.arch} · ${it.layers} layers · KV cache %.0f MB per 1k tokens · up to %dk context".format(it.kvBytesPerToken * 1024 / 1e6, it.maxContext / 1024) }
                ?: "Couldn't read the model header, so estimates assume a 512 MB KV cache.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (rec == null) {
            val why = when {
                estimates.none { it.npu } -> "None of these quantizations can run on the Hexagon NPU, so this model would run on the CPU."
                else -> "Every NPU-compatible file is too big for this phone's memory or storage."
            }
            Warning(why, Modifier.padding(top = 12.dp))
        } else if (estimates.any { !it.npu }) {
            Text(
                "Files marked CPU fallback use weight types the Hexagon NPU can't run, so most of the work happens on the CPU and is much slower.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun Warning(text: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
private fun Pill(text: String, container: Color, content: Color) {
    Surface(shape = CircleShape, color = container) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = content)
    }
}

@Composable
private fun QuantCard(vm: ChatViewModel, repo: String, e: Estimate, recommended: Boolean, local: LocalModel?) {
    val cs = MaterialTheme.colorScheme
    val downloaded = local?.quant == e.quant
    val active = downloaded && vm.activeRepo == repo
    val downloading = vm.download?.let { it.repo == repo && it.quant == e.quant } == true
    Surface(
        shape = RoundedCornerShape(if (recommended) 28.dp else 20.dp),
        color = if (recommended) cs.primaryContainer else cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.quant, Modifier.weight(1f), style = if (recommended) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
                Text(formatGb(e.bytes), style = MaterialTheme.typography.labelLarge)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (recommended) Pill("Recommended", cs.primary, cs.onPrimary)
                if (e.npu) Pill("Runs on NPU", cs.tertiaryContainer, cs.onTertiaryContainer) else Pill("CPU fallback", cs.errorContainer, cs.onErrorContainer)
                when (e.verdict) {
                    Verdict.GOOD -> Pill("Fits · ~${formatGb(e.ramNeeded)} RAM", cs.secondaryContainer, cs.onSecondaryContainer)
                    Verdict.TIGHT -> Pill("Tight · ~${formatGb(e.ramNeeded)} RAM", cs.errorContainer, cs.onErrorContainer)
                    Verdict.TOO_BIG -> Pill("Too big · ~${formatGb(e.ramNeeded)} RAM", cs.error, cs.onError)
                    Verdict.NO_SPACE -> Pill("Not enough storage", cs.error, cs.onError)
                }
                Pill("${e.ctx / 1024}k context", cs.surfaceContainerHighest, cs.onSurface)
            }
            val warning = when {
                e.verdict == Verdict.TOO_BIG -> "Needs about ${formatGb(e.ramNeeded)} of this phone's ${formatGb(vm.totalRam)} RAM. It will probably fail to load."
                e.verdict == Verdict.TIGHT -> "Uses a large share of RAM. Android may close the app when memory runs low."
                e.verdict == Verdict.NO_SPACE -> "Needs ${formatGb(e.bytes)} of storage, but only ${formatGb(vm.freeStorage)} is free."
                else -> null
            }
            warning?.let { Warning(it, Modifier.padding(top = 10.dp)) }
            Spacer(Modifier.height(10.dp))
            when {
                active -> FilledTonalButton(onClick = {}, enabled = false, modifier = Modifier.align(Alignment.End)) { Text("In use") }
                downloading -> {
                    val p = vm.download?.progress
                    if (p != null) LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = vm::cancelDownload, modifier = Modifier.align(Alignment.End).padding(top = 8.dp)) { Text("Cancel") }
                }
                else -> {
                    val enabled = !vm.generating && vm.download == null && e.verdict != Verdict.NO_SPACE
                    val label = if (downloaded) "Use" else "Download"
                    val onClick = { vm.useModel(repo, e.quant) }
                    if (recommended) Button(onClick = onClick, enabled = enabled, modifier = Modifier.align(Alignment.End)) { Text(label) }
                    else FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.align(Alignment.End)) { Text(label) }
                }
            }
        }
    }
}

private fun Modifier.clickableRow(onClick: () -> Unit) = clickable(onClick = onClick)
