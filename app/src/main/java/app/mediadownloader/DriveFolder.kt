package app.mediadownloader

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Lists a public Google Drive folder including its sub-folders (yt-dlp itself only lists the first level). */
object DriveFolder {
    private const val BOUNDARY = "=====vc17a3rwnndj====="
    private const val REQUEST = "/drive/v2beta/files?openDrive=true&reason=102&syncType=0&errorRecovery=false&q=trashed%20%3D%20false%20and%20'@@ID@@'%20in%20parents&fields=kind%2CnextPageToken%2Citems(kind%2CmodifiedDate%2CmodifiedByMeDate%2ClastViewedByMeDate%2CfileSize%2Cowners(kind%2CpermissionId%2Cid)%2ClastModifyingUser(kind%2CpermissionId%2Cid)%2ChasThumbnail%2CthumbnailVersion%2Ctitle%2Cid%2CresourceKey%2Cshared%2CsharedWithMeDate%2CuserPermission(role)%2CexplicitlyTrashed%2CmimeType%2CquotaBytesUsed%2Ccopyable%2CfileExtension%2CsharingUser(kind%2CpermissionId%2Cid)%2Cspaces%2Cversion%2CteamDriveId%2ChasAugmentedPermissions%2CcreatedDate%2CtrashingUser(kind%2CpermissionId%2Cid)%2CtrashedDate%2Cparents(id)%2CshortcutDetails(targetId%2CtargetMimeType%2CtargetLookupStatus)%2Ccapabilities(canCopy%2CcanDownload%2CcanEdit%2CcanAddChildren%2CcanDelete%2CcanRemoveChildren%2CcanShare%2CcanTrash%2CcanRename%2CcanReadTeamDrive%2CcanMoveTeamDriveItem)%2Clabels(starred%2Ctrashed%2Crestricted%2Cviewed))%2CincompleteSearch&appDataFilter=NO_APP_DATA&spaces=drive&pageToken=@@TOK@@&maxResults=50&supportsTeamDrives=true&includeItemsFromAllDrives=true&corpora=default&orderBy=folder%2Ctitle_natural%20asc&retryCount=0&key=@@KEY@@ HTTP/1.1"

    fun isFolderUrl(url: String): Boolean = Regex("https?://(?:docs|drive)\\.google\\.com/drive/folders/[\\w-]{28,}").containsMatchIn(url)

    fun folderId(url: String): String? = Regex("/drive/folders/([\\w-]{28,})").find(url)?.groupValues?.get(1)

    private const val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    @Volatile private var cookie = ""

    private fun send(u: String, post: Boolean, body: String?, ctype: String?): String {
        val c = URL(u).openConnection() as HttpURLConnection
        c.requestMethod = if (post) "POST" else "GET"
        c.connectTimeout = 20000
        c.readTimeout = 30000
        if (post) c.doOutput = true
        if (ctype != null) c.setRequestProperty("Content-Type", ctype)
        c.setRequestProperty("Origin", "https://drive.google.com")
        c.setRequestProperty("Referer", "https://drive.google.com/")
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        val ck = GoogleAuth.cookie().ifEmpty { cookie }
        if (ck.isNotEmpty()) c.setRequestProperty("Cookie", ck)
        GoogleAuth.authHeader()?.let { c.setRequestProperty("Authorization", it); c.setRequestProperty("X-Goog-AuthUser", "0") }
        if (post && body != null) c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code >= 400) {
            val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() }?.replace(Regex("\\s+"), " ")?.take(120) }.getOrNull() ?: ""
            throw IllegalStateException("HTTP $code $msg")
        }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Google changes this private API from time to time, so a few request styles are tried one after another. */
    private fun call(key: String, request: String): String {
        val errors = mutableListOf<String>()
        val path = request.removeSuffix(" HTTP/1.1")
        val ct = java.net.URLEncoder.encode("multipart/mixed; boundary=\"$BOUNDARY\"", "UTF-8")
        val attempts = listOf<() -> String>(
            // A: plain GET of the same request
            { send("https://clients6.google.com$path", false, null, null) },
            // B: standard batch (CRLF, closing boundary, boundary in the header)
            {
                val b = "--$BOUNDARY\r\nContent-Type: application/http\r\nContent-Transfer-Encoding: binary\r\n\r\nGET $request\r\n\r\n--$BOUNDARY--\r\n"
                send("https://clients6.google.com/batch/drive/v2beta?key=$key", true, b, "multipart/mixed; boundary=\"$BOUNDARY\"")
            },
            // C: what yt-dlp does (boundary in the query)
            {
                val b = "--$BOUNDARY\ncontent-type: application/http\ncontent-transfer-encoding: binary\n\nGET $request\n\n--$BOUNDARY\n"
                send("https://clients6.google.com/batch/drive/v2beta?%24ct=$ct&key=$key", true, b, "text/plain;charset=UTF-8;")
            },
            // D: same as C but with CRLF and a closing boundary
            {
                val b = "--$BOUNDARY\r\ncontent-type: application/http\r\ncontent-transfer-encoding: binary\r\n\r\nGET $request\r\n\r\n--$BOUNDARY--\r\n"
                send("https://clients6.google.com/batch/drive/v2beta?%24ct=$ct&key=$key", true, b, "text/plain;charset=UTF-8;")
            },
        )
        for ((n, a) in attempts.withIndex()) {
            try {
                val t = a()
                if (t.contains("\"items\"") || t.contains("\"kind\"")) return t
                errors += "${'A' + n}: no data"
            } catch (e: Exception) {
                errors += "${'A' + n}: ${e.message?.take(140)}"
            }
        }
        throw IllegalStateException("Google Drive refused the request. If the folder is private, open the browser (globe button), sign in to Google on drive.google.com, then paste the link again. " + errors.joinToString(" | "))
    }

    private fun items(key: String, folderId: String): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        var token = ""
        var guard = 0
        while (guard++ < 40) {
            val req = REQUEST.replace("@@ID@@", folderId).replace("@@TOK@@", token).replace("@@KEY@@", key)
            val text = call(key, req)
            val start = text.indexOf('{')
            val end = text.lastIndexOf('}')
            if (start < 0 || end < start) break
            val j = JSONObject(text.substring(start, end + 1))
            val arr = j.optJSONArray("items") ?: break
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += Triple(o.optString("id"), o.optString("title"), o.optString("mimeType"))
            }
            token = j.optString("nextPageToken", "")
            if (token.isEmpty()) break
        }
        return out
    }

    class Node(val rel: String, val files: List<Pair<String, String>>)   // files = (id, title)

    /** Reads the folder and all sub-folders. Order is stable, so "pick" numbers match between analysis and download. */
    fun scan(url: String, maxFiles: Int = 3000, maxDepth: Int = 8): List<Node> {
        val root = folderId(url) ?: throw IllegalStateException("Not a Google Drive folder link")
        val conn = URL("https://drive.google.com/drive/folders/$root").openConnection()
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        GoogleAuth.cookie().takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("Cookie", it) }
        val page = try {
            val t = conn.getInputStream().bufferedReader().use { it.readText() }
            cookie = (conn.headerFields["Set-Cookie"] ?: emptyList()).joinToString("; ") { it.substringBefore(';') }
            t
        }
        catch (e: Exception) { throw IllegalStateException("Cannot open this Google Drive folder. If it is private: open the browser (globe button), sign in to Google on drive.google.com, then paste the link again.") }
        val key = Regex("\"(\\w{39})\"").find(page)?.groupValues?.get(1)
            ?: throw IllegalStateException("Cannot read this Google Drive folder. If it is private: open the browser (globe button), sign in to Google on drive.google.com, then paste the link again.")
        val nodes = mutableListOf<Node>()
        var total = 0
        fun walk(id: String, rel: String, depth: Int) {
            val all = items(key, id)
            val files = all.filter { !it.third.startsWith("application/vnd.google-apps.") }.map { it.first to it.second }
            total += files.size
            nodes += Node(rel, files)
            if (depth >= maxDepth) return
            for ((cid, title, mime) in all) {
                if (mime != "application/vnd.google-apps.folder" || total >= maxFiles) continue
                walk(cid, (if (rel.isEmpty()) "" else "$rel/") + safeName(title).ifEmpty { cid.take(8) }, depth + 1)
            }
        }
        walk(root, "", 0)
        return nodes
    }

    fun fileUrl(id: String) = "https://drive.google.com/file/d/$id/view"

    /** One request for a Drive file. Handles the "can't scan for viruses" page by following its form. */
    fun openFile(id: String, have: Long): HttpURLConnection {
        var u = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        repeat(2) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", UA)
            GoogleAuth.cookie().takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            if (code == 200 && (c.contentType ?: "").startsWith("text/html")) {
                val html = c.inputStream.bufferedReader().use { it.readText() }
                val fields = Regex("name=\"(\\w+)\"\\s+value=\"([^\"]*)\"").findAll(html).associate { it.groupValues[1] to it.groupValues[2] }
                if (it == 0 && fields.containsKey("uuid") || it == 0 && fields.containsKey("confirm")) {
                    u = "https://drive.usercontent.google.com/download?" + fields.entries.joinToString("&") { (a, b) -> "$a=${java.net.URLEncoder.encode(b.replace("&amp;", "&"), "UTF-8")}" }
                    return@repeat
                }
                val text = html.replace(Regex("<script.*?</script>|<style.*?</style>", RegexOption.DOT_MATCHES_ALL), " ")
                    .replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
                throw IllegalStateException(
                    when {
                        text.contains("Too many users", true) || text.contains("quota", true) || text.contains("download limit", true) ->
                            "Google download limit reached for this file (too many downloads). Try again after some hours, or make a copy in your own Drive."
                        text.contains("Sign in", true) -> "Needs Google sign-in: open the app browser, sign in to drive.google.com, then Retry."
                        else -> "Drive sent a web page instead of the file: " + text.take(110)
                    })
            }
            return c
        }
        throw IllegalStateException("Google Drive did not give the file")
    }

    /** Downloads the files straight from Drive (resumes partly downloaded files). Returns an error text or null. */
    fun download(files: List<Triple<String, String, String>>, tmp: java.io.File, listener: DownloadListener, cancelled: () -> Boolean): String? {
        val subs = files.map { SubItem(it.third, 0f, "wait") }.toMutableList()
        listener.items(subs.toList())
        val failedNames = mutableListOf<String>()
        var lastError: String? = null
        for ((idx, f) in files.withIndex()) {
            if (cancelled()) return null
            val (rel, id, title) = f
            val dir = java.io.File(tmp, rel).also { it.mkdirs() }
            val name = safeFile(safeName(title).ifEmpty { id })
            val done = java.io.File(dir, name)
            if (done.exists() && done.length() > 0) {            // finished earlier (resume)
                subs[idx] = SubItem(title, 100f, "done"); listener.items(subs.toList()); continue
            }
            val part = java.io.File(dir, "$name.part")
            subs[idx] = SubItem(title, 0f, "active")
            listener.items(subs.toList())
            var ok = false
            var attempt = 0
            while (attempt < 4 && !ok) {
                attempt++
                try {
                    val have = if (part.exists()) part.length() else 0L
                    val c = openFile(id, have)
                    val code = c.responseCode
                    if (code == 416) { part.renameTo(done); ok = true; break }
                    if (code != 200 && code != 206) throw IllegalStateException(
                        if (code == 404 || code == 403 || code == 401) "no permission (HTTP $code)" else "HTTP $code")
                    var start = have
                    if (code == 200 && have > 0) { part.delete(); start = 0 }
                    val total = c.contentLengthLong.let { if (it > 0) it + start else -1L }
                    var got = start
                    var lastT = 0L
                    c.inputStream.use { input ->
                        java.io.FileOutputStream(part, start > 0).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (!cancelled()) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                val now = System.currentTimeMillis()
                                if (now - lastT > 500) {
                                    lastT = now
                                    val frac = if (total > 0) got.toFloat() / total else 0f
                                    subs[idx] = SubItem(title, frac * 100f, "active")
                                    listener.items(subs.toList())
                                    listener.progress(minOf(99.9f, (idx + frac) * 100f / files.size), "Downloading ${idx + 1} of ${files.size}: $title",
                                        fmtSize(got) + (if (total > 0) " of ${fmtSize(total)}" else ""))
                                }
                            }
                        }
                    }
                    if (cancelled()) return null
                    if (total > 0 && got < total) throw java.io.IOException("connection lost")
                    part.renameTo(done)
                    ok = true
                } catch (e: Exception) {
                    if (cancelled()) return null
                    lastError = e.message
                    if (e is IllegalStateException) break              // no point repeating (permission / limit)
                    Thread.sleep(2000L * attempt)                       // connection problem: try again, continues from the .part file
                }
            }
            if (ok) { subs[idx] = SubItem(title, 100f, "done") }
            else { subs[idx] = SubItem(title, subs[idx].pct, "fail", lastError ?: ""); failedNames += title }
            listener.items(subs.toList())
        }
        if (failedNames.isEmpty()) return null
        return "${failedNames.size} of ${files.size} files failed (" + (lastError ?: "error") + "): " + failedNames.take(5).joinToString(", ") +
            (if (failedNames.size > 5) "\u2026" else "")
    }
}

/** Single Google Drive file links (also several at once, e.g. when many files are shared from the Drive app). */
object DriveFile {
    private val UA = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private val R1 = Regex("(?:drive|docs)\\.google\\.com/file/(?:u/\\d+/)?d/([\\w-]{20,})")
    private val R2 = Regex("(?:drive|docs)\\.google\\.com/(?:open|uc)\\?[^\\s]*?\\bid=([\\w-]{20,})")

    fun ids(text: String): List<String> =
        (R1.findAll(text).map { it.groupValues[1] } + R2.findAll(text).map { it.groupValues[1] }).distinct().toList()

    fun directUrl(id: String) = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"

    private fun title(id: String): String {
        val fallback = "Drive file ${id.take(6)}"
        return runCatching {
            val c = URL("https://drive.google.com/file/d/$id/view").openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", UA)
            GoogleAuth.cookie().takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("Cookie", it) }
            val html = c.inputStream.bufferedReader().use { it.readText() }
            val t = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)?.trim() ?: return fallback
            val name = t.removeSuffix("- Google Drive").trim()
                .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            if (name.isEmpty() || name.contains("Sign in", true) || name.contains("Sign-in", true) || name.startsWith("Google Drive")) fallback else name
        }.getOrDefault(fallback)
    }

    /** Adds one download per file. Names are read in the background; onDone(count) runs on the main thread afterwards. */
    fun queue(ctx: android.content.Context, ids: List<String>, onDone: (Int) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val cookie = GoogleAuth.cookie().takeIf { it.isNotEmpty() }
            for (id in ids) {
                val name = title(id)
                DownloadQueue.enqueue(app, newFileJob(directUrl(id), name, 0, UA, cookie, AppPrefs.wifiOnly(app), true), true)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(ids.size) }
        }.start()
    }
}

