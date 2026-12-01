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

    private fun call(key: String, request: String): String {
        val body = "--$BOUNDARY\ncontent-type: application/http\ncontent-transfer-encoding: binary\n\nGET $request\n\n--$BOUNDARY\n"
        val ct = java.net.URLEncoder.encode("multipart/mixed; boundary=\"$BOUNDARY\"", "UTF-8")
        val u = URL("https://clients6.google.com/batch/drive/v2beta?%24ct=$ct&key=$key")
        val c = u.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "text/plain;charset=UTF-8;")
        c.setRequestProperty("Origin", "https://drive.google.com")
        c.setRequestProperty("Referer", "https://drive.google.com/")
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        if (code >= 400) {
            val msg = runCatching { c.errorStream?.bufferedReader()?.use { it.readText() }?.replace(Regex("\\s+"), " ")?.take(160) }.getOrNull() ?: ""
            throw IllegalStateException("Google Drive answered HTTP $code. Make sure the folder is shared with \"Anyone with the link\". $msg")
        }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun items(key: String, folderId: String): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        var token = ""
        var guard = 0
        while (guard++ < 40) {
            val req = REQUEST.replace("@@ID@@", folderId).replace("@@TOK@@", token).replace("@@KEY@@", key)
            val text = call(key, req)
            val start = text.indexOf("\n{")
            val end = text.lastIndexOf('}')
            if (start < 0 || end < start) break
            val j = JSONObject(text.substring(start + 1, end + 1))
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
        val page = try {
            val t = conn.getInputStream().bufferedReader().use { it.readText() }
            cookie = (conn.headerFields["Set-Cookie"] ?: emptyList()).joinToString("; ") { it.substringBefore(';') }
            t
        }
        catch (e: Exception) { throw IllegalStateException("Cannot open this Google Drive folder. Share it with \"Anyone with the link\" and try again.") }
        val key = Regex("\"(\\w{39})\"").find(page)?.groupValues?.get(1)
            ?: throw IllegalStateException("Cannot read this Google Drive folder. Share it with \"Anyone with the link\" and try again.")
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
