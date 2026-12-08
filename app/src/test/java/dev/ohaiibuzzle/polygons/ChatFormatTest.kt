package dev.ohaiibuzzle.polygons

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatFormatTest {
    // ChatFormat.PROBE as each model's own chat template renders it (from the GGUF, via jinja2).
    private val lfmProbe = "<bos><|im_start|>user\nPRB_USER<|im_end|>\n<|im_start|>assistant\n<think>PRB_THINK</think>PRB_TEXT<tool_call>\n<function=prb_name>\n<parameter=prb_k1>\nPRB_V1\n</parameter>\n<parameter=prb_k2>\nPRB_V2\n</parameter>\n</function>\n</tool_call><|im_end|>\n<|im_start|>tool\n<tool_response>\nPRB_RESULT\n</tool_response><|im_end|>\n<|im_start|>assistant\n<think>"
    private val gemmaProbe = "<bos><|turn>system\n<|think|>\n<turn|>\n<|turn>user\nPRB_USER<turn|>\n<|turn>model\n<|channel>thought\nPRB_THINK\n<channel|><|tool_call>call:prb_name{prb_k1:<|\"|>PRB_V1<|\"|>,prb_k2:<|\"|>PRB_V2<|\"|>}<tool_call|><|tool_response>response:prb_name{value:<|\"|>PRB_RESULT<|\"|>}<tool_response|>PRB_TEXT<turn|>\n<|channel>thought\n"
    private val qwenProbe = "<|im_start|>user\nPRB_USER<|im_end|>\n<|im_start|>assistant\n<think>\nPRB_THINK\n</think>\n\nPRB_TEXT\n<tool_call>\n{\"name\": \"prb_name\", \"arguments\": {\"prb_k1\": \"PRB_V1\", \"prb_k2\": \"PRB_V2\"}}\n</tool_call><|im_end|>\n<|im_start|>user\n<tool_response>\nPRB_RESULT\n</tool_response><|im_end|>\n<|im_start|>assistant\n"

    @Test fun derivesLfmFromItsTemplate() {
        assertEquals(ChatFormat.LFM, ChatFormat.from(lfmProbe))
    }

    @Test fun parsesLfm() {
        val f = ChatFormat.from(lfmProbe)!!
        val out = "Let me check.\n<tool_call>\n<function=search_memory>\n<parameter=query>\ndog name\n</parameter>\n</function>\n</tool_call>"
        assertEquals(listOf(ToolCall("search_memory", mapOf("query" to "dog name"))), f.calls(out))
        assertEquals("Let me check.", f.visible(out))
        assertEquals("Hi", f.visible("Hi <tool_call>\n<function=rem"))
        assertEquals(Split("hmm", "", true), f.split("hmm", opensThink = true))
        assertEquals(Split("hmm", "Paris.", false), f.split("hmm</think>\n\nParis.", opensThink = true))
        assertEquals(Split("hmm", "", true), f.split("<think>hmm", opensThink = false))
        assertEquals(Split("", "Paris.", false), f.split("Paris.", opensThink = false))
        assert(f.opensThink("<|im_start|>assistant\n<think>"))
    }

    @Test fun parsesGemma() {
        val f = ChatFormat.from(gemmaProbe)!!
        val out = "<|channel>thought\nThinking Process:\n\n1. Search.<channel|><|tool_call>call:web_search{query:<|\"|>how an NPU works, explained<|\"|>}<tool_call|>"
        val p = f.split(out, f.opensThink("<|turn>model\n"))
        assertEquals("Thinking Process:\n\n1. Search.", p.thinking)
        assertEquals(listOf(ToolCall("web_search", mapOf("query" to "how an NPU works, explained"))), f.calls(p.answer))
        assertEquals("", f.visible(p.answer))
        assertEquals(listOf(ToolCall("remember", mapOf("text" to "a", "id" to "b"))), f.calls("<|tool_call>call:remember{text:<|\"|>a<|\"|>,id:<|\"|>b<|\"|>}<tool_call|>"))
        assert(f.opensThink(gemmaProbe))
    }

    @Test fun parsesQwenJson() {
        val f = ChatFormat.from(qwenProbe)!!
        val out = "<think>\nok\n</think>\n\nSure.\n<tool_call>\n{\"name\": \"remember\", \"arguments\": {\"text\": \"likes \\\"tea\\\"\"}}\n</tool_call>"
        val p = f.split(out, opensThink = false)
        assertEquals("ok", p.thinking)
        assertEquals(listOf(ToolCall("remember", mapOf("text" to "likes \"tea\""))), f.calls(p.answer))
        assertEquals("Sure.", f.visible(p.answer))
    }

    @Test fun rejectsUnexpectedRenders() {
        assertEquals(null, ChatFormat.from("<|im_start|>assistant\nPRB_TEXT<|im_end|>"))
    }
}
