package dev.ohaiibuzzle.polygons

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Msg(
    val role: String,
    val content: String,
    val thinking: String = "",
    val thinkMs: Long = 0,
    val tps: Double = 0.0,
    val calls: List<ToolCall> = emptyList(),
)

/** Messages before [summaryAt] are shown but replaced by [summary] in the model's context; [tokens] is the last measured context size. */
data class Chat(
    val id: String,
    val title: String,
    val updated: Long,
    val messages: List<Msg>,
    val summary: String = "",
    val summaryAt: Int = 0,
    val tokens: Int = 0,
    val agent: String = DEFAULT_AGENT,
)

data class Settings(val systemPrompt: String = "", val thinking: Boolean = true, val temperature: Float? = null, val tools: Boolean = true, val shell: Boolean = false, val autoRun: Boolean = false, val model: String? = null)

fun Chat.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("updated", updated)
    .put("summary", summary).put("summaryAt", summaryAt).put("tokens", tokens).put("agent", agent)
    .put("messages", JSONArray(messages.map {
        JSONObject().put("role", it.role).put("content", it.content)
            .put("thinking", it.thinking).put("thinkMs", it.thinkMs).put("tps", it.tps)
            .put("calls", JSONArray(it.calls.map { c -> JSONObject().put("name", c.name).put("args", JSONObject(c.args)) }))
    }))

fun chatFromJson(o: JSONObject): Chat {
    val a = o.getJSONArray("messages")
    return Chat(o.getString("id"), o.getString("title"), o.getLong("updated"), List(a.length()) { i ->
        val m = a.getJSONObject(i)
        val msg = Msg(m.getString("role"), m.getString("content"), m.optString("thinking"), m.optLong("thinkMs"), m.optDouble("tps", 0.0))
        val calls = m.optJSONArray("calls")
        when {
            calls != null -> msg.copy(calls = List(calls.length()) { j ->
                val c = calls.getJSONObject(j)
                val args = c.getJSONObject("args")
                ToolCall(c.getString("name"), args.keys().asSequence().associateWith { args.getString(it) })
            })
            // Chats from before calls were stored apart kept LFM3's raw markup in the content.
            msg.role == "assistant" -> msg.copy(content = ChatFormat.LFM.visible(msg.content), calls = ChatFormat.LFM.calls(msg.content))
            else -> msg
        }
    }, o.optString("summary"), o.optInt("summaryAt"), o.optInt("tokens"), o.optString("agent", DEFAULT_AGENT))
}

// shortcut: whole chats are read to build the drawer list, fine for hundreds of chats; add an index file if it gets slow.
/** A short piece of the first user or assistant message mentioning [q], or null when none does. */
fun matchSnippet(c: Chat, q: String): String? {
    val text = c.messages.asSequence().filter { it.role != "tool" }.map { it.content }.firstOrNull { it.contains(q, ignoreCase = true) } ?: return null
    val i = text.indexOf(q, ignoreCase = true)
    val start = (i - 30).coerceAtLeast(0)
    return (if (start > 0) "…" else "") + text.substring(start, (i + q.length + 60).coerceAtMost(text.length)).replace('\n', ' ')
}

/** Cleans a model-written chat title: first line, no label, quotes or trailing period; null when nothing usable is left. */
fun cleanTitle(raw: String): String? = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }
    ?.trim()?.removePrefix("Title:")?.removePrefix("title:")?.trim()
    ?.trim('"', '\'', '*', '#', ' ', '“', '”')?.removeSuffix(".")?.take(48)?.trim()
    ?.takeIf { it.isNotEmpty() }

internal fun <T> readAll(dir: File, parse: (JSONObject) -> T): List<T> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
    .mapNotNull { runCatching { parse(JSONObject(it.readText())) }.getOrNull() }

private fun write(dir: File, id: String, o: JSONObject) {
    val tmp = File(dir, "$id.tmp")
    tmp.writeText(o.toString())
    tmp.renameTo(File(dir, "$id.json"))
}

class ChatStore(root: File) {
    private val dir = File(root, "chats").apply { mkdirs() }

    fun list(): List<Chat> = readAll(dir, ::chatFromJson).sortedByDescending { it.updated }

    fun save(c: Chat) = write(dir, c.id, c.toJson())

    fun delete(id: String) = File(dir, "$id.json").delete()
}

const val DEFAULT_AGENT = "default"

/** Each agent has its own settings, memory folder and optionally its own model (null follows the app default). */
data class Agent(val id: String, val name: String, val settings: Settings = Settings()) {
    val label get() = name.ifBlank { "Untitled agent" }
}

fun Agent.toJson(): JSONObject = JSONObject().put("id", id).put("name", name)
    .put("system", settings.systemPrompt).put("thinking", settings.thinking).put("tools", settings.tools).put("shell", settings.shell).put("autorun", settings.autoRun)
    .put("model", settings.model ?: JSONObject.NULL)
    .put("temp", settings.temperature?.toDouble() ?: JSONObject.NULL)

fun agentFromJson(o: JSONObject) = Agent(
    o.getString("id"), o.getString("name"),
    Settings(o.optString("system"), o.optBoolean("thinking", true), if (o.isNull("temp")) null else o.getDouble("temp").toFloat(), o.optBoolean("tools", true), o.optBoolean("shell"), o.optBoolean("autorun"), if (o.isNull("model")) null else o.getString("model")),
)

class AgentStore(root: File, prefs: SharedPreferences) {
    private val dir = File(root, "agents").apply { mkdirs() }

    init {
        // One-time move of the pre-agent global settings into the Default agent.
        if (!File(dir, "$DEFAULT_AGENT.json").exists()) save(Agent(DEFAULT_AGENT, "Default", Settings(
            prefs.getString("system", "").orEmpty(), prefs.getBoolean("thinking", true),
            prefs.getFloat("temp", -1f).takeIf { it >= 0 }, prefs.getBoolean("tools", true),
        )))
    }

    /** Default first, then the rest by name. */
    fun list(): List<Agent> = readAll(dir, ::agentFromJson).sortedWith(compareBy({ it.id != DEFAULT_AGENT }, { it.name.lowercase() }))

    fun save(a: Agent) = write(dir, a.id, a.toJson())

    fun delete(id: String) = id != DEFAULT_AGENT && File(dir, "$id.json").delete()
}
