package dev.ohaiibuzzle.polygons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ToolsTest {
    @Test fun memorySearchAndIndex() {
        val m = Memory(Files.createTempDirectory("mem").toFile())
        val dog = m.add("User's dog is called Rex")
        Thread.sleep(2)
        m.add("User prefers metric units")
        assertEquals(listOf(dog.id), m.search("what is my dog called").map { it.id })
        assert(m.index().lines().first().contains("metric"))
        val many = List(60) { Note("n$it", "A fairly long note number $it about something") }
        assert(Memory.indexLines(many).size < 60 && m.index(many).endsWith("use search_memory"))
        assert(m.delete(dog.id) && !m.delete("../x"))
        val back = m.save(dog)
        assertEquals(dog.updated, back.updated)
        assertThrows(IllegalArgumentException::class.java) { m.save(Note("../x", "y")) }
    }

    @Test fun agentMemoriesAreSeparate() {
        val root = Files.createTempDirectory("mem").toFile()
        Memory(root).add("default note")
        Memory(root, "work").add("work note")
        assertEquals(listOf("default note"), Memory(root).list().map { it.text })
        assertEquals(listOf("work note"), Memory(root, "work").list().map { it.text })
    }

    @Test fun shellToolOnlyWhenEnabled() {
        assertEquals(null, toolsJson(Settings(tools = false, shell = true)))
        assertFalse("run_command" in toolsJson(Settings())!!)
        val names = org.json.JSONArray(toolsJson(Settings(shell = true))).let { a -> List(a.length()) { a.getJSONObject(it).getJSONObject("function").getString("name") } }
        assertEquals("run_command", names.last())
    }

    @Test fun headTailKeepsEnds() {
        assertEquals("short", headTail("short"))
        val s = "a".repeat(1000) + "b".repeat(5000) + "c".repeat(1000)
        val t = headTail(s, 100, 200)
        assertTrue(t.startsWith("a".repeat(100) + "\n…(6700 chars cut)…\n") && t.endsWith("c".repeat(200)))
    }

    @Test fun parsesDuckDuckGo() {
        val html = """<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa&amp;rut=x">Example <b>A</b></a>
            <a class="result__snippet" href="#">Snippet &amp; more</a>"""
        assertEquals(listOf(Triple("Example A", "https://example.com/a", "Snippet & more")), parseDdg(html))
    }

    @Test fun pageExcerpts() {
        val page = (1..400).joinToString("\n") { "Paragraph $it about nothing much." } + "\nThe recipe needs 200g of flour."
        val head = excerpt(page, emptyMap())
        assertTrue(head.startsWith("Paragraph 1 ") && head.contains("offset=") && head.length <= 3000)
        val next = Regex("offset=(\\d+)").find(head)!!.groupValues[1]
        assertTrue(excerpt(page, mapOf("offset" to next)).startsWith(page.substring(next.toInt(), next.toInt() + 20)))
        assertEquals("1 of 1 matching paragraphs:\nThe recipe needs 200g of flour.", excerpt(page, mapOf("query" to "how much flour")))
        assertTrue(excerpt(page, mapOf("query" to "zebra")).startsWith("Nothing on the page matches"))
        assertEquals("", excerpt("", emptyMap()))
    }

    @Test fun blockedPages() {
        assert(looksBlocked("Error: HTTP 403") && looksBlocked("Error: HTTP 503") && looksBlocked(""))
        assert(looksBlocked("Just a moment...\nChecking your browser before accessing example.com"))
        assert(!looksBlocked("Error: HTTP 404") && !looksBlocked("Error: private network addresses are blocked"))
        assert(!looksBlocked("How CAPTCHA works. " + "Long article text. ".repeat(100)))
    }
}
