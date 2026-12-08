package dev.npuchat

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

data class ToolCall(val name: String, val args: Map<String, String>)

private val callRe = Regex("""<tool_call>\s*<function=([\w.-]+)>(.*?)(?:</function>|$)""", RegexOption.DOT_MATCHES_ALL)
private val paramRe = Regex("""<parameter=([\w.-]+)>\n?(.*?)\n?</parameter>""", RegexOption.DOT_MATCHES_ALL)

/** Tool calls in LFM3's XML format. Tolerates a missing closing tag when generation stopped early. */
fun parseToolCalls(text: String): List<ToolCall> = callRe.findAll(text).map { m ->
    ToolCall(m.groupValues[1], paramRe.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].trim() })
}.toList()

/** The reply as the user should see it: tool-call markup removed, including a half-streamed one. */
fun visibleText(content: String): String =
    content.replace(Regex("""<tool_call>.*?(</tool_call>|$)""", RegexOption.DOT_MATCHES_ALL), "").trim()

fun ToolCall.label(): String = when (name) {
    "search_memory" -> "Searched memory for “${args["query"]}”"
    "remember" -> "Remembered: ${args["text"]}"
    "forget" -> "Forgot note ${args["id"]}"
    "list_files" -> "Listed files"
    "read_file" -> "Read ${args["path"]}"
    "write_file" -> "Wrote ${args["path"]}"
    "web_search" -> "Searched the web for “${args["query"]}”"
    "fetch_page" -> "Read ${args["url"]}"
    else -> "Called $name"
}

val TOOLS_JSON = """[
{"type":"function","function":{"name":"search_memory","description":"Search your long-term notes about the user and past conversations. Use it before saying you don't know something about the user.","parameters":{"type":"object","properties":{"query":{"type":"string","description":"keywords"}},"required":["query"]}}},
{"type":"function","function":{"name":"remember","description":"Save one short fact worth keeping across chats, such as the user's name, preferences or plans.","parameters":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}},
{"type":"function","function":{"name":"forget","description":"Delete a saved note by its id.","parameters":{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}}},
{"type":"function","function":{"name":"list_files","description":"List files in your workspace folder.","parameters":{"type":"object","properties":{}}}},
{"type":"function","function":{"name":"read_file","description":"Read a text file from your workspace.","parameters":{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}}},
{"type":"function","function":{"name":"write_file","description":"Create or overwrite a text file in your workspace.","parameters":{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"}},"required":["path","content"]}}},
{"type":"function","function":{"name":"web_search","description":"Search the web. Returns titles, links and snippets.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}},
{"type":"function","function":{"name":"fetch_page","description":"Read a web page as plain text.","parameters":{"type":"object","properties":{"url":{"type":"string"}},"required":["url"]}}}
]"""

// Tool results land in a small context window, so every one is capped.
private const val MAX_RESULT = 3000

data class Note(val id: String, val text: String)

/** Notes are one markdown file each; ids are the file names. */
class Memory(root: File) {
    private val dir = File(root, "memory").apply { mkdirs() }

    fun list(): List<Note> = dir.listFiles { f -> f.extension == "md" }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .map { Note(it.nameWithoutExtension, it.readText()) }

    fun add(text: String): Note {
        val id = System.currentTimeMillis().toString(36)
        File(dir, "$id.md").writeText(text.trim())
        return Note(id, text.trim())
    }

    fun delete(id: String) = id.matches(Regex("[a-z0-9]+")) && File(dir, "$id.md").delete()

    // shortcut: keyword overlap, no stemming or ranking beyond hit count; move to SQLite FTS4 if notes reach the thousands.
    fun search(query: String, limit: Int = 5): List<Note> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        if (words.isEmpty()) return list().take(limit)
        return list().map { n -> n to words.count { it in n.text.lowercase() } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** First lines of the newest notes, for the system prompt. */
    fun index(budget: Int = 1200): String {
        val notes = list()
        val out = StringBuilder()
        var shown = 0
        for (n in notes) {
            val line = "- [${n.id}] ${n.text.lineSequence().first().take(100)}\n"
            if (out.length + line.length > budget) break
            out.append(line)
            shown++
        }
        if (shown < notes.size) out.append("- …and ${notes.size - shown} older notes, use search_memory\n")
        return out.toString().trimEnd()
    }
}

/** A folder the model may read and write. Paths are confined to it. */
class Workspace(root: File) {
    val dir: File = File(root, "workspace").apply { mkdirs() }.canonicalFile

    fun resolve(path: String): File {
        val f = File(dir, path.trim().removePrefix("/")).canonicalFile
        require(f.path.startsWith(dir.path + File.separator)) { "path must stay inside the workspace" }
        return f
    }

    fun list(): List<String> = dir.walk().filter { it.isFile }.map { it.relativeTo(dir).path }.sorted().toList()
}

class Tools(root: File) {
    val memory = Memory(root)
    val workspace = Workspace(root)

    /** Runs a tool and returns what the model should read. Failures become text so the model can recover. */
    fun run(c: ToolCall): String = runCatching {
        fun arg(k: String) = c.args[k]?.takeIf { it.isNotBlank() } ?: error("missing $k")
        when (c.name) {
            "search_memory" -> memory.search(arg("query")).joinToString("\n\n") { "[${it.id}] ${it.text}" }.ifEmpty { "No matching notes." }
            "remember" -> "Saved as [${memory.add(arg("text")).id}]."
            "forget" -> if (memory.delete(arg("id"))) "Deleted." else "No note with that id."
            "list_files" -> workspace.list().joinToString("\n").ifEmpty { "The workspace is empty." }
            "read_file" -> workspace.resolve(arg("path")).readText()
            "write_file" -> workspace.resolve(arg("path")).run { parentFile?.mkdirs(); writeText(c.args["content"].orEmpty()); "Wrote ${length()} bytes." }
            "web_search" -> webSearch(arg("query"))
            "fetch_page" -> htmlToText(httpGet(arg("url")))
            else -> "Unknown tool ${c.name}."
        }
    }.getOrElse { "Error: ${it.message}" }.let { if (it.length > MAX_RESULT) it.take(MAX_RESULT) + "\n…(cut off)" else it }
}

private fun httpGet(url: String): String {
    require(url.startsWith("https://") || url.startsWith("http://")) { "only http(s) links" }
    val c = URL(url).openConnection() as HttpURLConnection
    return try {
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        // DuckDuckGo's HTML endpoint rejects clients without a browser-like agent.
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Mobile")
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

// shortcut: scrapes DuckDuckGo's HTML results page, which breaks if its markup changes; add a SearXNG/Brave option if it does.
private fun webSearch(query: String): String =
    parseDdg(httpGet("https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")))
        .take(6).joinToString("\n\n") { (title, url, snippet) -> "$title\n$url\n$snippet" }
        .ifEmpty { "No results." }

private val ddgLink = Regex("""<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)
private val ddgSnippet = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL)

fun parseDdg(html: String): List<Triple<String, String, String>> {
    val snippets = ddgSnippet.findAll(html).map { htmlToText(it.groupValues[1]) }.toList()
    return ddgLink.findAll(html).mapIndexed { i, m ->
        val href = m.groupValues[1].replace("&amp;", "&")
        val url = Regex("[?&]uddg=([^&]+)").find(href)?.let { URLDecoder.decode(it.groupValues[1], "UTF-8") } ?: href
        Triple(htmlToText(m.groupValues[2]), url, snippets.getOrElse(i) { "" })
    }.filterNot { it.second.contains("duckduckgo.com/y.js") }.toList()
}

// shortcut: regex tag stripping, no readability extraction; nav and footer text come through too.
fun htmlToText(html: String): String = html
    .replace(Regex("""<(script|style|noscript|svg|head)\b.*?</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
    .replace(Regex("""<br\s*/?>|</(p|div|li|h\d|tr)>""", RegexOption.IGNORE_CASE), "\n")
    .replace(Regex("<[^>]+>"), " ")
    .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
    .replace(Regex("[ \\t]+"), " ")
    .replace(Regex("\\s*\\n\\s*"), "\n")
    .trim()
