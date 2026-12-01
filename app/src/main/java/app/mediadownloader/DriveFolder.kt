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
}
