package dev.ohaiibuzzle.polygons

private const val GiB = 1L shl 30
private const val MiB = 1L shl 20

/** Weight types ggml-hexagon's MUL_MAT accepts (htp-kparams.cpp at the llama.cpp commit GenieX 0.12 pins). */
private val npuBaseTypes = listOf(
    "Q4_0", "Q4_1", "Q5_0", "Q5_1", "Q8_0", "IQ4_NL", "MXFP4", "NVFP4", "IQ2_XXS",
    "Q2_K", "Q3_K", "Q4_K", "Q5_K", "Q6_K", "F16", "BF16", "FP16", "F32", "FP32",
)

fun npuSupported(quant: String): Boolean = npuBaseTypes.any { quant == it || quant.startsWith(it + "_") }

enum class Verdict { GOOD, TIGHT, TOO_BIG, NO_SPACE }

data class Estimate(
    val quant: String,
    val bytes: Long,
    val ctx: Int,
    val ramNeeded: Long,
    val npu: Boolean,
    val verdict: Verdict,
)

private const val RUNTIME_OVERHEAD = 600 * MiB
private const val KV_BUDGET = 1 * GiB
private const val Q8_MAX_BYTES = 1_000_000_000L

/** Largest context (≤16k, ≤ the model's own limit) whose f16 KV cache stays under 1 GiB. */
fun pickContext(info: GgufInfo?): Int {
    val kv = info?.kvBytesPerToken ?: return 4096
    val max = maxOf(info.maxContext, 2048)
    return listOf(16384, 8192, 4096).firstOrNull { it <= max && kv * it <= KV_BUDGET } ?: 2048
}

/** Context sizes the model supports whose KV cache still keeps the whole load under the "too big" line. */
fun contextOptions(info: GgufInfo?, weights: Long, totalRam: Long): List<Int> {
    val kv = info?.kvBytesPerToken ?: return listOf(pickContext(null))
    val max = maxOf(info.maxContext, 2048)
    // 2k only as a last resort: one reasoning turn can fill it on its own.
    return listOf(4096, 8192, 16384, 32768).filter { it <= max && weights + kv * it + RUNTIME_OVERHEAD <= totalRam * 0.6 }
        .ifEmpty { listOf(2048) }
}

// shortcut: ~4 characters per token for English prose; code and non-Latin scripts run denser, use a real tokenizer if GenieX ever exposes one.
fun estimateTokens(text: String): Int = text.length / 4

fun estimate(f: GgufFile, info: GgufInfo?, totalRam: Long, freeStorage: Long, downloaded: Boolean): Estimate {
    val ctx = pickContext(info)
    val kv = info?.let { it.kvBytesPerToken * ctx } ?: (512 * MiB)
    val ram = f.bytes + kv + RUNTIME_OVERHEAD
    val npu = npuSupported(f.quant)
    // shortcut: RAM thresholds are fractions of total RAM, not measured LMK limits; calibrate per device if loads get killed.
    val verdict = when {
        !downloaded && freeStorage < f.bytes + 256 * MiB -> Verdict.NO_SPACE
        ram > totalRam * 0.6 -> Verdict.TOO_BIG
        ram > totalRam * 0.4 -> Verdict.TIGHT
        else -> Verdict.GOOD
    }
    return Estimate(f.quant, f.bytes, ctx, ram, npu, verdict)
}

private val quantPreference = listOf("Q4_0", "IQ4_NL", "Q4_1", "Q4_K_M", "Q4_K_S", "Q5_K_M", "Q5_K_S", "Q3_K_M", "Q6_K", "Q8_0")

/** Q8_0 for tiny models where 4-bit hurts most, else the NPU-native 4-bit quant Qualcomm's own samples use. */
fun recommend(estimates: List<Estimate>): Estimate? {
    val ok = estimates.filter { it.npu && it.verdict == Verdict.GOOD }.ifEmpty { estimates.filter { it.npu && it.verdict == Verdict.TIGHT } }
    ok.firstOrNull { it.quant == "Q8_0" && it.bytes <= Q8_MAX_BYTES }?.let { return it }
    return quantPreference.firstNotNullOfOrNull { q -> ok.firstOrNull { it.quant == q } } ?: ok.minByOrNull { it.bytes }
}

fun formatGb(bytes: Long) = if (bytes < 1e9) "${bytes / 1_000_000} MB" else "%.1f GB".format(java.util.Locale.US, bytes / 1e9)

data class CatalogModel(val repo: String, val name: String, val blurb: String)

/** GGUFs Qualcomm's GenieX sample runs on the NPU, plus LFM3. All ungated on Hugging Face. */
val catalog = listOf(
    CatalogModel("LiquidAI/LFM3-1.7B-GGUF", "LFM3 1.7B", "Liquid AI · reasoning, tools, fast on NPU"),
    CatalogModel("unsloth/Qwen3-0.6B-GGUF", "Qwen3 0.6B", "Alibaba · tiny and quick"),
    CatalogModel("unsloth/Qwen3-1.7B-GGUF", "Qwen3 1.7B", "Alibaba · thinking model"),
    CatalogModel("unsloth/Qwen3-4B-GGUF", "Qwen3 4B", "Alibaba · stronger thinking model"),
    CatalogModel("google/gemma-4-E2B-it-qat-q4_0-gguf", "Gemma 4 E2B", "Google · quantization-aware Q4_0"),
    CatalogModel("google/gemma-4-E4B-it-qat-q4_0-gguf", "Gemma 4 E4B", "Google · quantization-aware Q4_0"),
    CatalogModel("ibm-granite/granite-4.0-micro-GGUF", "Granite 4.0 Micro", "IBM · 3B, business tasks"),
    CatalogModel("unsloth/Ministral-3-3B-Instruct-2512-GGUF", "Ministral 3 3B", "Mistral · instruct"),
    CatalogModel("bartowski/microsoft_Phi-4-mini-instruct-GGUF", "Phi-4 mini", "Microsoft · 3.8B, reasoning and code"),
)

fun displayName(repo: String) = catalog.firstOrNull { it.repo == repo }?.name
    ?: repo.substringAfter('/').replace(Regex("(?i)[-_]gguf$"), "")
