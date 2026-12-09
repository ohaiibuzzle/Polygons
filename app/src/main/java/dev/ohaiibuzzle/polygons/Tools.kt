package dev.ohaiibuzzle.polygons

import java.io.File
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

data class ToolCall(val name: String, val args: Map<String, String>)

fun ToolCall.label(): String = when (name) {
    "search_memory" -> "Searched memory for “${args["query"]}”"
    "remember" -> "Remembered: ${args["text"]}"
    "forget" -> "Forgot memory ${args["id"]}"
    "web_search" -> "Searched the web for “${args["query"]}”"
    "fetch_page" -> "Read ${args["url"]}"
    "run_command" -> "Ran `${args["command"]}`"
    "current_time" -> "Checked the time"
    else -> "Called $name"
}

val TOOLS_JSON = """[
{"type":"function","function":{"name":"search_memory","description":"Search your long-term notes about the user and past conversations. Use it before saying you don't know something about the user.","parameters":{"type":"object","properties":{"query":{"type":"string","description":"keywords"}},"required":["query"]}}},
{"type":"function","function":{"name":"remember","description":"Save one short fact worth keeping across chats, such as the user's name, preferences or plans.","parameters":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}},
{"type":"function","function":{"name":"forget","description":"Delete a saved note by its id.","parameters":{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}}},
{"type":"function","function":{"name":"web_search","description":"Search the web. Returns titles, links and snippets.","parameters":{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}}},
{"type":"function","function":{"name":"fetch_page","description":"Read a web page as plain text. Long pages are cut off: pass query to get only the parts about it, or offset to read further.","parameters":{"type":"object","properties":{"url":{"type":"string"},"query":{"type":"string","description":"optional keywords; returns only the paragraphs that mention them"},"offset":{"type":"integer","description":"optional character to start reading from"}},"required":["url"]}}},
{"type":"function","function":{"name":"current_time","description":"Get the exact current date and time.","parameters":{"type":"object","properties":{"timezone":{"type":"string","description":"IANA timezone such as Asia/Ho_Chi_Minh, or local for the user's own"}},"required":["timezone"]}}}
]"""

private const val SHELL_TOOL = """{"type":"function","function":{"name":"run_command","description":"Run a shell command in your Alpine Linux sandbox, as root, in your workspace /root, which persists between chats. Install tools with apk add. The user must approve each command.","parameters":{"type":"object","properties":{"command":{"type":"string"}},"required":["command"]}}}"""

/** The tool list for [s], or null when tools are off. */
fun toolsJson(s: Settings): String? = when {
    !s.tools -> null
    s.shell -> TOOLS_JSON.removeSuffix("]") + "," + SHELL_TOOL + "\n]"
    else -> TOOLS_JSON
}

// Tool results land in a small context window, so every one is capped.
private const val MAX_RESULT = 3000

data class Note(val id: String, val text: String, val updated: Long = 0)

/** Notes are one markdown file each; ids are the file names. The Default agent keeps the original folder, others a subfolder of it. */
class Memory(root: File, agent: String = DEFAULT_AGENT) {
    val dir = File(root, if (agent == DEFAULT_AGENT) "memory" else "memory/$agent").apply { mkdirs() }

    fun list(): List<Note> = dir.listFiles { f -> f.extension == "md" }.orEmpty()
        .sortedByDescending { it.lastModified() }
        .map { Note(it.nameWithoutExtension, it.readText().trim(), it.lastModified()) }

    fun add(text: String): Note = save(Note(System.currentTimeMillis().toString(36), text))

    /** Writes [n]; a non-zero [Note.updated] is kept, so an undone delete returns to its old place. */
    fun save(n: Note): Note {
        require(n.id.matches(idRe)) { "bad note id" }
        val f = File(dir, "${n.id}.md")
        f.writeText(n.text.trim())
        if (n.updated > 0) f.setLastModified(n.updated)
        return n.copy(text = n.text.trim(), updated = f.lastModified())
    }

    fun delete(id: String) = id.matches(idRe) && File(dir, "$id.md").delete()

    // shortcut: keyword overlap, no stemming or ranking beyond hit count; move to SQLite FTS4 if notes reach the thousands.
    fun search(query: String, limit: Int = 5): List<Note> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.length > 2 }
        if (words.isEmpty()) return list().take(limit)
        return list().map { n -> n to words.count { it in n.text.lowercase() } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** First lines of the newest notes, for the system prompt. */
    fun index(notes: List<Note> = list()): String {
        val lines = indexLines(notes)
        return (lines + listOfNotNull("- …and ${notes.size - lines.size} older notes, use search_memory".takeIf { lines.size < notes.size })).joinToString("\n")
    }

    companion object {
        const val INDEX_BUDGET = 1200
        private val idRe = Regex("[a-z0-9]+")

        /** The index lines that fit the budget; the first `size` notes are the ones the model sees in every chat. */
        fun indexLines(notes: List<Note>): List<String> {
            var used = 0
            return notes.map { "- [${it.id}] ${it.text.lineSequence().first().take(100)}" }
                .takeWhile { used += it.length + 1; used <= INDEX_BUDGET }
        }
    }
}

class Tools(var memory: Memory) {

    /** Runs a tool and returns what the model should read. Failures become text so the model can recover. */
    fun run(c: ToolCall): String = runCatching {
        fun arg(k: String) = c.args[k]?.takeIf { it.isNotBlank() } ?: error("missing $k")
        when (c.name) {
            "search_memory" -> memory.search(arg("query")).joinToString("\n\n") { "[${it.id}] ${it.text}" }.ifEmpty { "No matching notes." }
            "remember" -> "Saved as [${memory.add(arg("text")).id}]."
            "forget" -> if (memory.delete(arg("id"))) "Deleted." else "No note with that id."
            "web_search" -> webSearch(arg("query"))
            "fetch_page" -> excerpt(htmlToText(httpGet(arg("url"))), c.args)
            "current_time" -> java.time.ZonedDateTime.now(c.args["timezone"]?.takeUnless { it.isBlank() || it.equals("local", true) }?.let(java.time.ZoneId::of) ?: java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("EEEE, yyyy-MM-dd HH:mm:ss xxx '('VV')'", java.util.Locale.ENGLISH))
            else -> "Unknown tool ${c.name}."
        }
    }.getOrElse { "Error: ${it.message}" }.let(::capResult)
}

private const val PAGE_BUDGET = MAX_RESULT - 150

/** The part of a page [args] asks for: paragraphs matching `query`, else a window from `offset`, with a hint on how to read more. */
fun excerpt(text: String, args: Map<String, String>): String {
    val words = args["query"].orEmpty().lowercase().split(Regex("\\W+")).filter { it.length > 2 }
    if (words.isNotEmpty()) {
        val paras = text.lines()
        val lower = paras.map { it.lowercase() }
        // Words on most of the page ("much", the site name) say nothing about where the answer is.
        val useful = words.filter { w -> lower.count { w in it } <= paras.size / 4 }.ifEmpty { words }
        val hits = paras.indices.map { i -> i to useful.count { it in lower[i] } }.filter { it.second > 0 }
        if (hits.isNotEmpty()) {
            var used = 0
            val keep = hits.sortedByDescending { it.second }.map { it.first }.takeWhile { used += paras[it].length + 1; used <= PAGE_BUDGET }
                .ifEmpty { listOf(hits.maxBy { it.second }.first) }.sorted()
            val body = keep.joinToString("\n") { paras[it] }.take(PAGE_BUDGET)
            return "${keep.size} of ${hits.size} matching paragraphs:\n$body"
        }
        return "Nothing on the page matches the query. The start of the page:\n" + excerpt(text, args - "query")
    }
    val from = (args["offset"]?.toIntOrNull() ?: 0).coerceIn(0, text.length)
    val end = minOf(text.length, from + PAGE_BUDGET)
    val more = if (end < text.length) "\n…(cut off at $end of ${text.length} chars; call again with offset=$end for more)" else ""
    return text.substring(from, end) + more
}

fun capResult(s: String) = if (s.length > MAX_RESULT) s.take(MAX_RESULT) + "\n…(cut off)" else s

private val challenge = Regex("captcha|just a moment|verify you are human|are you a robot|enable javascript|checking your browser", RegexOption.IGNORE_CASE)

/** Whether a fetch_page result looks like a bot wall or a JavaScript-only shell that a real browser could get past. */
fun looksBlocked(result: String) = result.isBlank() || result.matches(Regex("Error: HTTP (401|403|429|503)")) ||
    // Challenge pages are short; long articles that merely mention captchas are left alone.
    (!result.startsWith("Error:") && result.length < 1500 && challenge.containsMatchIn(result))

private const val MAX_PAGE = 1 shl 20

// shortcut: checks the address before connecting, so DNS rebinding can still reach the LAN; pin the resolved IP if that matters.
private fun httpGet(url: String, hops: Int = 5): String {
    require(url.startsWith("https://") || url.startsWith("http://")) { "only http(s) links" }
    val u = URL(url)
    val ip = InetAddress.getByName(u.host)
    require(!ip.isLoopbackAddress && !ip.isSiteLocalAddress && !ip.isLinkLocalAddress && !ip.isAnyLocalAddress &&
        !(ip is Inet6Address && (ip.address[0].toInt() and 0xfe) == 0xfc)) { "private network addresses are blocked" }
    val c = u.openConnection() as HttpURLConnection
    return try {
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = false
        // DuckDuckGo's HTML endpoint rejects clients without a browser-like agent.
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Mobile")
        val location = c.getHeaderField("Location")
        if (c.responseCode in 300..399 && location != null && hops > 0) return httpGet(URL(u, location).toString(), hops - 1)
        if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
        val deadline = System.currentTimeMillis() + 30_000
        val buf = CharArray(MAX_PAGE)
        var n = 0
        c.inputStream.bufferedReader().use { r ->
            while (n < buf.size && System.currentTimeMillis() < deadline) n += r.read(buf, n, buf.size - n).takeIf { it >= 0 } ?: break
        }
        String(buf, 0, n)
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
