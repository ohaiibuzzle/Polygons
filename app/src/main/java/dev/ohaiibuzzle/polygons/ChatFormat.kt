package dev.ohaiibuzzle.polygons

import com.geniex.sdk.bean.ChatMessage
import com.geniex.sdk.bean.ToolCall as SdkToolCall

data class Split(val thinking: String, val answer: String, val inThinking: Boolean)

/**
 * How a model marks reasoning and tool calls in its output. [from] reads it off the model's own chat template:
 * render [PROBE] (placeholder reasoning and a two-argument tool call) and keep the text around the placeholders.
 * A call is `callOpen name nameEnd key keyEnd value (argSep key keyEnd value)* callClose`, which covers
 * LFM3 / Qwen3-Coder XML, Qwen3 Hermes JSON and Gemma 4's `<|tool_call>call:name{k:<|"|>v<|"|>}<tool_call|>`.
 */
data class ChatFormat(
    val thinkOpen: String,
    val thinkClose: String,
    val callOpen: String,
    val nameEnd: String,
    val keyEnd: String,
    val argSep: String,
    val callClose: String,
) {
    private val open = thinkOpen.trim()
    private val close = thinkClose.trim()
    private val callRe = Regex(lit(callOpen) + """([\w.-]+)""" + lit(nameEnd) + "(.*?)(?:" + lit(callClose) + """|\z)""", RegexOption.DOT_MATCHES_ALL)
    private val argRe = Regex("""([\w.-]+)""" + lit(keyEnd) + "(.*?)(?:" + lit(argSep) + """|\z)""", RegexOption.DOT_MATCHES_ALL)
    // Hides a call from its first tag on, so a half-streamed one never shows.
    private val hideRe = Regex(Regex.escape(callOpen.take(callOpen.indexOfAny(charArrayOf('>', ']')) + 1).ifEmpty { callOpen }) + "(.*?)(?:" + lit(callClose) + """|\z)""", RegexOption.DOT_MATCHES_ALL)
    private val jsonValues = keyEnd.trimEnd().endsWith('"')

    /** Splits output into reasoning and answer. The template may open the reasoning block inside the prompt itself. */
    fun split(raw: String, opensThink: Boolean): Split = when {
        close in raw -> Split(raw.substringBefore(close).trimStart().removePrefix(open).trim(), raw.substringAfter(close).trimStart(), false)
        opensThink || raw.trimStart().startsWith(open) -> Split(raw.trimStart().removePrefix(open).trim(), "", true)
        else -> Split("", raw, false)
    }

    fun opensThink(prompt: String) = prompt.trimEnd().endsWith(open)

    /** Tolerates a missing closing tag when generation stopped early. */
    fun calls(text: String): List<ToolCall> = callRe.findAll(text).map { m ->
        ToolCall(m.groupValues[1], argRe.findAll(m.groupValues[2]).associate { it.groupValues[1] to value(it.groupValues[2].trim()) })
    }.toList()

    fun visible(text: String) = text.replace(hideRe, "").trim()

    // shortcut: unescapes only quotes, backslashes and newlines in JSON-style values; use a real JSON reader if tools take structured arguments.
    private fun value(v: String) = if (!jsonValues) v else v.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\")

    companion object {
        val LFM = ChatFormat("<think>", "</think>", "<tool_call>\n<function=", ">\n<parameter=", ">\n", "\n</parameter>\n<parameter=", "\n</parameter>\n</function>\n</tool_call>")

        val PROBE = arrayOf(
            ChatMessage("user", "PRB_USER"),
            ChatMessage("assistant", "PRB_TEXT", listOf(SdkToolCall("call_0", "prb_name", """{"prb_k1":"PRB_V1","prb_k2":"PRB_V2"}""")), reasoningContent = "PRB_THINK"),
            ChatMessage("tool", "PRB_RESULT", toolCallId = "call_0", toolName = "prb_name"),
        )

        /** The format in [PROBE] as the model's template rendered it, or null if the render isn't shaped as expected. */
        fun from(r: String): ChatFormat? {
            val n = r.indexOf("prb_name")
            val k1 = r.indexOf("prb_k1", n)
            val v1 = r.indexOf("PRB_V1", k1)
            val k2 = r.indexOf("prb_k2", v1)
            val v2 = r.indexOf("PRB_V2", k2)
            if (n < 0 || k1 < 0 || v1 < 0 || k2 < 0 || v2 < 0) return null
            if (r.substring(k1 + 6, v1) != r.substring(k2 + 6, v2)) return null
            val t = r.indexOf("PRB_THINK").takeIf { it in 0 until n }
            // shortcut: a marker is taken to start at the last '<' or '[' and end at the next '>' or ']', true of every template seen so far.
            val thinkOpen = t?.let { r.substring(r.lastIndexOfAny(charArrayOf('<', '['), it).coerceAtLeast(0), it) }
            val thinkEnd = t?.let { r.indexOfAny(charArrayOf('>', ']'), it + 9) + 1 }?.takeIf { it > 0 }
            val thinkClose = thinkEnd?.let { r.substring(t + 9, it) }
            val textEnd = r.indexOf("PRB_TEXT").takeIf { it in 0 until n }?.plus(8)
            val start = listOfNotNull(thinkEnd, textEnd).maxOrNull() ?: r.lastIndexOfAny(charArrayOf('<', '['), n).coerceAtLeast(0)
            val callOpen = r.substring(start, n).trimStart()
            val core = Regex("[A-Za-z_]+").find(callOpen)?.value ?: return null
            val coreAt = r.indexOf(core, v2 + 6).takeIf { it >= 0 } ?: return null
            val closeEnd = r.indexOfAny(charArrayOf('>', ']'), coreAt).takeIf { it >= 0 } ?: return null
            return ChatFormat(
                thinkOpen?.takeIf { it.isNotBlank() } ?: LFM.thinkOpen,
                thinkClose?.takeIf { it.isNotBlank() } ?: LFM.thinkClose,
                callOpen, r.substring(n + 8, k1), r.substring(k1 + 6, v1), r.substring(v1 + 6, k2), r.substring(v2 + 6, closeEnd + 1),
            )
        }
    }
}

/** A literal marker that matches whatever whitespace the model emits in place of the template's. */
private fun lit(s: String) = s.split(Regex("\\s+")).joinToString("\\s*") { if (it.isEmpty()) "" else Regex.escape(it) }
