package com.whitekid.xsearch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** What an APK file says about itself: its app name, icon, version and package. */
class ApkMeta(
    val pkg: String,
    val label: String,
    val version: String,
    val code: Long,
    val icon: Drawable?
)

object ApkReader {
    private val cache = HashMap<String, ApkMeta>()
    private val tried = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())

    private fun key(f: File): String = f.path + "|" + f.length()

    /** the app info if it was already read, otherwise null */
    fun peek(f: File): ApkMeta? = synchronized(this) { cache[key(f)] }

    /** reads the APK in the background (once) and calls onDone on the main thread when the info is ready */
    fun ensure(ctx: Context, f: File, onDone: () -> Unit) {
        val k = key(f)
        val first = synchronized(this) { !cache.containsKey(k) && tried.add(k) }
        if (!first) return
        val app = ctx.applicationContext
        Thread {
            val m = read(app, f)
            if (m != null) synchronized(this) { cache[k] = m }
            main.post { onDone() }
        }.start()
    }

    private fun read(ctx: Context, f: File): ApkMeta? {
        return try {
            val pm = ctx.packageManager
            val pi = pm.getPackageArchiveInfo(f.path, 0)
            val ai = pi?.applicationInfo
            if (pi == null || ai == null) {
                null
            } else {
                ai.sourceDir = f.path
                ai.publicSourceDir = f.path
                val label = ai.loadLabel(pm).toString()
                val icon: Drawable? = try { ai.loadIcon(pm) } catch (e: Exception) { null }
                ApkMeta(pi.packageName, label, pi.versionName ?: "", PackageInfoCompat.getLongVersionCode(pi), icon)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** version code of the app if it is installed on this phone, otherwise null */
    fun installedCode(ctx: Context, pkg: String): Long? {
        return try {
            PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(pkg, 0))
        } catch (e: Exception) {
            null
        }
    }
}

/** Loads a small picture (an app icon) from the web into an ImageView. */
object IconLoader {
    private val cache = android.util.LruCache<String, Bitmap>(80)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String, iv: ImageView, onLoaded: () -> Unit) {
        iv.tag = url
        val hit = cache.get(url)
        if (hit != null) {
            iv.setImageBitmap(hit)
            onLoaded()
            return
        }
        Thread {
            val bmp: Bitmap? = try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 10000
                c.inputStream.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
            if (bmp != null) {
                cache.put(url, bmp)
                main.post {
                    if (iv.tag == url) {
                        iv.setImageBitmap(bmp)
                        onLoaded()
                    }
                }
            }
        }.start()
    }
}
