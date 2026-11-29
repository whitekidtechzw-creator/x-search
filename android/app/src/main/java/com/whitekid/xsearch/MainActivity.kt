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
import android.webkit.WebStorage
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
class MainActivity : AppCompatActivity(), DownloadEngine.Listener {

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
    private lateinit var dlStrip: LinearLayout
    private lateinit var stripTitle: TextView
    private lateinit var stripInfo: TextView
    private lateinit var stripBtn: TextView
    private lateinit var stripBar: ProgressBar
    private var stripItem: DlItem? = null
    private val stripHidden = HashSet<Long>()
    private val sessionStart = System.currentTimeMillis()
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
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
        if (android.os.Build.VERSION.SDK_INT >= 24) {
            android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest?): WebResourceResponse? {
                    val r = request ?: return null
                    return if (r.url.host == siteHost) serveSite(r) else null
                }
            })
        }
        DownloadEngine.init(applicationContext)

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
        browserBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#1F2023")); visibility = View.GONE
            addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(barHost, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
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

        // navigation bar (now at the top): back, forward, home, tabs, menu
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
        val navMenu = nbtn("\u2630") { showMenu() }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#1F2023"))
            listOf<View>(navBack, navFwd, navHome, tabsCell, navMenu).forEach {
                addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }

        // download strip: the app being downloaded, MB so far, Pause / Continue, and Install when it is done
        stripTitle = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; maxLines = 1; typeface = android.graphics.Typeface.DEFAULT_BOLD
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        stripInfo = TextView(this).apply {
            setTextColor(Color.parseColor("#B8BCC6")); textSize = 12f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        stripBtn = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { onStripButton() }
        }
        val stripClose = TextView(this).apply {
            text = "\u2715"; setTextColor(Color.parseColor("#B8BCC6")); textSize = 16f; gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(4), 0)
            setOnClickListener { stripItem?.let { stripHidden.add(it.id) }; updateStrip() }
        }
        stripBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#8B5CF6"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#3A3C43"))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#8B5CF6"))
        }
        val stripTexts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(stripTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(stripInfo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val stripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(stripTexts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(stripBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(stripClose, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))
        }
        dlStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#2A2B30"))
            setPadding(dp(14), dp(8), dp(8), dp(8))
            visibility = View.GONE
            addView(stripRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(stripBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(6) })
            setOnClickListener { startActivity(Intent(this@MainActivity, DownloadsActivity::class.java)) }
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
        col.addView(browserBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        col.addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(dlStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(findBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        fullHolder = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        val frame = FrameLayout(this)
        frame.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(fullHolder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)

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
        // Long-press a link: open / new tab / browser / copy / download / share. Long-press an image: save it.
        w.setOnLongClickListener {
            val r = w.hitTestResult
            val ex = r.extra
            if (ex.isNullOrBlank()) {
                false
            } else if (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                showLinkMenu(ex)
                true
            } else if (r.type == WebView.HitTestResult.IMAGE_TYPE) {
                showImageMenu(ex)
                true
            } else {
                false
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
            "Downloads" + DownloadEngine.activeCount().let { if (it > 0) " ($it active)" else "" },
            "Summarize this page (AI)",
            "Translate this page",
            "Share",
            "Open in browser",
            "Print / save as PDF",
            "Block ads & trackers: " + (if (bstore.adblock) "on (" + blocked.get() + " blocked)" else "off"),
            "Copy page link",
            "Clear history, cookies & cache",
            "About x-search",
            "x-AI assistant",
            "x-search settings",
            "Scroll to top",
            "Close all tabs",
            "Go to copied link",
            "Text size: " + web.settings.textZoom + "% (tap to change)",
            if (web.settings.blockNetworkImages) "\u2713 Data saver on (images hidden)" else "Data saver (hide images)"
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
                6 -> startActivity(Intent(this, DownloadsActivity::class.java))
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
                13 -> if (isWeb) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("link", url))
                    Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                }
                14 -> AlertDialog.Builder(this).setTitle("Clear browsing data?")
                    .setMessage("Removes your browsing history, cookies and cached files. Your notes, bookmarks and x-search settings stay.")
                    .setPositiveButton("Clear") { _, _ ->
                        bstore.clearHistory()
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        tabs.forEach { it.web.clearCache(true) }
                        Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
                        web.reload()
                    }
                    .setNegativeButton("Cancel", null).show()
                20 -> {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val c = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
                    when {
                        c.isEmpty() -> Toast.makeText(this, "Nothing copied yet", Toast.LENGTH_SHORT).show()
                        c.startsWith("http://") || c.startsWith("https://") -> web.loadUrl(c)
                        else -> web.loadUrl("$siteUrl/?q=" + Uri.encode(c))
                    }
                }
                21 -> {
                    val next = when (web.settings.textZoom) { 100 -> 115; 115 -> 130; 130 -> 85; else -> 100 }
                    tabs.forEach { it.web.settings.textZoom = next }
                    Toast.makeText(this, "Text size $next%", Toast.LENGTH_SHORT).show()
                }
                22 -> {
                    val on = !web.settings.blockNetworkImages
                    tabs.forEach { it.web.settings.blockNetworkImages = on }
                    Toast.makeText(this, if (on) "Data saver on: images hidden" else "Data saver off", Toast.LENGTH_SHORT).show()
                    web.reload()
                }
                16 -> openSiteAction("ai")
                17 -> openSiteAction("settings")
                18 -> web.scrollTo(0, 0)
                19 -> {
                    while (tabs.size > 1) closeTab(tabs.size - 1)
                    web.loadUrl("$siteUrl/")
                }
                15 -> AlertDialog.Builder(this).setTitle("x-search " + BuildConfig.VERSION_NAME)
                    .setMessage("Developed by Whitekid Techzw x Sancho Tech\n\nSearch, AI Mode, tabs, a download manager with pause and install, and more in one app.")
                    .setPositiveButton("OK", null).show()
            }
        }.show()
    }

    // open x-AI / settings on the x-search site (loads the site first when you are on another page)
    private fun openSiteAction(what: String) {
        val u = web.url ?: ""
        if (u.startsWith(siteUrl)) web.evaluateJavascript(
            "(function(){var f={ai:window.xaiChat,settings:window.settings}[" + JSONObject.quote(what) + "];if(f)f()})()", null
        ) else web.loadUrl("$siteUrl/?do=$what")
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
        DownloadEngine.addListener(this)
        updateStrip()
        web.onResume()
    }

    override fun onPause() {
        DownloadEngine.removeListener(this)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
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
        val items = arrayOf("Open", "Open in new tab", "Open in browser", "Copy link", "Download link", "Share link")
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
                    4 -> startDownload(link, null, null, null, null)
                    else -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
                }
            }
            .show()
    }

    private fun showImageMenu(src: String) {
        val scheme = Uri.parse(src).scheme
        if (scheme != "http" && scheme != "https") return
        val last = Uri.parse(src).lastPathSegment ?: ""
        val hint = if (last.contains('.')) null else "x-search-image-" + (System.currentTimeMillis() / 1000) + ".jpg"
        AlertDialog.Builder(this)
            .setTitle("Image")
            .setItems(arrayOf("Save image", "Open image in new tab", "Copy image link", "Share image link")) { _, which ->
                when (which) {
                    0 -> startDownload(src, null, null, null, hint)
                    1 -> addTab(src, true)
                    2 -> {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("link", src))
                        Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                    }
                    else -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, src), null))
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

    // ---- downloads: DownloadEngine does the work (pause / continue / resume); progress shows in the strip and the Downloads screen ----
    private fun startDownload(url: String, ua: String?, disp: String?, mime: String?, nameHint: String?, title: String? = null, iconUrl: String? = null) {
        var name = nameHint?.takeIf { it.isNotBlank() } ?: URLUtil.guessFileName(url, disp, mime)
        name = name.replace(Regex("[^A-Za-z0-9._ ()-]"), "_").take(100)
        val apk = name.endsWith(".apk", true) || mime == "application/vnd.android.package-archive"
        if (apk && !name.endsWith(".apk", true)) name += ".apk"
        val host = Uri.parse(url).host ?: ""
        val shown = if (!title.isNullOrBlank()) title + "\n" + name else name
        val msg = shown + "\nfrom " + host + if (apk) "\n\nInstall apps only from sources you trust. Android will ask you to confirm the install." else ""
        AlertDialog.Builder(this)
            .setTitle(if (apk) "Download and install app?" else "Download file?")
            .setMessage(msg)
            .setPositiveButton("Download") { _, _ -> beginDownload(url, ua, name, mime, title, iconUrl) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun beginDownload(url: String, ua: String?, name: String, mime: String?, title: String?, iconUrl: String?) {
        if (Build.VERSION.SDK_INT >= 33 && !hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
            try { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) } catch (e: Exception) { }
        }
        val cookie = try { CookieManager.getInstance().getCookie(url) } catch (e: Exception) { null }
        val d = DownloadEngine.enqueue(url, name, mime, ua, web.url, cookie, title, iconUrl)
        stripHidden.remove(d.id)
        Toast.makeText(this, "Downloading $name", Toast.LENGTH_SHORT).show()
        updateStrip()
    }

    override fun onDownloadsChanged() { updateStrip() }

    /** the strip shows the newest download that is running, paused or failed, or one that just finished */
    private fun updateStrip() {
        if (!::dlStrip.isInitialized) return
        val all = DownloadEngine.list()
        val d = all.firstOrNull { it.state != DlItem.COMPLETED && it.id !in stripHidden }
            ?: all.firstOrNull { it.state == DlItem.COMPLETED && it.finished >= sessionStart && it.id !in stripHidden }
        stripItem = d
        if (d == null) {
            dlStrip.visibility = View.GONE
            return
        }
        dlStrip.visibility = View.VISIBLE
        val f = DownloadEngine.fileOf(d)
        var meta: ApkMeta? = null
        if (d.state == DlItem.COMPLETED && d.isApk) {
            meta = ApkReader.peek(f)
            if (meta == null) ApkReader.ensure(applicationContext, f) { updateStrip() }
        }
        stripTitle.text = meta?.label ?: d.title.ifBlank { d.name }
        stripInfo.text = Fmt.shortLine(d)
        val green = Color.parseColor("#22C55E")
        val purple = Color.parseColor("#8B5CF6")
        fun paintBtn(label: String, color: Int) {
            stripBtn.text = label
            stripBtn.background = GradientDrawable().apply { setColor(color); cornerRadius = dp(20).toFloat() }
        }
        when (d.state) {
            DlItem.DOWNLOADING, DlItem.QUEUED -> paintBtn("Pause", purple)
            DlItem.PAUSED -> paintBtn("Continue", purple)
            DlItem.FAILED -> paintBtn("Retry", purple)
            else -> paintBtn(if (d.isApk) "Install" else "Open", green)
        }
        if (d.state == DlItem.COMPLETED) {
            stripBar.visibility = View.GONE
        } else {
            stripBar.visibility = View.VISIBLE
            if (d.total > 0) {
                if (stripBar.isIndeterminate) stripBar.isIndeterminate = false
                stripBar.progress = (d.done * 1000 / d.total).toInt()
            } else if (d.state == DlItem.DOWNLOADING) {
                if (!stripBar.isIndeterminate) stripBar.isIndeterminate = true
            } else {
                if (stripBar.isIndeterminate) stripBar.isIndeterminate = false
                stripBar.progress = 0
            }
        }
    }

    private fun onStripButton() {
        val d = stripItem ?: return
        when (d.state) {
            DlItem.DOWNLOADING, DlItem.QUEUED -> DownloadEngine.pause(d)
            DlItem.PAUSED, DlItem.FAILED -> {
                val cookie = try { CookieManager.getInstance().getCookie(d.url) } catch (e: Exception) { null }
                DownloadEngine.resume(d, cookie)
            }
            else -> startActivity(DownloadsActivity.intentFor(this, if (d.isApk) "install" else "open", d.id))
        }
    }

    /** page, icons and /api/* for the x-search site come from inside the app (assets/web + LocalApi) */
    private fun serveSite(r: WebResourceRequest): WebResourceResponse? {
        val p = r.url.path ?: "/"
        if (p.startsWith("/api/")) return LocalApi.handle(siteUrl, r.url, r.method)
        if (r.method != "GET") return null
        val (file, mime) = when (p) {
            "", "/", "/index.html" -> "x-search.html" to "text/html"
            "/icon.svg" -> "icon.svg" to "image/svg+xml"
            "/manifest.webmanifest" -> "manifest.webmanifest" to "application/manifest+json"
            "/sw.js" -> "sw.js" to "application/javascript"
            else -> return null
        }
        return try { WebResourceResponse(mime, "utf-8", assets.open("web/$file")) } catch (e: Exception) { null }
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

        /** summarize a page on the phone: reads the page, asks the on-device AI engine, answers through window.xsSumDone(id, json) */
        @JavascriptInterface
        fun summarize(id: String?, url: String?) {
            val rid = id ?: return
            val u = url ?: return
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val asker = web
                Thread {
                    val out = try {
                        val page = LocalApi.readPage(u)
                        if (page == null) JSONObject().put("error", "Couldn\u2019t read that page.").toString()
                        else {
                            val prompt = "Summarise this web page in 4 to 6 short bullet points, then one line starting with \"Takeaway:\".\n\nTitle: " +
                                page.first + "\n\nPage text:\n" + page.second
                            val r = JSONObject(AiEngine.run(applicationContext, "ai", prompt, null, null, null))
                            if (r.optString("text").isEmpty()) JSONObject().put("error", "AI is not answering right now. Try again in a moment.").toString()
                            else JSONObject().put("title", page.first).put("text", r.optString("text")).put("url", u).toString()
                        }
                    } catch (e: Exception) {
                        JSONObject().put("error", "Couldn\u2019t summarize that page.").toString()
                    }
                    runOnUiThread {
                        asker.evaluateJavascript("window.xsSumDone && window.xsSumDone(" + JSONObject.quote(rid) + "," + JSONObject.quote(out) + ")", null)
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

        /** like download(), plus the app's name and icon so the Downloads screen can show them while it downloads */
        @JavascriptInterface
        fun downloadApp(url: String?, name: String?, title: String?, icon: String?) {
            val u = url ?: return
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val sc = Uri.parse(u).scheme
                if (sc != "https" && sc != "http") return@runOnUiThread
                val ic = icon?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                startDownload(u, null, null, null, name, title, ic)
            }
        }

        /** open the Downloads screen */
        @JavascriptInterface
        fun openDownloads() {
            runOnUiThread { if (onSite()) startActivity(Intent(this@MainActivity, DownloadsActivity::class.java)) }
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
            val r = request ?: return null
            val host = r.url.host ?: return null
            // the x-search website itself is bundled in the app and answered on the phone: no server needed
            if (host == siteHost) return serveSite(r)
            if (!bstore.adblock) return null
            if (r.isForMainFrame) return null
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
