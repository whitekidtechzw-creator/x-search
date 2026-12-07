package com.whitekid.xsearch

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Optional Google account for x-search.
 * - Sign-in uses Android's own Google account picker, so x-search never sees a password.
 * - The profile (name, email) stays in this app's private storage on the phone.
 * - Backups go to the app's hidden "appDataFolder" in the user's OWN Google Drive: no server and no database of ours.
 */
object GoogleSync {
    private const val PREFS = "xs_account"
    private const val FILE_NAME = "x-search-backup.json"
    private const val API = "https://www.googleapis.com/drive/v3/files"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"

    class Profile(val name: String, val email: String)

    fun clientId(ctx: Context): String = ctx.getString(R.string.google_web_client_id)
    fun configured(ctx: Context): Boolean = clientId(ctx).let { it.isNotBlank() && !it.startsWith("PASTE") }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun profile(ctx: Context): Profile? {
        val e = sp(ctx).getString("email", null) ?: return null
        return Profile(sp(ctx).getString("name", e) ?: e, e)
    }

    fun saveProfile(ctx: Context, name: String, email: String) {
        sp(ctx).edit().putString("name", name).putString("email", email).putString("provider", "google").remove("token").apply()
    }

    fun lastBackup(ctx: Context): Long = sp(ctx).getLong("last", 0L)
    fun setLastBackup(ctx: Context, t: Long) { sp(ctx).edit().putLong("last", t).apply() }

    /** signing out only forgets the profile on this phone; the Drive backup stays until the user deletes it */
    fun clear(ctx: Context) { sp(ctx).edit().clear().apply() }

    // ---- Drive (REST, blocking: call from a background thread) ----
    private fun http(token: String, method: String, url: String, body: ByteArray? = null, ctype: String? = null, override: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 25000
        c.requestMethod = method
        c.setRequestProperty("Authorization", "Bearer $token")
        if (override != null) c.setRequestProperty("X-HTTP-Method-Override", override)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", ctype ?: "application/json")
            c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        return code to text
    }

    private fun findFile(token: String): String? {
        val q = Uri.encode("name='$FILE_NAME'")
        val f = Uri.encode("files(id,modifiedTime)")
        val (code, text) = http(token, "GET", "$API?spaces=appDataFolder&q=$q&fields=$f")
        if (code !in 200..299) return null
        val a = JSONObject(text).optJSONArray("files") ?: return null
        return if (a.length() > 0) a.getJSONObject(0).optString("id").ifEmpty { null } else null
    }

    fun upload(token: String, json: String): Boolean {
        val id = findFile(token)
        if (id != null) {
            val (code, _) = http(token, "POST", "$UPLOAD/$id?uploadType=media", json.toByteArray(Charsets.UTF_8), "application/json", "PATCH")
            return code in 200..299
        }
        val boundary = "xsearch" + System.currentTimeMillis()
        val meta = JSONObject().put("name", FILE_NAME).put("parents", org.json.JSONArray().put("appDataFolder")).toString()
        val body = ("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
            "--$boundary\r\nContent-Type: application/json\r\n\r\n$json\r\n--$boundary--").toByteArray(Charsets.UTF_8)
        val (code, _) = http(token, "POST", "$UPLOAD?uploadType=multipart", body, "multipart/related; boundary=$boundary")
        return code in 200..299
    }

    /** the backup text, or null when there is none yet */
    fun download(token: String): String? {
        val id = findFile(token) ?: return null
        val (code, text) = http(token, "GET", "$API/$id?alt=media")
        return if (code in 200..299) text else null
    }

    fun delete(token: String): Boolean {
        val id = findFile(token) ?: return true
        val (code, _) = http(token, "DELETE", "$API/$id")
        return code in 200..299
    }
}
