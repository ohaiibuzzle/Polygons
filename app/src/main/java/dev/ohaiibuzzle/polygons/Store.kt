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

data class Settings(val systemPrompt: String = "", val thinking: Boolean = true, val temperature: Float? = null, val tools: Boolean = true)

fun Chat.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("updated", updated)
    .put("summary", summary).put("summaryAt", summaryAt).put("tokens", tokens).put("agent", agent)
    .put("messages", JSONArray(messages.map {
        JSONObject().put("role", it.role).put("content", it.content)
            .put("thinking", it.thinking).put("thinkMs", it.thinkMs).put("tps", it.tps)
    }))

fun chatFromJson(o: JSONObject): Chat {
    val a = o.getJSONArray("messages")
    return Chat(o.getString("id"), o.getString("title"), o.getLong("updated"), List(a.length()) { i ->
        val m = a.getJSONObject(i)
        Msg(m.getString("role"), m.getString("content"), m.optString("thinking"), m.optLong("thinkMs"), m.optDouble("tps", 0.0))
    }, o.optString("summary"), o.optInt("summaryAt"), o.optInt("tokens"), o.optString("agent", DEFAULT_AGENT))
}

// shortcut: whole chats are read to build the drawer list, fine for hundreds of chats; add an index file if it gets slow.
/** A short piece of the first user or assistant message mentioning [q], or null when none does. */
fun matchSnippet(c: Chat, q: String): String? {
    val text = c.messages.asSequence().filter { it.role != "tool" }.map { visibleText(it.content) }.firstOrNull { it.contains(q, ignoreCase = true) } ?: return null
    val i = text.indexOf(q, ignoreCase = true)
    val start = (i - 30).coerceAtLeast(0)
    return (if (start > 0) "…" else "") + text.substring(start, (i + q.length + 60).coerceAtMost(text.length)).replace('\n', ' ')
}

/** Cleans a model-written chat title: first line, no label, quotes or trailing period; null when nothing usable is left. */
fun cleanTitle(raw: String): String? = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }
    ?.trim()?.removePrefix("Title:")?.removePrefix("title:")?.trim()
    ?.trim('"', '\'', '*', '#', ' ', '“', '”')?.removeSuffix(".")?.take(48)?.trim()
    ?.takeIf { it.isNotEmpty() }

class ChatStore(root: File) {
    private val dir = File(root, "chats").apply { mkdirs() }

    fun list(): List<Chat> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { chatFromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.updated }

    fun save(c: Chat) {
        val tmp = File(dir, "${c.id}.tmp")
        tmp.writeText(c.toJson().toString())
        tmp.renameTo(File(dir, "${c.id}.json"))
    }

    fun delete(id: String) = File(dir, "$id.json").delete()
}

const val DEFAULT_AGENT = "default"

/** One model, many personas: each agent has its own settings and its own memory folder. */
data class Agent(val id: String, val name: String, val settings: Settings = Settings()) {
    val label get() = name.ifBlank { "Untitled agent" }
}

fun Agent.toJson(): JSONObject = JSONObject().put("id", id).put("name", name)
    .put("system", settings.systemPrompt).put("thinking", settings.thinking).put("tools", settings.tools)
    .put("temp", settings.temperature?.toDouble() ?: JSONObject.NULL)

fun agentFromJson(o: JSONObject) = Agent(
    o.getString("id"), o.getString("name"),
    Settings(o.optString("system"), o.optBoolean("thinking", true), if (o.isNull("temp")) null else o.getDouble("temp").toFloat(), o.optBoolean("tools", true)),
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
    fun list(): List<Agent> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { agentFromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedWith(compareBy({ it.id != DEFAULT_AGENT }, { it.name.lowercase() }))

    fun save(a: Agent) {
        val tmp = File(dir, "${a.id}.tmp")
        tmp.writeText(a.toJson().toString())
        tmp.renameTo(File(dir, "${a.id}.json"))
    }

    fun delete(id: String) = id != DEFAULT_AGENT && File(dir, "$id.json").delete()
}

data class Split(val thinking: String, val answer: String, val inThinking: Boolean)

/** Splits LFM3 output into reasoning and answer. The template may open `<think>` inside the prompt itself. */
fun splitThinking(raw: String, opensThink: Boolean): Split = when {
    "</think>" in raw -> Split(raw.substringBefore("</think>").removePrefix("<think>").trim(), raw.substringAfter("</think>").trimStart(), false)
    opensThink || raw.trimStart().startsWith("<think>") -> Split(raw.trimStart().removePrefix("<think>").trim(), "", true)
    else -> Split("", raw, false)
}
