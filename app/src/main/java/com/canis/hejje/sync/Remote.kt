package com.canis.hejje.sync

import com.canis.hejje.data.GithubApi
import com.canis.hejje.data.GithubError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

/** Why nothing goes on. Nothing was changed, here or there. */
class SyncStop(val why: Why) : IOException(why.name) {
    enum class Why {
        /** Anyone can read the repository. */ PUBLIC,
        /** Another device writes a newer format. */ NEWER,
        /** GitHub did not send a whole list. */ LIST,
        /** Too little room on this device. */ NO_SPACE,
        /** A drive is being recorded: later. */ PAUSED,
        /** What was sent is not there. */ NOT_THERE,
    }
}

/** The branch moved: another device was faster. */
class Moved : IOException("The branch moved")

/** The repository at one commit. */
class Head(val commit: String, val tree: String)

class Entry(val sha: String, val folder: Boolean)

/** Where the devices meet. Everything here talks to the network. */
interface Remote {
    /** Refuses a repository that is not private: asked before every session. */
    fun open(): Head
    /** One folder: name to entry. */
    fun folder(sha: String): Map<String, Entry>
    fun read(git: String): ByteArray
    /** Nobody sees a file before [commit]. The same file sent twice is one. */
    fun send(bytes: ByteArray): String
    /** All of [files] (path to git name) at once on top of [head], or, when the branch has [Moved], nothing. */
    fun commit(head: Head, files: Map<String, String>, message: String): Head
    /** Everything in one stream; false when that is not possible. [take] gets the files [want] asks for. */
    fun archive(head: Head, want: (String) -> Boolean, take: (String, InputStream) -> Unit): Boolean
}

/** Finds paths, asking for each folder once. */
class Tree(private val remote: Remote, val head: Head) {
    private val read = HashMap<String, Map<String, Entry>>()
    private fun list(sha: String) = read.getOrPut(sha) { remote.folder(sha) }

    fun folder(path: String): Map<String, Entry> {
        var at = head.tree
        for (name in path.split('/').filter { it.isNotEmpty() }) at = list(at)[name]?.takeIf { it.folder }?.sha ?: return emptyMap()
        return list(at)
    }

    fun file(path: String): String? = folder(path.substringBeforeLast('/', ""))[path.substringAfterLast('/')]?.takeIf { !it.folder }?.sha
}

/** GitHub's REST API. [renamed]: the repository has another name now. */
class GithubRemote(private val api: GithubApi, repo: String, private val renamed: (String) -> Unit = {}) : Remote {
    private var repo = repo
    private var branch = "main"

    private fun JsonObject.sha() = this["sha"]!!.jsonPrimitive.content

    override fun open(): Head {
        val r = api.call("GET", "/repos/$repo")!!.jsonObject
        if (r["private"]?.jsonPrimitive?.booleanOrNull != true) throw SyncStop(SyncStop.Why.PUBLIC)
        r["full_name"]?.jsonPrimitive?.contentOrNull?.takeIf { !it.equals(repo, ignoreCase = true) }?.let { repo = it; renamed(it) }
        branch = r["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main"
        val commit = try {
            api.call("GET", "/repos/$repo/git/ref/heads/$branch")!!.jsonObject["object"]!!.jsonObject.sha()
        } catch (e: GithubError) {
            if (e.code != 404 && e.code != 409) throw e
            // New and empty: a first file, so that there is a branch.
            api.call("PUT", "/repos/$repo/contents/README.md", buildJsonObject {
                put("message", "Hejje backup"); put("content", Base64.getEncoder().encodeToString(README.toByteArray())); put("branch", branch)
            })!!.jsonObject["commit"]!!.jsonObject.sha()
        }
        return Head(commit, treeOf(commit))
    }

    private fun treeOf(commit: String) = api.call("GET", "/repos/$repo/git/commits/$commit")!!.jsonObject["tree"]!!.jsonObject.sha()

    override fun folder(sha: String): Map<String, Entry> {
        val o = api.call("GET", "/repos/$repo/git/trees/$sha")!!.jsonObject
        // Never taken for a list of what is missing.
        if (o["truncated"]?.jsonPrimitive?.booleanOrNull == true) throw SyncStop(SyncStop.Why.LIST)
        return o["tree"]!!.jsonArray.map { it.jsonObject }.associate { it["path"]!!.jsonPrimitive.content to Entry(it.sha(), it["type"]!!.jsonPrimitive.content == "tree") }
    }

    override fun read(git: String): ByteArray {
        val bytes = Base64.getMimeDecoder().decode(api.call("GET", "/repos/$repo/git/blobs/$git")!!.jsonObject["content"]!!.jsonPrimitive.content)
        if (Pack.git(bytes) != git) throw IOException("The file did not arrive whole")
        return bytes
    }

    override fun send(bytes: ByteArray): String {
        val sha = api.call("POST", "/repos/$repo/git/blobs", buildJsonObject { put("content", Base64.getEncoder().encodeToString(bytes)); put("encoding", "base64") })!!.jsonObject.sha()
        if (sha != Pack.git(bytes)) throw IOException("The file did not arrive whole")
        return sha
    }

    override fun commit(head: Head, files: Map<String, String>, message: String): Head {
        val tree = api.call("POST", "/repos/$repo/git/trees", buildJsonObject {
            put("base_tree", head.tree)
            put("tree", JsonArray(files.map { (path, sha) -> buildJsonObject { put("path", path); put("mode", "100644"); put("type", "blob"); put("sha", sha) } }))
        })!!.jsonObject.sha()
        val commit = api.call("POST", "/repos/$repo/git/commits", buildJsonObject {
            put("message", message); put("tree", tree); put("parents", buildJsonArray { add(JsonPrimitive(head.commit)) })
        })!!.jsonObject.sha()
        try {
            // Never forced: GitHub refuses when another device was faster.
            api.call("PATCH", "/repos/$repo/git/refs/heads/$branch", buildJsonObject { put("sha", commit); put("force", false) })
        } catch (e: GithubError) {
            if (e.code == 409 || e.code == 422) throw Moved() else throw e
        }
        return Head(commit, tree)
    }

    override fun archive(head: Head, want: (String) -> Boolean, take: (String, InputStream) -> Unit): Boolean = try {
        api.stream("/repos/$repo/tarball/${head.commit}") { s -> Tar.read(GZIPInputStream(s, 64 * 1024)) { path, body -> path.substringAfter('/').let { if (want(it)) take(it, body) } } }
        true
    } catch (e: GithubError) {
        if (e.code == 401 || e.rateLimited) throw e
        false
    }

    private companion object {
        val README = """
            # Hejje backup

            Drives backed up by Hejje Guruthu. Each device writes in its own folder under `hejje-v2/devices/`; files in
            `hejje/` are from earlier versions. To bring drives back, use Settings → Backup → GitHub backup → Restore in the
            app, or connect Hejje for Linux.

            These files contain where and when you drove. Keep this repository private.
        """.trimIndent() + "\n"
    }
}

/** Just enough of tar for the archive GitHub makes. */
object Tar {
    fun read(input: InputStream, take: (String, InputStream) -> Unit) {
        val head = ByteArray(512)
        var long: String? = null
        while (fill(input, head)) {
            if (head.all { it.toInt() == 0 }) break
            fun text(at: Int, n: Int) = String(head, at, n).substringBefore('\u0000')
            val size = text(124, 12).trim().toLong(8)
            val body = Limited(input, size)
            when (head[156].toInt().toChar()) {
                // A longer name than fits, for the next file.
                'x' -> long = Regex("\\d+ path=([^\\n]*)\\n").find(String(body.readBytes()))?.groupValues?.get(1)
                'L' -> long = String(body.readBytes()).substringBefore('\u0000')
                '0', '\u0000' -> {
                    val folder = if (text(257, 5) == "ustar") text(345, 155) else ""
                    take(long ?: if (folder.isEmpty()) text(0, 100) else "$folder/${text(0, 100)}", body)
                    long = null
                }
                'g' -> {}
                else -> long = null
            }
            body.rest()
            var pad = (512 - size % 512) % 512
            while (pad > 0) { val n = input.skip(pad); if (n > 0) pad -= n else if (input.read() < 0) throw IOException("The archive is cut short") else pad-- }
        }
    }

    private fun fill(input: InputStream, into: ByteArray): Boolean {
        var at = 0
        while (at < into.size) { val n = input.read(into, at, into.size - at); if (n < 0) { if (at == 0) return false; throw IOException("The archive is cut short") }; at += n }
        return true
    }

    private class Limited(private val from: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else from.read().also { if (it < 0) throw IOException("The archive is cut short"); left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            if (len == 0) return 0
            val n = from.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw IOException("The archive is cut short")
            left -= n
            return n
        }
        fun rest() { val b = ByteArray(8192); while (read(b, 0, b.size) >= 0) Unit }
    }
}

/** Copies to [to] whole, or not at all. */
internal fun File.fillFrom(bytes: InputStream) {
    val tmp = File("$path.part")
    tmp.outputStream().use { bytes.copyTo(it, 64 * 1024) }
    if (!tmp.renameTo(this)) throw IOException("Cannot write ${name}")
}
