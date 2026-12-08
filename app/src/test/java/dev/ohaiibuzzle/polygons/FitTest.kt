package dev.ohaiibuzzle.polygons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FitTest {
    @Test fun extractQuantMatchesGenieX() {
        val cases = mapOf(
            "model-Q4_K_M.gguf" to "Q4_K_M", "model-Q8_0.gguf" to "Q8_0", "model.gguf" to null,
            "gemma-4-E2B-q4_0-override.gguf" to "Q4_0", "model-q4_k_m.gguf" to "Q4_K_M", "model-IQ4_XS.gguf" to "IQ4_XS",
            "model-iq1_s.gguf" to "IQ1_S", "model-TQ1_0.gguf" to "TQ1_0", "aQ4_0.gguf" to null, "noQuant.gguf" to null,
            "dir/Q4_0.gguf" to "Q4_0", "model-Q4_K_M_finetune.gguf" to "Q4_K_M", "model-mxfp4.gguf" to "MXFP4",
            "gpt-oss-20b-mxfp4-00001-of-00002.gguf" to "MXFP4", "model-MXFP4_MOE.gguf" to "MXFP4_MOE", "aMXFP4.gguf" to null,
            "model-F16.gguf" to "F16", "model-bf16.gguf" to "BF16", "qwen2-1_5b-instruct-fp16.gguf" to "FP16",
            "model-I8.gguf" to "I8", "aF16.gguf" to null, "modelI8.gguf" to null,
            "LFM3-1.7B-QAD-Q4_0.gguf" to "Q4_0", "Qwen3-4B-UD-Q4_K_XL.gguf" to "Q4_K_XL", "Qwen3-4B-Q2_K_L.gguf" to "Q2_K_L",
        )
        cases.forEach { (name, want) -> assertEquals(name, want, extractQuant(name)) }
    }

    @Test fun npuSupport() {
        listOf("Q4_0", "Q8_0", "Q4_K_M", "Q6_K", "IQ4_NL", "MXFP4", "BF16", "Q4_K_XL").forEach { assertTrue(it, npuSupported(it)) }
        listOf("IQ4_XS", "IQ3_XXS", "IQ2_M", "IQ1_S", "TQ1_0", "Q4_0X").forEach { assertFalse(it, npuSupported(it)) }
    }

    private class Gguf {
        val out = ByteArrayOutputStream()
        var kv = 0
        val body = ByteArrayOutputStream()
        private fun le(n: Int, f: ByteBuffer.() -> Unit) = body.write(ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array())
        fun str(s: String) { val b = s.toByteArray(); le(8) { putLong(b.size.toLong()) }; body.write(b) }
        fun u32(k: String, v: Int) { kv++; str(k); le(4) { putInt(4) }; le(4) { putInt(v) } }
        fun s(k: String, v: String) { kv++; str(k); le(4) { putInt(8) }; str(v) }
        fun arrU32(k: String, v: List<Int>) { kv++; str(k); le(4) { putInt(9) }; le(4) { putInt(4) }; le(8) { putLong(v.size.toLong()) }; v.forEach { x -> le(4) { putInt(x) } } }
        fun arrStr(k: String, v: List<String>) { kv++; str(k); le(4) { putInt(9) }; le(4) { putInt(8) }; le(8) { putLong(v.size.toLong()) }; v.forEach(::str) }
        fun bytes(): ByteArray {
            out.write(ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(0x46554747).putInt(3).putLong(0).putLong(kv.toLong()).array())
            out.write(body.toByteArray())
            return out.toByteArray()
        }
    }

    @Test fun readsDenseHeader() {
        val g = Gguf().apply {
            s("general.architecture", "qwen3")
            arrStr("tokenizer.ggml.tokens", listOf("a", "bb", "ccc"))
            u32("qwen3.block_count", 36); u32("qwen3.context_length", 40960); u32("qwen3.embedding_length", 2560)
            u32("qwen3.attention.head_count", 32); u32("qwen3.attention.head_count_kv", 8); u32("qwen3.attention.key_length", 128)
        }
        val info = readGgufInfo(ByteArrayInputStream(g.bytes()))!!
        assertEquals(GgufInfo("qwen3", 36, 36L * 8 * 256 * 2, 40960), info)
        assertEquals(4096, pickContext(info)) // 147 KB/token: 8k would need 1.2 GB of KV
    }

    @Test fun readsHybridHeaderAndStopsEarly() {
        val g = Gguf().apply {
            s("general.architecture", "lfm2")
            u32("lfm2.block_count", 4); u32("lfm2.context_length", 32768); u32("lfm2.embedding_length", 2048)
            u32("lfm2.attention.head_count", 32); arrU32("lfm2.attention.head_count_kv", listOf(0, 8, 0, 8))
            arrStr("tokenizer.ggml.tokens", listOf("a"))
        }
        val bytes = g.bytes()
        // Everything after the first tokenizer key is cut off: the reader must not need it.
        val cut = bytes.size - (4 + 4 + 8 + 8 + 1) // drop the tokenizer value: type, elem type, count, one string
        val info = readGgufInfo(ByteArrayInputStream(bytes.copyOf(cut)))!!
        assertEquals(2L * 8 * (64 + 64) * 2, info.kvBytesPerToken)
        assertEquals(16384, pickContext(info))
    }

    @Test fun fitAndRecommend() {
        val ram = 16_000_000_000L
        val big = 50_000_000_000L
        fun est(q: String, gb: Double) = estimate(GgufFile(q, (gb * 1e9).toLong(), "x"), null, ram, big, false)
        assertEquals(Verdict.GOOD, est("Q4_0", 2.4).verdict)
        assertEquals(Verdict.TIGHT, est("Q4_0", 6.0).verdict)
        assertEquals(Verdict.TOO_BIG, est("Q8_0", 9.0).verdict)
        assertEquals(Verdict.NO_SPACE, estimate(GgufFile("Q4_0", 2_000_000_000, "x"), null, ram, 1_000_000_000, false).verdict)
        assertEquals("Q4_0", recommend(listOf(est("IQ4_XS", 2.2), est("Q4_K_M", 2.5), est("Q4_0", 2.4), est("Q8_0", 4.3)))?.quant)
        assertEquals("Q8_0", recommend(listOf(est("Q4_0", 0.4), est("Q8_0", 0.65)))?.quant)
        assertEquals("Q4_K_M", recommend(listOf(est("IQ4_XS", 2.2), est("Q4_K_M", 2.5)))?.quant)
        assertEquals(null, recommend(listOf(est("IQ4_XS", 2.2))))
    }

    @Test fun contextOptionsRespectRamAndModelMax() {
        val qwen4b = GgufInfo("qwen3", 36, 147456, 40960)
        assertEquals(listOf(4096, 8192, 16384, 32768), contextOptions(qwen4b, 2_400_000_000, 16_000_000_000))
        assertEquals(listOf(4096, 8192), contextOptions(qwen4b, 2_400_000_000, 8_000_000_000))
        assertEquals(listOf(4096), contextOptions(qwen4b.copy(maxContext = 4096), 2_400_000_000, 16_000_000_000))
        assertEquals(listOf(4096), contextOptions(null, 1, 16_000_000_000))
    }
}
