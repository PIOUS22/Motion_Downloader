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
        c.outputStream.use { it.write(body.toByteArray()) }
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

    /** Returns (relative folder path, folder url) for the folder itself and every sub-folder. Empty list = could not read it. */
    fun expand(url: String, maxFolders: Int = 200, maxDepth: Int = 8): List<Pair<String, String>> {
        val root = folderId(url) ?: return emptyList()
        return runCatching {
            val conn = URL("https://drive.google.com/drive/folders/$root").openConnection()
            conn.connectTimeout = 20000
            conn.readTimeout = 30000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
            val page = conn.getInputStream().bufferedReader().use { it.readText() }
            val key = Regex("\"(\\w{39})\"").find(page)?.groupValues?.get(1) ?: return@runCatching emptyList<Pair<String, String>>()
            val result = mutableListOf("" to "https://drive.google.com/drive/folders/$root")
            fun walk(id: String, rel: String, depth: Int) {
                if (depth >= maxDepth) return
                for ((cid, title, mime) in items(key, id)) {
                    if (mime != "application/vnd.google-apps.folder" || result.size >= maxFolders) continue
                    val r = (if (rel.isEmpty()) "" else "$rel/") + safeName(title).ifEmpty { cid.take(8) }
                    result += r to "https://drive.google.com/drive/folders/$cid"
                    walk(cid, r, depth + 1)
                }
            }
            walk(root, "", 0)
            result.toList()
        }.getOrDefault(emptyList())
    }
}
