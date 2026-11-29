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
