package dev.npuchat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Files

class ToolsTest {
    @Test fun parsesToolCalls() {
        val out = "Let me check.\n<tool_call>\n<function=search_memory>\n<parameter=query>\ndog name\n</parameter>\n</function>\n</tool_call>"
        assertEquals(listOf(ToolCall("search_memory", mapOf("query" to "dog name"))), parseToolCalls(out))
        assertEquals("Let me check.", visibleText(out))
        assertEquals(listOf(ToolCall("list_files", emptyMap())), parseToolCalls("<tool_call>\n<function=list_files>\n"))
        assertEquals("Hi", visibleText("Hi <tool_call>\n<function=rem"))
    }

    @Test fun memorySearchAndIndex() {
        val m = Memory(Files.createTempDirectory("mem").toFile())
        val dog = m.add("User's dog is called Rex")
        Thread.sleep(2)
        m.add("User prefers metric units")
        assertEquals(listOf(dog), m.search("what is my dog called"))
        assert(m.index().lines().first().contains("metric"))
        assert(m.index(budget = 40).contains("1 older"))
        assert(m.delete(dog.id) && !m.delete("../x"))
    }

    @Test fun workspaceStaysInside() {
        val w = Workspace(Files.createTempDirectory("ws").toFile())
        w.resolve("notes/a.md")
        assertThrows(IllegalArgumentException::class.java) { w.resolve("../escape") }
        assertThrows(IllegalArgumentException::class.java) { w.resolve("notes/../../escape") }
    }

    @Test fun parsesDuckDuckGo() {
        val html = """<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa&amp;rut=x">Example <b>A</b></a>
            <a class="result__snippet" href="#">Snippet &amp; more</a>"""
        assertEquals(listOf(Triple("Example A", "https://example.com/a", "Snippet & more")), parseDdg(html))
    }
}
