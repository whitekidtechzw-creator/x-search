package com.whitekid.xsearch

import android.Manifest
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ScrollView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.json.JSONObject
import java.util.Locale

/**
 * x-search app: your x-search website in a full-screen app shell, plus things a web page can't do alone:
 * native voice search, share-to-search, "search with x-search" in the text menu, icon shortcuts,
 * pull to refresh, an offline screen, and location/microphone permissions that work inside the app.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var refresh: SwipeRefreshLayout
    private lateinit var bar: ProgressBar

    private val siteUrl: String = BuildConfig.SITE_URL.trimEnd('/')
    private val siteHost: String = Uri.parse(BuildConfig.SITE_URL).host ?: ""

    private var wantVoice = false
    private class Tab(val web: WebView, val sr: SwipeRefreshLayout) {
        var title = ""
        var url = ""
        var desktop = false
    }
    private val tabs = ArrayList<Tab>()
    private var curIdx = 0
    private lateinit var navBack: TextView
    private lateinit var navFwd: TextView
    private lateinit var navTabs: TextView
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var fullHolder: FrameLayout
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private lateinit var bstore: BrowserStore
    private var defaultUa = ""
    private val blocked = java.util.concurrent.atomic.AtomicInteger(0)
    private val desktopUa = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    private lateinit var browserBar: LinearLayout
    private lateinit var tabHost: FrameLayout
    private lateinit var barHost: TextView
    private val dlNames = HashMap<Long, String>()
    private var pendingInstall: File? = null
    private val ui = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var micRequest: PermissionRequest? = null
    private var geoOrigin: String? = null
    private var geoCallback: GeolocationPermissions.Callback? = null

    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCallback = null
    }

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) {
            web.evaluateJavascript("window.xsVoice && window.xsVoice(" + JSONObject.quote(text) + ")", null)
        }
    }

    private val micPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val req = micRequest
        micRequest = null
        if (req != null) {
            if (granted) req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) else req.deny()
        }
    }

    private val geoPermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val ok = res.values.any { it }
        geoCallback?.invoke(geoOrigin ?: "", ok, false)
        geoCallback = null
        geoOrigin = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bstore = BrowserStore(applicationContext)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        val root = FrameLayout(this)
        tabHost = root
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(3)))

        // top bar: only while you are on another website (inside the app): close, address, menu
        barHost = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; maxLines = 1; gravity = Gravity.CENTER_VERTICAL
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val closeBtn = TextView(this).apply {
            text = "\u2715"; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { backToSite() }
        }
        val topMenu = TextView(this).apply {
            text = "\u22EE"; setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { showMenu() }
        }
        browserBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#1F2023")); visibility = View.GONE
            addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(barHost, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(topMenu, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        // find-in-page bar
        findCount = TextView(this).apply { setTextColor(Color.LTGRAY); textSize = 13f; gravity = Gravity.CENTER; setPadding(dp(6), 0, dp(6), 0) }
        findInput = EditText(this).apply {
            hint = "Find in page"; setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); textSize = 15f
            maxLines = 1; inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null; setPadding(dp(14), 0, dp(8), 0)
            doAfterTextChanged { t ->
                val q = t?.toString() ?: ""
                if (q.isEmpty()) { web.clearMatches(); findCount.text = "" } else web.findAllAsync(q)
            }
            setOnEditorActionListener { _, _, _ -> web.findNext(true); true }
        }
        fun fbtn(label: String, f: () -> Unit) = TextView(this).apply {
            text = label; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0); setOnClickListener { f() }
        }
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#2A2B30")); visibility = View.GONE
            addView(findInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(findCount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u25B2") { web.findNext(false) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u25BC") { web.findNext(true) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u2715") { hideFind() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        // bottom navigation: back, forward, home, tabs, menu
        fun nbtn(label: String, f: () -> Unit) = TextView(this).apply {
            text = label; setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER; setOnClickListener { f() }
        }
        navBack = nbtn("\u2190") { if (web.canGoBack()) web.goBack() else Toast.makeText(this, "Nothing to go back to", Toast.LENGTH_SHORT).show() }
        navFwd = nbtn("\u2192") { if (web.canGoForward()) web.goForward() }
        val navHome = nbtn("\uD83C\uDFE0") { web.loadUrl("$siteUrl/") }
        navTabs = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setStroke(dp(2), Color.WHITE); cornerRadius = dp(6).toFloat() }
            setOnClickListener { showTabs() }
        }
        val tabsCell = FrameLayout(this).apply { addView(navTabs, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)) }
        val navMenu = nbtn("\u22EE") { showMenu() }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#1F2023"))
            listOf<View>(navBack, navFwd, navHome, tabsCell, navMenu).forEach {
                addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(browserBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        col.addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(findBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        col.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
        fullHolder = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        val frame = FrameLayout(this)
        frame.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(fullHolder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        ContextCompat.registerReceiver(this, dlReceiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED)

        addTab(null, true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    exitFullscreen()
                } else if (findBar.visibility == View.VISIBLE) {
                    hideFind()
                } else if (web.canGoBack()) {
                    web.goBack()
                } else if (tabs.size > 1) {
                    closeTab(curIdx)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else handleIntent(intent)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun tabOf(v: WebView?): Tab? = tabs.firstOrNull { it.web === v }

    // ---- tabs ----
    private fun newWebView(): WebView {
        val w = WebView(this)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setGeolocationEnabled(true)
        s.javaScriptCanOpenWindowsAutomatically = true
        s.setSupportMultipleWindows(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        if (defaultUa.isEmpty()) defaultUa = s.userAgentString + " XSearchApp/" + BuildConfig.VERSION_NAME
        s.userAgentString = defaultUa

        w.addJavascriptInterface(Bridge(), "XSApp")
        w.webViewClient = Client()
        w.webChromeClient = Chrome()

        // Downloads happen inside the app; .apk files are offered for install when they finish
        w.setDownloadListener { url, ua, disp, mime, _ ->
            val sc = Uri.parse(url).scheme
            if (sc == "http" || sc == "https") startDownload(url, ua, disp, mime, null) else openExternal(Uri.parse(url))
        }
        // Long-press a link: open / new tab / open in browser / copy / share
        w.setOnLongClickListener {
            val r = w.hitTestResult
            val link = if (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) r.extra else null
            if (link.isNullOrBlank()) {
                false
            } else {
                showLinkMenu(link)
                true
            }
        }
        w.setFindListener { active, total, _ -> findCount.text = if (total == 0) "0" else "${active + 1}/$total" }
        return w
    }

    private fun addTab(url: String?, switchTo: Boolean): Tab {
        val w = newWebView()
        val sr = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Color.parseColor("#6F5BFF"))
            addView(w, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnRefreshListener { w.reload() }
            setOnChildScrollUpCallback { _, _ -> w.scrollY > 0 }
        }
        val t = Tab(w, sr)
        tabs.add(t)
        if (switchTo) selectTab(tabs.size - 1) else updateTabCount()
        if (url != null) w.loadUrl(url)
        return t
    }

    private fun selectTab(i: Int) {
        if (i !in tabs.indices) return
        curIdx = i
        val t = tabs[i]
        if (::refresh.isInitialized) (refresh.parent as? ViewGroup)?.removeView(refresh)
        refresh = t.sr
        web = t.web
        (refresh.parent as? ViewGroup)?.removeView(refresh)
        tabHost.addView(refresh, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        bar.visibility = View.GONE
        updateBar(web.url)
        updateNav()
        updateTabCount()
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        val wasCur = i == curIdx
        if (i < curIdx) curIdx--
        (t.sr.parent as? ViewGroup)?.removeView(t.sr)
        t.sr.removeView(t.web)
        t.web.destroy()
        if (tabs.isEmpty()) {
            addTab("$siteUrl/", true)
            return
        }
        if (wasCur) selectTab(minOf(i, tabs.size - 1)) else updateTabCount()
    }

    private fun updateTabCount() { navTabs.text = tabs.size.toString() }

    private fun updateNav() {
        navBack.alpha = if (web.canGoBack()) 1f else 0.35f
        navFwd.alpha = if (web.canGoForward()) 1f else 0.35f
    }

    // ---- full-screen video ----
    private fun exitFullscreen() {
        customView?.let { fullHolder.removeView(it) }
        customView = null
        fullHolder.visibility = View.GONE
        customCb?.onCustomViewHidden()
        customCb = null
        WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
    }

    // ---- find in page ----
    private fun showFind() {
        findBar.visibility = View.VISIBLE
        findInput.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findInput, 0)
    }

    private fun hideFind() {
        findBar.visibility = View.GONE
        web.clearMatches()
        findInput.setText("")
        findCount.text = ""
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(findInput.windowToken, 0)
    }

    // ---- menu ----
    private fun showMenu() {
        val url = web.url ?: ""
        val isWeb = url.startsWith("http://") || url.startsWith("https://")
        val t = tabs[curIdx]
        val items = arrayOf(
            "New tab",
            "Find in page",
            if (t.desktop) "\u2713 Desktop site (tap for mobile)" else "Desktop site",
            if (isWeb && bstore.isBookmarked(url)) "\u2605 Remove bookmark" else "\u2606 Bookmark this page",
            "Bookmarks",
            "History",
            "Downloads",
            "Summarize this page (AI)",
            "Translate this page",
            "Share",
            "Open in browser",
            "Print / save as PDF",
            "Block ads & trackers: " + (if (bstore.adblock) "on (" + blocked.get() + " blocked)" else "off"),
            "About x-search"
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> addTab("$siteUrl/", true)
                1 -> showFind()
                2 -> {
                    t.desktop = !t.desktop
                    val st = web.settings
                    if (t.desktop) { st.userAgentString = desktopUa; st.useWideViewPort = true; st.loadWithOverviewMode = true }
                    else { st.userAgentString = defaultUa; st.useWideViewPort = false; st.loadWithOverviewMode = false }
                    web.reload()
                }
                3 -> if (isWeb) {
                    val on = bstore.toggleBookmark(web.title ?: "", url)
                    Toast.makeText(this, if (on) "Bookmarked" else "Bookmark removed", Toast.LENGTH_SHORT).show()
                }
                4 -> showBookmarks()
                5 -> showHistory()
                6 -> showDownloads()
                7 -> if (isWeb) addTab("$siteUrl/?q=" + Uri.encode("summarize $url"), true)
                8 -> if (isWeb) addTab("https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(url), true)
                9 -> if (isWeb) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))
                10 -> if (isWeb) openExternal(Uri.parse(url))
                11 -> try {
                    val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                    pm.print("x-search page", web.createPrintDocumentAdapter("x-search"), PrintAttributes.Builder().build())
                } catch (e: Exception) {
                    Toast.makeText(this, "Printing isn't available", Toast.LENGTH_SHORT).show()
                }
                12 -> {
                    bstore.adblock = !bstore.adblock
                    Toast.makeText(this, if (bstore.adblock) "Ad & tracker blocking on" else "Ad & tracker blocking off", Toast.LENGTH_SHORT).show()
                    web.reload()
                }
                13 -> AlertDialog.Builder(this).setTitle("x-search " + BuildConfig.VERSION_NAME)
                    .setMessage("Developed by Whitekid Techzw x Sancho Tech\n\nSearch, AI Mode, tabs, downloads and app installs in one app.")
                    .setPositiveButton("OK", null).show()
            }
        }.show()
    }

    private fun itemActions(item: BrowserStore.Item, bookmark: Boolean) {
        val title = item.title.ifBlank { item.url }.take(60)
        AlertDialog.Builder(this).setTitle(title)
            .setItems(arrayOf("Open", "Open in new tab", if (bookmark) "Delete bookmark" else "Copy link")) { _, w ->
                when (w) {
                    0 -> web.loadUrl(item.url)
                    1 -> addTab(item.url, true)
                    else -> if (bookmark) {
                        bstore.removeBookmark(item.url)
                        Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show()
                    } else {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("link", item.url))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                }
            }.show()
    }

    private fun showBookmarks() {
        val list = bstore.bookmarks()
        if (list.isEmpty()) {
            Toast.makeText(this, "No bookmarks yet. Menu > Bookmark this page", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Bookmarks")
            .setItems(list.map { it.title.ifBlank { it.url }.take(60) }.toTypedArray()) { _, i -> itemActions(list[i], true) }
            .setNegativeButton("Close", null).show()
    }

    private fun showHistory() {
        val list = bstore.history().take(100)
        if (list.isEmpty()) {
            Toast.makeText(this, "History is empty", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle("History")
            .setItems(list.map { it.title.ifBlank { it.url }.take(60) }.toTypedArray()) { _, i -> itemActions(list[i], false) }
            .setNeutralButton("Clear all") { _, _ -> bstore.clearHistory(); Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show() }
            .setNegativeButton("Close", null).show()
    }

    private fun showDownloads() {
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        val files = dir?.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(this, "No downloads yet", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Downloads")
            .setItems(files.map { it.name + "  (" + (it.length() / 1024) + " KB)" }.toTypedArray()) { _, i ->
                val f = files[i]
                val isApk = f.name.endsWith(".apk", true)
                AlertDialog.Builder(this).setTitle(f.name.take(60))
                    .setItems(arrayOf(if (isApk) "Install" else "Open", "Delete")) { _, w ->
                        if (w == 0) { if (isApk) installApk(f) else openFile(f) }
                        else { f.delete(); Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show() }
                    }.show()
            }
            .setNegativeButton("Close", null).show()
    }

    // ---- the tabs table: a grid of all open tabs ----
    private fun showTabs() {
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val rootV = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#121316")) }
        val title = TextView(this).apply { setTextColor(Color.WHITE); textSize = 20f; setPadding(dp(16), dp(16), dp(16), dp(8)) }
        fun tbtn(label: String, f: () -> Unit) = TextView(this).apply {
            text = label; setTextColor(Color.parseColor("#9C8CFF")); textSize = 16f
            setPadding(dp(14), dp(16), dp(14), dp(8)); setOnClickListener { f() }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(tbtn("+ New tab") { dlg.dismiss(); addTab("$siteUrl/", true) })
            addView(tbtn("Done") { dlg.dismiss() })
        }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(16)) }
        val scroll = ScrollView(this).apply { addView(grid) }
        rootV.addView(head)
        rootV.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        fun card(i: Int, t: Tab): View {
            val host = Uri.parse(t.web.url ?: "").host ?: ""
            val label = t.title.ifBlank { host.ifBlank { "New tab" } }
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(12))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1F2023")); cornerRadius = dp(14).toFloat()
                    if (i == curIdx) setStroke(dp(2), Color.parseColor("#6F5BFF"))
                }
                setOnClickListener { selectTab(i); dlg.dismiss() }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            top.addView(TextView(this).apply {
                text = host.ifBlank { "\u2014" }.removePrefix("www.").take(22); setTextColor(Color.parseColor("#9AA0A6")); textSize = 12f; maxLines = 1
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply {
                text = "\u2715"; setTextColor(Color.WHITE); textSize = 16f; setPadding(dp(10), 0, 0, dp(6))
                setOnClickListener { closeTab(i); dlg.dismiss(); if (tabs.size > 0) showTabs() }
            })
            c.addView(top)
            c.addView(TextView(this).apply {
                text = label.take(70); setTextColor(Color.WHITE); textSize = 15f; maxLines = 3
                minLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            return c
        }
        title.text = "Tabs (" + tabs.size + ")"
        var row: LinearLayout? = null
        tabs.forEachIndexed { i, t ->
            if (i % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row)
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
            row!!.addView(card(i, t), lp)
        }
        if (tabs.size % 2 == 1) row?.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
        dlg.setContentView(rootV)
        dlg.show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        pendingInstall?.let { f -> if (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()) { pendingInstall = null; installApk(f) } }
        web.onResume()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        try { unregisterReceiver(dlReceiver) } catch (_: Exception) {}
        tabs.forEach { it.sr.removeView(it.web); it.web.destroy() }
        super.onDestroy()
    }

    // ---- what the app was opened with: icon, shortcut, shared text, selected text, or a link ----
    private fun handleIntent(i: Intent?) {
        var target = siteUrl + "/"
        if (i == null) {
            web.loadUrl(target)
            return
        }
        when (i.action) {
            Intent.ACTION_SEND -> {
                val t = i.getStringExtra(Intent.EXTRA_TEXT)
                if (!t.isNullOrBlank()) target = siteUrl + "/?q=" + Uri.encode(t.trim().take(300))
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val t = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!t.isNullOrBlank()) target = siteUrl + "/?q=" + Uri.encode(t.trim().take(300))
            }
            Intent.ACTION_VIEW -> {
                val d = i.data
                if (d != null) {
                    if (d.scheme == "xsearch") {
                        when (d.host) {
                            "voice" -> wantVoice = true
                            "images", "videos", "news", "apps", "maps" -> target = siteUrl + "/?tab=" + d.host
                        }
                    } else if (d.host == siteHost) {
                        target = d.toString()
                    }
                }
            }
        }
        web.loadUrl(target)
    }

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun startVoice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to search")
        try {
            voiceLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No voice service found on this phone", Toast.LENGTH_LONG).show()
        }
    }

    private fun openExternal(u: Uri) {
        val scheme = u.scheme ?: return
        if (scheme !in listOf("http", "https", "mailto", "tel", "market")) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, u))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLinkMenu(link: String) {
        val scheme = Uri.parse(link).scheme
        if (scheme != "http" && scheme != "https") return
        val items = arrayOf("Open", "Open in new tab", "Open in browser", "Copy link", "Share link")
        AlertDialog.Builder(this)
            .setTitle(link.take(80))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> web.loadUrl(link)
                    1 -> addTab(link, true)
                    2 -> openExternal(Uri.parse(link))
                    3 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("link", link))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                    else -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
                }
            }
            .show()
    }

    // ---- in-app browsing bar ----
    private fun updateBar(url: String?) {
        val h = Uri.parse(url ?: "").host
        val external = url != null && (url.startsWith("http://") || url.startsWith("https://")) && h != null && h != siteHost
        browserBar.visibility = if (external) View.VISIBLE else View.GONE
        if (external) barHost.text = (if (url!!.startsWith("https://")) "\uD83D\uDD12 " else "\u26A0 ") + h!!.removePrefix("www.")
    }

    // ✕ on the bar: go back to the last x-search page in the history
    private fun backToSite() {
        val hist = web.copyBackForwardList()
        var i = hist.currentIndex - 1
        while (i >= 0) {
            if (Uri.parse(hist.getItemAtIndex(i).url ?: "").host == siteHost) {
                web.goBackOrForward(i - hist.currentIndex)
                return
            }
            i--
        }
        web.loadUrl("$siteUrl/")
    }

    // ---- downloads and installs inside the app ----
    private val dlReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            val id = i?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: return
            val name = dlNames.remove(id) ?: return
            onDownloaded(id, name)
        }
    }

    private fun startDownload(url: String, ua: String?, disp: String?, mime: String?, nameHint: String?) {
        var name = nameHint?.takeIf { it.isNotBlank() } ?: URLUtil.guessFileName(url, disp, mime)
        name = name.replace(Regex("[^A-Za-z0-9._ ()-]"), "_").take(100)
        val apk = name.endsWith(".apk", true) || mime == "application/vnd.android.package-archive"
        if (apk && !name.endsWith(".apk", true)) name += ".apk"
        val host = Uri.parse(url).host ?: ""
        val msg = name + "\nfrom " + host + if (apk) "\n\nInstall apps only from sources you trust. Android will ask you to confirm the install." else ""
        AlertDialog.Builder(this)
            .setTitle(if (apk) "Download and install app?" else "Download file?")
            .setMessage(msg)
            .setPositiveButton("Download") { _, _ -> enqueue(url, ua, name, mime) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun enqueue(url: String, ua: String?, name: String, mime: String?) {
        try {
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val r = DownloadManager.Request(Uri.parse(url))
                .setTitle(name).setDescription("x-search")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, name)
            if (!ua.isNullOrBlank()) r.addRequestHeader("User-Agent", ua)
            CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            if (name.endsWith(".apk", true)) r.setMimeType("application/vnd.android.package-archive")
            else if (!mime.isNullOrBlank()) r.setMimeType(mime)
            val id = dm.enqueue(r)
            dlNames[id] = name
            Toast.makeText(this, "Downloading $name\u2026", Toast.LENGTH_SHORT).show()
            watchProgress(dm, id)
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't start the download", Toast.LENGTH_LONG).show()
        }
    }

    // the thin bar at the top shows download progress
    private fun watchProgress(dm: DownloadManager, id: Long) {
        ui.post(object : Runnable {
            override fun run() {
                if (!dlNames.containsKey(id)) { bar.visibility = View.GONE; return }
                dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                    if (c.moveToFirst()) {
                        val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        if (total > 0) { bar.visibility = View.VISIBLE; bar.progress = (got * 100 / total).toInt() }
                    }
                }
                ui.postDelayed(this, 600)
            }
        })
    }

    private fun onDownloaded(id: Long, name: String) {
        bar.visibility = View.GONE
        val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var file: File? = null
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) {
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                if (st == DownloadManager.STATUS_SUCCESSFUL) {
                    val local = c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                    file = local?.let { File(Uri.parse(it).path ?: "") }
                }
            }
        }
        val f = file
        if (f == null || !f.exists()) {
            Toast.makeText(this, "Download failed: $name", Toast.LENGTH_LONG).show()
            return
        }
        if (name.endsWith(".apk", true)) {
            AlertDialog.Builder(this).setTitle("Downloaded").setMessage("Install $name now?")
                .setPositiveButton("Install") { _, _ -> installApk(f) }
                .setNegativeButton("Later", null).show()
        } else {
            AlertDialog.Builder(this).setTitle("Downloaded").setMessage(name)
                .setPositiveButton("Open") { _, _ -> openFile(f) }
                .setNegativeButton("Close", null).show()
        }
    }

    private fun installApk(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            pendingInstall = f
            AlertDialog.Builder(this).setTitle("Allow installs from x-search")
                .setMessage("Android needs your permission once. Turn on \"Allow from this source\", then come back and the install continues.")
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                }
                .setNegativeButton("Cancel") { _, _ -> pendingInstall = null }
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "Couldn't start the installer", Toast.LENGTH_LONG).show()
        }
    }

    private fun openFile(f: File) {
        try {
            val ext = MimeTypeMap.getFileExtensionFromUrl(f.name)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase()) ?: "*/*"
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show()
        }
    }

    // true only while the page on screen is your own x-search site (other sites must not use the app bridge)
    private fun onSite(): Boolean = Uri.parse(web.url ?: "").host == siteHost

    // ---- functions the website can call: window.XSApp.voice() / window.XSApp.share(title, url) ----
    inner class Bridge {
        @JavascriptInterface
        fun voice() {
            runOnUiThread { if (onSite()) startVoice() }
        }

        /** x-AI inside the app: runs the same providers as the server, so answers work even when the server's AI is down.
         *  The answer comes back through window.xsAiDone(id, json). key/base/model are optional (your own OpenAI-compatible key). */
        @JavascriptInterface
        fun ai(id: String?, cmd: String?, q: String?, key: String?, base: String?, model: String?) {
            val rid = id ?: return
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val asker = web
                Thread {
                    val out = try {
                        AiEngine.run(applicationContext, cmd ?: "ai", q ?: "", key, base, model)
                    } catch (e: Exception) {
                        JSONObject().put("error", "AI failed. Please try again.").toString()
                    }
                    runOnUiThread {
                        asker.evaluateJavascript("window.xsAiDone && window.xsAiDone(" + JSONObject.quote(rid) + "," + JSONObject.quote(out) + ")", null)
                    }
                }.start()
            }
        }

        /** download a file (e.g. an .apk from the in-page app store) inside the app; apks are offered for install when done */
        @JavascriptInterface
        fun download(url: String?, name: String?) {
            val u = url ?: return
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val sc = Uri.parse(u).scheme
                if (sc != "https" && sc != "http") return@runOnUiThread
                startDownload(u, null, null, null, name)
            }
        }

        /** the AI commands and models bundled in the app (JSON) */
        @JavascriptInterface
        fun models(): String = try { AiEngine.models(applicationContext) } catch (e: Exception) { "{}" }

        /** read an answer aloud; speak("") stops */
        @JavascriptInterface
        fun speak(text: String?) {
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val t = (text ?: "").trim().take(3900)
                if (t.isEmpty()) { tts?.stop(); return@runOnUiThread }
                fun say() { tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "xs") }
                if (tts == null) {
                    tts = TextToSpeech(applicationContext) { st ->
                        ttsReady = st == TextToSpeech.SUCCESS
                        if (ttsReady) { tts?.language = Locale.getDefault(); say() }
                    }
                } else if (ttsReady) say()
            }
        }

        @JavascriptInterface
        fun share(title: String?, url: String?) {
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, listOfNotNull(title, url).joinToString("\n"))
                startActivity(Intent.createChooser(send, null))
            }
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val u = request?.url ?: return true
            if (u.scheme == "file") return false
            // every web link opens inside the app; only mail / phone / store links go to other apps
            if (u.scheme == "https" || u.scheme == "http") return false
            openExternal(u)
            return true
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            if (!bstore.adblock) return null
            val r = request ?: return null
            if (r.isForMainFrame) return null
            val host = r.url.host ?: return null
            if (host == siteHost) return null
            if (Trackers.isTracker(host)) {
                blocked.incrementAndGet()
                return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
            }
            return null
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (view === web) updateNav()
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            tabOf(view)?.url = url ?: ""
            if (view === web) { updateBar(url); updateNav() }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            tabOf(view)?.let { it.url = url ?: ""; it.title = view?.title ?: "" }
            if (url != null && (url.startsWith("http://") || url.startsWith("https://")) && url.trimEnd('/') != siteUrl) {
                bstore.addHistory(view?.title ?: "", url)
            }
            if (view === web) { updateBar(url); updateNav() }
            refresh.isRefreshing = false
            if (wantVoice && url != null && url.startsWith(siteUrl)) {
                wantVoice = false
                startVoice()
            }
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            if (request != null && request.isForMainFrame) showOffline(view, request.url.toString())
        }

        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
            if (request != null && request.isForMainFrame && (errorResponse?.statusCode ?: 0) >= 500) {
                showOffline(view, request.url.toString())
            }
        }

        private fun showOffline(view: WebView?, failed: String) {
            if (failed.startsWith("file:")) return
            refresh.isRefreshing = false
            view?.loadUrl("file:///android_asset/offline.html?u=" + Uri.encode(failed))
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onReceivedTitle(view: WebView?, title: String?) {
            tabOf(view)?.title = title ?: ""
        }

        // links that ask for a new window (target=_blank) open as a new tab, but only after a real tap
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            val msg = resultMsg ?: return false
            if (!isUserGesture) return false
            val t = addTab(null, true)
            val transport = msg.obj as WebView.WebViewTransport
            transport.webView = t.web
            msg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView?) {
            val i = tabs.indexOfFirst { it.web === window }
            if (i >= 0 && tabs.size > 1) closeTab(i)
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null) return
            if (customView != null) { callback?.onCustomViewHidden(); return }
            customView = view
            customCb = callback
            fullHolder.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            fullHolder.visibility = View.VISIBLE
            val c = WindowInsetsControllerCompat(window, window.decorView)
            c.hide(WindowInsetsCompat.Type.systemBars())
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        override fun onHideCustomView() {
            exitFullscreen()
        }

        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            bar.progress = newProgress
            bar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            val o = origin ?: return
            val cb = callback ?: return
            if (Uri.parse(o).host != siteHost) {
                cb.invoke(o, false, false)
                return
            }
            if (hasPerm(Manifest.permission.ACCESS_FINE_LOCATION) || hasPerm(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                cb.invoke(o, true, false)
            } else {
                geoOrigin = o
                geoCallback = cb
                geoPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            val req = request ?: return
            runOnUiThread {
                val wantsMic = req.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                if (req.origin.host != siteHost || !wantsMic) {
                    req.deny()
                } else if (hasPerm(Manifest.permission.RECORD_AUDIO)) {
                    req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    micRequest = req
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: WebChromeClient.FileChooserParams?
        ): Boolean {
            val cb = filePathCallback ?: return false
            val params = fileChooserParams ?: return false
            fileCallback?.onReceiveValue(null)
            fileCallback = cb
            return try {
                fileLauncher.launch(params.createIntent())
                true
            } catch (e: Exception) {
                fileCallback = null
                false
            }
        }
    }
}
