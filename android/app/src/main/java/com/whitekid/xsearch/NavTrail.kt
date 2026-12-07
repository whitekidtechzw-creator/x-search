package com.whitekid.xsearch

import android.net.Uri
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Where was I?" list for ONE tab, so Back works like a real browser.
 *
 * WebView's own history is not enough: ad scripts often use location.replace(), which overwrites the page you were on,
 * so Back skipped the site and landed on the home page. This list remembers every page you really spent time on
 * (and where you had scrolled to), and it ignores automatic hops (ad redirects that bounce in under ~1.2 s without a tap),
 * so Back from an ad returns to the site and does not walk through the ad chain.
 */
class NavTrail {
    class Entry(val url: String, val scroll: Int)

    private val stack = ArrayList<Entry>()
    private var curUrl = ""
    private var curSince = 0L

    /** true while we are loading a page because of Back (so it must not be pushed again) */
    var backing = false

    /** the page was started by a tap (or other user gesture), set from shouldOverrideUrlLoading */
    var gesture = false

    /** scrollY of the page on screen; frozen while a new page is loading so the new page's 0 does not overwrite it */
    var scroll = 0
    var frozen = false

    /** scroll to apply once the page we went back to has loaded (-1 = none) */
    var pendingScroll = -1

    fun canBack(): Boolean = stack.isNotEmpty()
    fun current(): String = curUrl

    private fun same(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        return a.trimEnd('/') == b.trimEnd('/')
    }

    private fun skippable(url: String): Boolean =
        url.isBlank() || url.startsWith("file:///android_asset/") || url == "about:blank"

    /** call when the page address changes (WebView doUpdateVisitedHistory) */
    fun committed(url: String, isReload: Boolean, now: Long, keepHost: String = "") {
        if (skippable(url) || isReload || same(url, curUrl)) return
        if (backing) {
            backing = false
            curUrl = url; curSince = now; gesture = false
            return
        }
        if (curUrl.isNotBlank()) {
            // quick moves inside x-search itself (search tabs, suggestions) are real steps, only hops to other sites can be ad bounces
            val own = keepHost.isNotEmpty() && Uri.parse(curUrl).host == keepHost
            val bounce = (now - curSince) < BOUNCE_MS && !gesture && !own
            if (!bounce && !same(stack.lastOrNull()?.url, curUrl)) stack.add(Entry(curUrl, scroll))
        }
        curUrl = url; curSince = now; gesture = false
        scroll = 0
        while (stack.size > MAX) stack.removeAt(0)
    }

    /** first page of a restored or new tab, so the first commit is not treated as a hop away from it */
    fun seed(url: String, now: Long) { curUrl = url; curSince = now - BOUNCE_MS }

    /** goes back one page; true when something was done */
    fun back(web: WebView, now: Long): Boolean {
        if (stack.isEmpty()) return false
        val e = stack.removeAt(stack.size - 1)
        backing = true
        pendingScroll = e.scroll
        var viaHistory = false
        try {
            val h = web.copyBackForwardList()
            val i = h.currentIndex
            if (i > 0 && same(h.getItemAtIndex(i - 1).url, e.url)) viaHistory = true
        } catch (_: Exception) { }
        if (viaHistory && web.canGoBack()) web.goBack() else web.loadUrl(e.url)
        return true
    }

    fun copyFrom(o: NavTrail) {
        stack.clear(); stack.addAll(o.stack)
        curUrl = o.curUrl; curSince = o.curSince
    }

    fun toJson(): JSONArray {
        val a = JSONArray()
        stack.takeLast(25).forEach { a.put(JSONObject().put("u", it.url).put("s", it.scroll)) }
        return a
    }

    fun load(a: JSONArray?) {
        stack.clear()
        if (a == null) return
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val u = o.optString("u")
            if (u.startsWith("http")) stack.add(Entry(u, o.optInt("s", 0)))
        }
    }

    companion object {
        /** a page you left again in less than this, without tapping, was an automatic hop (ad / redirect) */
        const val BOUNCE_MS = 1200L
        const val MAX = 60
    }
}
