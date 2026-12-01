package com.whitekid.xsearch

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.security.MessageDigest

/**
 * The Downloads screen: every download with its app name and icon, MB downloaded, speed,
 * Pause / Continue while it runs and Install (or Open / Update) when it is finished.
 */
class DownloadsActivity : AppCompatActivity(), DownloadEngine.Listener {

    companion object {
        fun intentFor(ctx: Context, act: String?, id: Long): Intent {
            val i = Intent(ctx, DownloadsActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (act != null) {
                i.putExtra("act", act)
                i.putExtra("id", id)
                i.data = Uri.parse("xsdl://item/$id/$act")
            }
            return i
        }
    }

    private lateinit var P: Pal
    private var BG = 0
    private var CARD = 0
    private var SUB = 0
    private var ACC = 0
    private var OK = 0
    private var BAD = 0
    private var GREY = 0
    private var TX = 0
    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var listBox: LinearLayout
    private lateinit var empty: TextView
    private lateinit var summary: TextView
    private val rows = LinkedHashMap<Long, Row>()
    private var pendingInstallId = -1L

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        DownloadEngine.init(applicationContext)
        P = Pal(this)
        BG = P.page; CARD = P.card; SUB = P.sub; ACC = P.acc; OK = P.ok; BAD = P.bad; GREY = P.track; TX = P.tx

        val back = TextView(this).apply {
            text = "\u2190"; setTextColor(TX); textSize = 22f; gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(12), 0)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Downloads"; setTextColor(TX); textSize = 19f
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER_VERTICAL
        }
        val add = TextView(this).apply {
            text = "+"; setTextColor(TX); textSize = 26f; gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { addLink() }
        }
        val more = TextView(this).apply {
            text = "\u22EE"; setTextColor(TX); textSize = 22f; gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(16), 0)
            setOnClickListener { showMore() }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(P.bar)
            addView(back, LinearLayout.LayoutParams(WRAP, MATCH))
            addView(title, LinearLayout.LayoutParams(0, MATCH, 1f))
            addView(add, LinearLayout.LayoutParams(WRAP, MATCH))
            addView(more, LinearLayout.LayoutParams(WRAP, MATCH))
        }

        summary = TextView(this).apply {
            setTextColor(SUB); textSize = 13f
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }
        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(24))
        }
        val scroll = ScrollView(this)
        scroll.addView(listBox, ViewGroup.LayoutParams(MATCH, WRAP))
        empty = TextView(this).apply {
            text = "No downloads yet\n\nApps and files you download in x-search show up here, with pause, continue and install."
            setTextColor(SUB); textSize = 15f; gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        val body = FrameLayout(this)
        body.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        body.addView(empty, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            addView(head, LinearLayout.LayoutParams(MATCH, dp(56)))
            addView(summary, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(body, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        setContentView(col)
        window.statusBarColor = P.bar
        window.navigationBarColor = BG
        WindowInsetsControllerCompat(window, col).apply {
            isAppearanceLightStatusBars = !P.dark
            isAppearanceLightNavigationBars = !P.dark
        }

        refresh()
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i == null) return
        val act = i.getStringExtra("act") ?: return
        val id = i.getLongExtra("id", -1L)
        i.removeExtra("act")
        val d = DownloadEngine.find(id) ?: return
        if (d.state == DlItem.COMPLETED) onPrimary(d)
        else if (act == "open") refresh()
    }

    override fun onStart() {
        super.onStart()
        DownloadEngine.addListener(this)
        refresh()
    }

    override fun onStop() {
        DownloadEngine.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // the "allow installs" settings page was closed: carry on with the install
        if (pendingInstallId != -1L && (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())) {
            val d = DownloadEngine.find(pendingInstallId)
            pendingInstallId = -1L
            if (d != null) installApk(d)
        }
        cleanInstalled()
        refresh()
    }

    override fun onDownloadsChanged() { refresh() }

    /** optional: delete the installer once the app is installed */
    private fun cleanInstalled() {
        if (!DownloadEngine.deleteAfterInstall) return
        for (d in DownloadEngine.list()) {
            if (d.state != DlItem.COMPLETED || !d.isApk || !d.installTried) continue
            val m = ApkReader.peek(DownloadEngine.fileOf(d)) ?: continue
            val have = ApkReader.installedCode(this, m.pkg) ?: continue
            if (have >= m.code) DownloadEngine.remove(d, true)
        }
    }

    // ---- the list ----
    private fun refresh() {
        if (!::listBox.isInitialized) return
        val list = DownloadEngine.list()
        val ids = list.map { it.id }
        if (ids != rows.keys.toList()) {
            val fresh = LinkedHashMap<Long, Row>()
            listBox.removeAllViews()
            for (d in list) {
                val r = rows[d.id] ?: Row()
                fresh[d.id] = r
                val lp = LinearLayout.LayoutParams(MATCH, WRAP)
                lp.setMargins(dp(12), dp(6), dp(12), dp(6))
                listBox.addView(r.card, lp)
            }
            rows.clear()
            rows.putAll(fresh)
        }
        for (d in list) rows[d.id]?.bind(d)

        empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        val running = list.count { it.active }
        val paused = list.count { it.state == DlItem.PAUSED }
        val failed = list.count { it.state == DlItem.FAILED }
        val finished = list.count { it.state == DlItem.COMPLETED }
        val used = list.sumOf { if (it.state == DlItem.COMPLETED) (if (it.total > 0) it.total else it.done) else it.done }
        val parts = ArrayList<String>()
        if (running > 0) parts.add("$running downloading")
        if (paused > 0) parts.add("$paused paused")
        if (failed > 0) parts.add("$failed failed")
        if (finished > 0) parts.add("$finished finished")
        summary.text = if (list.isEmpty()) "" else parts.joinToString(" \u00B7 ") + " \u00B7 " + Fmt.size(used) + " on this phone"
    }

    private fun pill(): TextView = TextView(this).apply {
        textSize = 14f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setPadding(dp(18), dp(9), dp(18), dp(9))
        setTextColor(Color.WHITE)
    }

    private fun paint(t: TextView, label: String, fill: Int) {
        t.text = label
        t.setTextColor(if (fill == GREY) TX else Color.WHITE)
        t.background = GradientDrawable().apply { setColor(fill); cornerRadius = dp(20).toFloat() }
    }

    /** one download card; its views are reused so buttons stay tappable while the numbers change */
    private inner class Row {
        var cur: DlItem? = null
        var iconKey = ""

        val card = LinearLayout(this@DownloadsActivity)
        val emoji = TextView(this@DownloadsActivity)
        val img = ImageView(this@DownloadsActivity)
        val title = TextView(this@DownloadsActivity)
        val sub = TextView(this@DownloadsActivity)
        val status = TextView(this@DownloadsActivity)
        val bar = ProgressBar(this@DownloadsActivity, null, android.R.attr.progressBarStyleHorizontal)
        val primary = pill()
        val secondary = pill()
        val menu = TextView(this@DownloadsActivity)

        init {
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(14), dp(14), dp(14), dp(12))
            card.background = GradientDrawable().apply { setColor(CARD); cornerRadius = dp(16).toFloat() }

            emoji.textSize = 28f
            emoji.gravity = Gravity.CENTER
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            val iconCell = FrameLayout(this@DownloadsActivity)
            iconCell.addView(emoji, FrameLayout.LayoutParams(MATCH, MATCH))
            iconCell.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))

            title.setTextColor(TX)
            title.textSize = 16f
            title.typeface = Typeface.DEFAULT_BOLD
            title.maxLines = 1
            title.ellipsize = android.text.TextUtils.TruncateAt.END
            sub.setTextColor(SUB)
            sub.textSize = 12f
            sub.maxLines = 1
            sub.ellipsize = android.text.TextUtils.TruncateAt.END
            status.setTextColor(TX)
            status.textSize = 13f
            status.setPadding(0, dp(4), 0, 0)

            val texts = LinearLayout(this@DownloadsActivity)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(title, LinearLayout.LayoutParams(MATCH, WRAP))
            texts.addView(sub, LinearLayout.LayoutParams(MATCH, WRAP))
            texts.addView(status, LinearLayout.LayoutParams(MATCH, WRAP))

            menu.text = "\u22EE"
            menu.setTextColor(SUB)
            menu.textSize = 20f
            menu.gravity = Gravity.CENTER
            menu.setPadding(dp(8), 0, 0, 0)

            val top = LinearLayout(this@DownloadsActivity)
            top.orientation = LinearLayout.HORIZONTAL
            val tl = LinearLayout.LayoutParams(dp(48), dp(48))
            tl.setMargins(0, 0, dp(12), 0)
            top.addView(iconCell, tl)
            top.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
            top.addView(menu, LinearLayout.LayoutParams(WRAP, dp(48)))
            card.addView(top, LinearLayout.LayoutParams(MATCH, WRAP))

            bar.max = 1000
            bar.progressTintList = ColorStateList.valueOf(ACC)
            bar.progressBackgroundTintList = ColorStateList.valueOf(GREY)
            bar.indeterminateTintList = ColorStateList.valueOf(ACC)
            val bl = LinearLayout.LayoutParams(MATCH, dp(6))
            bl.setMargins(0, dp(10), 0, dp(10))
            card.addView(bar, bl)

            val actions = LinearLayout(this@DownloadsActivity)
            actions.orientation = LinearLayout.HORIZONTAL
            actions.gravity = Gravity.END
            val pl = LinearLayout.LayoutParams(WRAP, WRAP)
            pl.setMargins(dp(8), 0, 0, 0)
            actions.addView(secondary, LinearLayout.LayoutParams(WRAP, WRAP))
            actions.addView(primary, pl)
            card.addView(actions, LinearLayout.LayoutParams(MATCH, WRAP))

            primary.setOnClickListener { cur?.let { onPrimary(it) } }
            secondary.setOnClickListener { cur?.let { onSecondary(it) } }
            menu.setOnClickListener { cur?.let { itemMenu(it) } }
            card.setOnClickListener { cur?.let { if (it.state == DlItem.COMPLETED) onPrimary(it) } }
        }

        fun bind(d: DlItem) {
            cur = d
            val f = DownloadEngine.fileOf(d)
            val done = d.state == DlItem.COMPLETED
            val meta: ApkMeta? = if (done && d.isApk) ApkReader.peek(f) else null
            if (done && d.isApk && meta == null && f.exists()) ApkReader.ensure(applicationContext, f) { refresh() }

            // name and icon: the real app name and icon once the APK is complete
            title.text = meta?.label ?: d.title.ifBlank { d.name }
            sub.text = (if (meta != null && meta.version.isNotBlank()) "v" + meta.version + " \u00B7 " else "") + d.name
            emoji.text = Fmt.emoji(d.name)
            val ic = meta?.icon
            if (ic != null) {
                img.setImageDrawable(ic)
                emoji.visibility = View.GONE
                iconKey = "apk"
            } else if (d.iconUrl.isNotBlank()) {
                if (iconKey != d.iconUrl) {
                    iconKey = d.iconUrl
                    img.setImageDrawable(null)
                    emoji.visibility = View.VISIBLE
                    IconLoader.load(d.iconUrl, img) { emoji.visibility = View.GONE }
                }
            } else {
                img.setImageDrawable(null)
                emoji.visibility = View.VISIBLE
                iconKey = ""
            }

            // progress bar
            if (done) {
                bar.visibility = View.GONE
            } else {
                bar.visibility = View.VISIBLE
                if (d.total > 0) {
                    if (bar.isIndeterminate) bar.isIndeterminate = false
                    bar.progress = (d.done * 1000 / d.total).toInt()
                } else if (d.state == DlItem.DOWNLOADING) {
                    if (!bar.isIndeterminate) bar.isIndeterminate = true
                } else {
                    if (bar.isIndeterminate) bar.isIndeterminate = false
                    bar.progress = 0
                }
            }

            // status text and buttons
            status.text = Fmt.status(d)
            status.setTextColor(if (d.state == DlItem.FAILED && !d.autoRetry) BAD else TX)
            secondary.visibility = View.VISIBLE
            when (d.state) {
                DlItem.DOWNLOADING, DlItem.QUEUED -> {
                    paint(primary, "Pause", ACC)
                    paint(secondary, "Cancel", GREY)
                }
                DlItem.PAUSED -> {
                    paint(primary, "Continue", ACC)
                    paint(secondary, "Cancel", GREY)
                }
                DlItem.FAILED -> {
                    paint(primary, "Continue", ACC)
                    paint(secondary, "Cancel", GREY)
                }
                else -> {
                    paint(secondary, "Delete", GREY)
                    if (d.isApk) {
                        val have = if (meta != null) ApkReader.installedCode(this@DownloadsActivity, meta.pkg) else null
                        if (meta != null && have != null && have >= meta.code) {
                            paint(primary, "Open", OK)
                            status.text = "Installed \u00B7 " + Fmt.size(if (d.total > 0) d.total else d.done)
                        } else if (meta != null && have != null) {
                            paint(primary, "Update", OK)
                            status.text = "Downloaded \u00B7 " + Fmt.size(d.total) + "\nA newer version than the one installed"
                        } else {
                            paint(primary, "Install", OK)
                            status.text = "Downloaded \u00B7 " + Fmt.size(if (d.total > 0) d.total else d.done) + "\nReady to install"
                        }
                    } else {
                        paint(primary, "Open", OK)
                    }
                }
            }
        }
    }

    // ---- button actions ----
    private fun cookieForUrl(u: String): String? = try {
        android.webkit.CookieManager.getInstance().getCookie(u)
    } catch (e: Exception) {
        null
    }

    private fun cookieFor(d: DlItem): String? = cookieForUrl(d.url)

    private fun onPrimary(d: DlItem) {
        when (d.state) {
            DlItem.DOWNLOADING, DlItem.QUEUED -> DownloadEngine.pause(d)
            DlItem.PAUSED, DlItem.FAILED -> DownloadEngine.resume(d, cookieFor(d))
            else -> {
                if (!DownloadEngine.fileOf(d).exists()) {
                    toast("The file is gone")
                    DownloadEngine.remove(d, false)
                } else if (d.isApk) {
                    apkAction(d)
                } else {
                    openFile(d)
                }
            }
        }
    }

    private fun onSecondary(d: DlItem) {
        val msg = if (d.state == DlItem.COMPLETED) "Delete " + d.name + " from this phone?" else "Cancel this download and remove the partial file?"
        AlertDialog.Builder(this)
            .setTitle(if (d.state == DlItem.COMPLETED) "Delete file?" else "Cancel download?")
            .setMessage(msg)
            .setPositiveButton(if (d.state == DlItem.COMPLETED) "Delete" else "Cancel download") { _, _ -> DownloadEngine.remove(d, true) }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun apkAction(d: DlItem) {
        val m = ApkReader.peek(DownloadEngine.fileOf(d))
        val have = if (m != null) ApkReader.installedCode(this, m.pkg) else null
        if (m != null && have != null && have >= m.code) {
            val launch = packageManager.getLaunchIntentForPackage(m.pkg)
            if (launch != null) startActivity(launch) else installApk(d)
        } else {
            installApk(d)
        }
    }

    private fun installApk(d: DlItem) {
        val f = DownloadEngine.fileOf(d)
        if (!f.exists()) {
            toast("The file is gone")
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingInstallId = d.id
            AlertDialog.Builder(this).setTitle("Allow installs from x-search")
                .setMessage("Android needs your permission once. Turn on \"Allow from this source\", then come back and the install continues.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel") { _, _ -> pendingInstallId = -1L }
                .show()
            return
        }
        d.installTried = true
        DownloadEngine.save()
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast("Couldn't start the installer")
        }
    }

    private fun openFile(d: DlItem) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", DownloadEngine.fileOf(d))
            startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, Fmt.mime(d))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast("No app can open this file")
        }
    }

    // ---- per-item menu ----
    private fun itemMenu(d: DlItem) {
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        fun item(l: String, a: () -> Unit) { labels.add(l); acts.add(a) }
        if (d.state == DlItem.COMPLETED) {
            item("Share file") { shareFile(d) }
            item("Details and SHA-256") { details(d) }
            if (Build.VERSION.SDK_INT >= 29) item("Save a copy to the Downloads folder") { saveCopy(d) }
            if (d.url.isNotBlank()) item("Download again") { again(d) }
            item("Remove from list (keep file)") { DownloadEngine.remove(d, false) }
        }
        if (d.url.isNotBlank()) item("Copy download link") { copyLink(d) }
        if (d.state != DlItem.COMPLETED) item("Cancel and delete") { onSecondary(d) }
        AlertDialog.Builder(this)
            .setTitle((ApkReader.peek(DownloadEngine.fileOf(d))?.label ?: d.title.ifBlank { d.name }).take(60))
            .setItems(labels.toTypedArray()) { _, i -> acts[i]() }
            .show()
    }

    private fun copyLink(d: DlItem) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("link", d.url))
        toast("Link copied")
    }

    private fun again(d: DlItem) {
        askNotifPermission()
        DownloadEngine.enqueue(d.url, d.name, d.mime, d.ua, d.referer, cookieFor(d), d.title, d.iconUrl)
        toast("Downloading again")
    }

    private fun shareFile(d: DlItem) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", DownloadEngine.fileOf(d))
            val send = Intent(Intent.ACTION_SEND).setType(Fmt.mime(d))
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, null))
        } catch (e: Exception) {
            toast("Couldn't share this file")
        }
    }

    private fun details(d: DlItem) {
        val f = DownloadEngine.fileOf(d)
        toast("Calculating SHA-256\u2026")
        Thread {
            val sha = try {
                val md = MessageDigest.getInstance("SHA-256")
                f.inputStream().use { ins ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        md.update(buf, 0, n)
                    }
                }
                md.digest().joinToString("") { String.format("%02x", it) }
            } catch (e: Exception) {
                "unavailable"
            }
            runOnUiThread {
                val m = ApkReader.peek(f)
                val sb = StringBuilder()
                if (m != null) sb.append("App: ").append(m.label).append("\nPackage: ").append(m.pkg).append("\nVersion: ").append(m.version).append("\n\n")
                sb.append("File: ").append(d.name).append("\nSize: ").append(Fmt.size(f.length()))
                if (d.url.isNotBlank()) sb.append("\nFrom: ").append(d.url.take(200))
                sb.append("\n\nSHA-256:\n").append(sha)
                AlertDialog.Builder(this).setTitle("Details").setMessage(sb.toString())
                    .setPositiveButton("Copy SHA-256") { _, _ ->
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("sha256", sha))
                        toast("Copied")
                    }
                    .setNegativeButton("Close", null).show()
            }
        }.start()
    }

    private fun saveCopy(d: DlItem) {
        val src = DownloadEngine.fileOf(d)
        Thread {
            val ok = try {
                val cv = ContentValues()
                cv.put(MediaStore.Downloads.DISPLAY_NAME, d.name)
                cv.put(MediaStore.Downloads.MIME_TYPE, Fmt.mime(d))
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/x-search")
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (uri == null) {
                    false
                } else {
                    val out = contentResolver.openOutputStream(uri)
                    if (out == null) {
                        false
                    } else {
                        out.use { o -> src.inputStream().use { it.copyTo(o) } }
                        true
                    }
                }
            } catch (e: Exception) {
                false
            }
            runOnUiThread { toast(if (ok) "Saved to Downloads/x-search" else "Couldn't save a copy") }
        }.start()
    }

    // ---- header menu ----
    private fun showMore() {
        val del = DownloadEngine.deleteAfterInstall
        val items = arrayOf(
            "Pause all",
            "Continue all",
            "Clear finished (keep files)",
            "Delete installer after installing: " + if (del) "on" else "off"
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> DownloadEngine.pauseAll()
                1 -> DownloadEngine.resumeAll()
                2 -> DownloadEngine.clearFinished()
                3 -> {
                    DownloadEngine.deleteAfterInstall = !del
                    toast(if (!del) "Installers are deleted after they are installed" else "Installers are kept")
                }
            }
        }.show()
    }

    private fun addLink() {
        val input = EditText(this)
        input.hint = "https://\u2026"
        input.setSingleLine()
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
            if (clip.startsWith("http://") || clip.startsWith("https://")) input.setText(clip)
        } catch (e: Exception) { }
        val pad = dp(20)
        val holder = FrameLayout(this)
        holder.setPadding(pad, dp(8), pad, 0)
        holder.addView(input, FrameLayout.LayoutParams(MATCH, WRAP))
        AlertDialog.Builder(this).setTitle("Download from a link").setView(holder)
            .setPositiveButton("Download") { _, _ ->
                val u = input.text.toString().trim()
                val sc = Uri.parse(u).scheme
                if (sc != "https" && sc != "http") {
                    toast("Enter a link that starts with https://")
                } else {
                    var name = URLUtil.guessFileName(u, null, null)
                    name = name.replace(Regex("[^A-Za-z0-9._ ()-]"), "_").take(100)
                    askNotifPermission()
                    DownloadEngine.enqueue(u, name, null, null, null, cookieForUrl(u), "", "")
                    toast("Downloading $name")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            try { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) } catch (e: Exception) { }
        }
    }
}
