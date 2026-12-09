package com.whitekid.xsearch

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * x-search runs on its own: the website is bundled in the APK and this object answers the page's /api/ routes calls on the phone.
 * Live search asks your server first (only when it answers quickly) and otherwise uses the phone's own engine, so the app
 * keeps working when the server is asleep, busy or switched off. Everything else (suggestions, news, icons, app installs,
 * wallpaper) is fetched directly from the free public sources.
 */
object LocalApi {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    private val pool = Executors.newCachedThreadPool()
    /** what each website answered last (status code or error), shown when every search engine fails so the problem can be seen */
    private val diag = ConcurrentHashMap<String, String>()
    private const val DUA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private val memo = ConcurrentHashMap<String, Pair<Long, String>>()
    private val iconMemo = ConcurrentHashMap<String, Pair<String, ByteArray>>()

    @Volatile private var serverDownUntil = 0L

    private val ZW_FEEDS = listOf(
        "myzimbabwe.co.zw" to "https://www.myzimbabwe.co.zw/feed/",
        "fingaz.co.zw" to "https://fingaz.co.zw/feed/",
        "herald.co.zw" to "https://www.herald.co.zw/feed/",
        "newsday.co.zw" to "https://www.newsday.co.zw/feed/",
        "zimlive.com" to "https://www.zimlive.com/feed/",
        "newzimbabwe.com" to "https://www.newzimbabwe.com/feed/",
        "chronicle.co.zw" to "https://www.chronicle.co.zw/feed/",
        "zimeye.net" to "https://www.zimeye.net/feed/"
    )

    // ------------------------------------------------------------------ entry point

    /** Answers one /api/... request, or returns null to let it go to the network (used for POST routes). */
    fun handle(siteUrl: String, uri: Uri, method: String): WebResourceResponse? {
        if (method != "GET") return null
        val path = uri.path ?: return null
        return try {
            when (path) {
                "/api/search" -> search(siteUrl, uri)
                "/api/suggest" -> suggest(uri)
                "/api/feed" -> feed(uri)
                "/api/icon" -> icon(uri)
                "/api/apps" -> apps(uri)
                "/api/spell" -> spellApi(uri)
                "/api/wallpaper" -> wallpaper()
                "/api/team", "/api/league", "/api/stock", "/api/match" -> remoteOnly(siteUrl, uri)   // the page runs these itself inside the app (app-routes.js)
                "/api/ai/models" -> null
                else -> null
            }
        } catch (e: Exception) {
            json(502, JSONObject().put("error", "unavailable"))
        }
    }

    // ------------------------------------------------------------------ search

    private fun search(siteUrl: String, uri: Uri): WebResourceResponse {
        val t0 = uri.getQueryParameter("type") ?: "web"
        val type = if (t0 == "images" || t0 == "videos" || t0 == "news") t0 else "web"
        val q = (uri.getQueryParameter("q") ?: "").trim().take(300)
        if (q.isEmpty()) return json(200, JSONObject().put("results", JSONArray()))
        val page = (uri.getQueryParameter("offset")?.toIntOrNull() ?: 0).coerceIn(0, 9)
        val tf = uri.getQueryParameter("tf") ?: ""

        val key = "s|$type|$q|$page|$tf"
        cached(key, 6 * 3600_000L)?.let { return jsonRaw(200, it) }

        // 0. real Google results (when a key was built in); on any problem or when the daily limit is used up, the engines below take over
        if (type == "web" || type == "images" || type == "videos") {
            val g = try { googleSearch(q, page, tf, type) } catch (e: Exception) { null }
            if (g != null && g.isNotEmpty()) {
                val out = JSONObject().put("results", JSONArray(g)).toString()
                keep(key, out)
                return jsonRaw(200, out)
            }
        }
        // 1. your server (richer results), only if it answers quickly
        remote(siteUrl, uri)?.let { body ->
            try {
                if ((JSONObject(body).optJSONArray("results")?.length() ?: 0) > 0) { keep(key, body); return jsonRaw(200, body) }
            } catch (e: Exception) { }
        }
        // 2. the phone's own engine
        val list = try {
            when (type) {
                "images" -> localImages(q, page)
                "news" -> localNews(q, page)
                "videos" -> localVideos(q, page)
                else -> localWeb(q, page, tf)
            }
        } catch (e: Exception) { emptyList() }
        if (list.isEmpty()) return json(502, JSONObject().put("error", "search_failed")
            .put("detail", diag.entries.joinToString(", ") { it.key + " " + it.value }.take(300)))
        val out = JSONObject().put("results", JSONArray(list)).toString()
        keep(key, out)
        return jsonRaw(200, out)
    }


    // ------------------------------------------------------------------ Google Programmable Search

    @Volatile private var appCtx: Context? = null
    @Volatile private var googleDownUntil = 0L

    /** call once at start so Google can see which app is asking (lets you lock the key to this app only) */
    fun init(c: Context) { appCtx = c.applicationContext }

    private fun googleReady(): Boolean =
        BuildConfig.GOOGLE_API_KEY.isNotBlank() && BuildConfig.GOOGLE_CX.isNotBlank() && System.currentTimeMillis() >= googleDownUntil

    /** SHA-1 of the app's signing certificate, in the form Google's "Android apps" key restriction expects */
    private val certSha1: String by lazy {
        try {
            val c = appCtx
            if (c == null) "" else {
                @Suppress("DEPRECATION")
                val sigs: Array<android.content.pm.Signature> = if (Build.VERSION.SDK_INT >= 28) {
                    val si = c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                    if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
                } else c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNATURES).signatures
                MessageDigest.getInstance("SHA-1").digest(sigs[0].toByteArray()).joinToString("") { "%02X".format(it) }
            }
        } catch (e: Exception) { "" }
    }

    /** null = Google was not used or failed (use the other engines); a list = what Google returned */
    private fun googleSearch(q: String, page: Int, tf: String, type: String): List<JSONObject>? {
        if (!googleReady()) return null
        val start = page * 10 + 1
        if (start > 91) return null                          // Google only serves the first 100 results
        val images = type == "images"
        val query = if (type == "videos") "$q site:youtube.com" else q
        var u = "https://www.googleapis.com/customsearch/v1?key=" + enc(BuildConfig.GOOGLE_API_KEY) + "&cx=" + enc(BuildConfig.GOOGLE_CX) +
            "&q=" + enc(query) + "&num=10&start=$start"
        if (images) u += "&searchType=image"
        if (!images && tf in listOf("d", "w", "m", "y")) u += "&dateRestrict=${tf}1"
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 7000
        c.setRequestProperty("Accept", "application/json")
        appCtx?.let { c.setRequestProperty("X-Android-Package", it.packageName) }
        if (certSha1.isNotEmpty()) c.setRequestProperty("X-Android-Cert", certSha1)
        val code = c.responseCode
        val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code !in 200..299) {
            // 429 / quota: rest for an hour (the daily limit resets at midnight Pacific time). Bad key or blocked key: rest longer.
            if (code == 429 || body.contains("uota") || body.contains("imitExceeded")) googleDownUntil = System.currentTimeMillis() + 3600_000L
            else if (code == 401 || code == 403) googleDownUntil = System.currentTimeMillis() + 6 * 3600_000L
            return null
        }
        val root = JSONObject(body)
        // Google's "did you mean": remembered so the page can ask for it (/api/spell) without spending another search
        if (type == "web" && page == 0) keep("sp|" + q, root.optJSONObject("spelling")?.optString("correctedQuery").orEmpty().ifEmpty { "-" })
        val items = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until items.length()) {
            val row = items.optJSONObject(i) ?: continue
            val link = row.optString("link")
            if (!link.startsWith("http")) continue
            val title = row.optString("title")
            if (images) {
                val im = row.optJSONObject("image")
                val thumb = im?.optString("thumbnailLink").orEmpty().ifEmpty { link }
                val page0 = im?.optString("contextLink").orEmpty().ifEmpty { link }
                val host = hostOf(page0)
                out.add(JSONObject().put("title", title).put("url", page0).put("desc", "").put("thumb", thumb).put("img", link)
                    .put("host", host).put("fav", "").put("age", "").put("source", host))
            } else {
                if (type == "videos" && !(link.contains("youtube.com/watch") || link.contains("youtu.be/") || link.contains("youtube.com/shorts/"))) continue
                val pm = row.optJSONObject("pagemap")
                val thumb = pm?.optJSONArray("cse_thumbnail")?.optJSONObject(0)?.optString("src").orEmpty()
                    .ifEmpty { pm?.optJSONArray("cse_image")?.optJSONObject(0)?.optString("src").orEmpty() }
                out.add(item(title.removeSuffix(" - YouTube"), link, row.optString("snippet").replace("\n", " ").trim(), if (thumb.startsWith("http")) thumb else ""))
            }
        }
        return out
    }

    private fun item(title: String, url: String, desc: String, thumb: String = "", age: String = ""): JSONObject {
        val host = hostOf(url)
        return JSONObject().put("title", title).put("url", url).put("desc", desc).put("thumb", thumb)
            .put("host", host).put("fav", "").put("age", age).put("dur", "")
    }

    /** every engine runs at the same time; the first one with results wins, so one blocked engine never empties the page */
    private fun localWeb(q: String, page: Int, tf: String): List<JSONObject> {
        val r = firstNonEmpty(
            listOf(
                { ddgWeb(q, page, tf, false) },
                { ddgWeb(q, page, tf, true) },
                { bingWeb(q, page, UA) },
                { bingWeb(q, page, DUA) },
                { yahooWeb(q, page) },
                { braveWeb(q, page) },
                { mojeekWeb(q, page) },
                { ddgLite(q) }
            ), 11000L
        )
        if (r.isNotEmpty() || page > 0) return r
        return wikiWeb(q)
    }

    private fun firstNonEmpty(tasks: List<() -> List<JSONObject>>, waitMs: Long): List<JSONObject> {
        val cs = java.util.concurrent.ExecutorCompletionService<List<JSONObject>>(pool)
        val fs = tasks.map { t -> cs.submit(java.util.concurrent.Callable { try { t() } catch (e: Exception) { emptyList<JSONObject>() } }) }
        val end = System.currentTimeMillis() + waitMs
        try {
            for (i in tasks.indices) {
                val left = end - System.currentTimeMillis()
                if (left <= 0) break
                val f = cs.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) ?: break
                val r = try { f.get() } catch (e: Exception) { emptyList<JSONObject>() }
                if (r.isNotEmpty()) return r
            }
        } finally { fs.forEach { it.cancel(true) } }
        return emptyList()
    }

    private fun post(url: String, form: String, timeout: Int): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = timeout; c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", UA); c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        diag[hostOf(url)] = code.toString()
        if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) { diag[hostOf(url)] = e.javaClass.simpleName; null }

    /** DuckDuckGo's lite HTML page, 30 results per request; we hand back 10 per page like the server does. */
    private fun ddgWeb(q: String, page: Int, tf: String, viaPost: Boolean): List<JSONObject> {
        val block = page / 3
        val extra = (if (block > 0) "&s=${block * 30}&dc=${block * 30 + 1}" else "") + (if (tf in listOf("d", "w", "m", "y")) "&df=$tf" else "")
        val html = (if (viaPost) post("https://html.duckduckgo.com/html/", "q=" + enc(q) + extra, 9000)
                    else get("https://html.duckduckgo.com/html/?q=" + enc(q) + extra, 9000)) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://duckduckgo.com/")
        val out = ArrayList<JSONObject>()
        for (r in doc.select("div.result")) {
            if (r.hasClass("result--ad")) continue
            val a = r.selectFirst("a.result__a") ?: continue
            var href = a.attr("href")
            if (href.startsWith("//")) href = "https:$href"
            val real = Uri.parse(href).getQueryParameter("uddg") ?: href
            if (!real.startsWith("http")) continue
            val sn = r.selectFirst(".result__snippet")?.text() ?: ""
            out.add(item(a.text(), real, sn))
        }
        val from = (page % 3) * 10
        return out.drop(from).take(10)
    }

    private fun ddgLite(q: String): List<JSONObject> {
        val html = post("https://lite.duckduckgo.com/lite/", "q=" + enc(q), 9000) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://duckduckgo.com/")
        val out = ArrayList<JSONObject>()
        for (a in doc.select("a.result-link")) {
            var href = a.attr("href")
            if (href.startsWith("//")) href = "https:$href"
            val real = Uri.parse(href).getQueryParameter("uddg") ?: href
            if (!real.startsWith("http")) continue
            val sn = a.parent()?.parent()?.nextElementSibling()?.selectFirst(".result-snippet")?.text() ?: ""
            out.add(item(a.text(), real, sn))
        }
        return out.take(10)
    }

    private fun mojeekWeb(q: String, page: Int): List<JSONObject> {
        val html = get("https://www.mojeek.com/search?q=" + enc(q) + (if (page > 0) "&s=${page * 10 + 1}" else ""), 9000) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://www.mojeek.com/")
        val out = ArrayList<JSONObject>()
        for (a in doc.select("a.title")) {
            val real = a.attr("href")
            if (!real.startsWith("http")) continue
            val sn = a.parent()?.parent()?.selectFirst("p.s")?.text() ?: ""
            out.add(item(a.text(), real, sn))
        }
        return out.take(10)
    }

    /** last resort: Wikipedia's search API almost always answers */
    private fun wikiWeb(q: String): List<JSONObject> {
        val body = get("https://en.wikipedia.org/w/api.php?action=query&list=search&srlimit=10&format=json&srsearch=" + enc(q), 8000) ?: return emptyList()
        val arr = try { JSONObject(body).getJSONObject("query").getJSONArray("search") } catch (e: Exception) { return emptyList() }
        val out = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val t = o.optString("title")
            out.add(item("$t - Wikipedia", "https://en.wikipedia.org/wiki/" + enc(t.replace(' ', '_')), Jsoup.parse(o.optString("snippet")).text()))
        }
        return out
    }

    private fun yahooWeb(q: String, page: Int): List<JSONObject> {
        val html = get("https://search.yahoo.com/search?p=" + enc(q) + "&b=${page * 10 + 1}&ei=UTF-8", 9000, DUA) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://search.yahoo.com/")
        val out = ArrayList<JSONObject>()
        for (r in doc.select("div.algo")) {
            val a = r.selectFirst("h3 a") ?: continue
            var real = a.attr("href")
            if (real.contains("/RU=")) real = try { java.net.URLDecoder.decode(real.substringAfter("/RU=").substringBefore("/RK="), "UTF-8") } catch (e: Exception) { real }
            if (!real.startsWith("http")) continue
            out.add(item(a.text(), real, r.selectFirst(".compText, p")?.text() ?: ""))
        }
        return out.take(10)
    }
    private fun braveWeb(q: String, page: Int): List<JSONObject> {
        val html = get("https://search.brave.com/search?q=" + enc(q) + "&offset=$page&source=web", 9000, DUA) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://search.brave.com/")
        val out = ArrayList<JSONObject>()
        for (r in doc.select("div.snippet[data-type=web]")) {
            val a = r.selectFirst("a[href^=http]") ?: continue
            val title = r.selectFirst(".title, .snippet-title")?.text().orEmpty().ifEmpty { a.text() }
            out.add(item(title, a.attr("href"), r.selectFirst(".snippet-description, .generic-snippet .content")?.text() ?: ""))
        }
        return out.take(10)
    }
    private fun bingWeb(q: String, page: Int, ua: String): List<JSONObject> {
        val html = get("https://www.bing.com/search?q=" + enc(q) + "&first=${page * 10 + 1}&setlang=en&cc=us", 9000, ua) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://www.bing.com/")
        val out = ArrayList<JSONObject>()
        for (r in doc.select("li.b_algo")) {
            val a = r.selectFirst("h2 a") ?: continue
            val real = unwrapBing(a.attr("href"))
            if (!real.startsWith("http")) continue
            val sn = r.selectFirst(".b_caption p, p.b_lineclamp2, .b_algoSlug")?.text() ?: ""
            out.add(item(a.text(), real, sn))
        }
        return out.take(10)
    }

    private fun unwrapBing(href: String): String {
        if (!href.contains("bing.com/ck/a")) return href
        val u = Uri.parse(href).getQueryParameter("u") ?: return href
        return try {
            val raw = if (u.startsWith("a1")) u.substring(2) else u
            String(Base64.decode(raw, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: Exception) { href }
    }

    private fun localVideos(q: String, page: Int): List<JSONObject> {
        val all = localWeb("$q site:youtube.com", page, "")
        return all.filter { val u = it.optString("url"); u.contains("youtube.com/watch") || u.contains("youtu.be/") || u.contains("youtube.com/shorts/") }
            .map { it.put("title", it.optString("title").removeSuffix(" - YouTube")) }
    }

    private fun localImages(q: String, page: Int): List<JSONObject> {
        val html = get("https://www.bing.com/images/search?q=" + enc(q) + "&first=${page * 20 + 1}&count=20&setlang=en", 9000) ?: return emptyList()
        val doc = Jsoup.parse(html, "https://www.bing.com/")
        val out = ArrayList<JSONObject>()
        for (a in doc.select("a.iusc")) {
            val m = try { JSONObject(a.attr("m")) } catch (e: Exception) { continue }
            val img = m.optString("murl"); val thumb = m.optString("turl")
            if (!img.startsWith("https")) continue
            val page0 = m.optString("purl").ifEmpty { img }
            val host = hostOf(page0)
            out.add(JSONObject().put("title", m.optString("t").replace(Regex("[\\uE000-\\uE001]"), "")).put("url", page0).put("desc", "")
                .put("thumb", thumb.ifEmpty { img }).put("img", img).put("host", host).put("fav", "").put("age", "").put("source", host))
        }
        return out.take(20)
    }

    private fun localNews(q: String, page: Int): List<JSONObject> {
        val xml = get("https://www.bing.com/news/search?q=" + enc(q) + "&format=rss&first=${page * 10 + 1}&setlang=en", 9000) ?: return emptyList()
        return bingRss(xml).take(12)
    }

    private fun bingRss(xml: String): List<JSONObject> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val out = ArrayList<JSONObject>()
        for (it in doc.select("item")) {
            var title = ""; var link = ""; var desc = ""; var img = ""; var src = ""; var pub = ""
            for (c in it.children()) {
                when (c.tagName().lowercase()) {
                    "title" -> title = c.text()
                    "link" -> link = c.text()
                    "description" -> desc = Jsoup.parse(c.text()).text()
                    "news:image" -> img = c.text()
                    "news:source" -> src = c.text()
                    "pubdate" -> pub = c.text()
                }
            }
            val real = Uri.parse(link).getQueryParameter("url") ?: link
            if (title.isEmpty() || !real.startsWith("http")) continue
            val o = item(title, real, desc, img.replace("http://", "https://"), ageOf(pub))
            if (src.isNotEmpty()) o.put("source", src)
            out.add(o)
        }
        return out
    }

    // ------------------------------------------------------------------ suggestions, feed

    /** search suggestions for the address bar and the page (DuckDuckGo's free list), remembered for an hour */
    fun suggestions(q0: String): List<String> {
        val q = q0.trim().take(100)
        if (q.isEmpty()) return emptyList()
        val key = "g|$q"
        val txt = cached(key, 3600_000L) ?: run {
            val body = get("https://duckduckgo.com/ac/?type=list&q=" + enc(q), 4000)
            val out = JSONObject().put("s", JSONArray())
            try {
                val arr = JSONArray(body ?: "[]").optJSONArray(1)
                if (arr != null) { val s = JSONArray(); for (i in 0 until minOf(8, arr.length())) s.put(arr.getString(i)); out.put("s", s) }
            } catch (e: Exception) { }
            out.toString().also { keep(key, it) }
        }
        val a = JSONObject(txt).optJSONArray("s") ?: return emptyList()
        return (0 until a.length()).map { a.getString(it) }
    }

    private fun suggest(uri: Uri): WebResourceResponse =
        json(200, JSONObject().put("s", JSONArray(suggestions(uri.getQueryParameter("q") ?: ""))))

    private fun feed(uri: Uri): WebResourceResponse {
        val world = uri.getQueryParameter("r") == "world"
        val key = "f|" + (if (world) "w" else "z")
        cached(key, if (world) 3 * 3600_000L else 15 * 60_000L)?.let { return jsonRaw(200, it) }
        val items = ArrayList<JSONObject>()
        var label = "Top stories"
        if (!world) {
            label = "Zimbabwe news"
            val jobs = ZW_FEEDS.map { (domain, url) -> pool.submit(java.util.concurrent.Callable { rss(domain, url) }) }
            val all = jobs.flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }.sortedByDescending { it.first }
            val per = HashMap<String, Int>(); val seen = HashSet<String>()
            for ((_, o) in all) {
                val h = o.optString("host"); val u = o.optString("url")
                if (!seen.add(u) || (per[h] ?: 0) >= 3 || items.size >= 20) continue
                per[h] = (per[h] ?: 0) + 1; items.add(o)
            }
        }
        if (items.size < 3) {
            label = "Top stories"
            val xml = get("https://www.bing.com/news/search?q=" + enc(if (world) "world news today" else "top news today") + "&format=rss&setlang=en", 9000)
            if (xml != null) items.addAll(bingRss(xml).take(12))
        }
        if (items.isEmpty()) return json(502, JSONObject().put("error", "feed_failed"))
        val txt = JSONObject().put("results", JSONArray(items)).put("label", label).toString()
        keep(key, txt)
        return jsonRaw(200, txt)
    }

    private fun rss(domain: String, url: String): List<Pair<Long, JSONObject>> {
        val xml = get(url, 7000) ?: return emptyList()
        val doc = Jsoup.parse(xml.take(800_000), "", Parser.xmlParser())
        val out = ArrayList<Pair<Long, JSONObject>>()
        for (it in doc.select("item").take(8)) {
            val title = it.selectFirst("title")?.text()?.replace(Regex("\\s+"), " ")?.trim() ?: continue
            val link = (it.selectFirst("link")?.text() ?: it.selectFirst("guid")?.text() ?: "").replace("http://", "https://")
            val host = hostOf(link)
            if (title.isEmpty() || !(host == domain || host.endsWith(".$domain"))) continue
            var thumb = ""
            for (c in it.children()) {
                val n = c.tagName().lowercase()
                if ((n == "media:content" || n == "media:thumbnail" || n == "enclosure") && c.hasAttr("url")) {
                    val ty = c.attr("type"); if (ty.isEmpty() || ty.startsWith("image/")) { thumb = c.attr("url"); break }
                }
            }
            if (thumb.isEmpty()) {
                val body = (it.selectFirst("content|encoded")?.text() ?: "") + " " + (it.selectFirst("description")?.text() ?: "")
                thumb = Regex("<img[^>]*?src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1) ?: ""
            }
            thumb = thumb.replace("http://", "https://")
            if (!thumb.startsWith("https://") || Regex("emoji|gravatar|pixel|1x1|avatar|logo", RegexOption.IGNORE_CASE).containsMatchIn(thumb)) thumb = ""
            val ts = parseDate(it.selectFirst("pubDate")?.text() ?: "")
            out.add(ts to item(title.take(200), link, "", thumb, ageOf(it.selectFirst("pubDate")?.text() ?: "")))
        }
        return out
    }

    // ------------------------------------------------------------------ icons, apps, wallpaper

    private fun icon(uri: Uri): WebResourceResponse {
        val d = (uri.getQueryParameter("d") ?: "").lowercase().removePrefix("www.")
        val p = uri.getQueryParameter("p") ?: ""
        val key = "$p|$d"
        iconMemo[key]?.let { return WebResourceResponse(it.first, null, ByteArrayInputStream(it.second)) }
        val urls = ArrayList<String>()
        if (p.matches(Regex("[A-Za-z0-9._]{3,150}"))) {
            val html = get("https://play.google.com/store/apps/details?id=" + enc(p) + "&hl=en&gl=US", 7000)
            val m = html?.let { Regex("<meta property=\"og:image\" content=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }
            if (m != null && m.startsWith("https://play-lh.googleusercontent.com/")) urls.add(m)
        }
        if (d.matches(Regex("[a-z0-9.-]{3,100}\\.[a-z]{2,}"))) {
            urls.add("https://t2.gstatic.com/faviconV2?client=SOCIAL&type=FAVICON&fallback_opts=TYPE,SIZE,URL&url=" + enc("https://$d") + "&size=128")
            urls.add("https://icons.duckduckgo.com/ip3/$d.ico")
            urls.add("https://www.google.com/s2/favicons?domain=" + enc(d) + "&sz=128")
        }
        for (u in urls) {
            val r = bytes(u, 7000) ?: continue
            if (r.second.size < 100) continue
            if (iconMemo.size > 300) iconMemo.clear()
            iconMemo[key] = r
            return WebResourceResponse(r.first, null, ByteArrayInputStream(r.second))
        }
        return json(404, JSONObject().put("error", "no_icon"))
    }

    /** the corrected spelling Google suggested for this exact search, or "" (waits briefly while the search itself is still running) */
    private fun spellApi(uri: Uri): WebResourceResponse {
        val q = (uri.getQueryParameter("q") ?: "").trim().take(300)
        var fix = ""
        if (q.isNotEmpty() && BuildConfig.GOOGLE_API_KEY.isNotBlank()) {
            for (i in 0 until 30) {
                val c = cached("sp|$q", 6 * 3600_000L)
                if (c != null) { fix = if (c == "-") "" else c; break }
                Thread.sleep(150)
            }
        }
        if (fix.equals(q, true)) fix = ""
        return json(200, JSONObject().put("fix", fix))
    }

    /** a few apps for the search page (Petal style), only the ones whose name looks like what was typed */
    fun appHits(q: String, n: Int): List<JSONObject> {
        val txt = (apps(Uri.parse("x://a?q=" + enc(q) + "&n=8")).data.bufferedReader().use { it.readText() })
        val arr = JSONObject(txt).optJSONArray("apps") ?: return emptyList()
        val qt = q.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
        if (qt.isEmpty()) return emptyList()
        val out = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            val nt = a.optString("name").lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
            val ok = qt.any { x -> nt.any { y -> y.startsWith(x) || x.startsWith(y) || lev(x, y) <= maxOf(1, minOf(x.length, y.length) / 4) } }
            if (ok && out.size < n) out.add(a)
        }
        return out
    }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    private fun apps(uri: Uri): WebResourceResponse {
        val q = (uri.getQueryParameter("q") ?: "").trim().take(60)
        if (q.length < 2) return json(200, JSONObject().put("apps", JSONArray()))
        val n = (uri.getQueryParameter("n") ?: "").toIntOrNull()?.coerceIn(1, 30) ?: 6
        val key = "a|" + n + "|" + q.lowercase()
        cached(key, 3600_000L)?.let { return jsonRaw(200, it) }
        val body = get("https://ws75.aptoide.com/api/7/apps/search/query=" + enc(q) + "/limit=" + (n + 4), 9000)
            ?: return json(502, JSONObject().put("error", "apps_unavailable"))
        val list = JSONObject(body).optJSONObject("datalist")?.optJSONArray("list") ?: JSONArray()
        val apps = JSONArray()
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i); val f = a.optJSONObject("file") ?: JSONObject()
            val rank = (f.optJSONObject("malware")?.optString("rank") ?: "UNKNOWN").uppercase()
            val url = https(f.optString("path").ifEmpty { f.optString("path_alt") })
            if (a.optString("name").isEmpty() || url.isEmpty() || rank == "CRITICAL" || apps.length() >= n) continue
            apps.put(JSONObject().put("name", a.optString("name")).put("pkg", a.optString("package")).put("icon", https(a.optString("icon")))
                .put("size", a.optLong("size", f.optLong("filesize", 0))).put("ver", f.optString("vername")).put("updated", a.optString("updated"))
                .put("downloads", a.optJSONObject("stats")?.optLong("downloads", 0L) ?: 0L)
                .put("rating", a.optJSONObject("stats")?.optJSONObject("rating")?.optDouble("avg", 0.0) ?: 0.0)
                .put("url", url).put("rank", rank).put("store", a.optJSONObject("store")?.optString("name") ?: ""))
        }
        val txt = JSONObject().put("apps", apps).toString(); keep(key, txt)
        return jsonRaw(200, txt)
    }

    private fun wallpaper(): WebResourceResponse {
        cached("wall", 3 * 3600_000L)?.let { return jsonRaw(200, it) }
        val body = get("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=en-US", 9000)
            ?: return json(502, JSONObject().put("error", "wallpaper_unavailable"))
        val i = JSONObject(body).optJSONArray("images")?.optJSONObject(0)
            ?: return json(502, JSONObject().put("error", "wallpaper_unavailable"))
        val txt = JSONObject().put("img", "https://www.bing.com" + i.optString("url")).put("title", i.optString("title"))
            .put("copyright", i.optString("copyright")).put("link", i.optString("copyrightlink")).toString()
        keep("wall", txt)
        return jsonRaw(200, txt)
    }

    /** team cards still come from your server (they need the sports feed code in sports.js) */
    private fun remoteOnly(siteUrl: String, uri: Uri): WebResourceResponse {
        val body = remote(siteUrl, uri) ?: return json(503, JSONObject().put("error", "offline"))
        return jsonRaw(200, body)
    }

    // ------------------------------------------------------------------ page summary (called from the JS bridge)

    /** reads a public page and returns its title and readable text, or null */
    fun readPage(url: String): Pair<String, String>? {
        val host = hostOf(url)
        if (!url.startsWith("http") || host.isEmpty() || host == "localhost" || Regex("^(10\\.|127\\.|192\\.168\\.|169\\.254\\.|172\\.(1[6-9]|2\\d|3[01])\\.)").containsMatchIn(host)) return null
        val html = get(url, 10000) ?: return null
        val doc = Jsoup.parse(html, url)
        doc.select("script,style,noscript,nav,footer,header,form,aside,svg,iframe").remove()
        val main = doc.selectFirst("article, main") ?: doc.body() ?: return null
        val text = main.text().replace(Regex("\\s+"), " ").trim()
        if (text.length < 120) return null
        return doc.title() to text.take(9000)
    }

    // ------------------------------------------------------------------ plumbing

    private fun remote(siteUrl: String, uri: Uri): String? {
        // the app needs no server; this only runs when a server address was given at build time (-PserverUrl)
        val base = BuildConfig.SERVER_URL.trimEnd('/')
        if (base.isEmpty() || System.currentTimeMillis() < serverDownUntil) return null
        return try {
            val c = URL(base + uri.path + (uri.encodedQuery?.let { "?$it" } ?: "")).openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 7000; c.setRequestProperty("User-Agent", UA)
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } catch (e: Exception) {
            serverDownUntil = System.currentTimeMillis() + 5 * 60_000L
            null
        }
    }

    private fun get(url: String, timeout: Int, ua: String = UA): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = timeout; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", ua); c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        c.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        val code = c.responseCode
        diag[hostOf(url)] = code.toString()
        if (code in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) { diag[hostOf(url)] = e.javaClass.simpleName; null }

    private fun bytes(url: String, timeout: Int): Pair<String, ByteArray>? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout; c.readTimeout = timeout; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        if (c.responseCode in 200..299) {
            val type = (c.contentType ?: "image/png").substringBefore(';')
            if (type.startsWith("image/")) type to c.inputStream.use { it.readBytes() } else null
        } else null
    } catch (e: Exception) { null }

    private fun cached(k: String, ttl: Long): String? = memo[k]?.let { if (System.currentTimeMillis() - it.first < ttl) it.second else null }
    private fun keep(k: String, v: String) { if (memo.size > 300) memo.clear(); memo[k] = System.currentTimeMillis() to v }

    private fun json(code: Int, o: JSONObject) = jsonRaw(code, o.toString())
    private fun jsonRaw(code: Int, body: String) = WebResourceResponse(
        "application/json", "utf-8", code, if (code == 200) "OK" else "Error",
        mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
    )

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun https(u: String) = if (u.startsWith("http://")) "https://" + u.substring(7) else u
    private fun hostOf(u: String) = try { Uri.parse(u).host?.removePrefix("www.") ?: "" } catch (e: Exception) { "" }

    private val dateFormats = listOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "yyyy-MM-dd'T'HH:mm:ssXXX")
    private fun parseDate(s: String): Long {
        for (f in dateFormats) try { return java.text.SimpleDateFormat(f, java.util.Locale.US).parse(s.trim())?.time ?: continue } catch (e: Exception) { }
        return 0L
    }
    private fun ageOf(s: String): String {
        val t = parseDate(s); if (t == 0L) return ""
        val m = maxOf(0L, (System.currentTimeMillis() - t) / 60000)
        return when {
            m < 60 -> maxOf(1L, m).toString() + "m ago"
            m < 1440 -> (m / 60).toString() + "h ago"
            m < 10080 -> (m / 1440).toString() + "d ago"
            else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(t))
        }
    }
}
