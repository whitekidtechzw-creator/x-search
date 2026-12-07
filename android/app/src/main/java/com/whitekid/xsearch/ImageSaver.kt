package com.whitekid.xsearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * Data saver, in the spirit of Chrome's old "Lite mode": big photos on websites are shrunk to the size of the phone's
 * screen and re-saved as lossy WebP before they reach the page, which usually cuts image data by half or more.
 * The result is also kept on disk (a cache of at most ~80 MB), so a picture you already saw opens at once and costs no data.
 *
 * Only plain https GET requests for JPEG / PNG / WebP pictures are touched. Anything unusual (animations, SVG, transparent PNGs,
 * errors, redirects to other types) is left alone: this returns null and the web view loads the picture itself.
 */
object ImageSaver {
    private const val DIR = "xs-img"
    private const val MAX_BYTES = 6 * 1024 * 1024
    private const val MIN_BYTES = 14 * 1024          // smaller than this is not worth re-encoding
    private const val CACHE_LIMIT = 80L * 1024 * 1024
    private const val QUALITY = 55
    private val gate = Semaphore(3)                  // decoding is heavy: at most three pictures at once
    private val writes = AtomicInteger(0)
    private val EXT = setOf("jpg", "jpeg", "png", "webp", "jfif")

    @Volatile var savedBytes = 0L                    // how much data was saved since the app started (shown in settings)

    private fun dir(ctx: Context): File = File(ctx.cacheDir, DIR).also { it.mkdirs() }

    fun clear(ctx: Context) {
        try { dir(ctx).listFiles()?.forEach { it.delete() } } catch (_: Exception) { }
    }

    private fun key(url: String, w: Int): String {
        val d = MessageDigest.getInstance("SHA-1").digest("$w|$url".toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun wanted(r: WebResourceRequest): Boolean {
        if (r.method != "GET" || r.isForMainFrame || r.url.scheme != "https") return false
        val path = (r.url.path ?: "").lowercase()
        val ext = path.substringAfterLast('.', "")
        if (ext in EXT) return true
        // pictures without a file extension (image servers): trust the Accept header, but not for icons or video posters
        val accept = r.requestHeaders["Accept"] ?: r.requestHeaders["accept"] ?: ""
        return ext.isEmpty() && accept.startsWith("image/") && !accept.contains("svg") && !path.contains("favicon")
    }

    @Suppress("DEPRECATION")
    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP

    /** the picture type from the first bytes (cached files do not remember it) */
    private fun sniff(b: ByteArray): String = when {
        b.size > 3 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
        b.size > 3 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() -> "image/webp"
        else -> "image/jpeg"
    }

    private fun respond(bytes: ByteArray, mime: String): WebResourceResponse {
        val h = HashMap<String, String>()
        h["Access-Control-Allow-Origin"] = "*"
        h["Cache-Control"] = "max-age=86400"
        return WebResourceResponse(mime, null, 200, "OK", h, ByteArrayInputStream(bytes))
    }

    /** the smaller picture for this request, or null to let the web view load it normally */
    fun handle(ctx: Context, r: WebResourceRequest): WebResourceResponse? {
        if (!wanted(r)) return null
        val maxW = ctx.resources.displayMetrics.widthPixels.coerceIn(480, 1440)
        val url = r.url.toString()
        val f = File(dir(ctx), key(url, maxW))
        try {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < 14L * 86400_000L) {
                val cached = f.readBytes()
                return respond(cached, sniff(cached))
            }
        } catch (_: Exception) { }
        if (!gate.tryAcquire(2, java.util.concurrent.TimeUnit.SECONDS)) return null
        try {
            return fetchAndShrink(ctx, r, url, f, maxW)
        } catch (_: Throwable) {
            return null
        } finally {
            gate.release()
        }
    }

    private fun fetchAndShrink(ctx: Context, r: WebResourceRequest, url: String, f: File, maxW: Int): WebResourceResponse? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 12000
        c.instanceFollowRedirects = true
        // pass on what the page would have sent (referer, language, user agent), but never a Range or encoding header
        r.requestHeaders.forEach { (k, v) ->
            val lk = k.lowercase()
            if (lk != "range" && lk != "accept-encoding" && lk != "if-none-match" && lk != "if-modified-since" && lk != "cookie") c.setRequestProperty(k, v)
        }
        CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        if (c.responseCode != 200) { c.disconnect(); return null }
        val type = (c.contentType ?: "").lowercase().substringBefore(';').trim()
        if (type != "image/jpeg" && type != "image/jpg" && type != "image/png" && type != "image/webp") { c.disconnect(); return null }
        val len = c.contentLength
        if (len > MAX_BYTES) { c.disconnect(); return null }

        val buf = ByteArrayOutputStream(if (len > 0) len else 32 * 1024)
        c.inputStream.use { ins ->
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = ins.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
                if (buf.size() > MAX_BYTES) { c.disconnect(); return null }
            }
        }
        c.disconnect()
        val original = buf.toByteArray()

        // small pictures (icons, thumbnails) are served as they are
        if (original.size < MIN_BYTES) return respond(original, type)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return respond(original, type)

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = BitmapFactory.decodeByteArray(original, 0, original.size, opts) ?: return respond(original, type)
        // transparent pictures (logos, cut-outs) keep their original format so nothing turns black
        if (bmp.hasAlpha() && type == "image/png") { bmp.recycle(); return respond(original, type) }
        if (bmp.width > maxW) {
            val h = (bmp.height.toLong() * maxW / bmp.width).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bmp, maxW, h, true)
            if (scaled !== bmp) { bmp.recycle(); bmp = scaled }
        }
        val out = ByteArrayOutputStream(original.size / 2)
        val ok = bmp.compress(webp(), QUALITY, out)
        bmp.recycle()
        val small = out.toByteArray()
        if (!ok || small.isEmpty() || small.size >= original.size * 9 / 10) {
            // not worth it: remember the original so the next visit does not download it twice
            writeCache(ctx, f, original)
            return respond(original, type)
        }
        savedBytes += (original.size - small.size).toLong()
        writeCache(ctx, f, small)
        return respond(small, "image/webp")
    }

    private fun writeCache(ctx: Context, f: File, bytes: ByteArray) {
        try {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(f)
            if (writes.incrementAndGet() % 40 == 0) trim(ctx)
        } catch (_: Exception) { }
    }

    /** keeps the picture cache under the limit by removing the oldest files first */
    private fun trim(ctx: Context) {
        try {
            val files = dir(ctx).listFiles() ?: return
            var total = files.sumOf { it.length() }
            if (total <= CACHE_LIMIT) return
            for (x in files.sortedBy { it.lastModified() }) {
                total -= x.length()
                x.delete()
                if (total <= CACHE_LIMIT * 3 / 4) break
            }
        } catch (_: Exception) { }
    }
}
