package com.whitekid.xsearch

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Email account + cloud backup, for phones WITHOUT Google Play services (where Google sign-in cannot work).
 * Talks to the x-search server (accounts.js, /api/account/...). The password is only sent to sign in; the phone keeps a
 * long-lived sign-in token, never the password. Every call blocks: run it from a background thread.
 */
object EmailSync {
    private const val PREFS = "xs_account"

    class Res(val code: Int, val text: String) {
        val ok get() = code in 200..299
        /** a short message for the person, from the server when it gave one */
        val error: String get() = try {
            JSONObject(text).optString("error").ifEmpty { fallback() }
        } catch (_: Exception) { fallback() }
        private fun fallback() = if (code == 0) "No connection. Check your internet and try again." else "Something went wrong ($code). Try again."
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun token(ctx: Context): String? = sp(ctx).getString("token", null)
    fun signedIn(ctx: Context): Boolean = sp(ctx).getString("provider", "") == "email" && token(ctx) != null

    private fun call(base: String, method: String, path: String, token: String?, body: String? = null): Res {
        return try {
            val c = URL("$base/api/account$path").openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 70000                 // a sleeping free server can need a minute to wake up
            c.requestMethod = method
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            Res(code, text)
        } catch (_: Exception) { Res(0, "") }
    }

    /** signs in, or creates the account when create = true; on success the sign-in is saved on this phone */
    fun auth(ctx: Context, base: String, email: String, password: String, create: Boolean): Res {
        val r = call(base, "POST", if (create) "/register" else "/login", null,
            JSONObject().put("email", email).put("password", password).toString())
        if (r.ok) {
            val o = JSONObject(r.text)
            val mail = o.optString("email", email)
            val t = o.optString("token")
            if (t.isEmpty()) return Res(500, "")
            sp(ctx).edit().clear().putString("name", mail.substringBefore('@')).putString("email", mail)
                .putString("provider", "email").putString("token", t).apply()
        }
        return r
    }

    fun upload(ctx: Context, base: String, json: String): Res =
        call(base, "PUT", "/backup", token(ctx), JSONObject().put("data", json).toString())

    /** the backup text, or null with the Res describing why (404 = no backup yet) */
    fun download(ctx: Context, base: String): Pair<String?, Res> {
        val r = call(base, "GET", "/backup", token(ctx))
        if (!r.ok) return null to r
        return try { JSONObject(r.text).optString("data").ifEmpty { null } to r } catch (_: Exception) { null to Res(500, "") }
    }

    fun signOut(ctx: Context, base: String) {
        val t = token(ctx)
        sp(ctx).edit().clear().apply()
        if (t != null) call(base, "POST", "/logout", t)      // best effort: the phone is signed out either way
    }

    /** removes the cloud backup AND the account from the server, then signs out here */
    fun deleteAccount(ctx: Context, base: String): Res {
        val r = call(base, "POST", "/delete", token(ctx))
        if (r.ok || r.code == 401) sp(ctx).edit().clear().apply()
        return r
    }

    /** the server no longer accepts our token: forget it on this phone */
    fun forget(ctx: Context) { sp(ctx).edit().clear().apply() }
}
