package com.canis.hejje.data

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import org.junit.After

/** Just enough of GitHub's REST API: a repository, its default branch, blobs, trees and commits. */
internal class FakeGithub(var private: Boolean = true, /** Where its files are kept when there are too many for the memory. */ private val disk: java.io.File? = null, private val name: String = "me/backup") : Interceptor {
    /** Answers new files the way GitHub does when its rate limit is reached. */
    var limited = false
    /** Cuts every file list short that is asked for whole. */
    var longList = false
    var expired = false
    /** The connection drops at this many further calls. */
    var dropAfter = -1
    /** Runs once, just before the branch moves: another device that is faster. */
    var beforeMove: (() -> Unit)? = null
    val parents = HashMap<String, String?>()
    /** What was asked, as "GET /git/...". */
    val asked = ArrayList<String>()
    val blobs: MutableMap<String, ByteArray> = disk?.let(::OnDisk) ?: HashMap()
    val trees = HashMap<String, Map<String, String>>()
    val commits = HashMap<String, Pair<String, String>>()   // sha → (tree, message)
    var head: String? = null
    var calls = 0
    /** Hands out everything as one archive, as GitHub does; otherwise file by file. */
    var archives = false
    private var n = 0

    /** A new, empty repository. */
    fun clear() { blobs.clear(); trees.clear(); commits.clear(); parents.clear(); asked.clear(); head = null; dropAfter = -1 }

    private fun id() = "%040x".format(++n)

    override fun intercept(chain: Interceptor.Chain): Response {
        calls++
        if (dropAfter == 0) throw java.io.IOException("no connection") else if (dropAfter > 0) dropAfter--
        val req = chain.request()
        val path = req.url.encodedPath.removePrefix("/repos/$name")
        val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }?.let { Json.parseToJsonElement(it).jsonObject }
        fun ok(json: Any, code: Int = 200) = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(json.toString().toResponseBody("application/json".toMediaType())).build()
        fun error(code: Int) = ok(buildJsonObject { put("message", "nope") }, code)
        asked += "${req.method} $path"
        if (expired) return error(401)
        return when {
            req.method == "GET" && path == "" -> ok(buildJsonObject {
                put("private", private); put("default_branch", "main"); put("permissions", buildJsonObject { put("push", true) })
            })
            req.method == "GET" && path == "/git/ref/heads/main" -> head?.let { h -> ok(buildJsonObject { put("object", buildJsonObject { put("sha", h) }) }) } ?: error(409)
            req.method == "PUT" && path == "/contents/README.md" -> {
                val content = Base64.decode(body!!["content"]!!.jsonPrimitive.content, Base64.DEFAULT)
                val sha = GithubBackup.blobSha(content).also { blobs[it] = content }
                val tree = id().also { trees[it] = mapOf("README.md" to sha) }
                head = id().also { commits[it] = tree to "init" }
                ok(buildJsonObject { put("commit", buildJsonObject { put("sha", head) }) }, 201)
            }
            req.method == "GET" && path.startsWith("/git/commits/") -> ok(buildJsonObject {
                put("tree", buildJsonObject { put("sha", commits.getValue(path.removePrefix("/git/commits/")).first) })
            })
            req.method == "GET" && path.startsWith("/tarball/") && archives -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(archive(commits.getValue(path.removePrefix("/tarball/")).first)).build()
            req.method == "GET" && path == "/commits" -> ok(JsonArray(generateSequence(head) { parents[it] }.take(3).toList().map { c ->
                buildJsonObject { put("commit", buildJsonObject { put("message", commits.getValue(c).second); put("committer", buildJsonObject { put("date", "2026-12-23T10:42:00Z") }) }) }
            }))
            req.method == "GET" && path.startsWith("/git/trees/") && longList -> folder(path.removePrefix("/git/trees/"), req.url.queryParameter("recursive") != null).let(::ok)
            req.method == "GET" && path.startsWith("/git/trees/") -> ok(buildJsonObject {
                put("tree", JsonArray(trees.getValue(path.removePrefix("/git/trees/")).map { (p, s) -> buildJsonObject { put("path", p); put("type", "blob"); put("sha", s) } }))
            })
            req.method == "POST" && path == "/git/blobs" && limited -> Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(403).message("")
                .header("x-ratelimit-remaining", "0")
                .body(buildJsonObject { put("message", "API rate limit exceeded") }.toString().toResponseBody("application/json".toMediaType())).build()
            req.method == "POST" && path == "/git/blobs" -> {
                val bytes = Base64.decode(body!!["content"]!!.jsonPrimitive.content, Base64.DEFAULT)
                ok(buildJsonObject { put("sha", GithubBackup.blobSha(bytes).also { blobs[it] = bytes }) }, 201)
            }
            req.method == "GET" && path.startsWith("/git/blobs/") -> ok(buildJsonObject {
                put("content", Base64.encodeToString(blobs.getValue(path.removePrefix("/git/blobs/")), Base64.DEFAULT)); put("encoding", "base64")
            })
            req.method == "POST" && path == "/git/trees" -> {
                val files = trees.getValue(body!!["base_tree"]!!.jsonPrimitive.content).toMutableMap()
                for (item in body["tree"]!!.jsonArray.map { it.jsonObject }) {
                    val p = item["path"]!!.jsonPrimitive.content
                    if (item["sha"] is JsonNull) files.remove(p) else files[p] = item["sha"]!!.jsonPrimitive.content.also { check(it in blobs) }
                }
                ok(buildJsonObject { put("sha", id().also { trees[it] = files }) }, 201)
            }
            req.method == "POST" && path == "/git/commits" -> {
                ok(buildJsonObject { put("sha", id().also { parents[it] = body!!["parents"]!!.jsonArray.single().jsonPrimitive.content; commits[it] = body["tree"]!!.jsonPrimitive.content to body["message"]!!.jsonPrimitive.content }) }, 201)
            }
            req.method == "PATCH" && path == "/git/refs/heads/main" -> {
                beforeMove?.let { beforeMove = null; it() }
                check(body!!["force"]?.jsonPrimitive?.content != "true") { "never forced" }
                if (head !in generateSequence(body["sha"]!!.jsonPrimitive.content) { parents[it] }) return error(422)
                head = body["sha"]!!.jsonPrimitive.content
                ok(buildJsonObject { put("ref", "refs/heads/main") })
            }
            else -> error(404)
        }
    }

    private fun archive(tree: String): okhttp3.ResponseBody {
        val type = "application/x-gzip".toMediaType()
        if (disk == null) return java.io.ByteArrayOutputStream().also { tar(tree, it) }.toByteArray().toResponseBody(type)
        val file = java.io.File(disk, "archive").also { f -> f.outputStream().buffered().use { tar(tree, it) } }
        return file.source().buffer().asResponseBody(type, file.length())
    }

    private fun tar(tree: String, out: java.io.OutputStream) {
        java.util.zip.GZIPOutputStream(out).use { z ->
            fun entry(name: String, type: Char, bytes: ByteArray) {
                val h = ByteArray(512)
                fun put(at: Int, text: String) = text.toByteArray().copyInto(h, at)
                val cut = if (name.length > 100) name.lastIndexOf('/', 154) else -1
                put(0, name.substring(cut + 1)); if (cut > 0) put(345, name.substring(0, cut))
                put(100, "0000644\u0000"); put(124, "%011o\u0000".format(bytes.size)); put(156, type.toString()); put(257, "ustar\u000000")
                put(148, "        "); put(148, "%06o\u0000 ".format(h.sumOf { it.toInt() and 255 }))
                z.write(h); z.write(bytes); z.write(ByteArray((512 - bytes.size % 512) % 512))
            }
            entry("pax_global_header", 'g', "52 comment=0123456789012345678901234567890123456789\n".toByteArray())
            trees.getValue(tree).forEach { (p, sha) -> entry("me-backup-0123/$p", '0', blobs.getValue(sha)) }
            z.write(ByteArray(1024))
        }
    }

    /** One folder of a tree ("sha" or "sha:folder"); the whole list comes back cut short. */
    private fun folder(name: String, whole: Boolean): JsonElement {
        val (sha, at) = (name.split(':', limit = 2) + "").let { it[0] to it[1] }
        val files = trees.getValue(sha).filterKeys { it.startsWith(at) }.mapKeys { it.key.removePrefix(at) }
        return buildJsonObject {
            put("truncated", whole)
            put("tree", if (whole) JsonArray(emptyList()) else JsonArray(files.entries.groupBy { it.key.substringBefore('/') }.map { (n, list) ->
                val dir = list.first().key.contains('/')
                buildJsonObject { put("path", n); put("type", if (dir) "tree" else "blob"); put("sha", if (dir) "$sha:$at$n/" else list.first().value) }
            }))
        }
    }

    /** Every version of a file there ever was, newest first. */
    fun history(path: String): List<ByteArray> = generateSequence(head) { parents[it] }.mapNotNull { trees.getValue(commits.getValue(it).first)[path] }.toList().distinct().map(blobs::getValue)

    fun messages(): List<String> = generateSequence(head) { parents[it] }.map { commits.getValue(it).second.lineSequence().first() }.toList()

    fun files(): Map<String, String> = trees.getValue(commits.getValue(head!!).first)

    /** Another phone's commit: files added or replaced, or removed (null). */
    fun change(changes: Map<String, ByteArray?>) {
        val files = files().toMutableMap()
        for ((p, bytes) in changes) {
            if (bytes == null) files.remove(p) else files[p] = GithubBackup.blobSha(bytes).also { blobs[it] = bytes }
        }
        val tree = id().also { trees[it] = files }
        head = id().also { parents[it] = head; commits[it] = tree to "other phone" }
    }

    fun bytes(path: String): ByteArray = blobs.getValue(files().getValue(path))
}

private class OnDisk(private val dir: java.io.File) : AbstractMutableMap<String, ByteArray>() {
    init { dir.mkdirs() }
    private val names = HashSet<String>()
    override val size get() = names.size
    override fun containsKey(key: String) = key in names
    override fun get(key: String) = if (key in names) java.io.File(dir, key).readBytes() else null
    override fun put(key: String, value: ByteArray): ByteArray? { java.io.File(dir, key).writeBytes(value); names += key; return null }
    override fun clear() { names.forEach { java.io.File(dir, it).delete() }; names.clear() }
    override val entries get() = throw UnsupportedOperationException()
}

internal object PlainVault : TokenVault {
    override fun seal(plain: String) = "x$plain"
    override fun open(sealed: String) = sealed.removePrefix("x")
}
