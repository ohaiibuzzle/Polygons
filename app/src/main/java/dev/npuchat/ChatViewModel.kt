package dev.npuchat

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "NPUChat"
private const val DEFAULT_REPO = "LiquidAI/LFM3-1.7B-GGUF"
// GenieX tags LFM3-1.7B-QAD-Q4_0.gguf as "Q4_0"; it is the only Q4_0 file in the repo.
private const val DEFAULT_QUANT = "Q4_0"

data class LocalModel(val repo: String, val quant: String, val bytes: Long)
data class Download(val repo: String, val quant: String, val progress: Float?)
data class ModelDetail(val repo: String, val files: List<GgufFile>? = null, val info: GgufInfo? = null, val error: String? = null)

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val store = ChatStore(app.filesDir)
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val chats = mutableStateListOf<Chat>()
    val messages = mutableStateListOf<Msg>()
    var chatId by mutableStateOf<String?>(null)
        private set
    var settings by mutableStateOf(prefs.settings())
        private set
    var status by mutableStateOf("Starting…")
        private set
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var generating by mutableStateOf(false)
        private set
    /** Index of the user message being edited, or null. */
    var editing by mutableStateOf<Int?>(null)
        private set

    var activeRepo by mutableStateOf(prefs.getString("model_repo", DEFAULT_REPO)!!)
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

    private var llm: LlmWrapper? = null
    private var downloadJob: Job? = null
    private var sdkReady = false
    private var readyStatus = ""

    init {
        refreshDevice()
        viewModelScope.launch {
            chats += withContext(Dispatchers.IO) { store.list() }
            switchModel(activeRepo, prefs.getString("model_quant", DEFAULT_QUANT)!!)
        }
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
                override fun onSuccess() = cont.resume(Unit)
                override fun onFailure(reason: String) = cont.resume(Unit).also { Log.w(TAG, "init: $reason") }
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
    private suspend fun switchModel(repo: String, quant: String) {
        failed = false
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
            val ctx = pickContext(info)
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
            activeRepo = repo
            prefs.edit().putString("model_repo", repo).putString("model_quant", quant).apply()
            readyStatus = "$name · ${ctx / 1024}k context · ${if (npuSupported(quant)) "Hexagon NPU" else "CPU fallback"}"
            status = readyStatus
            ready = true
        } catch (e: CancellationException) {
            status = if (llm != null) readyStatus else "Download cancelled"
            failed = llm == null
        } catch (t: Throwable) {
            Log.e(TAG, "switchModel failed", t)
            status = "Error: ${t.message}"
            failed = llm == null
            ready = llm != null
        }
    }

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

    fun useModel(repo: String, quant: String) {
        if (generating || downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch { switchModel(repo, quant) }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun deleteModel(repo: String) {
        if (repo == activeRepo || download?.repo == repo) return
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
                    if (files.isEmpty()) error("No GGUF files GenieX can load in this repo")
                    // Every quant shares the same metadata; the smallest file is the quickest to open.
                    ModelDetail(repo, files, runCatching { hfReadInfo(repo, files.first().firstFile) }.getOrNull())
                }
            }.getOrElse { ModelDetail(repo, error = it.message ?: "Couldn't reach Hugging Face") }
            if (detail?.repo == repo) detail = d
        }
    }

    fun closeDetail() {
        detail = null
    }

    fun search(query: String) {
        if (query.isBlank()) { searchResults = null; return }
        searching = true
        viewModelScope.launch {
            searchResults = runCatching { withContext(Dispatchers.IO) { hfSearch(query.trim()) } }.getOrElse { emptyList() }
            searching = false
        }
    }

    fun send(text: String) {
        if (!ready || generating || text.isBlank()) return
        editing?.let { i -> messages.removeRange(i, messages.size) }
        editing = null
        messages += Msg("user", text.trim())
        generate()
    }

    fun regenerate() {
        if (generating || messages.lastOrNull()?.role != "assistant") return
        messages.removeAt(messages.lastIndex)
        generate()
    }

    fun startEdit(index: Int): String? {
        if (generating || messages.getOrNull(index)?.role != "user") return null
        editing = index
        return messages[index].content
    }

    fun cancelEdit() {
        editing = null
    }

    fun stop() {
        viewModelScope.launch { llm?.stopStream() }
    }

    fun newChat() {
        if (generating) return
        chatId = null
        editing = null
        messages.clear()
    }

    fun openChat(id: String) {
        if (generating) return
        val c = chats.firstOrNull { it.id == id } ?: return
        chatId = id
        editing = null
        messages.clear()
        messages += c.messages
    }

    fun deleteChat(id: String) {
        if (generating && id == chatId) return
        chats.removeAll { it.id == id }
        viewModelScope.launch(Dispatchers.IO) { store.delete(id) }
        if (id == chatId) newChat()
    }

    fun updateSettings(s: Settings) {
        settings = s
        prefs.save(s)
    }

    private fun generate() {
        val llm = llm ?: return
        val s = settings
        // Full history every turn: the llama_cpp plugin matches the cached token prefix, so switching chats or editing just rolls the KV cache back.
        val history = buildList {
            if (s.systemPrompt.isNotBlank()) add(ChatMessage("system", s.systemPrompt.trim()))
            messages.forEach { add(ChatMessage(it.role, it.content)) }
        }
        messages += Msg("assistant", "")
        val idx = messages.lastIndex
        generating = true
        status = readyStatus
        persist()
        viewModelScope.launch {
            val raw = StringBuilder()
            var opensThink = false
            val start = System.currentTimeMillis()
            var thinkMs = 0L
            try {
                val prompt = llm.applyChatTemplate(history.toTypedArray(), null, s.thinking).getOrThrow().formattedText
                opensThink = prompt.trimEnd().endsWith("<think>")
                val config = GenerationConfig(maxTokens = 8192, samplerConfig = s.temperature?.let { SamplerConfig(temperature = it) })
                llm.generateStreamFlow(prompt = prompt, config = config).collect { r ->
                    when (r) {
                        is LlmStreamResult.Token -> {
                            raw.append(r.text)
                            val p = splitThinking(raw.toString(), opensThink)
                            if (p.inThinking) thinkMs = System.currentTimeMillis() - start
                            messages[idx] = messages[idx].copy(content = p.answer, thinking = p.thinking, thinkMs = thinkMs)
                        }
                        is LlmStreamResult.Completed -> r.profile?.let {
                            messages[idx] = messages[idx].copy(tps = it.decodingSpeed)
                        }
                        is LlmStreamResult.Error -> throw r.throwable
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "generate failed", t)
                status = "Error: ${t.message}"
            } finally {
                // Stopped or failed mid-reasoning: show the reasoning as the reply rather than an empty bubble.
                val p = splitThinking(raw.toString(), opensThink)
                if (p.inThinking) messages[idx] = messages[idx].copy(content = p.thinking, thinking = "")
                generating = false
                persist()
            }
        }
    }

    private fun persist() {
        if (messages.isEmpty()) return
        val id = chatId ?: UUID.randomUUID().toString().also { chatId = it }
        val title = chats.firstOrNull { it.id == id }?.title ?: messages.first().content.lineSequence().first().take(48)
        val chat = Chat(id, title, System.currentTimeMillis(), messages.toList())
        chats.removeAll { it.id == id }
        chats.add(0, chat)
        viewModelScope.launch(Dispatchers.IO) { store.save(chat) }
    }

    override fun onCleared() {
        llm?.close()
    }
}
