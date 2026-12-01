package app.mediadownloader

import android.content.Context
import android.webkit.CookieManager
import java.io.File
import java.security.MessageDigest

/** Uses the Google sign-in the person did in the app's own browser, so private Drive folders can be read and downloaded. */
object GoogleAuth {
    private const val ORIGIN = "https://drive.google.com"

    fun cookie(): String = runCatching { CookieManager.getInstance().getCookie(ORIGIN) }.getOrNull() ?: ""

    private fun value(name: String): String? =
        cookie().split(";").map { it.trim() }.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")

    fun signedIn(): Boolean = value("SAPISID") != null || value("__Secure-3PAPISID") != null || value("SID") != null

    /** Header Google's web pages send with every API call: SAPISIDHASH <time>_<sha1(time sapisid origin)>. */
    fun authHeader(): String? {
        val sid = value("SAPISID") ?: value("__Secure-3PAPISID") ?: return null
        val ts = System.currentTimeMillis() / 1000
        val hash = MessageDigest.getInstance("SHA-1").digest("$ts $sid $ORIGIN".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$hash"
    }

    /** Netscape cookies file for yt-dlp (private files need the same sign-in). Returns null when not signed in. */
    fun cookieFile(ctx: Context): String? {
        if (!signedIn()) return null
        val f = File(ctx.filesDir, "google-cookies.txt")
        val exp = System.currentTimeMillis() / 1000 + 86400L * 30
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        for (part in cookie().split(";")) {
            val n = part.substringBefore("=").trim()
            val v = part.substringAfter("=", "").trim()
            if (n.isEmpty()) continue
            sb.append(".google.com\tTRUE\t/\tTRUE\t$exp\t$n\t$v\n")
        }
        return runCatching { f.writeText(sb.toString()); f.absolutePath }.getOrNull()
    }
}
