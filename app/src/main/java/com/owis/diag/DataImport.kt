package com.owis.diag

import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Brings vehicle data packs and owis.keys into the app's data folder from anything the user has: a folder, single
 * files, a .zip (also nested, also with a folder inside), a .gz, or a download link (Google Drive, Dropbox, GitHub
 * and OneDrive share links are turned into direct downloads).
 *
 * Files are recognised by their content, not their name, so "download (3).zip" or "G1 (1).json" work:
 *  - a pack is JSON that starts with {"v":..,"platform":"G1",..}; it is saved as G1.json. German working copies
 *    ("lang":"de", or a name ending in _de.json) are skipped, like before.
 *  - owis.keys starts with the bytes "PTKEY1\0".
 * Everything else (readme files, macOS "._" files, ...) is ignored.
 */
object DataImport {
    class Result {
        val packs = sortedSetOf<String>()
        var keys = false
        var skippedGerman = 0
        val count get() = packs.size + if (keys) 1 else 0
        fun message(): String = when {
            count == 0 && skippedGerman > 0 -> "Only German working copies (_de.json) found — import the English packs"
            count == 0 -> "No vehicle data (.json) or owis.keys found there"
            else -> "Imported " + listOfNotNull(
                if (packs.isNotEmpty()) "${packs.size} model line" + (if (packs.size == 1) "" else "s") + " (" + packs.joinToString(", ") + ")" else null,
                if (keys) "owis.keys" else null).joinToString(" and ")
        }
    }

    private val KEY_MAGIC = "PTKEY1\u0000".toByteArray(Charsets.ISO_8859_1)
    private const val MAX_DEPTH = 4

    /** Reads one stream (file, zip, gzip, download) and saves what it recognises into [dst]. */
    fun importStream(input: InputStream, name: String, dst: File, r: Result = Result(), depth: Int = 0): Result {
        val b = if (input.markSupported()) input else BufferedInputStream(input, 64 * 1024)
        val head = peek(b, 512)
        when {
            head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4 -> {
                if (depth >= MAX_DEPTH) return r
                val z = ZipInputStream(b)
                while (true) {
                    val e = z.nextEntry ?: break
                    if (!e.isDirectory && !e.name.substringAfterLast('/').startsWith("._") && !e.name.startsWith("__MACOSX/"))
                        importStream(NoClose(z), e.name, dst, r, depth + 1)
                    z.closeEntry()
                }
            }
            head.size >= 2 && (head[0].toInt() and 0xFF) == 0x1F && (head[1].toInt() and 0xFF) == 0x8B ->
                if (depth < MAX_DEPTH) importStream(GZIPInputStream(b), name.removeSuffix(".gz"), dst, r, depth + 1)
            startsWith(head, KEY_MAGIC) -> { save(b, dst, "owis.keys"); r.keys = true }
            looksLikeJson(head) -> {
                val text = String(head, Charsets.UTF_8)
                val platform = Regex("\"platform\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
                val lang = Regex("\"lang\"\\s*:\\s*\"([^\"]+)\"").find(text)?.groupValues?.get(1)
                val base = name.substringAfterLast('/').substringAfterLast('\\')
                if (lang == "de" || base.endsWith("_de.json")) { r.skippedGerman++; return r }
                val id = (platform ?: base.removeSuffix(".json").takeIf { base.endsWith(".json") })
                    ?.replace(Regex("[^A-Za-z0-9_-]"), "")?.takeIf { it.isNotEmpty() } ?: return r
                if (platform == null && !text.contains("\"mods\"") && !text.contains("\"jobs\"")) return r   // some other JSON
                save(b, dst, "$id.json"); r.packs += id
            }
        }
        return r
    }

    /** Downloads [link] into [tmp] and returns the file name the server gave (or the last URL segment). */
    fun download(link: String, tmp: File, progress: (Long, Long) -> Unit): String {
        var url = URL(directLink(link))
        if (url.protocol.equals("http", true)) throw IOException("Use an https:// link (Android blocks plain http downloads)")
        var hops = 0
        while (true) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false                  // followed by hand: HttpURLConnection won't switch http <-> https
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "OWIS")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("The server redirected without an address")
                c.disconnect()
                if (++hops > 8) throw IOException("Too many redirects")
                url = URL(url, loc); continue
            }
            if (code !in 200..299) { c.disconnect(); throw IOException("The server answered $code" + if (code == 404) " (not found — check the link)" else if (code == 401 || code == 403) " (no access — is the link shared publicly?)" else "") }
            val total = c.contentLengthLong
            if (total > 2_000_000_000L) throw IOException("That file is too big")
            val type = c.contentType ?: ""
            val name = c.getHeaderField("Content-Disposition")?.let { cd ->
                Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                    ?: Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.get(1)
            } ?: url.path.substringAfterLast('/').ifEmpty { "download" }
            c.inputStream.use { inp ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var done = 0L; var last = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (done - last > 256 * 1024) { progress(done, total); last = done }
                    }
                    progress(done, total)
                }
            }
            c.disconnect()
            if (type.startsWith("text/html") && !looksLikeJson(tmp.inputStream().use { peek(BufferedInputStream(it), 512) }))
                throw IOException("That link opened a web page, not a file. Use a direct download link (or share the file publicly).")
            return name
        }
    }

    /** Share links → direct downloads. Anything else is used as it is. */
    fun directLink(raw: String): String {
        var s = raw.trim()
        if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(s)) s = "https://$s"
        // Google Drive: /file/d/<id>/view, open?id=<id>, uc?id=<id>
        Regex("drive\\.google\\.com/(?:file/d/|open\\?id=|uc\\?(?:export=download&)?id=)([A-Za-z0-9_-]+)").find(s)?.let {
            return "https://drive.usercontent.google.com/download?id=${it.groupValues[1]}&export=download&confirm=t"
        }
        // Dropbox: ?dl=0 → ?dl=1
        if (Regex("://(www\\.)?dropbox\\.com/").containsMatchIn(s)) {
            return if (Regex("[?&]dl=0").containsMatchIn(s)) s.replace(Regex("([?&])dl=0"), "$1dl=1")
                   else if (s.contains("dl=1")) s else s + (if (s.contains('?')) "&" else "?") + "dl=1"
        }
        // GitHub: a file page (/blob/) → the raw file
        Regex("://github\\.com/([^/]+/[^/]+)/blob/(.+)").find(s)?.let { return "https://github.com/${it.groupValues[1]}/raw/${it.groupValues[2]}" }
        // OneDrive / SharePoint share links: ask for the file itself
        if (Regex("://(1drv\\.ms|onedrive\\.live\\.com|[^/]+\\.sharepoint\\.com)/").containsMatchIn(s) && !s.contains("download=1"))
            return s + (if (s.contains('?')) "&" else "?") + "download=1"
        return s
    }

    fun looksLikeUrl(s: String?): Boolean {
        val t = s?.trim() ?: return false
        return Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(t) || Regex("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(:\\d+)?(/\\S*)?$").matches(t)
    }

    // ---- helpers -------------------------------------------------------------------------------------------------
    private fun peek(b: InputStream, n: Int): ByteArray {
        b.mark(n + 1)
        val buf = ByteArray(n); var got = 0
        while (got < n) { val k = b.read(buf, got, n - got); if (k < 0) break; got += k }
        b.reset()
        return buf.copyOf(got)
    }
    private fun startsWith(a: ByteArray, p: ByteArray) = a.size >= p.size && p.indices.all { a[it] == p[it] }
    private fun looksLikeJson(head: ByteArray): Boolean {
        var i = 0
        if (head.size >= 3 && (head[0].toInt() and 0xFF) == 0xEF && (head[1].toInt() and 0xFF) == 0xBB && (head[2].toInt() and 0xFF) == 0xBF) i = 3
        while (i < head.size && head[i].toInt().toChar().isWhitespace()) i++
        return i < head.size && head[i] == '{'.code.toByte()
    }
    /** Writes to a temporary file first, so a broken download never replaces a good pack. */
    private fun save(input: InputStream, dst: File, name: String) {
        dst.mkdirs()
        val tmp = File(dst, ".$name.part")
        tmp.outputStream().use { input.copyTo(it, 64 * 1024) }
        val out = File(dst, name)
        if (!tmp.renameTo(out)) { out.delete(); if (!tmp.renameTo(out)) { tmp.delete(); throw IOException("Could not save $name") } }
    }
    private class NoClose(i: InputStream) : FilterInputStream(i) { override fun close() {} }
}
