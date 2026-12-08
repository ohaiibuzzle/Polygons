package dev.ohaiibuzzle.polygons

import org.json.JSONArray
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Port of GenieX's `extract_quant` (sdk/model-manager/src/manifest/infer.rs) so we request tags its pull accepts. */
fun extractQuant(name: String): String? {
    val b = name.uppercase()
    val composite = mutableListOf<String>()
    var i = 0
    fun tokenStart(i: Int) = i == 0 || b[i - 1] in "-_./\\"
    fun shortSuffix(start: Int): Int {
        var i = start
        while (i + 1 < b.length && b[i] == '_') {
            var e = i + 1
            while (e < b.length && (b[e].isUpperCase() || b[e].isDigit())) e++
            val len = e - (i + 1)
            if (len == 0 || len > 3) break
            i = e
        }
        return i
    }
    while (i < b.length) {
        if (!tokenStart(i)) { i++; continue }
        val prefix = listOf("MXFP", "BF", "FP", "F", "I").firstOrNull { p ->
            b.startsWith(p, i) && i + p.length < b.length && b[i + p.length].isDigit()
        }
        if (prefix != null) {
            var e = i + prefix.length
            while (e < b.length && b[e].isDigit()) e++
            e = shortSuffix(e)
            composite += b.substring(i, e)
            i = e
            continue
        }
        var j = i
        if ((b[j] == 'I' || b[j] == 'T') && j + 1 < b.length && b[j + 1] == 'Q') j++
        if (!(j < b.length && b[j] == 'Q' && j + 1 < b.length && b[j + 1].isDigit())) { i++; continue }
        val start = i
        i = j + 2
        while (i < b.length && b[i].isDigit()) i++
        i = shortSuffix(i)
        composite += b.substring(start, i)
    }
    if (composite.isEmpty()) return null
    return listOf("Q4_0", "Q4_K_M", "Q8_0").firstOrNull { it in composite } ?: composite.first()
}

private fun isMmproj(lname: String) = "mmproj" in lname

fun isWeightGguf(name: String): Boolean {
    val l = name.lowercase()
    return l.endsWith(".gguf") && !isMmproj(l) && "mtp" !in l
}

/** What we need from a GGUF header to size the KV cache. */
data class GgufInfo(val arch: String, val layers: Int, val kvBytesPerToken: Long, val maxContext: Int)

/**
 * Reads GGUF metadata from the start of a file or HTTP stream and stops after the
 * `<arch>.*` block, which writers emit before the multi-MB tokenizer arrays.
 */
fun readGgufInfo(input: InputStream): GgufInfo? {
    val s = DataInputStream(input.buffered())
    fun u32() = Integer.reverseBytes(s.readInt()).toLong() and 0xffffffffL
    fun u64() = java.lang.Long.reverseBytes(s.readLong())
    fun str(): String = ByteArray(u64().toInt()).also { s.readFully(it) }.toString(Charsets.UTF_8)
    fun skipN(n: Long) { var left = n; while (left > 0) { val k = s.skip(left); if (k <= 0) { s.readByte(); left-- } else left -= k } }
    val sizes = mapOf(0 to 1, 1 to 1, 2 to 2, 3 to 2, 4 to 4, 5 to 4, 6 to 4, 7 to 1, 10 to 8, 11 to 8, 12 to 8)
    fun scalar(t: Int): Long? = when (t) {
        0, 1, 7 -> s.readUnsignedByte().toLong()
        2, 3 -> (java.lang.Short.reverseBytes(s.readShort()).toInt() and 0xffff).toLong()
        4, 5 -> u32()
        10, 11 -> u64()
        6 -> { s.readInt(); null }
        12 -> { s.readLong(); null }
        else -> error("bad scalar type $t")
    }

    return try {
        if (s.readInt() != 0x47475546) return null // "GGUF"
        u32() // version
        u64() // tensor count
        val kvCount = u64()
        var arch = ""
        val ints = HashMap<String, Long>()
        val arrays = HashMap<String, List<Long>>()
        var inArch = false
        for (k in 0 until kvCount) {
            val key = str()
            // Writers emit all "<arch>.*" keys together; the first key after that block means we have the shape.
            if (arch.isNotEmpty() && key.startsWith("$arch.")) inArch = true else if (inArch) break
            when (val t = u32().toInt()) {
                8 -> { val v = str(); if (key == "general.architecture") arch = v }
                9 -> {
                    val et = u32().toInt()
                    val n = u64()
                    if (key.endsWith(".attention.head_count_kv") || key.endsWith(".attention.head_count")) {
                        arrays[key] = List(n.toInt()) { scalar(et) ?: 0 }
                    } else if (et == 8) {
                        for (x in 0 until n) skipN(u64())
                    } else {
                        skipN(n * (sizes[et] ?: error("bad array type $et")))
                    }
                }
                else -> scalar(t)?.let { ints[key] = it }
            }
        }
        if (arch.isEmpty()) return null
        val p = "$arch."
        val layers = ints["${p}block_count"]?.toInt() ?: return null
        val heads = ints["${p}attention.head_count"] ?: arrays["${p}attention.head_count"]?.maxOrNull() ?: 0
        val keyLen = ints["${p}attention.key_length"] ?: ints["${p}embedding_length"]?.let { if (heads > 0) it / heads else null } ?: return null
        val valLen = ints["${p}attention.value_length"] ?: keyLen
        // Hybrid models (LFM, Granite-H) list per-layer KV heads, 0 for conv/SSM layers.
        val kvHeads = arrays["${p}attention.head_count_kv"] ?: List(layers) { ints["${p}attention.head_count_kv"] ?: heads }
        val kvPerToken = kvHeads.sumOf { it * (keyLen + valLen) * 2 } // f16 K and V
        GgufInfo(arch, layers, kvPerToken, ints["${p}context_length"]?.toInt() ?: 4096)
    } catch (_: EOFException) {
        null
    }
}

data class GgufFile(val quant: String, val bytes: Long, val firstFile: String)

private const val HF = "https://huggingface.co"

private fun get(url: String, range: String? = null): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        range?.let { setRequestProperty("Range", it) }
        if (responseCode !in 200..299) error("HTTP $responseCode for $url")
    }

/** GGUF weight files in a repo grouped by GenieX quant tag, shards summed. */
fun hfListQuants(repo: String): List<GgufFile> {
    val arr = JSONArray(get("$HF/api/models/$repo/tree/main?recursive=true").inputStream.bufferedReader().readText())
    return List(arr.length()) { arr.getJSONObject(it) }
        .filter { it.optString("type") == "file" && isWeightGguf(it.getString("path")) }
        .mapNotNull { o -> extractQuant(o.getString("path").substringAfterLast('/'))?.let { it to o } }
        .groupBy({ it.first }, { it.second })
        .map { (q, files) ->
            GgufFile(q, files.sumOf { it.optLong("size") }, files.minOf { it.getString("path") })
        }
}

fun hfReadInfo(repo: String, path: String): GgufInfo? =
    get("$HF/$repo/resolve/main/$path", range = "bytes=0-16777215").let { c ->
        try { c.inputStream.use(::readGgufInfo) } finally { c.disconnect() }
    }

data class HfModel(val repo: String, val downloads: Long)

fun hfSearch(query: String): List<HfModel> {
    val q = URLEncoder.encode(query, "UTF-8")
    val arr = JSONArray(get("$HF/api/models?filter=gguf&search=$q&sort=downloads&direction=-1&limit=30&full=false").inputStream.bufferedReader().readText())
    return List(arr.length()) { arr.getJSONObject(it) }
        .filter { it.opt("gated").let { g -> g == null || g == false } }
        .map { HfModel(it.getString("id"), it.optLong("downloads")) }
}
