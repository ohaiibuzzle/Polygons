package dev.ohaiibuzzle.polygons

import org.junit.Assert.assertEquals
import org.junit.Test

class StoreTest {
    @Test fun chatRoundTrips() {
        val c = Chat("id", "t", 42, listOf(Msg("user", "hi \"there\"\n"), Msg("assistant", "yo", "why", 1200, 47.5, listOf(ToolCall("remember", mapOf("text" to "x")))), Msg("tool", "Saved.")))
        assertEquals(c, chatFromJson(c.toJson()))
        val summarized = c.copy(summary = "they said hi", summaryAt = 2, tokens = 1234)
        assertEquals(summarized, chatFromJson(summarized.toJson()))
        assertEquals("work", chatFromJson(c.copy(agent = "work").toJson()).agent)
        val old = c.toJson().apply { getJSONArray("messages").getJSONObject(1).remove("calls").also { getJSONArray("messages").getJSONObject(1).put("content", "Ok.\n<tool_call>\n<function=forget>\n<parameter=id>\nab\n</parameter>\n</function>\n</tool_call>") } }
        assertEquals(Msg("assistant", "Ok.", "why", 1200, 47.5, listOf(ToolCall("forget", mapOf("id" to "ab")))), chatFromJson(old).messages[1])
    }

    @Test fun snippetsSearchHits() {
        val long = "x".repeat(100) + " the Hexagon NPU runs it " + "y".repeat(100)
        val c = Chat("id", "t", 0, listOf(Msg("tool", "npu in a tool result"), Msg("user", "hi\nthere"), Msg("assistant", long)))
        val s = matchSnippet(c, "npu")!!
        assert(s.startsWith("…") && "Hexagon NPU" in s && s.length < 120) { s }
        assertEquals("hi there", matchSnippet(c, "THERE"))
        assertEquals(null, matchSnippet(c, "tool result"))
    }

    @Test fun cleansTitles() {
        assertEquals("Lighthouse Basics", cleanTitle("Title: \"Lighthouse Basics.\"\nextra"))
        assertEquals("Dog named Rex", cleanTitle("\n**Dog named Rex**"))
        assertEquals(null, cleanTitle("  \n \"\" "))
        assertEquals(48, cleanTitle("x".repeat(100))!!.length)
    }

    @Test fun agentRoundTrips() {
        val a = Agent("work", "Work", Settings("Be terse", thinking = false, temperature = 0.3f, tools = false))
        assertEquals(a, agentFromJson(a.toJson()))
        val sh = Agent("sh", "Shell", Settings(shell = true, autoRun = true, model = "org/Repo-GGUF"))
        assertEquals(sh, agentFromJson(sh.toJson()))
        assertEquals(Agent("d", "", Settings()), agentFromJson(Agent("d", "").toJson()))
    }
}
