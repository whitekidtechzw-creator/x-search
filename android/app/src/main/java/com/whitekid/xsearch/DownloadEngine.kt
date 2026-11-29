package com.whitekid.xsearch

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/** One download: what it is, how far it got, and what state it is in. */
class DlItem(
    val id: Long,
    val url: String,
    var name: String,
    var mime: String,
    val title: String,
    val iconUrl: String,
    val created: Long
) {
    companion object {
        const val QUEUED = 0
        const val DOWNLOADING = 1
        const val PAUSED = 2
        const val COMPLETED = 3
        const val FAILED = 4
    }

    @Volatile var ua: String = ""
    @Volatile var referer: String = ""
    @Volatile var cookie: String = ""
    @Volatile var total: Long = -1L
    @Volatile var done: Long = 0L
    @Volatile var state: Int = QUEUED
    @Volatile var error: String = ""
    @Volatile var etag: String = ""
    @Volatile var finished: Long = 0L
    @Volatile var installTried: Boolean = false
    @Volatile var speed: Long = 0L
    @Volatile var retries: Int = 0
    @Volatile var autoRetry: Boolean = false
    @Volatile var runId: Int = 0
    @Volatile var conn: HttpURLConnection? = null
    val lock = Any()

    val isApk: Boolean get() = name.endsWith(".apk", true)
    val active: Boolean get() = state == QUEUED || state == DOWNLOADING
}

/** Text helpers shared by the Downloads screen, the progress strip and the notifications. */
object Fmt {
    fun size(n: Long): String {
        if (n < 0) return "?"
        if (n < 1024) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun eta(sec: Long): String {
        if (sec < 60) return "$sec s left"
        if (sec < 3600) return "${sec / 60} min left"
        return "${sec / 3600} h ${(sec % 3600) / 60} min left"
    }

    fun pct(d: DlItem): Int {
        if (d.total <= 0) return 0
        val p = (d.done * 100 / d.total).toInt()
        return if (p < 0) 0 else if (p > 100) 100 else p
    }

    /** "12.4 MB of 48.0 MB (26%)" */
    fun amount(d: DlItem): String =
        if (d.total > 0) size(d.done) + " of " + size(d.total) + " (" + pct(d) + "%)" else size(d.done) + " downloaded"

    fun speedPart(d: DlItem): String {
        if (d.speed <= 0) return "Connecting\u2026"
        var s = size(d.speed) + "/s"
        if (d.total > 0 && d.total > d.done) s += " \u00B7 " + eta((d.total - d.done) / d.speed)
        return s
    }

    /** two-line status for the Downloads screen */
    fun status(d: DlItem): String = when (d.state) {
        DlItem.DOWNLOADING -> amount(d) + "\n" + speedPart(d)
        DlItem.QUEUED -> "Waiting to start\u2026" + if (d.done > 0) "\n" + amount(d) else ""
        DlItem.PAUSED -> "Paused\n" + amount(d)
        DlItem.FAILED ->
            (if (d.autoRetry) "Connection lost \u2013 will continue when you're back online" else "Failed: " + d.error) + "\n" + amount(d)
        else -> "Downloaded \u00B7 " + size(if (d.total > 0) d.total else d.done)
    }

    /** one line for the strip above the navigation bar */
    fun shortLine(d: DlItem): String = when (d.state) {
        DlItem.DOWNLOADING -> amount(d) + if (d.speed > 0) " \u00B7 " + size(d.speed) + "/s" else ""
        DlItem.QUEUED -> "Waiting to start\u2026"
        DlItem.PAUSED -> "Paused \u00B7 " + amount(d)
        DlItem.FAILED -> (if (d.autoRetry) "Connection lost" else "Failed") + " \u00B7 " + amount(d)
        else -> "Download complete \u00B7 " + size(if (d.total > 0) d.total else d.done)
    }

    fun mime(d: DlItem): String {
        if (d.mime.isNotBlank() && d.mime != "application/octet-stream") return d.mime
        if (d.isApk) return "application/vnd.android.package-archive"
        val ext = d.name.substringAfterLast('.', "").lowercase(Locale.US)
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    fun emoji(name: String): String {
        val e = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (e) {
            "apk" -> "\uD83D\uDCE6"
            "pdf" -> "\uD83D\uDCD5"
            "jpg", "jpeg", "png", "gif", "webp", "bmp" -> "\uD83D\uDDBC\uFE0F"
            "mp4", "mkv", "webm", "mov", "3gp", "avi" -> "\uD83C\uDFAC"
            "mp3", "m4a", "wav", "ogg", "flac", "aac" -> "\uD83C\uDFB5"
            "zip", "rar", "7z", "tar", "gz" -> "\uD83D\uDDDC\uFE0F"
            else -> "\uD83D\uDCC4"
        }
    }
}

/**
 * Downloads that live inside x-search: they can be paused and continued (HTTP range requests),
 * survive the app being closed, retry on their own when the connection comes back, and are listed
 * on the Downloads screen. A foreground service keeps them alive in the background.
 */
object DownloadEngine {
    interface Listener {
        fun onDownloadsChanged()
    }

    private class HttpFail(val code: Int) : IOException("Server replied $code")
    private class Fatal(msg: String) : IOException(msg)

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36 XSearchApp"

    private lateinit var app: Context
    private var inited = false
    private val mu = Any()
    private val items = ArrayList<DlItem>()
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val listeners = CopyOnWriteArraySet<Listener>()
    private var firePending = false
    private var lastSave = 0L
    private var nextId = System.currentTimeMillis()

    private val fireRunner = Runnable {
        synchronized(mu) { firePending = false }
        for (l in listeners) l.onDownloadsChanged()
    }

    // ---- setup ----
    fun init(ctx: Context) {
        synchronized(mu) {
            if (inited) return
            inited = true
            app = ctx.applicationContext
            load()
        }
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    main.post { resumeAfterNetwork() }
                }
            })
        } catch (e: Exception) { /* auto-continue just won't trigger */ }
    }

    fun addListener(l: Listener) { listeners.add(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    var deleteAfterInstall: Boolean
        get() = prefs().getBoolean("delete_after_install", false)
        set(v) { prefs().edit().putBoolean("delete_after_install", v).apply() }

    private fun prefs() = app.getSharedPreferences("xs_downloads", Context.MODE_PRIVATE)

    fun dir(): File {
        val d = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(app.filesDir, "downloads")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun fileOf(d: DlItem): File = File(dir(), d.name)
    private fun partOf(d: DlItem): File = File(dir(), d.name + ".part")

    // ---- reading the list ----
    fun list(): List<DlItem> = synchronized(mu) { ArrayList(items) }
    fun find(id: Long): DlItem? = synchronized(mu) { items.firstOrNull { it.id == id } }
    fun active(): List<DlItem> = synchronized(mu) { items.filter { it.active } }
    fun activeCount(): Int = synchronized(mu) { items.count { it.active } }

    // ---- starting downloads ----
    fun enqueue(
        url: String, name: String, mime: String?, ua: String?, referer: String?, cookie: String?,
        title: String?, iconUrl: String?
    ): DlItem {
        val d = synchronized(mu) {
            val n = uniqueName(name)
            val m = if (n.endsWith(".apk", true)) "application/vnd.android.package-archive" else (mime ?: "")
            val x = DlItem(nextId++, url, n, m, title ?: "", iconUrl ?: "", System.currentTimeMillis())
            x.ua = if (ua.isNullOrBlank()) DEFAULT_UA else ua
            x.referer = referer ?: ""
            x.cookie = cookie ?: ""
            items.add(0, x)
            x
        }
        persist()
        start(d)
        return d
    }

    private fun uniqueName(name: String): String {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = name
        var i = 1
        while (taken(n)) {
            n = "$base ($i)$ext"
            i++
        }
        return n
    }

    private fun taken(n: String): Boolean =
        File(dir(), n).exists() || File(dir(), "$n.part").exists() || items.any { it.name == n }

    private fun start(d: DlItem) {
        val run = synchronized(mu) {
            d.state = DlItem.QUEUED
            d.error = ""
            d.autoRetry = false
            d.runId = d.runId + 1
            d.runId
        }
        submit(d, run)
    }

    private fun submit(d: DlItem, run: Int) {
        pool.execute {
            try {
                synchronized(d.lock) { work(d, run) }
            } catch (e: Throwable) {
                failNow(d, run, e)
            }
        }
        kickService()
        fire(true)
    }

    // ---- controls ----
    fun pause(d: DlItem) {
        synchronized(mu) {
            if (!d.active) return
            d.state = DlItem.PAUSED
            d.speed = 0
            d.autoRetry = false
            d.runId = d.runId + 1
        }
        kill(d)
        persist()
        fire(true)
    }

    /** continue a paused or failed download from where it stopped */
    fun resume(d: DlItem, freshCookie: String? = null) {
        synchronized(mu) {
            if (d.active || d.state == DlItem.COMPLETED) return
            if (!freshCookie.isNullOrBlank()) d.cookie = freshCookie
            d.retries = 0
        }
        start(d)
        persist()
    }

    fun pauseAll() { for (d in list()) if (d.active) pause(d) }
    fun resumeAll() { for (d in list()) if (d.state == DlItem.PAUSED || d.state == DlItem.FAILED) resume(d) }

    /** forget the download; deleteFile also removes the finished file or the unfinished part */
    fun remove(d: DlItem, deleteFile: Boolean) {
        synchronized(mu) {
            items.remove(d)
            d.runId = d.runId + 1
            if (d.active) d.state = DlItem.PAUSED
        }
        kill(d)
        persist()
        fire(true)
        Notif.cancelDone(app, d)
        if (deleteFile) {
            Thread {
                synchronized(d.lock) {
                    try { File(dir(), d.name).delete() } catch (e: Exception) { }
                    try { File(dir(), d.name + ".part").delete() } catch (e: Exception) { }
                }
            }.start()
        }
    }

    fun clearFinished() {
        for (d in list()) if (d.state == DlItem.COMPLETED) remove(d, false)
    }

    fun save() { persist() }

    private fun kill(d: DlItem) {
        val c = d.conn
        if (c != null) Thread { try { c.disconnect() } catch (e: Exception) { } }.start()
    }

    // ---- the worker ----
    private fun work(d: DlItem, run: Int) {
        synchronized(mu) {
            if (d.runId != run || d.state != DlItem.QUEUED) return
            d.state = DlItem.DOWNLOADING
        }
        fire(true)
        val part = partOf(d)
        var raf: RandomAccessFile? = null
        try {
            val resumeFrom = if (part.exists()) part.length() else 0L
            var target = d.url
            var hops = 0
            var c = open(target, d, resumeFrom)
            d.conn = c
            var code = c.responseCode
            while (code in 300..399 && code != 304 && hops < 8) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Bad redirect")
                target = URL(URL(target), loc).toString()
                c.disconnect()
                hops++
                c = open(target, d, resumeFrom)
                d.conn = c
                code = c.responseCode
            }
            if (d.runId != run) return

            if (code == 416) {
                // asked to continue from the end: either it is already complete, or the file changed
                val tot = (c.getHeaderField("Content-Range") ?: "").substringAfter("/", "").trim().toLongOrNull() ?: -1L
                if (resumeFrom > 0 && tot == resumeFrom) {
                    d.total = tot
                    d.done = resumeFrom
                    complete(d, run, part)
                    return
                }
                try { part.delete() } catch (e: Exception) { }
                d.done = 0
                d.etag = ""
                throw IOException("Restarting download")
            }
            if (code != 200 && code != 206) throw HttpFail(code)

            val ctype = c.contentType ?: ""
            if (d.isApk && ctype.startsWith("text/html", true)) {
                throw Fatal("This link opens a web page, not an app file (APK).")
            }

            var start = 0L
            if (code == 206) {
                val m = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)").find(c.getHeaderField("Content-Range") ?: "")
                if (m != null) {
                    start = m.groupValues[1].toLong()
                    d.total = m.groupValues[3].toLongOrNull() ?: -1L
                } else {
                    start = resumeFrom
                    d.total = if (c.contentLengthLong >= 0) resumeFrom + c.contentLengthLong else -1L
                }
            } else {
                d.total = c.contentLengthLong
            }
            if (start > resumeFrom) {
                try { part.delete() } catch (e: Exception) { }
                d.done = 0
                throw IOException("Restarting download")
            }
            val etag = c.getHeaderField("ETag") ?: ""
            if (etag.isNotEmpty()) d.etag = etag

            if (d.total > 0) {
                val need = d.total - start
                if (dir().usableSpace < need + 8L * 1024 * 1024) throw Fatal("Not enough free storage space.")
            }

            raf = RandomAccessFile(part, "rw")
            raf.setLength(start)
            raf.seek(start)
            d.done = start
            persist()

            val input = c.inputStream
            val buf = ByteArray(64 * 1024)
            var lastT = SystemClock.elapsedRealtime()
            var lastB = d.done
            while (true) {
                if (d.runId != run) return
                val n = input.read(buf)
                if (n < 0) break
                raf.write(buf, 0, n)
                d.done = d.done + n
                val now = SystemClock.elapsedRealtime()
                if (now - lastT >= 500) {
                    val inst = (d.done - lastB) * 1000 / (now - lastT)
                    d.speed = if (d.speed == 0L) inst else (d.speed * 6 + inst * 4) / 10
                    lastT = now
                    lastB = d.done
                    d.retries = 0
                    fire(false)
                    persistSoon()
                }
            }
            if (d.total > 0 && d.done < d.total) throw IOException("Connection closed early")
            raf.close()
            raf = null
            complete(d, run, part)
        } catch (e: Exception) {
            failNow(d, run, e)
        } finally {
            try { raf?.close() } catch (e: Exception) { }
            val cc = d.conn
            d.conn = null
            if (cc != null) try { cc.disconnect() } catch (e: Exception) { }
        }
    }

    private fun complete(d: DlItem, run: Int, part: File) {
        val dest = File(dir(), d.name)
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) throw IOException("Couldn't save the file")
        if (d.isApk && app.packageManager.getPackageArchiveInfo(dest.path, 0) == null) {
            dest.delete()
            d.done = 0
            throw Fatal("The file isn't a valid app (APK). The link may point to a web page.")
        }
        var ok = false
        synchronized(mu) {
            if (d.runId == run) {
                d.state = DlItem.COMPLETED
                d.done = dest.length()
                d.total = dest.length()
                d.finished = System.currentTimeMillis()
                d.speed = 0
                d.error = ""
                ok = true
            }
        }
        persist()
        fire(true)
        if (ok) Notif.done(app, d)
    }

    private fun failNow(d: DlItem, run: Int, e: Throwable) {
        if (d.runId != run) return // paused or removed on purpose
        val msg = describe(e)
        val permanent = e is Fatal ||
            (e is HttpFail && e.code in 400..499 && e.code != 408 && e.code != 429) ||
            (e.message ?: "").contains("Cleartext", true)
        var changed = false
        synchronized(mu) {
            if (d.runId == run) {
                d.state = DlItem.FAILED
                d.error = msg
                d.autoRetry = !permanent
                d.speed = 0
                changed = true
            }
        }
        if (!changed) return
        persist()
        fire(true)
        if (!permanent) scheduleRetry(d)
    }

    private fun describe(e: Throwable): String {
        val m = e.message ?: ""
        if (m.contains("Cleartext", true)) return "Plain http:// downloads are blocked for safety. Use the https:// link."
        return when (e) {
            is HttpFail -> if (e.code == 404) "File not found (404)" else if (e.code == 403) "Access denied (403)" else "Server replied ${e.code}"
            is UnknownHostException -> "No internet connection"
            is SocketTimeoutException -> "Connection timed out"
            is ConnectException -> "Couldn't reach the server"
            is javax.net.ssl.SSLException -> "Secure connection failed"
            else -> if (m.isNotBlank()) m else "Download error"
        }
    }

    private fun scheduleRetry(d: DlItem) {
        if (d.retries >= 5) return
        d.retries = d.retries + 1
        val delay = 2500L * d.retries
        main.postDelayed({
            if (d.state == DlItem.FAILED && d.autoRetry) resume(d)
        }, delay)
    }

    private fun resumeAfterNetwork() {
        for (d in list()) {
            if (d.state == DlItem.FAILED && d.autoRetry) {
                d.retries = 0
                resume(d)
            }
        }
    }

    private fun open(target: String, d: DlItem, from: Long): HttpURLConnection {
        val c = URL(target).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 20000
        c.readTimeout = 20000
        c.requestMethod = "GET"
        c.setRequestProperty("User-Agent", if (d.ua.isBlank()) DEFAULT_UA else d.ua)
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Encoding", "identity")
        if (d.referer.isNotBlank()) c.setRequestProperty("Referer", d.referer)
        if (d.cookie.isNotBlank() && URL(target).host == URL(d.url).host) c.setRequestProperty("Cookie", d.cookie)
        if (from > 0) {
            c.setRequestProperty("Range", "bytes=$from-")
            if (d.etag.isNotBlank() && !d.etag.startsWith("W/")) c.setRequestProperty("If-Range", d.etag)
        }
        return c
    }

    // ---- notifying the screens ----
    private fun fire(now: Boolean) {
        synchronized(mu) {
            if (firePending && !now) return
            firePending = true
        }
        main.postDelayed(fireRunner, if (now) 0L else 250L)
    }

    private fun kickService() {
        if (activeCount() == 0) return
        try {
            ContextCompat.startForegroundService(app, Intent(app, DownloadService::class.java))
        } catch (e: Exception) { /* not allowed while in the background; the download still runs */ }
    }

    // ---- saving the list ----
    private fun persistSoon() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSave < 3000) return
        persist()
    }

    private fun persist() {
        val a = JSONArray()
        synchronized(mu) {
            lastSave = SystemClock.elapsedRealtime()
            for (d in items) {
                a.put(
                    JSONObject()
                        .put("i", d.id).put("u", d.url).put("n", d.name).put("m", d.mime)
                        .put("t", d.title).put("ic", d.iconUrl).put("c", d.created)
                        .put("tot", d.total).put("done", d.done).put("st", d.state)
                        .put("err", d.error).put("etag", d.etag).put("fin", d.finished)
                        .put("ins", d.installTried).put("ua", d.ua).put("ref", d.referer)
                )
            }
        }
        prefs().edit().putString("items", a.toString()).apply()
    }

    private fun load() {
        try {
            val a = JSONArray(prefs().getString("items", "[]"))
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                val d = DlItem(
                    o.optLong("i"), o.optString("u"), o.optString("n"), o.optString("m"),
                    o.optString("t"), o.optString("ic"), o.optLong("c")
                )
                d.total = o.optLong("tot", -1L)
                d.done = o.optLong("done", 0L)
                d.state = o.optInt("st", DlItem.PAUSED)
                d.error = o.optString("err")
                d.etag = o.optString("etag")
                d.finished = o.optLong("fin")
                d.installTried = o.optBoolean("ins")
                d.ua = o.optString("ua")
                d.referer = o.optString("ref")
                if (d.id >= nextId) nextId = d.id + 1
                if (d.state == DlItem.QUEUED || d.state == DlItem.DOWNLOADING) d.state = DlItem.PAUSED
                if (d.state == DlItem.COMPLETED) {
                    if (!File(dir(), d.name).exists()) continue // deleted outside the app
                } else {
                    val p = File(dir(), d.name + ".part")
                    d.done = if (p.exists()) p.length() else 0L
                }
                items.add(d)
            }
        } catch (e: Exception) { /* start with an empty list */ }

        // files downloaded by older versions of the app show up as finished downloads too
        try {
            val known = items.map { it.name }.toSet()
            val files = dir().listFiles() ?: emptyArray()
            for (f in files) {
                if (!f.isFile || f.name.endsWith(".part") || f.name in known) continue
                val d = DlItem(nextId++, "", f.name, "", "", "", f.lastModified())
                d.state = DlItem.COMPLETED
                d.done = f.length()
                d.total = f.length()
                d.finished = f.lastModified()
                items.add(d)
            }
        } catch (e: Exception) { }
        items.sortByDescending { it.created }
    }
}
