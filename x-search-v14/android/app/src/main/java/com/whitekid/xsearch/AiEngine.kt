package com.whitekid.xsearch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * x-AI engine that lives inside the app (a Kotlin port of ai.js). The commands, system prompts and the list of APIs
 * come from assets/ai-models.json, so you can change them without touching this file (regenerate with
 * `node tools/gen-ai-models.js`). It walks the providers in order, drops empty / HTML / error answers and returns
 * the first real text, exactly like the server does. The website uses it when the server's /api/ai is unreachable.
 */
object AiEngine {

    private var cfg: JSONObject? = null

    private fun config(ctx: Context): JSONObject {
        cfg?.let { return it }
        val text = ctx.assets.open("ai-models.json").bufferedReader().use { it.readText() }
        return JSONObject(text).also { cfg = it }
    }

    /** the JSON the web page can read: commands + titles + usage (no secrets) */
    fun models(ctx: Context): String = config(ctx).toString()

    private val BAD = Regex(
        "^(<!doctype|<html|<\\?xml|error\\b|invalid\\b|unauthori[sz]ed|forbidden|not found|bad gateway|service unavailable|" +
            "rate limit|too many requests|\\{\\s*\"?error|ok$|success$|true$|false$|null$|undefined$)",
        RegexOption.IGNORE_CASE
    )
    private val URL_ONLY = Regex("^https?://\\S+$")
    private fun good(s: String?) = s != null && s.trim().length > 1 && !BAD.containsMatchIn(s.trim()) && !URL_ONLY.matches(s.trim())

    private val KEYS = listOf("result", "response", "message", "text", "answer", "output", "reply", "content", "data", "msg", "completion")

    private fun hasError(o: JSONObject): Boolean {
        if (o.has("status") && o.opt("status") == false) return true
        if (o.has("success") && o.opt("success") == false) return true
        if (o.has("error") && !o.isNull("error")) {
            val e = o.opt("error")
            if (e != false && e.toString().isNotEmpty() && e.toString() != "0") return true
        }
        return false
    }

    private fun pick(d: Any?, depth: Int = 0): String? {
        if (d == null || d == JSONObject.NULL || depth > 4) return null
        when (d) {
            is String -> {
                val s = d.trim()
                if (s.isEmpty()) return null
                if (depth == 0 && (s.startsWith("{") || s.startsWith("["))) {
                    try {
                        val p: Any = if (s.startsWith("{")) JSONObject(s) else JSONArray(s)
                        if (p is JSONObject && hasError(p)) return null
                        return pick(p, depth + 1) ?: s
                    } catch (_: Exception) { /* plain text */ }
                }
                return s
            }
            is JSONArray -> {
                for (i in 0 until d.length()) pick(d.opt(i), depth + 1)?.let { return it }
                return null
            }
            is JSONObject -> {
                if (hasError(d)) return null
                d.optJSONArray("choices")?.optJSONObject(0)?.let { c ->
                    val v = c.optJSONObject("message")?.opt("content") ?: c.opt("text") ?: c.optJSONObject("delta")?.opt("content")
                    pick(v, depth + 1)?.let { return it }
                }
                for (k in KEYS) if (d.has(k)) pick(d.opt(k), depth + 1)?.let { return it }
                return null
            }
        }
        return null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun http(url: String, post: String?, headers: Map<String, String>, timeout: Int): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = timeout
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (x-search Android)")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (post != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(post.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun messages(system: String, user: String) =
        JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user))

    /**
     * Ask one question. Returns JSON: {"title","icon","text","engine"} or {"error":"..."} or {"usage":"..."}.
     * key/base/model are optional: your own OpenAI-compatible key (tried first), e.g. Groq, OpenRouter, Gemini.
     */
    fun run(ctx: Context, cmd0: String, q0: String, key: String?, base: String?, model: String?): String {
        val cfg = config(ctx)
        val cmds = cfg.getJSONObject("commands")
        val cmd = if (cmds.has(cmd0)) cmd0 else "ai"
        val spec = cmds.getJSONObject(cmd)
        val q = q0.trim().take(2400)
        val head = JSONObject().put("title", spec.optString("title")).put("icon", spec.optString("icon"))
        if (q.isEmpty()) return JSONObject().put("usage", spec.optString("usage")).toString()

        var user = q
        var useCmd = if (cmd == "animeai" || cmd == "aisummary") "ai" else cmd
        var system = if (spec.isNull("system")) cfg.getString("base") else spec.getString("system")

        if (cmd == "aitranslate") {
            var lang: String
            var text: String
            if (q.contains("|")) { lang = q.substringBefore("|").trim(); text = q.substringAfter("|").trim() }
            else { val parts = q.split(Regex("\\s+"), 2); lang = parts.getOrElse(0) { "" }; text = parts.getOrElse(1) { "" } }
            if (lang.isEmpty() || text.isEmpty()) return JSONObject().put("usage", spec.optString("usage")).toString()
            user = "Translate the following text into $lang. Reply with ONLY the translation, nothing else.\n\n$text"
            system = "You are a precise translator. Output only the translated text."
            useCmd = "ai"
        }

        // identity questions are answered locally
        val ql = q.lowercase()
        if (spec.isNull("system") && listOf("who created you", "who made you", "who are you", "your creator", "who built you", "what is your name",
                "what are you", "introduce yourself", "tell me about yourself", "full name").any { ql.contains(it) }) {
            return head.put("text", cfg.getString("identity")).put("engine", "built-in").toString()
        }

        val pm = (cmds.optJSONObject(useCmd) ?: spec).optString("pollinations", "openai")
        val flat = "$system\n\nUser: $user".take(1800)
        val deadline = System.currentTimeMillis() + 45000
        val tried = ArrayList<String>()

        fun accept(raw: String, name: String): String? {
            val t = pick(raw)?.trim()
            if (good(t)) return t
            tried.add("$name: empty")
            return null
        }
        fun done(t: String, engine: String): String {
            val text = if (t.length > 4000) t.take(4000) + "…" else t
            return head.put("text", text).put("engine", engine).toString()
        }

        // 1) your own key, if one was given
        if (!key.isNullOrBlank()) {
            try {
                val b = (base?.takeIf { it.isNotBlank() } ?: "https://api.openai.com/v1").trimEnd('/')
                val body = JSONObject().put("model", model?.takeIf { it.isNotBlank() } ?: "gpt-4o-mini").put("messages", messages(system, user)).toString()
                accept(http("$b/chat/completions", body, mapOf("Authorization" to "Bearer $key"), 45000), "your key")?.let { return done(it, "your AI key") }
            } catch (e: Exception) { tried.add("your key: ${e.message}") }
        }

        // 2) the free providers from ai-models.json, in order
        val seen = HashSet<String>()
        val list = cfg.getJSONArray("providers")
        for (i in 0 until list.length()) {
            if (System.currentTimeMillis() > deadline) break
            val p = list.getJSONObject(i)
            val only = p.optJSONArray("only")
            if (only != null) {
                var ok = false
                for (j in 0 until only.length()) if (only.getString(j) == useCmd) ok = true
                if (!ok) continue
            }
            val name = p.getString("name")
            try {
                val timeout = minOf(p.optInt("timeout", 30000).toLong(), maxOf(1500L, deadline - System.currentTimeMillis())).toInt()
                var url = p.getString("url")
                val mdl = p.optString("model", "").ifEmpty { pm }
                var post: String? = null
                when (p.optString("body", "")) {
                    "openai" -> {
                        if (!seen.add("openai|$mdl")) continue
                        post = JSONObject().put("model", mdl).put("messages", messages(system, user)).put("private", true).toString()
                    }
                    "message" -> post = JSONObject().put("message", flat).toString()
                }
                url = url.replace("{flat}", enc(flat)).replace("{user1500}", enc(user.take(1500))).replace("{user}", enc(user))
                    .replace("{system400}", enc(system.take(400))).replace("{pm}", enc(pm))
                if (post == null && !seen.add(url)) continue
                accept(http(url, post, emptyMap(), timeout), name)?.let { return done(it, name) }
            } catch (e: Exception) {
                tried.add("$name: ${e.message}")
            }
        }
        return JSONObject().put("error", "${spec.optString("title")} is not answering right now. Try again in a moment, or pick another model.").toString()
    }
}
