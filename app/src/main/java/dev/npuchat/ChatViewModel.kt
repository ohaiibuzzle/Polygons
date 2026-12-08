package dev.npuchat

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.resume

private const val TAG = "NPUChat"
private const val MODEL = "LiquidAI/LFM3-1.7B-GGUF"
// GenieX tags LFM3-1.7B-QAD-Q4_0.gguf as "Q4_0"; it is the only Q4_0 file in the repo.
private const val QUANT = "Q4_0"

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
    var downloadProgress by mutableStateOf<Float?>(null)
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

    private var llm: LlmWrapper? = null

    init {
        viewModelScope.launch {
            chats += withContext(Dispatchers.IO) { store.list() }
            runCatching { load() }.onFailure {
                Log.e(TAG, "load failed", it)
                status = "Error: ${it.message}"
                failed = true
            }
        }
    }

    private suspend fun load() {
        suspendCancellableCoroutine { cont ->
            GenieXSdk.getInstance().init(getApplication(), object : GenieXSdk.InitCallback {
                override fun onSuccess() = cont.resume(Unit)
                override fun onFailure(reason: String) = cont.resume(Unit).also { Log.w(TAG, "init: $reason") }
            })
        }
        var paths = ModelManagerWrapper.getPaths(MODEL)
        if (paths == null) {
            status = "Downloading LFM3-1.7B"
            downloadProgress = 0f
            ModelManagerWrapper.pullFlow(ModelPullInput(model_name = MODEL, precision = QUANT, hub = HubSource.HUGGINGFACE))
                .collect { e ->
                    when (e) {
                        is PullEvent.Progress -> {
                            val total = e.files.sumOf { it.total_bytes.coerceAtLeast(0) }
                            val done = e.files.sumOf { it.downloaded_bytes }
                            if (total > 0) downloadProgress = done.toFloat() / total
                            status = "Downloading LFM3-1.7B · ${done shr 20} / ${total shr 20} MB"
                        }
                        is PullEvent.Error -> error("download failed: ${e.message}")
                        PullEvent.Completed -> Unit
                    }
                }
            paths = ModelManagerWrapper.getPaths(MODEL) ?: error("model missing after download")
        }
        downloadProgress = null
        status = "Loading onto the Hexagon NPU"
        llm = LlmWrapper.builder()
            .llmCreateInput(
                LlmCreateInput(
                    model_path = paths.model_path,
                    config = ModelConfig(nCtx = 16384),
                    runtime_id = GenieXSdk.PLUGIN_ID_LLAMA_CPP,
                    compute_unit = "npu",
                )
            )
            .build().getOrThrow()
        status = "LFM3-1.7B · Hexagon NPU"
        ready = true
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
        status = "LFM3-1.7B · Hexagon NPU"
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
