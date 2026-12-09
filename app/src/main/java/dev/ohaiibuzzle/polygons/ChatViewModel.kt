package dev.ohaiibuzzle.polygons

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.StatFs
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geniex.sdk.GenieXSdk
import com.geniex.sdk.LlmWrapper
import com.geniex.sdk.ModelManagerWrapper
import com.geniex.sdk.ModelManagerWrapper.PullEvent
import com.geniex.sdk.bean.ChatMessage
import com.geniex.sdk.bean.GenerationConfig
import com.geniex.sdk.bean.HubSource
import com.geniex.sdk.bean.LlmCreateInput
import com.geniex.sdk.bean.LlmStreamResult
import com.geniex.sdk.bean.ModelConfig
import com.geniex.sdk.bean.ModelPullInput
import com.geniex.sdk.bean.SamplerConfig
import com.geniex.sdk.bean.ToolCall as SdkToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "Polygons"
private const val DEFAULT_REPO = "LiquidAI/LFM3-1.7B-GGUF"
// GenieX tags LFM3-1.7B-QAD-Q4_0.gguf as "Q4_0"; it is the only Q4_0 file in the repo.
private const val DEFAULT_QUANT = "Q4_0"
private const val MAX_TOOL_ROUNDS = 8
private const val TOOLS_PROMPT = "You can use tools: long-term memory (search_memory, remember, forget), web search, and current_time for the exact time. Remember lasting facts about the user without being asked. Search memory when the user refers to something you may have saved."
private const val SHELL_PROMPT = "You also have an Alpine Linux shell (run_command). Your workspace /root persists between chats and the user can open it in their Files app, so save there anything they should keep. Use it when running code or tools would answer better than guessing. Code in your replies is not saved anywhere: write a file with a command (cat > file <<'EOF') before you run it. Install packages with apk, not pip; if a name isn't found, find it with apk search <name>. Never make up command output: if something fails, say so."
private const val TITLE_PROMPT = "Give this conversation a short title of 2 to 6 words. Reply with the title only."
private const val SUMMARY_PROMPT = "Summarize our conversation so far for your own memory. Keep names, facts, numbers, decisions, code and open questions. Write only the summary, as short as it can be without losing them."

data class LocalModel(val repo: String, val quant: String, val bytes: Long)
data class Download(val repo: String, val quant: String, val progress: Float?)
data class ModelDetail(val repo: String, val files: List<GgufFile>? = null, val info: GgufInfo? = null, val error: String? = null)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ChatStore(app.filesDir)
    private val root = app.filesDir
    private val tools = Tools(Memory(root))
    private val sandbox = Sandbox(app)
    /** Taken once per chat so a mid-chat remember() doesn't change the prompt prefix and force a full re-prefill. */
    private var memoryIndex = ""
    val notes = mutableStateListOf<Note>()
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val agentStore = AgentStore(app.filesDir, prefs)
    // Chat and agent saves each reuse one tmp file per id, so all disk writes go through one thread in order.
    private val diskIo = Dispatchers.IO.limitedParallelism(1)
    val agents = mutableStateListOf<Agent>().apply { addAll(agentStore.list()) }
    var agent by mutableStateOf(agents.firstOrNull { it.id == prefs.getString("agent", DEFAULT_AGENT) } ?: agents.first())
        private set
    val settings get() = agent.settings
    var autoTitle by mutableStateOf(prefs.getBoolean("auto_title", true))
        private set
    var groupByAgent by mutableStateOf(prefs.getBoolean("group_by_agent", false))
        private set

    fun updateAutoTitle(on: Boolean) { autoTitle = on; prefs.edit().putBoolean("auto_title", on).apply() }
    fun updateGroupByAgent(on: Boolean) { groupByAgent = on; prefs.edit().putBoolean("group_by_agent", on).apply() }
    var browserFallback by mutableStateOf(prefs.getBoolean("browser_fallback", false))
        private set
    fun updateBrowserFallback(on: Boolean) { browserFallback = on; prefs.edit().putBoolean("browser_fallback", on).apply() }

    /** The page fetch_page wants the user to open, while generation waits for [finishBrowsing]. */
    var browsing by mutableStateOf<String?>(null)
        private set
    private var page: CompletableDeferred<String>? = null

    fun finishBrowsing(text: String?) {
        page?.complete(text?.trim()?.ifEmpty { null }?.let(::capResult) ?: "The user closed the page without sharing it.")
    }

    /** A run_command waiting for the user's yes or no in [answerCommand]. */
    var pendingCommand by mutableStateOf<String?>(null)
        private set
    private var approval: CompletableDeferred<Boolean>? = null

    fun answerCommand(run: Boolean) { approval?.complete(run) }
    var askingToContinue by mutableStateOf(false)
        private set

    var resettingSandbox by mutableStateOf(false)
        private set

    fun resetSandbox() {
        if (generating || resettingSandbox) return
        resettingSandbox = true
        viewModelScope.launch {
            withContext(Dispatchers.IO) { sandbox.reset() }
            resettingSandbox = false
        }
    }

    /** Asks the user whether a long tool run should go on; the same answer path as command approval, so Stop also says no. */
    private suspend fun keepGoing(): Boolean {
        val d = CompletableDeferred<Boolean>().also { approval = it }
        askingToContinue = true
        return try { d.await() } finally { askingToContinue = false; approval = null }
    }

    private suspend fun runCommand(c: ToolCall): String {
        val cmd = c.args["command"]?.takeIf { it.isNotBlank() } ?: return "Error: missing command"
        if (!settings.autoRun) {
            val d = CompletableDeferred<Boolean>().also { approval = it }
            pendingCommand = cmd
            val ok = try { d.await() } finally { pendingCommand = null; approval = null }
            if (!ok) return "The user declined to run this command."
        }
        return shell(cmd)
    }

    suspend fun shell(cmd: String): String {
        val agentId = agent.id
        return withContext(Dispatchers.IO) { runCatching { sandbox.run(agentId, cmd) }.getOrElse { "Error: ${it.message}" } }
    }

    private suspend fun runTool(c: ToolCall): String {
        if (c.name == "run_command" && settings.shell) return runCommand(c)
        val out = withContext(Dispatchers.IO) { tools.run(c) }
        val url = c.args["url"]
        if (c.name != "fetch_page" || !browserFallback || stopped || url == null || !looksBlocked(out)) return out
        val d = CompletableDeferred<String>().also { page = it }
        browsing = url
        return try { d.await() } finally { browsing = null; page = null }
    }

    val chats = mutableStateListOf<Chat>()
    val messages = mutableStateListOf<Msg>()
    var chatId by mutableStateOf<String?>(null)
        private set
    var status by mutableStateOf("Starting…")
        private set
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var generating by mutableStateOf(false)
        private set
    var editing by mutableStateOf<Int?>(null)
        private set

    var activeRepo by mutableStateOf(prefs.getString("model_repo", DEFAULT_REPO)!!)
        private set
    /** The model agents without their own model use. */
    var defaultRepo by mutableStateOf(prefs.getString("model_repo", DEFAULT_REPO)!!)
        private set
    val localModels = mutableStateListOf<LocalModel>()
    var download by mutableStateOf<Download?>(null)
        private set
    var totalRam by mutableStateOf(0L)
        private set
    var freeStorage by mutableStateOf(0L)
        private set
    var detail by mutableStateOf<ModelDetail?>(null)
        private set
    var searchResults by mutableStateOf<List<HfModel>?>(null)
        private set
    var searching by mutableStateOf(false)
        private set

    var nCtx by mutableStateOf(0)
        private set
    var tokens by mutableStateOf(0)
        private set
    var summary by mutableStateOf("")
        private set
    var summaryAt by mutableStateOf(0)
        private set
    var summarizing by mutableStateOf(false)
        private set
    var activeInfo by mutableStateOf<GgufInfo?>(null)
        private set
    var ctxOptions by mutableStateOf(emptyList<Int>())
        private set
    /** The user's context choice for the active model, or null for automatic. */
    var ctxChoice by mutableStateOf<Int?>(null)
        private set
    val nearLimit get() = nCtx > 0 && tokens >= nCtx * 0.8

    private var llm: LlmWrapper? = null
    private var format = ChatFormat.LFM
    private var downloadJob: Job? = null
    private var sdkReady = false
    private var onNpu = true
    private var stopped = false
    private val readyStatus
        get() = listOf(
            if (tokens > 0) "${kTokens(tokens)} / ${nCtx / 1024}k tokens" else "${nCtx / 1024}k context",
            if (onNpu) "Hexagon NPU" else "CPU fallback",
        ).joinToString(" · ")

    init {
        tools.memory = Memory(root, agent.id)
        refreshDevice()
        viewModelScope.launch { chats += withContext(Dispatchers.IO) { store.list() } }
        refreshMemory()
        syncModel()
    }

    fun refreshDevice() {
        val mi = ActivityManager.MemoryInfo()
        getApplication<Application>().getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        totalRam = mi.totalMem
        freeStorage = StatFs(getApplication<Application>().filesDir.path).availableBytes
    }

    private suspend fun ensureSdk() {
        if (sdkReady) return
        suspendCancellableCoroutine { cont ->
            GenieXSdk.getInstance().init(getApplication(), object : GenieXSdk.InitCallback {
                override fun onSuccess() { if (cont.isActive) cont.resume(Unit) }
                // Always reports the QAIRT plugin we strip from the APK as missing; the llama.cpp runtime still works.
                override fun onFailure(reason: String) { Log.w(TAG, "init: $reason"); if (cont.isActive) cont.resume(Unit) }
            })
        }
        sdkReady = true
        refreshLocal()
    }

    private suspend fun refreshLocal() {
        val list = ModelManagerWrapper.list().mapNotNull { repo ->
            val p = ModelManagerWrapper.getPaths(repo) ?: return@mapNotNull null
            val quant = prefs.getString("quant:$repo", null) ?: extractQuant(p.model_path.substringAfterLast('/')) ?: "?"
            LocalModel(repo, quant, withContext(Dispatchers.IO) { File(p.model_dir).walk().filter { it.isFile }.sumOf { it.length() } })
        }
        localModels.clear()
        localModels += list
    }

    /** Downloads [repo] at [quant] if needed, then loads it onto the NPU with a context sized to fit. */
    private suspend fun switchModel(repo: String, quant: String, onLoaded: () -> Unit = {}) {
        failed = false
        val prev = activeRepo.takeIf { llm != null && it != repo }
        try {
            ensureSdk()
            val name = displayName(repo)
            val local = localModels.firstOrNull { it.repo == repo }
            // The current model stays usable while the new one downloads.
            if (local == null || local.quant != quant) {
                if (local != null) ModelManagerWrapper.remove(repo)
                pull(repo, quant)
            }
            snapshotFlow { generating }.first { !it }
            ready = false
            llm?.close()
            llm = null
            val paths = ModelManagerWrapper.getPaths(repo) ?: error("$name is missing after download")
            val info = withContext(Dispatchers.IO) { runCatching { File(paths.model_path).inputStream().use(::readGgufInfo) }.getOrNull() }
            val weights = localModels.firstOrNull { it.repo == repo }?.bytes ?: File(paths.model_path).length()
            val options = contextOptions(info, weights, totalRam)
            val choice = prefs.getInt("ctx:$repo", 0).takeIf { it in options }
            val ctx = choice ?: pickContext(info)
            status = "Loading $name onto the Hexagon NPU"
            llm = LlmWrapper.builder()
                .llmCreateInput(
                    LlmCreateInput(
                        model_path = paths.model_path,
                        config = ModelConfig(nCtx = ctx),
                        runtime_id = GenieXSdk.PLUGIN_ID_LLAMA_CPP,
                        compute_unit = "npu",
                    )
                )
                .build().getOrThrow()
            format = llm!!.applyChatTemplate(ChatFormat.PROBE, null, true).getOrNull()?.formattedText?.let(ChatFormat::from) ?: ChatFormat.LFM
            activeRepo = repo
            activeInfo = info
            ctxOptions = options
            ctxChoice = choice
            nCtx = ctx
            onNpu = npuSupported(quant)
            onLoaded()
            status = readyStatus
            ready = true
        } catch (e: CancellationException) {
            status = if (llm != null) readyStatus else "Download cancelled"
            failed = llm == null
        } catch (t: Throwable) {
            Log.e(TAG, "switchModel failed", t)
            // The old model was closed to make room; put it back so the app isn't left with nothing loaded.
            if (llm == null && prev != null) switchModel(prev, quantOf(prev))
            status = "Error: ${t.message}"
            failed = llm == null
            ready = llm != null
        }
    }

    // No cancel: GenieX checks for it only in its progress callback, which fires between files, so a cancelled pull keeps downloading the current multi-GB file anyway.
    private suspend fun pull(repo: String, quant: String) {
        val name = displayName(repo)
        download = Download(repo, quant, 0f)
        status = "Downloading $name $quant"
        try {
            ModelManagerWrapper.pullFlow(ModelPullInput(model_name = repo, precision = quant, hub = HubSource.HUGGINGFACE)).collect { e ->
                when (e) {
                    is PullEvent.Progress -> {
                        val total = e.files.sumOf { it.total_bytes.coerceAtLeast(0) }
                        val done = e.files.sumOf { it.downloaded_bytes }
                        download = Download(repo, quant, if (total > 0) done.toFloat() / total else null)
                        status = "Downloading $name $quant · ${done shr 20} / ${total shr 20} MB"
                    }
                    is PullEvent.Error -> error("download failed: ${e.message}")
                    PullEvent.Completed -> Unit
                }
            }
            prefs.edit().putString("quant:$repo", quant).apply()
        } finally {
            download = null
            refreshLocal()
            refreshDevice()
        }
    }

    private fun quantOf(repo: String) = localModels.firstOrNull { it.repo == repo }?.quant ?: prefs.getString("model_quant", DEFAULT_QUANT)!!

    /** The agent's own model while it is still on the phone, otherwise the app default. */
    private fun targetRepo() = settings.model?.takeIf { r -> localModels.any { it.repo == r } } ?: defaultRepo

    /** Loads the current agent's model once any running download or load is done. */
    private fun syncModel() {
        val prev = downloadJob
        downloadJob = viewModelScope.launch {
            prev?.join()
            ensureSdk()
            val repo = targetRepo()
            if (llm == null || repo != activeRepo) switchModel(repo, quantOf(repo))
        }
    }

    /** Picking a model changes the current agent's own model if it has one, otherwise the app default. */
    fun useModel(repo: String, quant: String) {
        if (generating || downloadJob?.isActive == true) return
        val id = agent.id
        val own = settings.model != null
        downloadJob = viewModelScope.launch {
            switchModel(repo, quant) {
                if (own) agents.firstOrNull { it.id == id }?.let { saveAgent(it.copy(settings = it.settings.copy(model = repo))) }
                else {
                    prefs.edit().putString("model_repo", repo).putString("model_quant", quant).apply()
                    defaultRepo = repo
                }
            }
        }
    }

    fun setContext(n: Int?) {
        if (n == ctxChoice) return
        prefs.edit().apply { if (n == null) remove("ctx:$activeRepo") else putInt("ctx:$activeRepo", n) }.apply()
        useModel(activeRepo, quantOf(activeRepo))
    }

    fun deleteModel(repo: String) {
        if (repo == activeRepo || repo == defaultRepo || download?.repo == repo) return
        viewModelScope.launch {
            ModelManagerWrapper.remove(repo)
            prefs.edit().remove("quant:$repo").apply()
            refreshLocal()
            refreshDevice()
        }
    }

    fun openDetail(repo: String) {
        refreshDevice()
        detail = ModelDetail(repo)
        viewModelScope.launch {
            val d = runCatching {
                withContext(Dispatchers.IO) {
                    val files = hfListQuants(repo).sortedBy { it.bytes }
                    if (files.isEmpty()) error("This model has no files that can run on this phone")
                    // Every quant shares the same metadata; the smallest file is the quickest to open.
                    ModelDetail(repo, files, runCatching { hfReadInfo(repo, files.first().firstFile) }.getOrNull())
                }
            }.getOrElse { ModelDetail(repo, error = it.message ?: "Couldn't reach Hugging Face") }
            if (detail?.repo == repo) detail = d
        }
    }

    fun closeDetail() { detail = null }

    fun search(query: String) {
        if (query.isBlank()) { searchResults = null; return }
        searching = true
        viewModelScope.launch {
            searchResults = runCatching { withContext(Dispatchers.IO) { hfSearch(query.trim()) } }.getOrElse { emptyList() }
            searching = false
        }
    }

    var attachment by mutableStateOf<String?>(null)

    fun attach(text: String) {
        newChat()
        // Half the context at ~4 chars a token, so the reply still has room.
        val max = (if (nCtx > 0) nCtx else 4096) * 2
        attachment = text.trim().let { if (it.length > max) it.take(max) + "\n…(cut off)" else it }
    }

    fun send(text: String) {
        if (!ready || generating || text.isBlank()) return
        editing?.let { i -> messages.removeRange(i, messages.size) }
        editing = null
        messages += Msg("user", listOfNotNull(text.trim(), attachment).joinToString("\n\n"))
        attachment = null
        generate()
    }

    fun regenerate() {
        if (generating || messages.lastOrNull()?.role != "assistant") return
        val from = messages.indexOfLast { it.role == "user" } + 1
        if (from <= summaryAt) return
        messages.removeRange(from, messages.size)
        generate()
    }

    fun startEdit(index: Int): String? {
        if (generating || index < summaryAt || messages.getOrNull(index)?.role != "user") return null
        editing = index
        return messages[index].content
    }

    fun cancelEdit() { editing = null }

    fun stop() {
        stopped = true
        page?.complete("Stopped by the user.")
        approval?.complete(false)
        viewModelScope.launch { llm?.stopStream() }
    }

    fun newChat() {
        if (!generating) show(null, agent)
    }

    fun openChat(id: String) {
        if (generating) return
        val c = chats.firstOrNull { it.id == id } ?: return
        show(c, agents.firstOrNull { it.id == c.agent } ?: agents.first())
    }

    private fun show(c: Chat?, a: Agent) {
        useAgent(a)
        chatId = c?.id
        editing = null
        messages.clear()
        messages += c?.messages.orEmpty()
        summary = c?.summary.orEmpty()
        summaryAt = c?.summaryAt ?: 0
        // shortcut: the count was measured with whichever model answered last; tokenizers differ, so it is approximate after a model switch.
        tokens = c?.tokens ?: 0
        refreshMemory()
        if (ready) status = readyStatus
    }

    fun deleteChat(id: String) {
        if (generating && id == chatId) return
        chats.removeAll { it.id == id }
        viewModelScope.launch(diskIo) { store.delete(id) }
        if (id == chatId) newChat()
    }

    fun updateSettings(s: Settings) {
        val switch = s.model != settings.model
        saveAgent(agent.copy(settings = s))
        if (switch) syncModel()
    }

    fun renameAgent(name: String) = saveAgent(agent.copy(name = name))

    private fun saveAgent(a: Agent) {
        if (a.id == agent.id) agent = a
        agents[agents.indexOfFirst { it.id == a.id }] = a
        viewModelScope.launch(diskIo) { agentStore.save(a) }
    }

    /** Switching agent starts a fresh chat: a chat keeps the agent it began with. */
    fun selectAgent(id: String) {
        if (generating || id == agent.id) return
        agent = agents.firstOrNull { it.id == id } ?: return
        newChat()
    }

    fun addAgent() {
        if (generating) return
        val a = Agent(UUID.randomUUID().toString().take(8), "New agent")
        agents += a
        viewModelScope.launch(diskIo) { agentStore.save(a) }
        selectAgent(a.id)
    }

    /** Deletes the agent and its notes; its chats stay and open under Default. */
    fun deleteAgent(id: String) {
        if (generating || id == DEFAULT_AGENT) return
        val dirs = listOf(Memory(root, id).dir, sandbox.workspace(id))
        agents.removeAll { it.id == id }
        viewModelScope.launch(diskIo) { agentStore.delete(id); dirs.forEach { it.deleteRecursively() } }
        if (agent.id == id) {
            agent = agents.first()
            newChat()
        }
    }

    private fun useAgent(a: Agent) {
        agent = a
        prefs.edit().putString("agent", a.id).apply()
        tools.memory = Memory(root, a.id)
        syncModel()
    }

    private fun generate() {
        val llm = llm ?: return
        generating = true
        stopped = false
        status = readyStatus
        persist()
        viewModelScope.launch {
            try {
                var round = 0
                while (true) {
                    val calls = reply(llm)
                    if (calls.isEmpty() || stopped) break
                    for (c in calls) messages += Msg("tool", runTool(c))
                    persist()
                    if (calls.any { it.name in setOf("remember", "forget") }) refreshMemory(keepIndex = true)
                    if (++round % MAX_TOOL_ROUNDS == 0 && !keepGoing()) break
                }
                if (autoTitle && !stopped && messages.count { it.role == "user" } == 1) nameChat(llm)
            } catch (t: Throwable) {
                Log.e(TAG, "generate failed", t)
                if (t.message.orEmpty().contains("context length", ignoreCase = true)) {
                    tokens = nCtx
                    status = "Reply cut off: context length reached"
                } else status = "Error: ${t.message}"
            } finally {
                generating = false
                persist()
            }
        }
    }

    /** Streams one assistant message and returns the tool calls in it. */
    private suspend fun reply(llm: LlmWrapper): List<ToolCall> {
        val s = settings
        val history = context(messages.size)
        messages += Msg("assistant", "")
        val idx = messages.lastIndex
        val raw = StringBuilder()
        var opensThink = false
        val start = System.currentTimeMillis()
        var thinkMs = 0L
        try {
            val prompt = llm.applyChatTemplate(history.toTypedArray(), toolsJson(s), s.thinking).getOrThrow().formattedText
            opensThink = format.opensThink(prompt)
            val config = GenerationConfig(maxTokens = 8192, samplerConfig = s.temperature?.let { SamplerConfig(temperature = it) })
            llm.generateStreamFlow(prompt = prompt, config = config).collect { r ->
                when (r) {
                    is LlmStreamResult.Token -> {
                        raw.append(r.text)
                        val p = format.split(raw.toString(), opensThink)
                        if (p.inThinking) thinkMs = System.currentTimeMillis() - start
                        messages[idx] = messages[idx].copy(content = format.visible(p.answer), calls = format.calls(p.answer), thinking = p.thinking, thinkMs = thinkMs)
                    }
                    is LlmStreamResult.Completed -> r.profile.let {
                        messages[idx] = messages[idx].copy(tps = it.decodingSpeed)
                        // Reasoning is not sent back next turn, so count only the answer.
                        val reply = if (messages[idx].thinking.isEmpty()) it.generatedTokens.toInt() else estimateTokens(messages[idx].content)
                        tokens = it.totalPromptTokens.toInt() + reply
                        status = readyStatus
                    }
                    is LlmStreamResult.Error -> throw r.throwable
                }
            }
        } finally {
            // Stopped or failed mid-reasoning: show the reasoning as the reply rather than an empty bubble.
            val p = format.split(raw.toString(), opensThink)
            if (p.inThinking) messages[idx] = messages[idx].copy(content = p.thinking, thinking = "")
            if (messages[idx].let { it.content.isBlank() && it.thinking.isBlank() && it.calls.isEmpty() }) messages.removeAt(idx)
        }
        return if (s.tools) messages.getOrNull(idx)?.calls.orEmpty() else emptyList()
    }

    /** Asks the model for a title after the first reply. Same template arguments as [reply], so the cached prefix covers everything but the request. */
    private suspend fun nameChat(llm: LlmWrapper) {
        runCatching {
            val history = context(messages.size) + ChatMessage("user", TITLE_PROMPT)
            val title = cleanTitle(llm.ask(history, toolsJson(settings), 32).orEmpty()) ?: return
            val i = chats.indexOfFirst { it.id == chatId }
            if (i >= 0) chats[i] = chats[i].copy(title = title)
        }.onFailure { Log.w(TAG, "naming chat failed", it) }
    }

    /** Runs one non-streamed request and returns the answer, or null if it never left the reasoning block. */
    private suspend fun LlmWrapper.ask(history: List<ChatMessage>, tools: String?, maxTokens: Int): String? {
        val prompt = applyChatTemplate(history.toTypedArray(), tools, false).getOrThrow().formattedText
        val raw = StringBuilder()
        generateStreamFlow(prompt = prompt, config = GenerationConfig(maxTokens = maxTokens)).collect { r ->
            when (r) {
                is LlmStreamResult.Token -> raw.append(r.text)
                is LlmStreamResult.Error -> throw r.throwable
                is LlmStreamResult.Completed -> Unit
            }
        }
        return format.split(raw.toString(), format.opensThink(prompt)).takeUnless { it.inThinking }?.answer?.let(format::visible)
    }

    // Day granularity on purpose: a finer timestamp would change the prompt prefix every turn and throw away the KV cache.
    private fun today(): String {
        val date = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, yyyy-MM-dd", Locale.ENGLISH))
        val us = android.icu.util.LocaleData.getMeasurementSystem(android.icu.util.ULocale.getDefault()) == android.icu.util.LocaleData.MeasurementSystem.US
        val stale = if (settings.tools) "search the web for recent events" else "say so when a question may need newer facts"
        return "Today is $date (${java.time.ZoneId.systemDefault().id}, ${Locale.getDefault().toLanguageTag()}, ${if (us) "imperial" else "metric"} units). Your knowledge has a cutoff: $stale."
    }

    /** What the model sees: system prompt and summary, then the messages after [summaryAt], up to [end]. Full history every turn: the llama_cpp plugin matches the cached token prefix, so switching chats or editing just rolls the KV cache back. */
    private fun context(end: Int): List<ChatMessage> {
        val memory = if (!settings.tools) "" else TOOLS_PROMPT + (if (settings.shell) " $SHELL_PROMPT" else "") + memoryIndex.takeIf { it.isNotEmpty() }?.let { "\n\nYour saved notes, newest first:\n$it" }.orEmpty()
        val system = listOf(settings.systemPrompt.trim(), memory, summary.takeIf { it.isNotBlank() }?.let { "Summary of the earlier conversation:\n$it" }.orEmpty(), today())
            .filter { it.isNotBlank() }.joinToString("\n\n")
        return buildList {
            if (system.isNotEmpty()) add(ChatMessage("system", system))
            // Structured calls and the reasoning let the template re-render tool rounds as generated, keeping the KV prefix match;
            // some templates (Gemma) also drop tool results that don't follow a structured call.
            val pending = ArrayDeque<SdkToolCall>()
            for (i in summaryAt until end) {
                val m = messages[i]
                add(when (m.role) {
                    "assistant" -> {
                        val calls = m.calls.mapIndexed { j, c -> SdkToolCall("call_${i}_$j", c.name, JSONObject(c.args).toString()) }
                        pending.clear(); pending += calls
                        ChatMessage("assistant", m.content, calls, reasoningContent = m.thinking.ifEmpty { null })
                    }
                    "tool" -> pending.removeFirstOrNull()?.let { ChatMessage("tool", m.content, toolCallId = it.id, toolName = it.name) } ?: ChatMessage("tool", m.content)
                    else -> ChatMessage(m.role, m.content)
                })
            }
        }
    }

    /** Replaces everything but the last exchange with a summary written by the model itself. */
    fun summarize() {
        val llm = llm ?: return
        if (!ready || generating || messages.size <= summaryAt) return
        // shortcut: if the chat already overflows the context, the summary request does too and fails; trim the oldest messages from it if that bites.
        // The cached prefix covers everything up to the last exchange, so only the instruction and the summary are new work.
        val until = if (messages.size - summaryAt >= 4) messages.size - 2 else messages.size
        val history = context(until) + ChatMessage("user", SUMMARY_PROMPT)
        generating = true
        summarizing = true
        stopped = false
        status = "Summarizing chat…"
        viewModelScope.launch {
            try {
                val text = llm.ask(history, null, 1024)?.trim().orEmpty()
                if (stopped) { status = readyStatus; return@launch }
                if (text.isEmpty()) error("the model returned no summary")
                summary = text
                summaryAt = until
                tokens = estimateTokens(context(messages.size).joinToString { it.content })
                status = readyStatus
            } catch (t: Throwable) {
                Log.e(TAG, "summarize failed", t)
                status = "Couldn't summarize: ${t.message}"
            } finally {
                summarizing = false
                generating = false
                persist()
            }
        }
    }

    fun refreshMemory(keepIndex: Boolean = false) {
        viewModelScope.launch {
            val n = withContext(Dispatchers.IO) { tools.memory.list() }
            notes.clear(); notes += n
            if (!keepIndex) memoryIndex = tools.memory.index(n)
        }
    }

    /** Adds a note when [id] is null, otherwise edits or restores it. */
    fun saveNote(text: String, id: String? = null, updated: Long = 0) {
        if (text.isBlank()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { if (id == null) tools.memory.add(text) else tools.memory.save(Note(id, text, updated)) }
            refreshMemory(keepIndex = true)
        }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { tools.memory.delete(id) }; refreshMemory(keepIndex = true) }
    }

    private fun persist() {
        if (messages.isEmpty()) return
        val id = chatId ?: UUID.randomUUID().toString().also { chatId = it }
        val title = chats.firstOrNull { it.id == id }?.title ?: messages.first().content.lineSequence().first().take(48)
        val chat = Chat(id, title, System.currentTimeMillis(), messages.toList(), summary, summaryAt, tokens, agent.id)
        chats.removeAll { it.id == id }
        chats.add(0, chat)
        viewModelScope.launch(diskIo) { store.save(chat) }
    }

    private fun kTokens(n: Int) = if (n < 1000) "$n" else "%.1fk".format(Locale.US, n / 1000.0).replace(".0k", "k")

    override fun onCleared() {
        llm?.close()
    }
}
