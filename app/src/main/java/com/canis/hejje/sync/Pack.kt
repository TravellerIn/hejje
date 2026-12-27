package com.canis.hejje.sync

import com.canis.hejje.domain.HejjeJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** The first line of a log file. [prev]: SHA-256 of the one before it, so a missing or swapped one is noticed. */
@Serializable
class LogHead(val format: Int, val device: String, val seq: Int, val prev: String, val at: Long, val data: Int, val changes: Int)

/** A data file, as its log file lists it. */
@Serializable
class DataFile(val path: String, val sha256: String, val size: Long, val ids: List<String>)

@Serializable
private class Line(val k: String, val i: String, val f: String, val v: String, val c: String, val p: String? = null)

/** The one file of a device that is replaced. [log]: how many log files there are, [last]: the SHA-256 of the last. */
@Serializable
class Manifest(
    val format: Int, val device: String, val name: String = "", val log: Int, val last: String, val at: Long = 0, val app: String = "",
    val records: Map<String, Int> = emptyMap(), val dataFiles: Int = 0, val bytes: Long = 0,
) {
    fun encode(): ByteArray = HejjeJson.encodeToString(serializer(), this).toByteArray()

    companion object {
        /** Raise only when an older Hejje could do harm: it then stops syncing. A new field or kind is no reason. */
        const val FORMAT = 2
        const val NAME = "manifest.json"
        fun decode(bytes: ByteArray): Manifest? = runCatching { HejjeJson.decodeFromString(serializer(), String(bytes)) }.getOrNull()
        /** Only the format: also of a manifest this version could not read otherwise. */
        fun format(bytes: ByteArray): Int? = Regex("\"format\"\\s*:\\s*(\\d{1,9})").find(String(bytes))?.groupValues?.get(1)?.toInt()
    }
}

/** A file ready to go: [path] in the repository, [file] its name in the folder of files on their way. */
@Serializable
class PackedFile(val path: String, val file: String, val sha256: String, val git: String, val size: Long)

/** Writing and reading the files in the repository. A line at a time, so memory does not grow with the drives. */
object Pack {
    const val ROOT = "hejje-v2"
    const val DEVICES = "devices"
    /** A data file is closed at this size; GitHub refuses 100 MB, and a phone holds one in memory to send it. */
    const val CAP = 4L * 1024 * 1024

    fun folder(device: String) = "$ROOT/$DEVICES/$device"
    fun manifestPath(device: String) = "${folder(device)}/${Manifest.NAME}"
    /** A hundred files a folder: only the newest ones have to be listed. */
    fun shelf(seq: Int) = "%04d".format(java.util.Locale.ROOT, seq / 100)
    fun logPath(device: String, seq: Int, sha: String) = "${folder(device)}/log/${shelf(seq)}/${"%06d".format(java.util.Locale.ROOT, seq)}-${sha.take(12)}.gz"
    fun dataPath(device: String, seq: Int, n: Int, sha: String) = "${folder(device)}/data/${shelf(seq)}/${"%06d".format(java.util.Locale.ROOT, seq)}-$n-${sha.take(12)}.gz"
    fun seqOf(name: String): Int? = name.substringBefore('-').toIntOrNull()

    private val filesList = ListSerializer(PackedFile.serializer())
    fun files(json: String): List<PackedFile> = HejjeJson.decodeFromString(filesList, json)
    fun text(files: List<PackedFile>): String = HejjeJson.encodeToString(filesList, files)

    fun zip(text: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
    fun unzip(bytes: ByteArray): String = GZIPInputStream(bytes.inputStream()).use { String(it.readBytes()) }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun sha256(file: File): String = digest(file, MessageDigest.getInstance("SHA-256"))
    /** The name git gives a file. */
    fun git(file: File): String = digest(file, MessageDigest.getInstance("SHA-1").apply { update("blob ${file.length()}\u0000".toByteArray()) })
    fun git(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-1").run { update("blob ${bytes.size}\u0000".toByteArray()); digest(bytes) })

    private fun digest(file: File, md: MessageDigest): String {
        file.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return hex(md.digest())
    }

    /** A gzipped file of lines that is really on the disk once closed. */
    class Writer(val file: File) : AutoCloseable {
        private class Counting(out: OutputStream) : FilterOutputStream(out) {
            var n = 0L
            override fun write(b: Int) { out.write(b); n++ }
            override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); n += len }
        }
        private val disk = FileOutputStream(file)
        private val counting = Counting(disk)
        private val zip = GZIPOutputStream(counting, 32 * 1024)
        val size: Long get() = counting.n
        fun line(text: String) { zip.write(text.toByteArray()); zip.write('\n'.code) }
        override fun close() { zip.finish(); zip.flush(); disk.fd.sync(); disk.close() }
    }

    fun lines(file: File, take: (String) -> Unit) = GZIPInputStream(file.inputStream().buffered(), 32 * 1024).bufferedReader().useLines { it.forEach(take) }

    /** Hands over the drives and raw pieces in a data file: id and JSON. */
    fun blobs(file: File, take: (String, String) -> Unit) = lines(file) { l -> val at = l.indexOf('\t'); if (at > 0) take(l.substring(0, at), l.substring(at + 1)) }

    fun writeLog(file: File, head: LogHead, data: List<DataFile>, changes: Iterable<Change>) = Writer(file).use { w ->
        w.line(HejjeJson.encodeToString(LogHead.serializer(), head))
        data.forEach { w.line(HejjeJson.encodeToString(DataFile.serializer(), it)) }
        changes.forEach { w.line(HejjeJson.encodeToString(Line.serializer(), Line(it.kind, it.id, it.field, it.value, it.clock, it.prev))) }
    }

    /** The first line, then every data file and change. Throws when the file is not whole. */
    fun readLog(file: File, head: (LogHead) -> Unit, data: (DataFile) -> Unit, change: (Change) -> Unit) {
        var h: LogHead? = null
        var n = 0
        lines(file) { l ->
            val at = h
            when {
                at == null -> h = HejjeJson.decodeFromString(LogHead.serializer(), l).also(head)
                n++ < at.data -> data(HejjeJson.decodeFromString(DataFile.serializer(), l))
                else -> HejjeJson.decodeFromString(Line.serializer(), l).let { change(Change(it.k, it.i, it.f, it.v, it.c, it.p)) }
            }
        }
        val at = h ?: throw IOException("An empty log file")
        if (n != at.data + at.changes) throw IOException("A log file is cut short")
    }
}
