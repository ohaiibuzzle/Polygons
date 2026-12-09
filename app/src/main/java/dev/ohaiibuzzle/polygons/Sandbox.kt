package dev.ohaiibuzzle.polygons

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * An Alpine userland under PRoot for run_command. One rootfs is shared by every agent (packages installed once),
 * each agent gets its own workspace mounted at /root. Not a security boundary: the user confirms every command.
 */
class Sandbox(private val ctx: Context) {
    private val base = File(ctx.filesDir, "sandbox")
    private val rootfs = File(base, "rootfs")
    private val lib = ctx.applicationInfo.nativeLibraryDir

    fun workspace(agent: String) = File(workspaceRoot(ctx), agent)

    /** Throws away the shared rootfs and everything installed in it; workspaces stay. The next command unpacks a fresh one. */
    @Synchronized
    fun reset() {
        File(base, ".installed").delete()
        rootfs.deleteRecursively()
    }

    @Synchronized
    private fun install() {
        val done = File(base, ".installed")
        if (done.exists()) return
        rootfs.deleteRecursively()
        rootfs.mkdirs()
        val tgz = File(ctx.cacheDir, "alpine.tgz")
        ctx.assets.open("alpine.tgz").use { i -> tgz.outputStream().use { i.copyTo(it) } }
        // Toybox tar keeps the rootfs symlinks and modes, which java.util.zip can't unpack.
        val p = ProcessBuilder("/system/bin/tar", "xzf", tgz.path, "-C", rootfs.path).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        tgz.delete()
        check(p.waitFor() == 0) { "Unpacking the sandbox failed: $log" }
        File(rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        done.createNewFile()
    }

    fun run(agent: String, cmd: String, timeoutSec: Long = 120): String {
        install()
        val home = workspace(agent).apply { mkdirs() }
        val tmp = File(ctx.cacheDir, "proot").apply { mkdirs() }
        val pb = ProcessBuilder(
            "$lib/libproot.so", "--kill-on-exit", "--link2symlink", "-0", "-r", rootfs.path,
            "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "${home.path}:/root", "-w", "/root",
            "/bin/sh", "-lc", cmd,
        ).redirectErrorStream(true)
        pb.environment().apply {
            clear()
            put("PROOT_LOADER", "$lib/libproot-loader.so")
            put("PROOT_TMP_DIR", tmp.path)
            put("HOME", "/root")
            put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            put("TERM", "dumb")
            put("LANG", "C.UTF-8")
        }
        val p = pb.start()
        p.outputStream.close()
        val head = ByteArrayOutputStream()
        val tail = ArrayDeque<ByteArray>()
        var tailBytes = 0
        var dropped = 0L
        // Drain on a thread so a chatty command can't fill the pipe and hang; keep only the head and a rolling tail.
        val reader = thread {
            val buf = ByteArray(8192)
            p.inputStream.use { s ->
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    if (head.size() < KEEP) { head.write(buf, 0, n); continue }
                    synchronized(tail) {
                        tail.addLast(buf.copyOf(n)); tailBytes += n
                        while (tailBytes - tail.first().size >= KEEP) tailBytes -= tail.removeFirst().size.also { dropped += it }
                    }
                }
            }
        }
        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) p.destroyForcibly().waitFor()
        reader.join(2000)
        val status = if (finished) "exit code ${p.exitValue()}" else "killed after ${timeoutSec}s"
        // The reader may outlive join() if a stray child still holds the pipe, hence the lock.
        val text = synchronized(tail) { head.toString(Charsets.UTF_8) + (if (dropped > 0) "\n…\n" else "") + tail.joinToString("") { String(it, Charsets.UTF_8) } }
        return headTail(text.trimEnd()) + "\n[$status]"
    }

    private companion object {
        const val KEEP = 8 * 1024
    }
}

/** Holds one workspace folder per agent, shared with [WorkspaceProvider]. */
fun workspaceRoot(ctx: Context) = File(ctx.filesDir, "sandbox/workspace")

/** Fits command output in a tool result; errors usually sit at the end, so the tail gets most of the room. */
fun headTail(s: String, head: Int = 800, tail: Int = 2000) =
    if (s.length <= head + tail) s else s.take(head) + "\n…(${s.length - head - tail} chars cut)…\n" + s.takeLast(tail)
