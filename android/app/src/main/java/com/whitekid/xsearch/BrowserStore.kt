package com.whitekid.xsearch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bookmarks, history and the tracker-blocking switch, kept on the phone (SharedPreferences). */
class BrowserStore(ctx: Context) {
    class Item(val title: String, val url: String, val time: Long)

    private val sp = ctx.getSharedPreferences("xs_browser", Context.MODE_PRIVATE)

    private fun load(key: String): MutableList<Item> {
        val out = ArrayList<Item>()
        try {
            val a = JSONArray(sp.getString(key, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Item(o.optString("t"), o.optString("u"), o.optLong("d")))
            }
        } catch (_: Exception) { /* start empty */ }
        return out
    }

    private fun save(key: String, list: List<Item>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("t", it.title).put("u", it.url).put("d", it.time)) }
        sp.edit().putString(key, a.toString()).apply()
    }

    fun bookmarks(): List<Item> = load("bm")
    fun isBookmarked(url: String): Boolean = load("bm").any { it.url == url }

    /** returns true when the page is now bookmarked */
    fun toggleBookmark(title: String, url: String): Boolean {
        val l = load("bm")
        val had = l.removeAll { it.url == url }
        if (!had) l.add(0, Item(title, url, System.currentTimeMillis()))
        save("bm", l.take(500))
        return !had
    }

    /** adds bookmarks that are not here yet (used when restoring a backup) */
    fun mergeBookmarks(items: List<Item>) {
        val l = load("bm")
        items.forEach { n -> if (n.url.isNotBlank() && l.none { it.url == n.url }) l.add(n) }
        save("bm", l.take(500))
    }

    /** website data from a restored backup, applied the next time the x-search page is open */
    var pendingWeb: String?
        get() = sp.getString("pending_web", null)
        set(v) { if (v == null) sp.edit().remove("pending_web").apply() else sp.edit().putString("pending_web", v).apply() }

    fun removeBookmark(url: String) {
        val l = load("bm")
        l.removeAll { it.url == url }
        save("bm", l)
    }

    fun history(): List<Item> = load("hist")

    fun addHistory(title: String, url: String) {
        val l = load("hist")
        if (l.isNotEmpty() && l[0].url == url) return
        l.add(0, Item(title, url, System.currentTimeMillis()))
        save("hist", l.take(300))
    }

    fun clearHistory() = sp.edit().remove("hist").apply()

    // ---- typed searches (the list on the full-screen search page) ----
    fun searches(): List<String> = try {
        val a = JSONArray(sp.getString("sh", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Exception) { emptyList() }

    private fun saveSearches(l: List<String>) {
        sp.edit().putString("sh", JSONArray(l.take(60)).toString()).apply()
    }

    fun addSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val l = searches().toMutableList()
        l.removeAll { it.equals(t, true) }
        l.add(0, t)
        saveSearches(l)
    }

    fun removeSearch(q: String) = saveSearches(searches().filterNot { it.equals(q, true) })

    fun clearSearches() = sp.edit().remove("sh").apply()

    fun saved(): List<Item> = load("saved")
    fun addSaved(title: String, url: String, time: Long) { val l = load("saved"); l.add(0, Item(title, url, time)); save("saved", l.take(200)) }
    fun removeSaved(time: Long) { val l = load("saved"); l.removeAll { it.time == time }; save("saved", l) }

    fun siteRule(host: String): JSONObject = try { JSONObject(sp.getString("site_$host", "{}")) } catch (_: Exception) { JSONObject() }
    fun setSiteRule(host: String, o: JSONObject) { sp.edit().putString("site_$host", o.toString()).apply() }

    var focusUntil: Long
        get() = sp.getLong("focus_until", 0L)
        set(v) { sp.edit().putLong("focus_until", v).apply() }

    var cleanLinks: Boolean
        get() = sp.getBoolean("cleanlinks", true)
        set(v) { sp.edit().putBoolean("cleanlinks", v).apply() }
    var cookieHide: Boolean
        get() = sp.getBoolean("cookiehide", true)
        set(v) { sp.edit().putBoolean("cookiehide", v).apply() }
    var darkPages: Boolean
        get() = sp.getBoolean("darkpages", false)
        set(v) { sp.edit().putBoolean("darkpages", v).apply() }
    var appLock: Boolean
        get() = sp.getBoolean("applock", false)
        set(v) { sp.edit().putBoolean("applock", v).apply() }
    var autoBurn: Boolean
        get() = sp.getBoolean("autoburn", false)
        set(v) { sp.edit().putBoolean("autoburn", v).apply() }

    /** settings made in the app that belong to the website (name, engine, SafeSearch ...); pushed into the site on every load */
    fun webPrefs(): JSONObject = try { JSONObject(sp.getString("webprefs", "{}")) } catch (_: Exception) { JSONObject() }
    fun putWebPref(k: String, v: Any?) {
        val o = webPrefs()
        o.put(k, v ?: JSONObject.NULL)
        sp.edit().putString("webprefs", o.toString()).apply()
    }
    fun clearWebPrefs() = sp.edit().remove("webprefs").apply()
    var zoom: Int
        get() = sp.getInt("zoom", 100)
        set(v) { sp.edit().putInt("zoom", v).apply() }

    /** shrink pictures on websites to the screen size and cache them (ImageSaver) */
    var dataSaver: Boolean
        get() = sp.getBoolean("datasaver", true)
        set(v) { sp.edit().putBoolean("datasaver", v).apply() }

    var adblock: Boolean
        get() = sp.getBoolean("adblock", true)
        set(v) { sp.edit().putBoolean("adblock", v).apply() }
}

/** Ad and tracker hosts that are blocked inside the in-app browser (never x-search itself). */
object Trackers {
    private val hosts = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "adservice.google.com",
        "adnxs.com", "adsrvr.org", "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "scorecardresearch.com",
        "quantserve.com", "hotjar.com", "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "moatads.com",
        "amazon-adsystem.com", "smartadserver.com", "adform.net", "bidswitch.net", "33across.com", "yieldmo.com", "mgid.com",
        "revcontent.com", "popads.net", "propellerads.com", "exoclick.com", "juicyads.com", "ads-twitter.com",
        "analytics.tiktok.com", "adcolony.com", "applovin.com", "unityads.unity3d.com", "mopub.com", "inmobi.com"
    )

    fun isTracker(host: String): Boolean {
        val h = host.lowercase()
        return hosts.any { h == it || h.endsWith(".$it") }
    }
}
