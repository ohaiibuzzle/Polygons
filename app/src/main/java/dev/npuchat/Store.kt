package dev.npuchat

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
)

data class Settings(val systemPrompt: String = "", val thinking: Boolean = true, val temperature: Float? = null, val tools: Boolean = true)

fun Chat.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("updated", updated)
    .put("summary", summary).put("summaryAt", summaryAt).put("tokens", tokens)
    .put("messages", JSONArray(messages.map {
        JSONObject().put("role", it.role).put("content", it.content)
            .put("thinking", it.thinking).put("thinkMs", it.thinkMs).put("tps", it.tps)
    }))

fun chatFromJson(o: JSONObject): Chat {
    val a = o.getJSONArray("messages")
    return Chat(o.getString("id"), o.getString("title"), o.getLong("updated"), List(a.length()) { i ->
        val m = a.getJSONObject(i)
        Msg(m.getString("role"), m.getString("content"), m.optString("thinking"), m.optLong("thinkMs"), m.optDouble("tps", 0.0))
    }, o.optString("summary"), o.optInt("summaryAt"), o.optInt("tokens"))
}

// shortcut: whole chats are read to build the drawer list, fine for hundreds of chats; add an index file if it gets slow.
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

fun SharedPreferences.settings() = Settings(
    getString("system", "").orEmpty(),
    getBoolean("thinking", true),
    getFloat("temp", -1f).takeIf { it >= 0 },
    getBoolean("tools", true),
)

fun SharedPreferences.save(s: Settings) = edit()
    .putString("system", s.systemPrompt).putBoolean("thinking", s.thinking).putFloat("temp", s.temperature ?: -1f).putBoolean("tools", s.tools)
    .apply()

data class Split(val thinking: String, val answer: String, val inThinking: Boolean)

/** Splits LFM3 output into reasoning and answer. The template may open `<think>` inside the prompt itself. */
fun splitThinking(raw: String, opensThink: Boolean): Split = when {
    "</think>" in raw -> Split(raw.substringBefore("</think>").removePrefix("<think>").trim(), raw.substringAfter("</think>").trimStart(), false)
    opensThink || raw.trimStart().startsWith("<think>") -> Split(raw.trimStart().removePrefix("<think>").trim(), "", true)
    else -> Split("", raw, false)
}
