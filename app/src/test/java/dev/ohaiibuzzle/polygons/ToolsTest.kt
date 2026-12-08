package dev.ohaiibuzzle.polygons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.file.Files

class ToolsTest {
    @Test fun parsesToolCalls() {
        val out = "Let me check.\n<tool_call>\n<function=search_memory>\n<parameter=query>\ndog name\n</parameter>\n</function>\n</tool_call>"
        assertEquals(listOf(ToolCall("search_memory", mapOf("query" to "dog name"))), parseToolCalls(out))
        assertEquals("Let me check.", visibleText(out))
        assertEquals(listOf(ToolCall("search_memory", emptyMap())), parseToolCalls("<tool_call>\n<function=search_memory>\n"))
        assertEquals("Hi", visibleText("Hi <tool_call>\n<function=rem"))
    }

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

    @Test fun parsesDuckDuckGo() {
        val html = """<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa&amp;rut=x">Example <b>A</b></a>
            <a class="result__snippet" href="#">Snippet &amp; more</a>"""
        assertEquals(listOf(Triple("Example A", "https://example.com/a", "Snippet & more")), parseDdg(html))
    }
}
