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
import android.widget.ImageView
import android.widget.PopupWindow
import androidx.appcompat.widget.SwitchCompat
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
import android.webkit.WebSettings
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
    /** only for the optional email-account feature; empty = no server (the normal case) */
    private val serverBase: String = BuildConfig.SERVER_URL.trimEnd('/')

    private var wantVoice = false
    private class Tab(val web: WebView, val sr: SwipeRefreshLayout) {
        var title = ""
        var url = ""
        var desktop = false
        /** browser-style Back list for this tab (survives ad redirects that replace the page) */
        var trail = NavTrail()
        /** the tab that opened this one (a pop-up); closing this tab returns there */
        var opener: WebView? = null
        /** page to load the first time this tab is shown (tabs restored after the app was closed) */
        var lazyUrl: String? = null
        /** the page is being restored: show the cached copy first, it costs no data */
        var restoring = false
    }
    private val tabs = ArrayList<Tab>()
    private var sessionRestored = false
    /** addresses of recently closed tabs (memory only, newest last, cleared when the session is burned) */
    private val closedUrls = ArrayList<String>()
    private var curIdx = 0
    private lateinit var navBack: TextView
    private lateinit var navFwd: TextView
    private lateinit var navTabs: TextView
    private lateinit var navUrl: TextView
    private lateinit var lockView: ImageView
    private lateinit var navMenuBtn: ImageView
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var fullHolder: FrameLayout
    private var customView: View? = null
    private var fullScreenOn = false
    /** true while handling a link or search that arrived from another app while x-search was already running */
    private var fromOutside = false

    // ---- app lock: asks for the phone's screen lock after 30 seconds away ----
    private var lastLeft = 0L
    private var needLock = true
    private var locking = false
    private var lockCover: View? = null
    private val lockLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        locking = false
        if (r.resultCode == RESULT_OK) {
            needLock = false
            lastLeft = android.os.SystemClock.elapsedRealtime()
            hideLockCover()
        } else finish()
    }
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
    private lateinit var navRow: LinearLayout
    private lateinit var rootFrame: FrameLayout
    private lateinit var navPill: LinearLayout
    private lateinit var homeIcon: ImageView
    private lateinit var closeX: TextView
    private lateinit var stripCloseBtn: TextView
    private val findBtnList = ArrayList<TextView>()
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
        LocalApi.init(applicationContext)
        AppTheme.apply(this)
        super.onCreate(savedInstanceState)
        bstore = BrowserStore(applicationContext)
        baseZoom = bstore.zoom
        DownloadEngine.init(applicationContext)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#6246EA"))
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
        closeX = closeBtn
        browserBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#0E0F1C")); visibility = View.GONE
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
        }.also { findBtnList.add(it) }
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.parseColor("#171929")); visibility = View.GONE
            addView(findInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(findCount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u25B2") { web.findNext(false) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u25BC") { web.findNext(true) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fbtn("\u2715") { hideFind() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        // top bar in the style of the Huawei browser: home, address pill, tab counter, menu
        navBack = TextView(this)
        navFwd = TextView(this)
        val homeBtn = icon("home").apply { setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { web.loadUrl("$siteUrl/") } }
        homeIcon = homeBtn
        lockView = icon("lock", cMut())
        navUrl = TextView(this).apply {
            setTextColor(cTx()); textSize = 15f; maxLines = 1; gravity = Gravity.CENTER_VERTICAL
            ellipsize = android.text.TextUtils.TruncateAt.END; text = "Search or enter URL"
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(cBg()); setStroke(dp(2), cTx()); cornerRadius = dp(24).toFloat() }
            setPadding(dp(14), 0, dp(14), 0)
            addView(lockView, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
            addView(navUrl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            setOnClickListener { editAddress() }
        }
        navTabs = TextView(this).apply {
            setTextColor(cTx()); textSize = 13f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setStroke(dp(2), cTx()); cornerRadius = dp(6).toFloat() }
            setOnClickListener { showTabs() }
        }
        val tabsCell = FrameLayout(this).apply { addView(navTabs, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)) }
        navMenuBtn = icon("dots").apply { setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { showMenu() } }
        navPill = pill
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(cBg())
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(homeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(pill, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            addView(tabsCell, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(navMenuBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        }

        navRow = nav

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
        stripCloseBtn = stripClose
        stripBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#6246EA"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#262843"))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#6246EA"))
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
            setBackgroundColor(Color.parseColor("#171929"))
            setPadding(dp(14), dp(8), dp(8), dp(8))
            visibility = View.GONE
            addView(stripRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(stripBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(6) })
            setOnClickListener { startActivity(Intent(this@MainActivity, DownloadsActivity::class.java)) }
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
        col.addView(browserBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        col.addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(dlStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(findBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        fullHolder = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        val frame = FrameLayout(this)
        rootFrame = frame
        frame.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        frame.addView(fullHolder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        window.statusBarColor = cBg(); window.navigationBarColor = cBg()
        WindowInsetsControllerCompat(window, window.decorView).apply { isAppearanceLightStatusBars = !nightUi; isAppearanceLightNavigationBars = !nightUi }
        repaintChrome()

        addTab(null, true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pageViews.isNotEmpty()) {
                    popPage()
                } else if (searchPage != null) {
                    closeSearchPage()
                } else if (customView != null) {
                    exitFullscreen()
                } else if (findBar.visibility == View.VISIBLE) {
                    hideFind()
                } else if (goBackSmart()) {
                    // went back one page, like a browser
                } else if (tabs.size > 1) {
                    closeTab(curIdx)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // tabs and pages come back exactly as they were, also after Android closed the app in the background
        sessionRestored = restoreSession()
        handleIntent(intent)
        sessionRestored = false
    }

    /** one Back step like a browser: the page you were on before, with your scroll position; false when there is none */
    private fun goBackSmart(): Boolean {
        if (tabs.isEmpty()) return false
        return tabs[curIdx].trail.back(web, android.os.SystemClock.elapsedRealtime())
    }

    private fun canBackNow(): Boolean = tabs.isNotEmpty() && (tabs[curIdx].trail.canBack() || tabs.size > 1)

    // ---- session: tabs, their Back lists and scroll positions are kept, so nothing is lost when you switch apps ----
    private fun saveSession() {
        if (!::bstore.isInitialized || tabs.isEmpty() || !::navUrl.isInitialized) return
        try {
            val sp = getSharedPreferences("xs_session", MODE_PRIVATE)
            if (bstore.autoBurn) { sp.edit().remove("s").apply(); return }
            val a = org.json.JSONArray()
            var cur = 0
            tabs.forEachIndexed { i, t ->
                val u = t.lazyUrl ?: (t.web.url?.takeIf { it.startsWith("http") } ?: t.trail.current())
                if (!u.startsWith("http")) return@forEachIndexed
                if (i == curIdx) cur = a.length()
                a.put(JSONObject().put("u", u).put("t", t.title).put("sc", t.trail.scroll).put("st", t.trail.toJson()))
            }
            if (a.length() == 0) { sp.edit().remove("s").apply(); return }
            sp.edit().putString("s", JSONObject().put("cur", cur).put("tabs", a).toString()).apply()
        } catch (_: Exception) { }
    }

    /** puts the saved tabs back; only the tab you see is loaded now, the others load when you open them */
    private fun restoreSession(): Boolean {
        if (bstore.autoBurn) return false
        try {
            val raw = getSharedPreferences("xs_session", MODE_PRIVATE).getString("s", null) ?: return false
            val o = JSONObject(raw)
            val arr = o.optJSONArray("tabs") ?: return false
            val cur = o.optInt("cur", 0)
            val valid = ArrayList<JSONObject>()
            var curValid = 0
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (!t.optString("u").startsWith("http")) continue
                if (i == cur) curValid = valid.size
                valid.add(t)
            }
            if (valid.isEmpty()) return false
            val now = android.os.SystemClock.elapsedRealtime()
            valid.take(12).forEachIndexed { n, t ->
                val u = t.getString("u")
                val tab = if (n == 0) tabs[0] else addTab(null, false)
                tab.title = t.optString("t")
                tab.url = u
                tab.trail.load(t.optJSONArray("st"))
                tab.trail.seed(u, now)
                tab.trail.pendingScroll = t.optInt("sc", 0)
                tab.lazyUrl = u
            }
            selectTab(curValid.coerceIn(0, tabs.size - 1))
            return true
        } catch (_: Exception) { return false }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun tabOf(v: WebView?): Tab? = tabs.firstOrNull { it.web === v }

    // ---- tabs ----
    private fun newWebView(): WebView {
        val w = WebView(this)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = true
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
        // remember where the page is scrolled to, so Back returns to the same spot
        w.setOnScrollChangeListener { _, _, y, _, _ -> tabOf(w)?.let { if (!it.trail.frozen) it.trail.scroll = y } }
        return w
    }

    private fun addTab(url: String?, switchTo: Boolean, lazy: Boolean = false): Tab {
        val w = newWebView()
        val sr = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Color.parseColor("#6246EA"))
            addView(w, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnRefreshListener { w.reload() }
            setOnChildScrollUpCallback { _, _ -> w.scrollY > 0 }
        }
        val t = Tab(w, sr)
        tabs.add(t)
        if (url != null) t.trail.seed(url, android.os.SystemClock.elapsedRealtime())
        if (url != null && lazy) t.lazyUrl = url
        if (switchTo) selectTab(tabs.size - 1) else updateTabCount()
        if (url != null && !lazy) w.loadUrl(url)
        return t
    }

    /** loads a tab that was only restored (not loaded yet), using the cached copy first so it is fast and uses no data */
    private fun loadLazy(t: Tab) {
        val u = t.lazyUrl ?: return
        t.lazyUrl = null
        t.restoring = true
        t.web.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
        t.web.loadUrl(u)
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
        updateBar(web.url ?: t.url)
        updateNav()
        updateTabCount()
        loadLazy(t)
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        val gone = t.web.url ?: t.url
        if (gone.startsWith("http") && !gone.startsWith(siteUrl + "/?q=")) {
            closedUrls.remove(gone); closedUrls.add(gone)
            while (closedUrls.size > 10) closedUrls.removeAt(0)
        }
        val wasCur = i == curIdx
        if (i < curIdx) curIdx--
        (t.sr.parent as? ViewGroup)?.removeView(t.sr)
        t.sr.removeView(t.web)
        t.web.destroy()
        if (tabs.isEmpty()) {
            addTab("$siteUrl/", true)
            return
        }
        if (wasCur) {
            // a pop-up (ad or link in a new window) closes back to the tab that opened it
            val o = tabs.indexOfFirst { it.web === t.opener }
            selectTab(if (o >= 0) o else minOf(i, tabs.size - 1))
        } else updateTabCount()
    }

    private fun updateTabCount() { navTabs.text = tabs.size.toString() }

    private fun updateNav() {
        navBack.alpha = if (canBackNow()) 1f else 0.35f
        navFwd.alpha = if (web.canGoForward()) 1f else 0.35f
    }

    // ---- full-screen video ----
    /** "Full screen" in the menu: hides the status and navigation bars (swipe from the edge to peek at them). */
    private fun setFullScreenMode(on: Boolean) {
        fullScreenOn = on
        val c = WindowInsetsControllerCompat(window, window.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
            Toast.makeText(this, "Full screen. Swipe from the top edge to show the bars.", Toast.LENGTH_SHORT).show()
        } else c.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun exitFullscreen() {
        customView?.let { fullHolder.removeView(it) }
        customView = null
        fullHolder.visibility = View.GONE
        customCb?.onCustomViewHidden()
        customCb = null
        if (!fullScreenOn) WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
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

    // ---- theme helpers (Google colours, follow the phone's light/dark setting) ----
    private val nightUi get() = AppTheme.dark(this)

    /** repaints the bars, strip and find bar for the current light / dark choice */
    private fun repaintChrome() {
        val p = Pal(this)
        val bg = cBg(); val tx = cTx(); val mu = cMut()
        navRow.setBackgroundColor(bg)
        navPill.background = GradientDrawable().apply { setColor(bg); setStroke(dp(2), tx); cornerRadius = dp(24).toFloat() }
        navTabs.setTextColor(tx)
        navTabs.background = GradientDrawable().apply { setStroke(dp(2), tx); cornerRadius = dp(6).toFloat() }
        navUrl.setTextColor(tx)
        lockView.setColorFilter(mu)
        homeIcon.setColorFilter(tx)
        navMenuBtn.setColorFilter(tx)
        browserBar.setBackgroundColor(p.card2)
        closeX.setTextColor(tx)
        barHost.setTextColor(tx)
        findBar.setBackgroundColor(p.card2)
        findInput.setTextColor(tx)
        findInput.setHintTextColor(mu)
        findCount.setTextColor(mu)
        for (b in findBtnList) b.setTextColor(tx)
        dlStrip.setBackgroundColor(p.card2)
        stripTitle.setTextColor(tx)
        stripInfo.setTextColor(mu)
        stripCloseBtn.setTextColor(mu)
        stripBar.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(p.track)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        WindowInsetsControllerCompat(window, window.decorView).apply { isAppearanceLightStatusBars = !p.dark; isAppearanceLightNavigationBars = !p.dark }
    }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // phone switched light/dark while the app is open (uiMode is handled here, not by recreating)
        repaintChrome(); updateStrip()
        web.evaluateJavascript("window.sysTheme&&sysTheme()", null)
        if (searchPage != null) { val t = spInput?.text?.toString() ?: ""; closeSearchPage(); showSearchPage(t) }
        if (pageViews.isNotEmpty()) refreshPages()
    }
    private fun cBg() = Color.parseColor(if (nightUi) "#0E0F1C" else "#FFFFFF")
    private fun cTx() = Color.parseColor(if (nightUi) "#ECEBFF" else "#15142B")
    private fun cMut() = Color.parseColor(if (nightUi) "#9D9CC0" else "#6A6987")
    private fun cDiv() = Color.parseColor(if (nightUi) "#262843" else "#E2E0F2")
    private fun icon(name: String, color: Int = cTx()): ImageView {
        val id = resources.getIdentifier("ic_n_$name", "drawable", packageName)
        return ImageView(this).apply { setImageResource(id); setColorFilter(color); scaleType = ImageView.ScaleType.FIT_CENTER }
    }

    // ---- address pill: tap to open the full-screen search page (Huawei browser style) ----
    private var searchPage: View? = null
    private var spInput: EditText? = null
    private var spContent: LinearLayout? = null
    private var spSugg: List<String> = emptyList()
    private var spReq = 0
    private var spFetchJob: Runnable? = null
    private var spClipUsed = ""
    private class AppHit(val name: String, val pkg: String, val icon: String, val url: String, val ver: String, val size: Long)
    private var spApps: List<AppHit> = emptyList()
    private val spIcons = HashMap<String, android.graphics.Bitmap>()

    private fun editAddress(prefill: String? = null) {
        if (searchPage != null) return
        val cur = web.url ?: ""
        val onQ = try { Uri.parse(cur).getQueryParameter("q") } catch (_: Exception) { null }
        val start = prefill ?: if (cur.isBlank() || cur.trimEnd('/') == siteUrl) "" else if (cur.startsWith(siteUrl)) (onQ ?: "") else cur
        showSearchPage(start)
    }

    private fun looksLikeUrl(t: String): Boolean =
        Regex("^[A-Za-z][A-Za-z0-9+.-]*://.+").matches(t) || (!t.contains(' ') && t.contains('.') && !t.endsWith("."))

    private fun clipboardText(): String? = try {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        if (t.isNullOrEmpty() || t.length > 200 || t.contains('\n') || t == spClipUsed) null else t
    } catch (_: Exception) { null }

    private fun showSearchPage(start: String) {
        val p = Pal(this)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(p.page); isClickable = true
        }
        val input = EditText(this).apply {
            background = null; setSingleLine(); hint = "Search or enter URL"
            setHintTextColor(p.sub); setTextColor(p.tx); textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO; setPadding(0, 0, dp(8), 0)
            setText(start)
        }
        val clr = icon("clear", p.sub).apply {
            setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = "Clear"
            visibility = if (start.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { input.setText("") }
        }
        val goBtn = icon("search", p.accTx).apply {
            alpha = 0.8f; setPadding(dp(11), dp(11), dp(11), dp(11))
            setOnClickListener { submitSearch(input.text.toString()) }
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { setColor(p.page); setStroke(dp(2), p.tx); cornerRadius = dp(24).toFloat() }
            setPadding(dp(16), 0, dp(6), 0)
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(clr, LinearLayout.LayoutParams(dp(40), dp(44)))
            addView(icon("mic", p.sub).apply {
                setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = "Voice search"
                setOnClickListener { closeSearchPage(); startVoice() }
            }, LinearLayout.LayoutParams(dp(40), dp(44)))
            addView(View(this@MainActivity).apply { setBackgroundColor(p.div) }, LinearLayout.LayoutParams(dp(1), dp(24)).apply { rightMargin = dp(4) })
            addView(goBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        val back = icon("back", p.tx).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12)); setOnClickListener { closeSearchPage() }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(10), dp(4))
            addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(pill, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(4) })
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(24)) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnTouchListener { v, _ -> imm.hideSoftInputFromWindow(v.windowToken, 0); false }
        }
        page.addView(topRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        spInput = input; spContent = content; spSugg = emptyList(); searchPage = page
        window.statusBarColor = p.page; window.navigationBarColor = p.page
        rootFrame.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        input.doAfterTextChanged { e ->
            val t = e?.toString()?.trim() ?: ""
            clr.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE
            spSugg = emptyList(); spReq++
            if (t.length < 3) spApps = emptyList()
            spFetchJob?.let { ui.removeCallbacks(it) }
            spDraw()
            if (t.isNotEmpty()) {
                val job = Runnable { spFetch(t) }
                spFetchJob = job; ui.postDelayed(job, 150)
            }
        }
        input.setOnEditorActionListener { _, _, _ -> submitSearch(input.text.toString()); true }
        spDraw()
        input.requestFocus()
        if (start.isNotEmpty()) input.selectAll()
        input.post { imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
        if (start.isNotEmpty()) spFetch(start.trim())

        // pull in searches typed on the website, so both lists are the same
        if (onSite()) web.evaluateJavascript("localStorage.getItem('hist')") { r ->
            try {
                val inner = org.json.JSONTokener(r ?: "null").nextValue()
                if (inner is String) {
                    val a = org.json.JSONArray(inner)
                    for (i in a.length() - 1 downTo 0) bstore.addSearch(a.getString(i))
                    if (searchPage != null) spDraw()
                }
            } catch (_: Exception) { /* keep the phone's own list */ }
        }
    }

    private fun closeSearchPage() {
        val v = searchPage ?: return
        spReq++
        spFetchJob?.let { ui.removeCallbacks(it) }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
        rootFrame.removeView(v)
        searchPage = null; spInput = null; spContent = null
        window.statusBarColor = cBg(); window.navigationBarColor = cBg()
    }

    private fun submitSearch(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) return
        if (t == clipboardTextRaw()) spClipUsed = t
        bstore.addSearch(t)
        closeSearchPage()
        goTo(t)
    }

    private fun clipboardTextRaw(): String? = try {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
    } catch (_: Exception) { null }

    private fun spFetch(t: String) {
        val id = ++spReq
        if (t.length >= 3 && !looksLikeUrl(t)) Thread {
            val hits = ArrayList<AppHit>()
            try {
                LocalApi.appHits(t, 3).forEach { a ->
                    hits.add(AppHit(a.optString("name"), a.optString("pkg"), a.optString("icon"), a.optString("url"), a.optString("ver"), a.optLong("size", 0)))
                }
            } catch (_: Exception) { }
            runOnUiThread { if (id == spReq && searchPage != null) { spApps = hits; spDraw() } }
        }.start()
        Thread {
            val out = ArrayList<String>()
            try {
                out.addAll(LocalApi.suggestions(t))
            } catch (_: Exception) { /* offline: history still works */ }
            runOnUiThread { if (id == spReq && searchPage != null) { spSugg = out; spDraw() } }
        }.start()
    }

    private fun forgetSearch(h: String) {
        bstore.removeSearch(h)
        if (onSite()) web.evaluateJavascript(
            "try{var a=JSON.parse(localStorage.getItem('hist')||'[]').filter(function(x){return x.toLowerCase()!==" +
                JSONObject.quote(h.lowercase()) + "});localStorage.setItem('hist',JSON.stringify(a))}catch(e){}", null)
        spDraw()
    }

    private fun forgetAllSearches() {
        bstore.clearSearches()
        if (onSite()) web.evaluateJavascript("try{localStorage.removeItem('hist')}catch(e){}", null)
        spDraw()
    }

    private fun spDraw() {
        val content = spContent ?: return
        val typed = (spInput?.text?.toString() ?: "").trim()
        val p = Pal(this)
        content.removeAllViews()
        val hist = bstore.searches()

        fun lead(verb: String, txt: String): CharSequence {
            val sp = android.text.SpannableString("$verb $txt")
            sp.setSpan(android.text.style.ForegroundColorSpan(p.accTx), verb.length + 1, sp.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return sp
        }
        val cur = web.url ?: ""
        if (typed.isEmpty() && (cur.startsWith("http://") || cur.startsWith("https://")) && !cur.startsWith(siteUrl)) {
            val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun chip(txt: String, f: () -> Unit) = TextView(this).apply {
                text = txt; setTextColor(p.tx); textSize = 14f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { setColor(p.card); cornerRadius = dp(20).toFloat() }
                setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
            }
            chips.addView(chip("Copy link") {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("link", cur))
                spClipUsed = cur; Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show(); closeSearchPage()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { rightMargin = dp(8) })
            chips.addView(chip("Share") {
                closeSearchPage()
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, cur), null))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            content.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), dp(10), dp(12), 0) })
        }
        if (typed.isEmpty()) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val acts = listOf<Pair<String, () -> Unit>>(
                "New tab" to { closeSearchPage(); addTab("$siteUrl/", true); Unit },
                "Bookmarks" to { closeSearchPage(); showBookmarks() },
                "History" to { closeSearchPage(); showHistory() },
                "Downloads" to { closeSearchPage(); startActivity(Intent(this, DownloadsActivity::class.java)) },
                "Tabs" to { closeSearchPage(); showTabs() }
            )
            acts.forEach { (txt, f) ->
                row.addView(spChip(p, txt, f), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { rightMargin = dp(8) })
            }
            val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            content.addView(hs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), dp(10), dp(12), 0) })
        }
        if (typed.length >= 3 && spApps.isNotEmpty() && !looksLikeUrl(typed)) {
            content.addView(spCard(p, null, spApps.map { spAppRow(p, it) }))
        }
        val first = if (typed.isNotEmpty()) typed else clipboardText()
        if (first != null) {
            val u = looksLikeUrl(first)
            val rows0 = ArrayList<View>()
            rows0.add(spRow(p, null, lead(if (u) "Open" else "Search", first), { submitSearch(first) }))
            if (typed.length >= 4 && !u && !typed.startsWith("@ai", true) && (typed.contains(' ') || typed.endsWith("?"))) {
                rows0.add(spRow(p, "ai", lead("Ask x-AI:", typed), { submitSearch("@ai $typed") }))
            }
            content.addView(spCard(p, null, rows0))
        }
        if (typed.isNotEmpty()) calcResult(typed)?.let { r ->
            content.addView(spCard(p, null, listOf(spRow(p, null, lead("$typed =", r), {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("result", r))
                spClipUsed = r; Toast.makeText(this, "Copied $r", Toast.LENGTH_SHORT).show()
            }))))
        }
        fun histRow(h: String) = spRow(p, if (looksLikeUrl(h)) "globe" else "search", h, { submitSearch(h) }, {
            Toast.makeText(this, "Removed from history", Toast.LENGTH_SHORT).show(); forgetSearch(h)
        })
        if (typed.isEmpty()) {
            if (hist.isNotEmpty()) content.addView(spCard(p, { forgetAllSearches() }, hist.take(12).map { histRow(it) }))
        } else {
            val m = hist.filter { it.contains(typed, true) && !it.equals(typed, true) }.take(4)
            val ms = spSugg.filter { s -> !s.equals(typed, true) && m.none { it.equals(s, true) } }.take(6)
            val rows = ArrayList<View>()
            var tabHits = 0
            tabs.forEachIndexed { idx, t ->
                if (tabHits < 2 && idx != curIdx && t.url.isNotBlank() &&
                    (t.title.contains(typed, true) || t.url.contains(typed, true))) {
                    tabHits++
                    rows.add(spRow(p, "link", "Switch to tab: " + t.title.ifBlank { t.url }, { closeSearchPage(); selectTab(idx) }))
                }
            }
            if (typed.length >= 2) {
                val marks = bstore.bookmarks().map { it to true } + bstore.history().map { it to false }
                marks.filter { (i, _) -> i.title.contains(typed, true) || i.url.contains(typed, true) }
                    .distinctBy { it.first.url }.take(3).forEach { (i, star) ->
                        rows.add(spRow(p, if (star) "star" else "globe", i.title.ifBlank { i.url }, {
                            closeSearchPage(); web.loadUrl(i.url)
                        }))
                    }
            }
            m.forEach { rows.add(histRow(it)) }
            ms.forEach { sg ->
                rows.add(spRow(p, "search", sg, { submitSearch(sg) }, null, {
                    spInput?.let { it.setText(sg + " "); it.setSelection(it.text.length) }
                }))
            }
            if (rows.isNotEmpty()) content.addView(spCard(p, null, rows))
        }
    }

    private fun appInstalled(pkg: String): Boolean =
        pkg.isNotEmpty() && try { packageManager.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }

    private fun spLoadIcon(url: String, iv: ImageView) {
        if (!url.startsWith("https://")) return
        spIcons[url]?.let { iv.setImageBitmap(it); return }
        Thread {
            try {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 8000
                val bytes = c.inputStream.use { it.readBytes() }
                c.disconnect()
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@Thread
                val sm = android.graphics.Bitmap.createScaledBitmap(bmp, dp(48), dp(48), true)
                spIcons[url] = sm
                runOnUiThread { iv.setImageBitmap(sm) }
            } catch (_: Exception) { }
        }.start()
    }

    /** one app in the search suggestions: icon, name, version and size, and an INSTALL (or OPEN) button, like the Huawei browser */
    private fun spAppRow(p: Pal, a: AppHit): LinearLayout {
        val installed = appInstalled(a.pkg)
        val act = {
            if (installed) {
                try { packageManager.getLaunchIntentForPackage(a.pkg)?.let { startActivity(it) } } catch (_: Exception) { }
            } else if (a.url.startsWith("https://")) {
                val fn = (a.pkg.ifEmpty { a.name }).replace(Regex("[^A-Za-z0-9._-]"), "_") + (if (a.ver.isNotEmpty()) "-" + a.ver.replace(Regex("[^A-Za-z0-9._-]"), "") else "") + ".apk"
                closeSearchPage()
                startDownload(a.url, null, null, null, fn, a.name, a.icon.ifEmpty { null })
            }
            Unit
        }
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            background = GradientDrawable().apply { setColor(p.div); cornerRadius = dp(12).toFloat() }
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat()) }
            }
        }
        spLoadIcon(a.icon, iv)
        val mb = if (a.size > 0) String.format(Locale.US, "%.0f MB", a.size / 1048576.0) else ""
        val line = listOf(if (a.ver.isNotEmpty()) "Version ${a.ver}" else "", mb, "Intro", "Privacy", "Permissions").filter { it.isNotEmpty() }.joinToString(" | ")
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = a.name; setTextColor(p.tx); textSize = 16f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(TextView(this@MainActivity).apply {
                text = line; setTextColor(p.sub); textSize = 11f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        val btn = TextView(this).apply {
            text = if (installed) "OPEN" else "INSTALL"; setTextColor(p.accTx); textSize = 13f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(p.card2); cornerRadius = dp(16).toFloat() }
            setPadding(dp(14), 0, dp(14), 0); setOnClickListener { act() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(72)
            setPadding(0, dp(8), 0, dp(8))
            addView(iv, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14); rightMargin = dp(8) })
            addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)))
            setOnClickListener { submitSearch(a.name) }
        }
    }

    private fun spChip(p: Pal, txt: String, f: () -> Unit) = TextView(this).apply {
        text = txt; setTextColor(p.tx); textSize = 14f; gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(p.card); cornerRadius = dp(20).toFloat() }
        setPadding(dp(18), 0, dp(18), 0); setOnClickListener { f() }
    }

    /** a small calculator for the search bar: 12*3, (5+2)^2, 100/8 ... */
    private class Calc(val s: String) {
        var i = 0
        fun parse(): Double { val v = expr(); if (i != s.length) throw IllegalArgumentException(); return v }
        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) { val o = s[i++]; val r = term(); v = if (o == '+') v + r else v - r }
            return v
        }
        fun term(): Double {
            var v = pow()
            while (i < s.length && (s[i] == '*' || s[i] == '/' || s[i] == '%')) {
                val o = s[i++]; val r = pow()
                v = when (o) { '*' -> v * r; '/' -> v / r; else -> v % r }
            }
            return v
        }
        fun pow(): Double { val b = unary(); return if (i < s.length && s[i] == '^') { i++; Math.pow(b, pow()) } else b }
        fun unary(): Double {
            if (i < s.length && s[i] == '-') { i++; return -unary() }
            if (i < s.length && s[i] == '+') { i++; return unary() }
            return atom()
        }
        fun atom(): Double {
            if (i < s.length && s[i] == '(') {
                i++; val v = expr()
                if (i >= s.length || s[i] != ')') throw IllegalArgumentException()
                i++; return v
            }
            val st = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            if (st == i) throw IllegalArgumentException()
            return s.substring(st, i).toDouble()
        }
    }

    private fun calcResult(raw: String): String? {
        val s = raw.replace(" ", "").replace("\u00D7", "*").replace("\u00F7", "/")
        if (!Regex("^[0-9+\\-*/().%^]+$").matches(s) || s.none { it in "+-*/%^" } || s.none { it.isDigit() }) return null
        if (Regex("^\\d{1,4}-\\d{1,2}-\\d{1,2}$").matches(s)) return null
        return try {
            val v = Calc(s).parse()
            if (v.isNaN() || v.isInfinite()) null
            else java.math.BigDecimal(v).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()
        } catch (_: Exception) { null }
    }

    private fun spCard(p: Pal, onClear: (() -> Unit)?, rows: List<View>): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(p.card); cornerRadius = dp(16).toFloat() }
            setPadding(dp(16), dp(2), dp(16), dp(2))
        }
        if (onClear != null) {
            val hd = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            hd.addView(TextView(this).apply {
                text = "SEARCH HISTORY"; setTextColor(p.sub); textSize = 12f; letterSpacing = 0.05f
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            hd.addView(TextView(this).apply {
                text = "CLEAR"; setTextColor(p.accTx); textSize = 12f; letterSpacing = 0.05f
                setPadding(dp(12), dp(12), 0, dp(12)); setOnClickListener { onClear() }
            })
            card.addView(hd, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        }
        rows.forEachIndexed { i, r ->
            if (i > 0 || onClear != null) card.addView(View(this).apply { setBackgroundColor(p.div) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { leftMargin = dp(40) })
            card.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(dp(12), dp(10), dp(12), 0)
        card.layoutParams = lp
        return card
    }

    private fun spRow(p: Pal, ic: String?, label: CharSequence, onClick: () -> Unit, onLong: (() -> Unit)? = null, onFill: (() -> Unit)? = null): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
            val tv = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) setBackgroundResource(tv.resourceId)
            if (ic != null) addView(icon(ic, p.sub), LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(TextView(this@MainActivity).apply {
                text = label; setTextColor(p.tx); textSize = 16f; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = if (ic != null) dp(18) else 0; rightMargin = dp(8) })
            if (onFill != null) addView(icon("up", p.sub).apply {
                rotation = -45f; setPadding(dp(10), dp(10), dp(10), dp(10)); setOnClickListener { onFill() }
            }, LinearLayout.LayoutParams(dp(40), dp(40)))
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }
        return r
    }

    private fun goTo(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) return
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://.+").matches(t)
        val looksUrl = !t.contains(' ') && t.contains('.')
        val target = if (hasScheme) t else if (looksUrl) "https://$t" else "$siteUrl/?q=" + Uri.encode(t)
        val th = Uri.parse(target).host
        if (isFocusBlocked(th)) { focusPage(web, th ?: ""); return }
        web.loadUrl(target)
    }

    private class MRow(val idx: Int, val ic: String, val label: String, val tog: Boolean? = null, val chev: Boolean = false)

    private fun showPopupMenu(act: (Int) -> Unit, priv: Boolean, night: Boolean, mode: Int = 0) {
        val url = web.url ?: ""
        val isWeb = url.startsWith("http://") || url.startsWith("https://")
        val t = tabs[curIdx]
        val dl = DownloadEngine.activeCount().let { if (it > 0) " ($it active)" else "" }
        val groups = if (mode == 1) listOf(
            listOf(
                MRow(0, "plus", "New tab"), MRow(16, "ai", "x-AI assistant"), MRow(7, "ai", "Summarize this page (AI)"),
                MRow(35, "reader", "Reader view"), MRow(36, "speaker", "Read page aloud"), MRow(37, "qr", "QR code for this page")),
            listOf(
                MRow(13, "link", "Copy page link"), MRow(20, "link", "Go to copied link"), MRow(10, "ext", "Open in browser"),
                MRow(11, "print", "Print / save as PDF"), MRow(27, "dl", "Save page offline"), MRow(28, "bm", "Saved pages"),
                MRow(18, "up", "Scroll to top")),
            listOf(
                MRow(38, "clock", if (focusActive()) "Focus mode: on (tap to stop)" else "Focus mode", focusActive()),
                MRow(32, "flame", "Burn session now"), MRow(19, "close", "Close all tabs"))
        ) else listOf(
            listOf(
                MRow(40, "star", "Add to\u2026"), MRow(26, "a2hs", "Add to home screen"), MRow(1, "find", "Find in page"),
                MRow(8, "translate", "Translate"), MRow(9, "share", "Share")),
            listOf(
                MRow(41, "bm", "Bookmarks & history"), MRow(6, "dl", "Downloads$dl"), MRow(42, "tools", "Toolbox", null, true),
                MRow(44, "close", "Reopen closed tab"), MRow(45, "ext", "Set as default browser"), MRow(46, "priv", "App lock", bstore.appLock), MRow(23, "priv", "Private mode", priv), MRow(24, "moon", "Night mode", night),
                MRow(2, "desktop", "Desktop site", t.desktop),
                MRow(43, "ext", "Full screen", fullScreenOn),
                MRow(17, "gear", "Settings"), MRow(25, "power", "Exit"))
        )
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        val sv = ScrollView(this).apply {
            background = GradientDrawable().apply { setColor(cBg()); cornerRadius = dp(24).toFloat() }
            clipToOutline = true; addView(card)
        }
        val w = minOf(dp(330), resources.displayMetrics.widthPixels - dp(24))
        val popup = PopupWindow(sv, w, (resources.displayMetrics.heightPixels * 0.8).toInt(), true)
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = dp(12).toFloat()
        popup.isOutsideTouchable = true

        // top row: back, forward, home, page info, refresh
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), dp(4)) }
        if (mode == 1) {
            val hb = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(20), 0)
                setOnClickListener { popup.dismiss(); showMenu(false) }
            }
            hb.addView(icon("back", cTx()).apply { setPadding(dp(12), dp(12), dp(12), dp(12)) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            hb.addView(TextView(this).apply { text = "Toolbox"; setTextColor(cTx()); textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
            top.addView(hb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        } else listOf("back", "fwd", "home", "info", "reload").forEachIndexed { n, name ->
            val on = when (n) { 0 -> canBackNow(); 1 -> web.canGoForward(); else -> true }
            val b = icon(name).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14)); alpha = if (on) 1f else 0.35f
                setOnClickListener {
                    popup.dismiss()
                    when (n) {
                        0 -> if (!goBackSmart() && tabs.size > 1) closeTab(curIdx)
                        1 -> if (web.canGoForward()) web.goForward()
                        2 -> web.loadUrl("$siteUrl/")
                        3 -> AlertDialog.Builder(this@MainActivity).setTitle(web.title?.takeIf { it.isNotBlank() } ?: "x-search")
                            .setMessage(url + "\n\n" + (if (url.startsWith("https://")) "Connection is secure (HTTPS)." else "Connection is not encrypted."))
                            .setPositiveButton("OK", null).show()
                        else -> web.reload()
                    }
                }
            }
            top.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        card.addView(top)

        groups.forEachIndexed { gi, rows ->
            if (gi >= 0) card.addView(View(this).apply { setBackgroundColor(cDiv()) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(dp(24), dp(4), dp(24), dp(4)) })
            rows.forEach { r ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(24), 0, dp(20), 0); isClickable = true
                    val tv = android.util.TypedValue(); context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
                    setBackgroundResource(tv.resourceId)
                    setOnClickListener { popup.dismiss(); act(r.idx) }
                }
                row.addView(icon(r.ic, cTx()), LinearLayout.LayoutParams(dp(24), dp(24)))
                row.addView(TextView(this).apply { text = r.label; setTextColor(cTx()); textSize = 16f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(20) })
                if (r.chev) row.addView(icon("chev", cMut()), LinearLayout.LayoutParams(dp(18), dp(18)))
                if (r.tog != null) {
                    row.addView(SwitchCompat(this).apply {
                        isChecked = r.tog; isClickable = false; isFocusable = false
                        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                        thumbTintList = android.content.res.ColorStateList(states, intArrayOf(Color.parseColor("#6246EA"), cMut()))
                        trackTintList = android.content.res.ColorStateList(states, intArrayOf(Color.parseColor("#C9BFFF"), cDiv()))
                    })
                }
                card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
            }
        }
        if (mode == 0) {
            card.addView(View(this).apply { setBackgroundColor(cDiv()) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { setMargins(dp(24), dp(4), dp(24), dp(4)) })
            val pr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24), 0, dp(20), 0); isClickable = true
                setOnClickListener { popup.dismiss(); AlertDialog.Builder(this@MainActivity).setTitle("x-search " + BuildConfig.VERSION_NAME)
                    .setMessage("Developed by Whitekid Techzw x Sancho Tech\n\nSearch, AI Overview, tabs, a download manager with pause and install, a home-screen search widget, a Quick Settings tile, app lock, picture-in-picture and more in one app.")
                    .setPositiveButton("OK", null).show() }
            }
            pr.addView(TextView(this).apply {
                text = "W"; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#6246EA"), Color.parseColor("#14B8D4"))).apply { shape = GradientDrawable.OVAL }
            }, LinearLayout.LayoutParams(dp(34), dp(34)))
            pr.addView(TextView(this).apply { text = "Whitekid Tech"; setTextColor(cTx()); textSize = 16f; maxLines = 1 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(18) })
            card.addView(pr, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        }
        popup.showAsDropDown(navMenuBtn, 0, -dp(8), Gravity.END)
    }

    // ================= Settings & Permissions pages (Huawei-style sections) =================
    private class PageSpec(val title: String, val build: (LinearLayout, Pal) -> Unit)
    private val pageSpecs = ArrayList<PageSpec>()
    private val pageViews = ArrayList<LinearLayout>()
    private val permPageLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshPages() }

    private fun pushPage(title: String, build: (LinearLayout, Pal) -> Unit) {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
        val spec = PageSpec(title, build)
        pageSpecs.add(spec); pageViews.add(page)
        fillPage(page, spec)
        rootFrame.addView(page, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun popPage() {
        if (pageViews.isEmpty()) return
        val v = pageViews.removeAt(pageViews.size - 1)
        pageSpecs.removeAt(pageSpecs.size - 1)
        rootFrame.removeView(v)
        if (pageViews.isEmpty()) { window.statusBarColor = cBg(); window.navigationBarColor = cBg() }
    }

    private fun refreshPages() { for (i in pageViews.indices) fillPage(pageViews[i], pageSpecs[i]) }

    private fun fillPage(page: LinearLayout, spec: PageSpec) {
        val p = Pal(this)
        page.removeAllViews()
        page.setBackgroundColor(p.page)
        val back = icon("back", p.tx).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); setOnClickListener { popPage() } }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(4), dp(16), dp(4))
            addView(back, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(TextView(this@MainActivity).apply {
                text = spec.title; setTextColor(p.tx); textSize = 22f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(4) })
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(32)) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        page.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        spec.build(content, p)
        window.statusBarColor = p.page; window.navigationBarColor = p.page
    }

    private fun sLabel(p: Pal, t: String) = TextView(this).apply {
        text = t.uppercase(); setTextColor(p.sub); textSize = 13f; letterSpacing = 0.05f
        setPadding(dp(24), dp(20), dp(24), dp(8))
    }

    private fun sCard(p: Pal, rows: List<View>): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(p.card); cornerRadius = dp(20).toFloat() }
        }
        rows.forEachIndexed { i, r ->
            if (i > 0) card.addView(View(this).apply { setBackgroundColor(p.div) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { setMargins(dp(18), 0, dp(18), 0) })
            card.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        card.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), 0, dp(12), 0) }
        return card
    }

    private fun sRow(p: Pal, title: String, sub: String? = null, tog: Boolean? = null, onClick: () -> Unit): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60); setPadding(dp(18), dp(8), dp(14), dp(8))
            val tv = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) setBackgroundResource(tv.resourceId)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = title; setTextColor(p.tx); textSize = 16.5f })
        if (!sub.isNullOrEmpty()) col.addView(TextView(this).apply { text = sub; setTextColor(p.sub); textSize = 13f; setPadding(0, dp(2), 0, 0) })
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (tog != null) {
            r.addView(SwitchCompat(this).apply {
                isChecked = tog; isClickable = false; isFocusable = false
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                thumbTintList = android.content.res.ColorStateList(states, intArrayOf(p.acc, p.sub))
                trackTintList = android.content.res.ColorStateList(states, intArrayOf(Color.parseColor("#C9BFFF"), p.track))
            })
        } else r.addView(icon("chev", p.sub), LinearLayout.LayoutParams(dp(18), dp(18)))
        r.setOnClickListener { onClick() }
        return r
    }

    private fun wpB(k: String, d: Boolean) = bstore.webPrefs().optBoolean(k, d)
    private fun wpS(k: String, d: String) = bstore.webPrefs().optString(k, d)

    private fun pushWebPrefs(w: WebView) {
        val o = bstore.webPrefs()
        val sb = StringBuilder("try{")
        val ks = o.keys()
        while (ks.hasNext()) {
            val k = ks.next()
            val v = o.get(k)
            val lit = if (v is String) JSONObject.quote(v) else v.toString()
            sb.append("localStorage.setItem(").append(JSONObject.quote(k)).append(",JSON.stringify(").append(lit).append("));")
        }
        sb.append("window.applySaver&&applySaver();var t=JSON.parse(localStorage.getItem('theme')||'null');")
        sb.append("if(t)document.documentElement.setAttribute('data-theme',t);else{document.documentElement.removeAttribute('data-theme');window.sysTheme&&sysTheme()}}catch(e){}")
        w.evaluateJavascript(sb.toString(), null)
    }

    private fun setWebPref(k: String, v: Any?) {
        bstore.putWebPref(k, v)
        tabs.forEach { if ((it.web.url ?: "").startsWith(siteUrl)) pushWebPrefs(it.web) }
    }

    private fun pickOne(title: String, items: Array<String>, checked: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(items, checked) { d, i -> d.dismiss(); onPick(i) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun openSettingsPage() {
        if (pageViews.isNotEmpty()) return
        pushPage("Settings") { c, p -> buildSettings(c, p) }
    }

    private fun buildSettings(c: LinearLayout, p: Pal) {
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#6246EA"), Color.parseColor("#14B8D4"))).apply { cornerRadius = dp(22).toFloat() }
            addView(TextView(this@MainActivity).apply { text = "x-search"; setTextColor(Color.WHITE); textSize = 24f; setTypeface(typeface, android.graphics.Typeface.BOLD) })
            addView(TextView(this@MainActivity).apply {
                text = "Version " + BuildConfig.VERSION_NAME + "  \u00B7  Whitekid Techzw \u00D7 Sancho Tech"
                setTextColor(Color.parseColor("#E8E4FF")); textSize = 13f; setPadding(0, dp(4), 0, 0)
            })
        }
        c.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), dp(4), dp(12), dp(4)) })

        // ---- ACCOUNT (optional): Google sign-in + backup to the user's own Drive ----
        c.addView(sLabel(p, "Account"))
        val me = GoogleSync.profile(this)
        val hasPlay = com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == com.google.android.gms.common.ConnectionResult.SUCCESS
        val viaEmail = EmailSync.signedIn(this)
        if (me == null) {
            val rows = ArrayList<View>()
            // phones without Google Play services (Huawei...) get email sign-in only; other phones can use either
            if (hasPlay) rows.add(sRow(p, "Sign in with Google", "Optional. Back up to your own Google Drive. x-search never sees your password.") { startGoogleSignIn() })
            if (serverBase.isNotEmpty()) rows.add(sRow(p, "Sign in with email", if (hasPlay) "No Google needed. Create an account with just an email and password." else "This phone has no Google Play services. Use your email to back up your data.") { showEmailSignIn() })
            rows.add(sRow(p, "Save backup to a file", "Works on every phone, no account. Keep the file in Drive, email or your files") { exportLauncher.launch("x-search-backup.json") })
            rows.add(sRow(p, "Email backup to myself", "Sends your data to an email app. Restore later with \u201CRestore from clipboard\u201D") { emailBackupToSelf() })
            rows.add(sRow(p, "Restore from a file", "Pick a backup file you saved before") { importLauncher.launch(arrayOf("*/*")) })
            rows.add(sRow(p, "Copy backup", "Guest-friendly: copy your data to the clipboard") { copyBackupToClipboard() })
            rows.add(sRow(p, "Restore from clipboard", "Paste a backup you copied before") { restoreFromClipboard() })
            c.addView(sCard(p, rows))
        } else {
            val last = GoogleSync.lastBackup(this)
            val lastTxt = if (last == 0L) "No backup yet" else "Last backup: " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(last))
            c.addView(sCard(p, listOf(
                profileRow(p, me.name, me.email),
                sRow(p, "Back up now", lastTxt) { cloudBackup() },
                sRow(p, if (viaEmail) "Restore from my account" else "Restore from Google Drive", "Bookmarks, searches, notes and settings") {
                    AlertDialog.Builder(this).setTitle(if (viaEmail) "Restore from your account?" else "Restore from Google Drive?")
                        .setMessage("Bookmarks and searches are merged. Settings and notes from the backup replace the ones on this phone.")
                        .setPositiveButton("Restore") { _, _ -> cloudRestore() }.setNegativeButton("Cancel", null).show()
                },
                sRow(p, "Save backup to a file", "No account needed. Keep the file in Drive, email or your files") { exportLauncher.launch("x-search-backup.json") },
                sRow(p, "Restore from a file", "Pick a backup file you saved before") { importLauncher.launch(arrayOf("*/*")) },
                sRow(p, "Copy backup", "Copy your data to the clipboard") { copyBackupToClipboard() },
                sRow(p, "Sign out", if (viaEmail) "Your backup stays on your account until you delete it" else "Your Drive backup stays until you delete it") { if (viaEmail) emailSignOut() else googleSignOut() },
                sRow(p, if (viaEmail) "Delete my account and cloud data" else "Delete my cloud data", if (viaEmail) "Removes your account and backup from the x-search server" else "Removes the x-search backup from your Google Drive") {
                    AlertDialog.Builder(this).setTitle(if (viaEmail) "Delete account?" else "Delete cloud data?")
                        .setMessage(if (viaEmail) "This removes your account and its backup from the x-search server. Data on this phone is not touched." else "This removes the x-search backup from your Google Drive. Data on this phone is not touched.")
                        .setPositiveButton("Delete") { _, _ -> cloudDelete() }.setNegativeButton("Cancel", null).show()
                }
            )))
        }

        // ---- BASICS ----
        c.addView(sLabel(p, "Basics"))
        val engKeys = arrayOf("google", "ddg", "bing", "brave")
        val engNames = arrayOf("x-search", "DuckDuckGo", "Bing", "Brave")
        val engNow = engKeys.indexOf(wpS("eng", "ddg")).let { if (it < 0) 1 else it }
        val themeNow = when (AppTheme.get(this)) { "light" -> 1; "dark" -> 2; else -> 0 }
        val themeNames = arrayOf("Auto (follow phone)", "Light", "Dark")
        val zooms = intArrayOf(85, 100, 115, 130, 150)
        val zoomNames = arrayOf("Small (85%)", "Default (100%)", "Large (115%)", "Extra large (130%)", "Huge (150%)")
        val zoomNow = zooms.indexOf(baseZoom).let { if (it < 0) 1 else it }
        c.addView(sCard(p, listOf(
            sRow(p, "Your name", wpS("name", "").ifBlank { "Guest" }) {
                val et = EditText(this).apply { setText(wpS("name", "")); hint = "Guest"; setSingleLine(); setPadding(dp(24), dp(16), dp(24), dp(16)) }
                AlertDialog.Builder(this).setTitle("Your name").setView(et)
                    .setPositiveButton("Save") { _, _ -> setWebPref("name", et.text.toString().trim()); refreshPages() }
                    .setNegativeButton("Cancel", null).show()
            },
            sRow(p, "Search engine", engNames[engNow] + "  \u00B7  used when live results are off") {
                pickOne("Search engine", engNames, engNow) { i -> setWebPref("eng", engKeys[i]); refreshPages() }
            },
            sRow(p, "Appearance", themeNames[themeNow]) {
                pickOne("Appearance", themeNames, themeNow) { i ->
                    val v = arrayOf("", "light", "dark")[i]
                    AppTheme.set(this, v)
                    setWebPref("theme", if (v.isEmpty()) null else v)
                    repaintChrome(); updateStrip(); refreshPages()
                }
            },
            sRow(p, "Text size", zoomNames[zoomNow]) {
                pickOne("Text size", zoomNames, zoomNow) { i ->
                    baseZoom = zooms[i]; bstore.zoom = zooms[i]
                    tabs.forEach { it.web.settings.textZoom = zooms[i] }
                    refreshPages()
                }
            },
            sRow(p, "Page settings", "Desktop site, dark pages, data saver") { pushPage("Page settings") { c2, p2 -> buildPageSettings(c2, p2) } },
            sRow(p, "Notifications", "Download progress and alerts") {
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (e: Exception) { Toast.makeText(this, "Couldn't open notification settings", Toast.LENGTH_SHORT).show() }
            }
        )))

        // ---- ADVANCED ----
        c.addView(sLabel(p, "Advanced"))
        val host = Uri.parse(web.url ?: "").host?.removePrefix("www.")
        c.addView(sCard(p, listOf(
            sRow(p, "SafeSearch", "Hide explicit results", wpB("safe", false)) { setWebPref("safe", !wpB("safe", false)); refreshPages() },
            sRow(p, "Block ads & trackers", "Blocked so far: " + blocked.get(), bstore.adblock) { bstore.adblock = !bstore.adblock; web.reload(); refreshPages() },
            sRow(p, "Downloads", "Pause, resume and install files") { startActivity(Intent(this, DownloadsActivity::class.java)) },
            sRow(p, "Permissions", "Location, microphone, notifications, installs") { pushPage("Permissions") { c2, p2 -> buildPermissions(c2, p2) } },
            sRow(p, "Site settings", if (host != null && host != siteHost) host else "Open a website first") { showSiteSettings() },
            sRow(p, "Privacy", "Burn on exit, clean links, focus mode") { pushPage("Privacy") { c2, p2 -> buildPrivacy(c2, p2) } },
            sRow(p, "Clear browsing data", "History, cookies and cache") { clearDataDialog() }
        )))

        // ---- OTHER ----
        c.addView(sLabel(p, "Other"))
        c.addView(sCard(p, listOf(
            sRow(p, "Online AI", "x-AI can ask online AI engines", wpB("aion", true)) { setWebPref("aion", !wpB("aion", true)); refreshPages() },
            sRow(p, "AI Overview in results", "Show an AI answer above the results", wpB("aiov", true)) { setWebPref("aiov", !wpB("aiov", true)); refreshPages() },
            sRow(p, "Restore default settings", "Bookmarks, history and downloads stay") {
                AlertDialog.Builder(this).setTitle("Restore default settings?")
                    .setMessage("Resets theme, text size, search engine, name, AI and privacy switches.")
                    .setPositiveButton("Restore") { _, _ -> restoreDefaults() }.setNegativeButton("Cancel", null).show()
            },
            sRow(p, "About x-search", "Version " + BuildConfig.VERSION_NAME) {
                AlertDialog.Builder(this).setTitle("x-search " + BuildConfig.VERSION_NAME)
                    .setMessage("Developed by Whitekid Techzw x Sancho Tech\n\nSearch, AI Overview, tabs, a download manager with pause and install, a home-screen search widget, a Quick Settings tile, app lock, picture-in-picture and more in one app.")
                    .setPositiveButton("OK", null).show()
            }
        )))
    }

    private fun buildPageSettings(c: LinearLayout, p: Pal) {
        val t = tabs[curIdx]
        c.addView(sLabel(p, "This page"))
        c.addView(sCard(p, listOf(
            sRow(p, "Desktop site", "Ask websites for the desktop version", t.desktop) { setDesktop(t, !t.desktop); web.reload(); refreshPages() },
            sRow(p, "Dark pages", "Darken websites that are bright", bstore.darkPages) {
                bstore.darkPages = !bstore.darkPages; applyPageTweaks(web, web.url); if (!bstore.darkPages) web.reload(); refreshPages()
            },
            sRow(p, "Hide cookie banners", "Removes cookie pop-ups", bstore.cookieHide) { bstore.cookieHide = !bstore.cookieHide; web.reload(); refreshPages() },
            sRow(p, "Data saver (all websites)", "Shrinks photos to your screen size and keeps them on the phone. Saved so far: " + (ImageSaver.savedBytes / 1024) + " KB", bstore.dataSaver) {
                bstore.dataSaver = !bstore.dataSaver; web.reload(); refreshPages()
            }
        )))
        c.addView(sLabel(p, "x-search home"))
        c.addView(sCard(p, listOf(
            sRow(p, "Data saver", "No thumbnails in results", wpB("saver", false)) { setWebPref("saver", !wpB("saver", false)); refreshPages() },
            sRow(p, "Trending on home", "Show trending searches", wpB("trend", true)) { setWebPref("trend", !wpB("trend", true)); refreshPages() }
        )))
    }

    private fun buildPrivacy(c: LinearLayout, p: Pal) {
        c.addView(sLabel(p, "Privacy"))
        c.addView(sCard(p, listOf(
            sRow(p, "Clean tracking links", "Removes tracking parameters", bstore.cleanLinks) { bstore.cleanLinks = !bstore.cleanLinks; refreshPages() },
            sRow(p, "Burn on exit", "Clears everything when you exit", bstore.autoBurn) { bstore.autoBurn = !bstore.autoBurn; refreshPages() },
            sRow(p, if (focusActive()) "Focus mode: on" else "Focus mode", "Blocks distracting sites for a while", focusActive()) { toggleFocus(); refreshPages() },
            sRow(p, "Burn session now", "Clears history, cookies and cache") {
                AlertDialog.Builder(this).setTitle("Burn session?")
                    .setMessage("Clears history, cookies, cache and form data, closes all other tabs and returns home. Your notes, bookmarks and saved pages stay.")
                    .setPositiveButton("Burn") { _, _ -> burn() }.setNegativeButton("Cancel", null).show()
            }
        )))
    }

    private fun clearDataDialog() {
        val labels = arrayOf("Browsing history", "Search history", "Cookies & site data", "Cached images and files")
        val on = booleanArrayOf(true, true, true, true)
        AlertDialog.Builder(this).setTitle("Clear browsing data")
            .setMultiChoiceItems(labels, on) { _, i, v -> on[i] = v }
            .setPositiveButton("Clear") { _, _ ->
                if (on[0]) bstore.clearHistory()
                if (on[1]) {
                    bstore.clearSearches()
                    tabs.forEach { if ((it.web.url ?: "").startsWith(siteUrl)) it.web.evaluateJavascript("try{localStorage.removeItem('hist')}catch(e){}", null) }
                }
                if (on[2]) { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() }
                if (on[3]) { tabs.forEach { it.web.clearCache(true) }; ImageSaver.clear(this) }
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun restoreDefaults() {
        val keys = bstore.webPrefs().keys()
        val js = StringBuilder("try{")
        while (keys.hasNext()) js.append("localStorage.removeItem(").append(JSONObject.quote(keys.next())).append(");")
        js.append("window.applySaver&&applySaver();document.documentElement.removeAttribute('data-theme');window.sysTheme&&sysTheme()}catch(e){}")
        tabs.forEach { if ((it.web.url ?: "").startsWith(siteUrl)) it.web.evaluateJavascript(js.toString(), null) }
        bstore.clearWebPrefs()
        AppTheme.set(this, "")
        baseZoom = 100; bstore.zoom = 100
        tabs.forEach { it.web.settings.textZoom = 100 }
        bstore.adblock = true; bstore.cleanLinks = true; bstore.cookieHide = true; bstore.darkPages = false; bstore.autoBurn = false
        repaintChrome(); updateStrip(); refreshPages()
        Toast.makeText(this, "Settings restored", Toast.LENGTH_SHORT).show()
    }

    // ================= Google account + Drive backup (optional) =================
    private var authCont: ((String?) -> Unit)? = null
    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val cb = authCont
        authCont = null
        try {
            val r = com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(res.data)
            cb?.invoke(r.accessToken)
        } catch (e: Exception) { cb?.invoke(null) }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun profileRow(p: Pal, name: String, email: String): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)) }
        r.addView(TextView(this).apply {
            text = name.take(1).uppercase().ifEmpty { "?" }; setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#6246EA"), Color.parseColor("#14B8D4"))).apply { shape = GradientDrawable.OVAL }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = name; setTextColor(p.tx); textSize = 17f; setTypeface(typeface, android.graphics.Typeface.BOLD); maxLines = 1 })
        col.addView(TextView(this).apply { text = email; setTextColor(p.sub); textSize = 13f; maxLines = 1 })
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14) })
        return r
    }

    private fun startGoogleSignIn() {
        if (!GoogleSync.configured(this)) {
            AlertDialog.Builder(this).setTitle("Google sign-in isn\u2019t set up yet")
                .setMessage("The developer needs to add a Google client ID first (see docs/GOOGLE-SIGNIN.md). Until then you can keep using x-search as a guest, and \u201CCopy backup\u201D works without an account.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) != com.google.android.gms.common.ConnectionResult.SUCCESS) {
            AlertDialog.Builder(this).setTitle("Google sign-in isn\u2019t available on this phone")
                .setMessage("Google sign-in needs Google Play services, which this phone doesn\u2019t have. You can still use \u201CCopy backup\u201D and \u201CRestore from clipboard\u201D.")
                .setPositiveButton("OK", null).show()
            return
        }
        val opt = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false).setServerClientId(GoogleSync.clientId(this)).build()
        val req = androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(opt).build()
        androidx.credentials.CredentialManager.create(this).getCredentialAsync(this, req, null, ContextCompat.getMainExecutor(this),
            object : androidx.credentials.CredentialManagerCallback<androidx.credentials.GetCredentialResponse, androidx.credentials.exceptions.GetCredentialException> {
                override fun onResult(result: androidx.credentials.GetCredentialResponse) {
                    val cred = result.credential
                    if (cred is androidx.credentials.CustomCredential &&
                        cred.type == com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        try {
                            val g = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(cred.data)
                            GoogleSync.saveProfile(this@MainActivity, g.displayName ?: g.id, g.id)
                            toast("Signed in as " + g.id)
                            refreshPages()
                        } catch (e: Exception) { toast("Couldn\u2019t read the Google account") }
                    } else toast("Unexpected sign-in result")
                }
                override fun onError(e: androidx.credentials.exceptions.GetCredentialException) { toast("Sign-in cancelled or failed") }
            })
    }

    private fun googleSignOut() {
        GoogleSync.clear(this)
        try {
            androidx.credentials.CredentialManager.create(this).clearCredentialStateAsync(
                androidx.credentials.ClearCredentialStateRequest(), null, ContextCompat.getMainExecutor(this),
                object : androidx.credentials.CredentialManagerCallback<Void?, androidx.credentials.exceptions.ClearCredentialException> {
                    override fun onResult(result: Void?) { }
                    override fun onError(e: androidx.credentials.exceptions.ClearCredentialException) { }
                })
        } catch (e: Exception) { /* signed out on this phone either way */ }
        toast("Signed out")
        refreshPages()
    }

    /** asks Google for permission to use the app's own Drive folder; gives a short-lived token or null */
    private fun withDriveToken(done: (String?) -> Unit) {
        val req = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
            .setRequestedScopes(listOf(com.google.android.gms.common.api.Scope("https://www.googleapis.com/auth/drive.appdata"))).build()
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(this).authorize(req)
            .addOnSuccessListener { r ->
                if (r.hasResolution()) {
                    val pi = r.pendingIntent
                    if (pi == null) done(null) else {
                        authCont = done
                        try { authLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }
                        catch (e: Exception) { authCont = null; done(null) }
                    }
                } else done(r.accessToken)
            }
            .addOnFailureListener { done(null) }
    }

    /** everything worth saving as one JSON text: website data (notes, bookmarks, tasks...) plus the app's own lists and switches */
    private fun collectBackup(cb: (String) -> Unit) {
        val site = tabs.firstOrNull { (it.web.url ?: "").startsWith(siteUrl) }
        fun finish(webJson: String?) {
            val o = JSONObject()
            o.put("v", 1); o.put("t", System.currentTimeMillis()); o.put("app", BuildConfig.VERSION_NAME)
            if (webJson != null) try { o.put("web", JSONObject(webJson)) } catch (_: Exception) { }
            val bm = org.json.JSONArray()
            bstore.bookmarks().forEach { bm.put(JSONObject().put("t", it.title).put("u", it.url).put("ts", it.time)) }
            o.put("bookmarks", bm)
            o.put("searches", org.json.JSONArray(bstore.searches()))
            o.put("webprefs", bstore.webPrefs())
            o.put("zoom", bstore.zoom); o.put("adblock", bstore.adblock); o.put("cleanLinks", bstore.cleanLinks)
            o.put("cookieHide", bstore.cookieHide); o.put("darkPages", bstore.darkPages); o.put("autoBurn", bstore.autoBurn)
            o.put("theme", AppTheme.get(this))
            cb(o.toString())
        }
        if (site == null) finish(null)
        else site.web.evaluateJavascript("window.xsExport?window.xsExport():null") { r ->
            val txt = try { org.json.JSONTokener(r ?: "null").nextValue() as? String } catch (_: Exception) { null }
            finish(txt)
        }
    }

    private fun applyBackup(json: String): Boolean {
        val o = try { JSONObject(json) } catch (e: Exception) { return false }
        if (!o.has("v")) return false
        o.optJSONArray("bookmarks")?.let { a ->
            val items = ArrayList<BrowserStore.Item>()
            for (i in 0 until a.length()) { val b = a.getJSONObject(i); items.add(BrowserStore.Item(b.optString("t"), b.optString("u"), b.optLong("ts"))) }
            bstore.mergeBookmarks(items)
        }
        o.optJSONArray("searches")?.let { a -> for (i in a.length() - 1 downTo 0) bstore.addSearch(a.getString(i)) }
        o.optJSONObject("webprefs")?.let { w -> val ks = w.keys(); while (ks.hasNext()) { val k = ks.next(); bstore.putWebPref(k, w.get(k)) } }
        if (o.has("zoom")) { bstore.zoom = o.optInt("zoom", 100); baseZoom = bstore.zoom; tabs.forEach { it.web.settings.textZoom = baseZoom } }
        if (o.has("adblock")) bstore.adblock = o.optBoolean("adblock", true)
        if (o.has("cleanLinks")) bstore.cleanLinks = o.optBoolean("cleanLinks", true)
        if (o.has("cookieHide")) bstore.cookieHide = o.optBoolean("cookieHide", true)
        if (o.has("darkPages")) bstore.darkPages = o.optBoolean("darkPages", false)
        if (o.has("autoBurn")) bstore.autoBurn = o.optBoolean("autoBurn", false)
        if (o.has("theme")) AppTheme.set(this, o.optString("theme"))
        o.optJSONObject("web")?.let { w ->
            bstore.pendingWeb = w.toString()
            val site = tabs.firstOrNull { (it.web.url ?: "").startsWith(siteUrl) }
            if (site != null) {
                site.web.evaluateJavascript("window.xsImport&&window.xsImport(" + JSONObject.quote(w.toString()) + ")", null)
                bstore.pendingWeb = null
            } else web.loadUrl("$siteUrl/")
        }
        repaintChrome(); updateStrip(); refreshPages()
        return true
    }

    private fun cloudBackup() {
        if (EmailSync.signedIn(this)) { emailBackup(true); return }
        toast("Backing up\u2026")
        withDriveToken { token ->
            if (token == null) { toast("Couldn\u2019t get permission for Google Drive"); return@withDriveToken }
            collectBackup { json ->
                Thread {
                    val ok = try { GoogleSync.upload(token, json) } catch (e: Exception) { false }
                    runOnUiThread {
                        if (ok) { GoogleSync.setLastBackup(this, System.currentTimeMillis()); refreshPages(); toast("Backed up to your Google Drive") }
                        else toast("Backup failed. Check your connection.")
                    }
                }.start()
            }
        }
    }

    private fun cloudRestore() {
        if (EmailSync.signedIn(this)) { emailRestore(); return }
        toast("Restoring\u2026")
        withDriveToken { token ->
            if (token == null) { toast("Couldn\u2019t get permission for Google Drive"); return@withDriveToken }
            Thread {
                val json = try { GoogleSync.download(token) } catch (e: Exception) { null }
                runOnUiThread {
                    if (json == null) toast("No backup found in your Google Drive")
                    else if (applyBackup(json)) toast("Restored from Google Drive") else toast("That backup couldn\u2019t be read")
                }
            }.start()
        }
    }

    private fun cloudDelete() {
        if (EmailSync.signedIn(this)) { emailDelete(); return }
        withDriveToken { token ->
            if (token == null) { toast("Couldn\u2019t get permission for Google Drive"); return@withDriveToken }
            Thread {
                val ok = try { GoogleSync.delete(token) } catch (e: Exception) { false }
                runOnUiThread { if (ok) { GoogleSync.setLastBackup(this, 0L); refreshPages(); toast("Cloud data deleted") } else toast("Couldn\u2019t delete. Try again.") }
            }.start()
        }
    }

    // ---- email account (phones without Google Play services) ----
    private fun showEmailSignIn() {
        val pad = dp(20)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(4), pad, 0) }
        val email = android.widget.EditText(this).apply {
            hint = "Email"; setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val pw = android.widget.EditText(this).apply {
            hint = "Password (8 or more characters)"; setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(email); box.addView(pw)
        val dlg = AlertDialog.Builder(this).setTitle("Sign in with email")
            .setMessage("New here? Tap Create account. Your bookmarks, searches, notes and settings are backed up to your account, and you can restore them on any phone.")
            .setView(box)
            .setPositiveButton("Sign in", null).setNeutralButton("Create account", null).setNegativeButton("Cancel", null).create()
        dlg.setOnShowListener {
            fun go(create: Boolean) {
                val e = email.text.toString().trim()
                val p = pw.text.toString()
                if (!e.contains("@") || !e.contains(".")) { toast("Enter a valid email address"); return }
                if (p.length < 8) { toast("The password needs at least 8 characters"); return }
                val b1 = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                val b2 = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
                b1.isEnabled = false; b2.isEnabled = false
                toast("Connecting\u2026 the server can take a few seconds to wake up")
                Thread {
                    val r = EmailSync.auth(this, serverBase, e, p, create)
                    runOnUiThread {
                        if (r.ok) {
                            dlg.dismiss()
                            toast(if (create) "Account created" else "Signed in. Tap \u201CRestore from my account\u201D to bring back your data.")
                            refreshPages()
                            if (create) emailBackup(false)
                        } else {
                            b1.isEnabled = true; b2.isEnabled = true
                            toast(r.error)
                        }
                    }
                }.start()
            }
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go(false) }
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { go(true) }
        }
        dlg.show()
    }

    private fun emailBackup(manual: Boolean) {
        if (manual) toast("Backing up\u2026 the server can take a few seconds to wake up")
        collectBackup { json ->
            Thread {
                val r = EmailSync.upload(this, serverBase, json)
                runOnUiThread {
                    when {
                        r.ok -> {
                            GoogleSync.setLastBackup(this, System.currentTimeMillis())
                            if (manual) { refreshPages(); toast("Backed up to your x-search account") }
                        }
                        r.code == 401 -> { EmailSync.forget(this); refreshPages(); if (manual) toast("Please sign in again") }
                        manual -> toast("Backup failed. " + r.error)
                        else -> { }
                    }
                }
            }.start()
        }
    }

    private fun emailRestore() {
        toast("Restoring\u2026 the server can take a few seconds to wake up")
        Thread {
            val (json, r) = EmailSync.download(this, serverBase)
            runOnUiThread {
                when {
                    json != null -> if (applyBackup(json)) toast("Restored from your account") else toast("That backup couldn\u2019t be read")
                    r.code == 404 -> toast("No backup in your account yet. Tap Back up now first.")
                    r.code == 401 -> { EmailSync.forget(this); refreshPages(); toast("Please sign in again") }
                    else -> toast(r.error)
                }
            }
        }.start()
    }

    private fun emailDelete() {
        Thread {
            val r = EmailSync.deleteAccount(this, serverBase)
            runOnUiThread {
                if (r.ok || r.code == 401) { refreshPages(); toast("Account and cloud data deleted") } else toast(r.error)
            }
        }.start()
    }

    private fun emailSignOut() {
        Thread { EmailSync.signOut(this, serverBase) }.start()
        toast("Signed out")
        refreshPages()
    }

    // ---- backup without any account or server: a file, or an email to yourself ----
    private val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) collectBackup { json ->
            Thread {
                val ok = try { contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) } != null } catch (e: Exception) { false }
                runOnUiThread { toast(if (ok) "Backup saved" else "Couldn\u2019t save the file") }
            }.start()
        }
    }
    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) Thread {
            val body = try { contentResolver.openInputStream(uri)?.use { ins -> ins.bufferedReader().use { r -> r.readText().take(8_000_000) } } } catch (e: Exception) { null }
            runOnUiThread {
                if (body.isNullOrBlank()) toast("Couldn\u2019t read that file")
                else AlertDialog.Builder(this).setTitle("Restore from this file?")
                    .setMessage("Bookmarks and searches are merged. Settings and notes from the backup replace the ones on this phone.")
                    .setPositiveButton("Restore") { _, _ -> if (applyBackup(body)) toast("Backup restored") else toast("That file isn\u2019t an x-search backup") }
                    .setNegativeButton("Cancel", null).show()
            }
        }.start()
    }

    /** opens the email app with the backup as the message text; paste it back with "Restore from clipboard" */
    private fun emailBackupToSelf() {
        collectBackup { json ->
            if (json.length > 150_000) { toast("Too big for an email. Use \u201CSave backup to a file\u201D."); return@collectBackup }
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "x-search backup")
                    putExtra(Intent.EXTRA_TEXT, json)
                }, "Email backup to myself"))
            } catch (e: Exception) { toast("No email app found") }
        }
    }

    private fun copyBackupToClipboard() {
        collectBackup { json ->
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("x-search backup", json))
            toast("Backup copied. Keep it somewhere safe.")
        }
    }

    private fun restoreFromClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (t.isEmpty()) { toast("Copy a backup first"); return }
        AlertDialog.Builder(this).setTitle("Restore from clipboard?")
            .setMessage("Bookmarks and searches are merged. Settings and notes from the backup replace the ones on this phone.")
            .setPositiveButton("Restore") { _, _ -> if (applyBackup(t)) toast("Backup restored") else toast("The clipboard doesn\u2019t hold an x-search backup") }
            .setNegativeButton("Cancel", null).show()
    }

    // ---- Permissions: one clean card per permission, tap to allow or manage ----
    private fun locAllowed() = hasPerm(Manifest.permission.ACCESS_FINE_LOCATION) || hasPerm(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun notifAllowed() = androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()
    private fun installAllowed() = if (Build.VERSION.SDK_INT >= 26) packageManager.canRequestPackageInstalls() else true

    private fun openAppSettings() {
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        catch (e: Exception) { Toast.makeText(this, "Couldn't open app settings", Toast.LENGTH_SHORT).show() }
    }

    private fun permRow(p: Pal, ic: String, title: String, desc: String, allowed: Boolean, onTap: () -> Unit): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            val tv = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) setBackgroundResource(tv.resourceId)
        }
        val badge = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#6246EA"), Color.parseColor("#14B8D4"))).apply { shape = GradientDrawable.OVAL }
        }
        badge.addView(icon(ic, Color.WHITE), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        r.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = title; setTextColor(p.tx); textSize = 16.5f })
        col.addView(TextView(this).apply { text = desc; setTextColor(p.sub); textSize = 13f; setPadding(0, dp(2), 0, 0) })
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14); rightMargin = dp(8) })
        val tone = if (allowed) p.ok else p.bad
        r.addView(TextView(this).apply {
            text = if (allowed) "Allowed" else "Allow"; setTextColor(if (allowed) tone else Color.WHITE); textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD); gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                if (allowed) setColor(Color.argb(40, Color.red(tone), Color.green(tone), Color.blue(tone))) else setColor(p.acc)
            }
            setPadding(dp(14), dp(7), dp(14), dp(7))
        })
        r.setOnClickListener { onTap() }
        return r
    }

    private fun buildPermissions(c: LinearLayout, p: Pal) {
        val note = TextView(this).apply {
            text = "Choose what x-search may use. Websites still ask you first, and you can change any of these later."
            setTextColor(p.sub); textSize = 14f; setPadding(dp(24), dp(4), dp(24), dp(4))
        }
        c.addView(note)
        c.addView(sLabel(p, "App permissions"))
        c.addView(sCard(p, listOf(
            permRow(p, "pin", "Location", "For \u201Cnear me\u201D, weather and maps", locAllowed()) {
                if (locAllowed()) openAppSettings() else permPageLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            permRow(p, "mic", "Microphone", "For voice search and sites that listen", hasPerm(Manifest.permission.RECORD_AUDIO)) {
                if (hasPerm(Manifest.permission.RECORD_AUDIO)) openAppSettings() else permPageLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            },
            permRow(p, "bell", "Notifications", "Download progress and finished downloads", notifAllowed()) {
                if (notifAllowed()) {
                    try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (e: Exception) { openAppSettings() }
                } else if (Build.VERSION.SDK_INT >= 33) permPageLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                else openAppSettings()
            },
            permRow(p, "dl", "Install apps", "Open APK files you download", installAllowed()) {
                if (installAllowed() || Build.VERSION.SDK_INT < 26) openAppSettings() else try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } catch (e: Exception) { openAppSettings() }
            }
        )))
        c.addView(sLabel(p, "Websites"))
        c.addView(sCard(p, listOf(
            sRow(p, "Site settings", "Desktop site, dark page and JavaScript for the open site") { showSiteSettings() },
            sRow(p, "All app permissions", "Open Android settings for x-search") { openAppSettings() }
        )))
    }

    // ---- menu ----
    private fun showMenu(toolbox: Boolean = false) {
        val url = web.url ?: ""
        val isWeb = url.startsWith("http://") || url.startsWith("https://")
        val t = tabs[curIdx]
        val act: (Int) -> Unit = { i ->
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
                9 -> if (isWeb) startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, cleanUrl(url)), null))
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
                    cm.setPrimaryClip(ClipData.newPlainText("link", cleanUrl(url)))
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
                    baseZoom = next
                    tabs.forEach { it.web.settings.textZoom = next }
                    Toast.makeText(this, "Text size $next%", Toast.LENGTH_SHORT).show()
                }
                22 -> {
                    val on = !web.settings.blockNetworkImage
                    tabs.forEach { it.web.settings.blockNetworkImage = on }
                    Toast.makeText(this, if (on) "Data saver on: images hidden" else "Data saver off", Toast.LENGTH_SHORT).show()
                    web.reload()
                }
                23 -> web.evaluateJavascript("window.xsPrivate&&window.xsPrivate()", null)
                24 -> web.evaluateJavascript("window.xsNight&&window.xsNight()", null)
                25 -> finishAffinity()
                34 -> showSiteSettings()
                35 -> if (isWeb && !url.startsWith(siteUrl)) web.evaluateJavascript(READER_JS) { r ->
                    if (r == null || r.contains("no")) Toast.makeText(this, "No article found on this page", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "Open an article first", Toast.LENGTH_SHORT).show()
                36 -> readAloud()
                37 -> if (isWeb) addTab("$siteUrl/?q=" + Uri.encode("qr " + cleanUrl(url)), true)
                38 -> toggleFocus()
                27 -> savePageOffline()
                28 -> showSaved()
                29 -> { bstore.cleanLinks = !bstore.cleanLinks; Toast.makeText(this, if (bstore.cleanLinks) "Tracking parameters will be removed from links" else "Link cleaning off", Toast.LENGTH_SHORT).show() }
                30 -> { bstore.cookieHide = !bstore.cookieHide; Toast.makeText(this, if (bstore.cookieHide) "Cookie banners hidden" else "Cookie banners shown", Toast.LENGTH_SHORT).show(); web.reload() }
                31 -> { bstore.darkPages = !bstore.darkPages; applyPageTweaks(web, web.url); Toast.makeText(this, if (bstore.darkPages) "Dark pages on" else "Dark pages off", Toast.LENGTH_SHORT).show(); if (!bstore.darkPages) web.reload() }
                32 -> AlertDialog.Builder(this).setTitle("Burn session?")
                    .setMessage("Clears history, cookies, cache and form data, closes all other tabs and returns home. Your notes, bookmarks and saved pages stay.")
                    .setPositiveButton("Burn") { _, _ -> burn() }.setNegativeButton("Cancel", null).show()
                33 -> { bstore.autoBurn = !bstore.autoBurn; Toast.makeText(this, if (bstore.autoBurn) "Session will be burned when you exit" else "Burn on exit off", Toast.LENGTH_SHORT).show() }
                26 -> try {
                    val sc = androidx.core.content.pm.ShortcutInfoCompat.Builder(this, "page-" + url.hashCode())
                        .setShortLabel((web.title ?: "x-search").take(24).ifBlank { "x-search" })
                        .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(this, R.mipmap.ic_launcher))
                        .setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(if (isWeb) url else "$siteUrl/")))
                        .build()
                    androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(this, sc, null)
                } catch (e: Exception) {
                    Toast.makeText(this, "Your launcher doesn't support this", Toast.LENGTH_SHORT).show()
                }
                16 -> openSiteAction("ai")
                17 -> openSettingsPage()
                40 -> AlertDialog.Builder(this).setTitle("Add to\u2026")
                    .setItems(arrayOf(if (isWeb && bstore.isBookmarked(url)) "Remove bookmark" else "Bookmarks", "Saved pages (read offline)")) { _, w ->
                        when (w) {
                            0 -> if (isWeb) {
                                val on = bstore.toggleBookmark(web.title ?: "", url)
                                Toast.makeText(this, if (on) "Bookmarked" else "Bookmark removed", Toast.LENGTH_SHORT).show()
                            } else Toast.makeText(this, "Open a web page first", Toast.LENGTH_SHORT).show()
                            else -> savePageOffline()
                        }
                    }.show()
                41 -> AlertDialog.Builder(this).setTitle("Bookmarks & history")
                    .setItems(arrayOf("Bookmarks", "History", "Saved pages")) { _, w ->
                        when (w) { 0 -> showBookmarks(); 1 -> showHistory(); else -> showSaved() }
                    }.show()
                42 -> showMenu(true)
                43 -> setFullScreenMode(!fullScreenOn)
                45 -> try {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                    Toast.makeText(this, "Tap Browser app, then choose x-search", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(this, "Open Settings > Apps > Default apps > Browser app", Toast.LENGTH_LONG).show()
                }
                46 -> {
                    val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
                    if (!bstore.appLock && !km.isDeviceSecure) {
                        Toast.makeText(this, "Set a screen lock in Android settings first", Toast.LENGTH_LONG).show()
                    } else {
                        bstore.appLock = !bstore.appLock
                        needLock = false
                        lastLeft = android.os.SystemClock.elapsedRealtime()
                        Toast.makeText(this, if (bstore.appLock) "App lock on. x-search asks for your screen lock after 30 seconds away." else "App lock off", Toast.LENGTH_LONG).show()
                    }
                }
                44 -> if (closedUrls.isEmpty()) Toast.makeText(this, "No closed tabs", Toast.LENGTH_SHORT).show()
                      else addTab(closedUrls.removeAt(closedUrls.size - 1), true)
                18 -> web.scrollTo(0, 0)
                19 -> {
                    while (tabs.size > 1) closeTab(tabs.size - 1)
                    web.loadUrl("$siteUrl/")
                }
                15 -> AlertDialog.Builder(this).setTitle("x-search " + BuildConfig.VERSION_NAME)
                    .setMessage("Developed by Whitekid Techzw x Sancho Tech\n\nSearch, AI Mode, tabs, a download manager with pause and install, and more in one app.")
                    .setPositiveButton("OK", null).show()
            }
        }
        web.evaluateJavascript("(window.xsState?window.xsState():'{}')") { r ->
            var p = false
            var n = nightUi
            try {
                val str = org.json.JSONTokener(r ?: "null").nextValue() as? String
                if (str != null) { val o = JSONObject(str); p = o.optBoolean("p", false); n = o.optBoolean("n", nightUi) }
            } catch (e: Exception) { }
            showPopupMenu(act, p, n, if (toolbox) 1 else 0)
        }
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

    // ---- focus mode: distracting sites are blocked until the timer ends ----
    private val focusHosts = listOf("facebook.com", "instagram.com", "tiktok.com", "twitter.com", "x.com", "youtube.com", "reddit.com", "snapchat.com", "netflix.com", "twitch.tv")

    private fun focusActive() = bstore.focusUntil > System.currentTimeMillis()

    private fun isFocusBlocked(host: String?): Boolean {
        if (!focusActive() || host == null) return false
        val h = host.lowercase()
        return focusHosts.any { h == it || h.endsWith(".$it") }
    }

    private fun toggleFocus() {
        if (focusActive()) {
            bstore.focusUntil = 0L
            Toast.makeText(this, "Focus mode off", Toast.LENGTH_SHORT).show()
            return
        }
        val mins = intArrayOf(25, 60, 120, 240)
        AlertDialog.Builder(this).setTitle("Focus mode")
            .setMessage("Blocks " + focusHosts.take(6).joinToString(", ") + " and a few more until the timer ends. Turn it off from this menu if you must.")
            .setItems(arrayOf("25 minutes", "1 hour", "2 hours", "4 hours")) { _, i ->
                bstore.focusUntil = System.currentTimeMillis() + mins[i] * 60000L
                Toast.makeText(this, "Focus mode on for " + mins[i] + " minutes", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun focusPage(view: WebView?, host: String) {
        val until = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(bstore.focusUntil))
        val bg = if (nightUi) "#0E0F1C" else "#ffffff"
        val fg = if (nightUi) "#ECEBFF" else "#0E0F1C"
        val html = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><body style='margin:0;display:grid;place-items:center;min-height:100vh;background:$bg;color:$fg;font-family:sans-serif;text-align:center;padding:24px'><div><h2>Focus mode is on</h2><p>$host is blocked until $until.</p><p style='opacity:.7'>Menu, then Focus mode, to turn it off.</p></div>"
        view?.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
    }

    // ---- per-site rules, reader view, read aloud ----
    private var baseZoom = 100
    private var reading = false

    private fun setDesktop(tb: Tab, on: Boolean) {
        tb.desktop = on
        val st = tb.web.settings
        if (on) { st.userAgentString = desktopUa; st.useWideViewPort = true; st.loadWithOverviewMode = true }
        else { st.userAgentString = defaultUa; st.useWideViewPort = false; st.loadWithOverviewMode = false }
    }

    /** applies this site's saved rules before it loads; returns true when the user agent changed and the page must be loaded again */
    private fun applyRule(tb: Tab, host: String): Boolean {
        val st = tb.web.settings
        val rule = bstore.siteRule(host)
        st.javaScriptEnabled = host == siteHost || !rule.optBoolean("nojs", false)
        st.textZoom = if (rule.has("zoom")) rule.optInt("zoom", baseZoom) else baseZoom
        if (rule.has("desktop") && rule.optBoolean("desktop") != tb.desktop) { setDesktop(tb, rule.optBoolean("desktop")); return true }
        return false
    }

    private fun showSiteSettings() {
        val u = web.url ?: ""
        val host = Uri.parse(u).host
        if (host == null || host == siteHost || !(u.startsWith("http://") || u.startsWith("https://"))) {
            Toast.makeText(this, "Open a website first", Toast.LENGTH_SHORT).show()
            return
        }
        val rule = bstore.siteRule(host)
        val labels = arrayOf("Always desktop site", "Always dark page", "Block JavaScript")
        val checked = booleanArrayOf(rule.optBoolean("desktop"), rule.optBoolean("dark"), rule.optBoolean("nojs"))
        AlertDialog.Builder(this).setTitle(host.removePrefix("www."))
            .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Save") { _, _ ->
                val r = bstore.siteRule(host)
                r.put("desktop", checked[0]); r.put("dark", checked[1]); r.put("nojs", checked[2])
                bstore.setSiteRule(host, r)
                applyRule(tabs[curIdx], host)
                web.reload()
            }
            .setNeutralButton("Text size") { _, _ -> pickSiteZoom(host) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pickSiteZoom(host: String) {
        val opts = intArrayOf(0, 85, 100, 115, 130, 150)
        AlertDialog.Builder(this).setTitle("Text size on " + host.removePrefix("www."))
            .setItems(arrayOf("Default", "85%", "100%", "115%", "130%", "150%")) { _, i ->
                val r = bstore.siteRule(host)
                if (opts[i] == 0) r.remove("zoom") else r.put("zoom", opts[i])
                bstore.setSiteRule(host, r)
                applyRule(tabs[curIdx], host)
            }.show()
    }

    private fun speakNative(text: String) {
        val chunks = text.chunked(3500)
        fun say() {
            tts?.stop()
            chunks.forEachIndexed { i, c -> tts?.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "xsr$i") }
        }
        if (tts == null) {
            tts = TextToSpeech(applicationContext) { st ->
                ttsReady = st == TextToSpeech.SUCCESS
                if (ttsReady) { tts?.language = Locale.getDefault(); say() }
            }
        } else if (ttsReady) say()
    }

    private fun readAloud() {
        if (reading && tts?.isSpeaking == true) {
            tts?.stop(); reading = false
            Toast.makeText(this, "Stopped reading", Toast.LENGTH_SHORT).show()
            return
        }
        web.evaluateJavascript(EXTRACT_JS) { r ->
            val txt = try { org.json.JSONTokener(r ?: "null").nextValue() as? String } catch (e: Exception) { null }
            if (txt.isNullOrBlank()) Toast.makeText(this, "Nothing to read here", Toast.LENGTH_SHORT).show()
            else {
                reading = true
                speakNative(txt.take(30000))
                Toast.makeText(this, "Reading aloud. Choose Read page aloud again to stop", Toast.LENGTH_LONG).show()
            }
        }
    }

    // ---- privacy and power tools ----
    private val trackParams = Regex("^(utm_.*|fbclid|gclid|dclid|msclkid|mc_eid|mc_cid|igshid|yclid|_hsenc|_hsmi|ref_src|ref_url|spm|vero_id)$", RegexOption.IGNORE_CASE)

    /** removes tracking parameters and unwraps google.com/url?q=... redirects */
    private fun cleanUrl(raw: String): String {
        if (!bstore.cleanLinks) return raw
        return try {
            var u = Uri.parse(raw)
            val h = (u.host ?: "").removePrefix("www.")
            if (h.startsWith("google.") && u.path == "/url") {
                val t = u.getQueryParameter("q") ?: u.getQueryParameter("url")
                if (t != null && t.startsWith("http")) u = Uri.parse(t)
            }
            val names = u.queryParameterNames
            if (names.none { trackParams.matches(it) }) return u.toString()
            val b = u.buildUpon().clearQuery()
            names.filter { !trackParams.matches(it) }.forEach { n -> u.getQueryParameters(n).forEach { v -> b.appendQueryParameter(n, v) } }
            b.build().toString()
        } catch (e: Exception) { raw }
    }

    /** hides cookie banners and applies dark pages on other websites (never on x-search itself) */
    private fun applyPageTweaks(view: WebView?, url: String?) {
        val v = view ?: return
        val u = url ?: return
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return
        if (Uri.parse(u).host == siteHost) return
        if (bstore.cookieHide) v.evaluateJavascript(COOKIE_JS, null)
        val dark = bstore.darkPages || bstore.siteRule(Uri.parse(u).host ?: "").optBoolean("dark", false)
        v.evaluateJavascript(if (dark) DARK_ON_JS else DARK_OFF_JS, null)
    }

    private fun burn() {
        bstore.clearHistory()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        tabs.forEach { it.web.clearCache(true); it.web.clearHistory(); it.web.clearFormData() }
        while (tabs.size > 1) closeTab(tabs.size - 1)
        closedUrls.clear()
        tabs.forEach { it.trail = NavTrail() }
        getSharedPreferences("xs_session", MODE_PRIVATE).edit().clear().apply()
        ImageSaver.clear(this)
        web.loadUrl("$siteUrl/")
        Toast.makeText(this, "Session burned", Toast.LENGTH_SHORT).show()
    }

    private fun savePageOffline() {
        val u = web.url ?: ""
        if (!(u.startsWith("http://") || u.startsWith("https://"))) {
            Toast.makeText(this, "Open a web page first", Toast.LENGTH_SHORT).show()
            return
        }
        val dir = File(filesDir, "saved")
        dir.mkdirs()
        val stamp = System.currentTimeMillis()
        val f = File(dir, "$stamp.mht")
        val title = web.title ?: u
        web.saveWebArchive(f.absolutePath, false) { done ->
            runOnUiThread {
                if (done != null) {
                    bstore.addSaved(title, u, stamp)
                    Toast.makeText(this, "Saved for offline reading", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "Couldn't save this page", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showSaved() {
        val list = bstore.saved()
        if (list.isEmpty()) {
            Toast.makeText(this, "No saved pages yet. Menu > Save page offline", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle("Saved pages")
            .setItems(list.map { p -> p.title.ifBlank { p.url }.take(60) }.toTypedArray()) { _, i ->
                val pg = list[i]
                val f = File(File(filesDir, "saved"), "${pg.time}.mht")
                AlertDialog.Builder(this).setTitle(pg.title.ifBlank { pg.url }.take(60))
                    .setItems(arrayOf("Open", "Delete")) { _, w ->
                        if (w == 0) {
                            if (f.exists()) web.loadUrl("file://" + f.absolutePath)
                            else Toast.makeText(this, "File is missing", Toast.LENGTH_SHORT).show()
                        } else {
                            f.delete(); bstore.removeSaved(pg.time)
                            Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
                        }
                    }.show()
            }
            .setNegativeButton("Close", null).show()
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
        val rootV = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Pal(this@MainActivity).page) }
        val title = TextView(this).apply { setTextColor(cTx()); textSize = 20f; setPadding(dp(16), dp(16), dp(16), dp(8)) }
        fun tbtn(label: String, f: () -> Unit) = TextView(this).apply {
            text = label; setTextColor(Pal(this@MainActivity).accTx); textSize = 16f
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
                    setColor(Pal(this@MainActivity).card); cornerRadius = dp(14).toFloat()
                    if (i == curIdx) setStroke(dp(2), Color.parseColor("#6246EA"))
                }
                setOnClickListener { selectTab(i); dlg.dismiss() }
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            top.addView(TextView(this).apply {
                text = host.ifBlank { "\u2014" }.removePrefix("www.").take(22); setTextColor(cMut()); textSize = 12f; maxLines = 1
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply {
                text = "\u2715"; setTextColor(cTx()); textSize = 16f; setPadding(dp(10), 0, 0, dp(6))
                setOnClickListener { closeTab(i); dlg.dismiss(); if (tabs.size > 0) showTabs() }
            })
            c.addView(top)
            c.addView(TextView(this).apply {
                text = label.take(70); setTextColor(cTx()); textSize = 15f; maxLines = 3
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
        fromOutside = true
        handleIntent(intent)
        fromOutside = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        saveSession()
    }

    override fun onResume() {
        super.onResume()
        DownloadEngine.addListener(this)
        updateStrip()
        web.onResume()
        if (pageViews.isNotEmpty()) refreshPages()
        checkLock()
    }

    override fun onStop() {
        super.onStop()
        lastLeft = android.os.SystemClock.elapsedRealtime()
        saveSession()
        // signed in with email: keep the cloud copy fresh without asking (at most once a day)
        if (EmailSync.signedIn(this) && System.currentTimeMillis() - GoogleSync.lastBackup(this) > 24L * 3600_000L) emailBackup(false)
    }

    /** video playing full screen + Home button = a small floating window instead of stopping */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (customView != null) try {
            enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(16, 9)).build())
        } catch (_: Exception) { }
    }

    private fun checkLock() {
        if (!bstore.appLock || locking) return
        if (!needLock && android.os.SystemClock.elapsedRealtime() - lastLeft < 30_000) return
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        if (!km.isDeviceSecure) {
            bstore.appLock = false; needLock = false
            Toast.makeText(this, "App lock needs a screen lock. Set one in Android settings.", Toast.LENGTH_LONG).show()
            return
        }
        val i = km.createConfirmDeviceCredentialIntent("x-search", "Unlock to continue") ?: return
        locking = true
        showLockCover()
        try { lockLauncher.launch(i) } catch (_: Exception) { locking = false; hideLockCover() }
    }

    private fun showLockCover() {
        if (lockCover != null) return
        val v = View(this).apply { setBackgroundColor(Pal(this@MainActivity).page); isClickable = true }
        lockCover = v
        addContentView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun hideLockCover() {
        (lockCover?.parent as? ViewGroup)?.removeView(lockCover)
        lockCover = null
    }

    override fun onPause() {
        DownloadEngine.removeListener(this)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (bstore.autoBurn && isFinishing) {
            bstore.clearHistory()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            tabs.forEach { it.web.clearCache(true) }
        }
        tts?.stop()
        tts?.shutdown()
        tts = null
        tabs.forEach { it.sr.removeView(it.web); it.web.destroy() }
        super.onDestroy()
    }

    // ---- what the app was opened with: icon, shortcut, shared text, selected text, or a link ----
    private fun handleIntent(i: Intent?) {
        var target = siteUrl + "/"
        // tabs were just restored: a plain launch (icon, recents) keeps them as they were
        if (sessionRestored && (i == null || i.action == null || i.action == Intent.ACTION_MAIN)) return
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
                            "search" -> Handler(Looper.getMainLooper()).postDelayed({ showSearchPage("") }, 350)
                            "images", "videos", "news", "apps", "maps" -> target = siteUrl + "/?tab=" + d.host
                        }
                    } else if (d.scheme == "http" || d.scheme == "https") {
                        // a link tapped in another app (WhatsApp, SMS...): plain http is upgraded because the app blocks cleartext traffic
                        val link = if (d.scheme == "http") d.buildUpon().scheme("https").build().toString() else d.toString()
                        if (fromOutside || sessionRestored) { addTab(link, true); return }
                        target = link
                    } else if (d.scheme == "content" || d.scheme == "file") {
                        target = d.toString()
                    }
                }
            }
            Intent.ACTION_WEB_SEARCH -> {
                val t = i.getStringExtra(android.app.SearchManager.QUERY)
                if (!t.isNullOrBlank()) target = siteUrl + "/?q=" + Uri.encode(t.trim().take(300))
            }
        }
        if (sessionRestored && target == siteUrl + "/") return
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
        browserBar.visibility = View.GONE
        if (!::navUrl.isInitialized) return
        val u = url ?: ""
        val h = Uri.parse(u).host
        if (u.startsWith("file://") && !u.contains("android_asset")) {
            navUrl.text = "Saved page (offline)"
            lockView.setColorFilter(cMut())
        } else if (h == null || h == siteHost) {
            val q = Uri.parse(u).getQueryParameter("q")
            navUrl.text = if (q.isNullOrBlank()) "Search or enter URL" else q
            navUrl.setTextColor(cTx())
            lockView.setColorFilter(cMut())
        } else {
            val host = h.removePrefix("www.")
            var rest = u.substringAfter(h, "")
            if (rest == "/") rest = ""
            val sp = android.text.SpannableString(host + rest)
            sp.setSpan(android.text.style.ForegroundColorSpan(cMut()), host.length, sp.length, 0)
            navUrl.text = sp
            navUrl.setTextColor(cTx())
            lockView.setColorFilter(if (u.startsWith("http://")) Color.parseColor("#D93025") else cMut())
        }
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
        val green = Color.parseColor("#188038")
        val purple = Color.parseColor("#6246EA")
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

    /** page, icons and /api/ routes for the x-search site come from inside the app (assets/web + LocalApi) */
    private fun packAsset(path: String, mime: String): WebResourceResponse? = try {
        val h = HashMap<String, String>()
        h["Cache-Control"] = "max-age=31536000"
        h["Access-Control-Allow-Origin"] = "*"
        WebResourceResponse(mime, null, 200, "OK", h, assets.open(path))
    } catch (e: Exception) { null }

    private fun serveSite(r: WebResourceRequest): WebResourceResponse? {
        val p = r.url.path ?: "/"
        if (p.startsWith("/api/")) return LocalApi.handle(siteUrl, r.url, r.method)
        if (r.method != "GET") return null
        // offline pack: wallpapers and the emoji font live in assets, outside "web/"
        if (Regex("/wp/[wt]\\d\\d\\.webp").matches(p)) return packAsset("wp/" + p.substringAfterLast('/'), "image/webp")
        if (p == "/fonts/NotoColorEmoji.ttf") return packAsset("fonts/NotoColorEmoji.ttf", "font/ttf")
        val (file, mime) = when (p) {
            "", "/", "/index.html" -> "x-search.html" to "text/html"
            "/icon.svg" -> "icon.svg" to "image/svg+xml"
            "/manifest.webmanifest" -> "manifest.webmanifest" to "application/manifest+json"
            "/sw.js" -> "sw.js" to "application/javascript"
            "/app-routes.js" -> "app-routes.js" to "application/javascript"
            "/sports-local.js" -> "sports-local.js" to "application/javascript"
            "/freesearch-local.js" -> "freesearch-local.js" to "application/javascript"
            "/world.json" -> "world.json" to "application/json"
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
        /** a web request for the page's own routes (team cards, league tables, stock quotes). Only a few data hosts are allowed. */
        @JavascriptInterface
        fun httpGet(id: String?, url: String?) {
            val rid = id ?: return
            val u = url ?: return
            runOnUiThread {
                if (!onSite()) return@runOnUiThread
                val asker = web
                val host = Uri.parse(u).host ?: ""
                val allowed = u.startsWith("https://") && (host == "stooq.com" || host == "espn.com" || host.endsWith(".espn.com"))
                Thread {
                    var status = 403
                    var body = ""
                    if (allowed) {
                        try {
                            val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                            c.connectTimeout = 8000; c.readTimeout = 10000
                            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) x-search")
                            c.setRequestProperty("Accept", "application/json,text/csv,*/*")
                            status = c.responseCode
                            body = (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText().take(4_000_000) } ?: ""
                            c.disconnect()
                        } catch (e: Exception) { status = 0; body = "" }
                    }
                    runOnUiThread {
                        asker.evaluateJavascript("window.__nf && window.__nf(" + JSONObject.quote(rid) + "," + status + "," + JSONObject.quote(body) + ")", null)
                    }
                }.start()
            }
        }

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

        /** the theme the page should show right now: "dark" or "light" (Auto follows the phone) */
        @JavascriptInterface
        fun effectiveTheme(): String = if (AppTheme.dark(this@MainActivity)) "dark" else "light"

        /** the website's search bar was tapped: open the full-screen search page */
        @JavascriptInterface
        fun openSearch(text: String?) {
            runOnUiThread { if (onSite()) editAddress(text ?: "") }
        }

        /** open the Downloads screen */
        @JavascriptInterface
        fun setTheme(mode: String?) {
            val m = (mode ?: "").let { if (it == "light" || it == "dark") it else "" }
            runOnUiThread {
                if (m != AppTheme.get(this@MainActivity)) {
                    AppTheme.set(this@MainActivity, m)
                    repaintChrome()
                    updateStrip()
                }
            }
        }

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
            if (request.isForMainFrame && (u.scheme == "http" || u.scheme == "https")) {
                // remember whether a finger started this page change, and freeze the scroll position of the page being left
                tabOf(view)?.trail?.let { it.gesture = request.hasGesture(); it.frozen = true }
            }
            if (u.scheme == "file") return false
            // every web link opens inside the app; only mail / phone / store links go to other apps
            if (u.scheme == "https" || u.scheme == "http") {
                if (u.scheme == "http" && request.isForMainFrame && request.method == "GET") {
                    view?.loadUrl(u.buildUpon().scheme("https").build().toString()); return true
                }
                if (request.isForMainFrame && isFocusBlocked(u.host)) { focusPage(view, u.host ?: ""); return true }
                if (request.isForMainFrame && request.method == "GET" && u.host != siteHost) {
                    val c = cleanUrl(u.toString())
                    if (c != u.toString()) { view?.loadUrl(c); return true }
                    val tb = tabOf(view)
                    if (tb != null && applyRule(tb, u.host ?: "")) { view?.loadUrl(u.toString()); return true }
                }
                return false
            }
            openExternal(u)
            return true
        }

        /** Android killed the web engine (usually low memory). Without this the whole app closes; with it only the tab restarts. */
        override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
            val dead = tabOf(view) ?: return true
            val idx = tabs.indexOf(dead)
            val wasCur = idx == curIdx
            val url = (dead.url.ifBlank { "$siteUrl/" })
            (dead.sr.parent as? ViewGroup)?.removeView(dead.sr)
            try { dead.sr.removeView(dead.web); dead.web.destroy() } catch (_: Exception) { }
            tabs.removeAt(idx)
            val fresh = addTab(url, false)
            fresh.trail.copyFrom(dead.trail)
            fresh.opener = dead.opener
            tabs.remove(fresh)
            tabs.add(idx.coerceIn(0, tabs.size), fresh)
            if (wasCur) selectTab(tabs.indexOf(fresh)) else updateTabCount()
            Toast.makeText(this@MainActivity, "The page ran out of memory and was reloaded", Toast.LENGTH_LONG).show()
            return true
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val r = request ?: return null
            val host = r.url.host ?: return null
            // the x-search website itself is bundled in the app and answered on the phone: no server needed
            if (host == siteHost) return serveSite(r)
            if (r.isForMainFrame) return null
            if (bstore.adblock && Trackers.isTracker(host)) {
                blocked.incrementAndGet()
                return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
            }
            // data saver: pictures are shrunk to the screen size and kept on disk
            if (bstore.dataSaver) return ImageSaver.handle(applicationContext, r)
            return null
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            tabOf(view)?.trail?.committed(url ?: "", isReload, android.os.SystemClock.elapsedRealtime(), siteHost)
            if (view === web) updateNav()
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            tabOf(view)?.trail?.frozen = true
            tabOf(view)?.url = url ?: ""
            // x-search pages do their own pull-to-refresh (spinner follows the finger); other sites keep the native one
            tabOf(view)?.sr?.isEnabled = Uri.parse(url ?: "").host != siteHost
            if (view === web) { updateBar(url); updateNav() }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            tabOf(view)?.let { tb ->
                tb.url = url ?: ""; tb.title = view?.title ?: ""
                tb.trail.frozen = false
                tb.trail.backing = false
                if (tb.restoring) { tb.restoring = false; tb.web.settings.cacheMode = WebSettings.LOAD_DEFAULT }
                // coming back to a page: put it where you had scrolled to (pages load their content a little late, so try twice)
                val ps = tb.trail.pendingScroll
                if (ps > 0 && view != null) {
                    tb.trail.pendingScroll = -1
                    Handler(Looper.getMainLooper()).postDelayed({ view.scrollTo(0, ps) }, 250)
                    Handler(Looper.getMainLooper()).postDelayed({ if (view.scrollY < ps / 2) view.scrollTo(0, ps) }, 900)
                } else tb.trail.pendingScroll = -1
            }
            if (url != null && (url.startsWith("http://") || url.startsWith("https://")) && url.trimEnd('/') != siteUrl) {
                bstore.addHistory(view?.title ?: "", url)
            }
            if (view === web) { updateBar(url); updateNav() }
            applyPageTweaks(view, url)
            if (url != null && Uri.parse(url).host == siteHost && view != null) {
                pushWebPrefs(view)
                bstore.pendingWeb?.let { pw ->
                    view.evaluateJavascript("window.xsImport&&window.xsImport(" + JSONObject.quote(pw) + ")", null)
                    bstore.pendingWeb = null
                }
            }
            if (url != null && Uri.parse(url).host == siteHost) {
                val m = AppTheme.get(this@MainActivity)
                if (m == "light" || m == "dark") view?.evaluateJavascript("try{document.documentElement.setAttribute('data-theme','$m')}catch(e){}", null)
            }
            Handler(Looper.getMainLooper()).postDelayed({ applyPageTweaks(view, url) }, 1500)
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
            t.opener = view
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

private const val COOKIE_JS = "(function(){try{var sel='#onetrust-consent-sdk,#onetrust-banner-sdk,#CybotCookiebotDialog,#cookie-banner,#cookie-notice,#cookieNotice,.cookie-banner,.cookie-consent,.cookie-notice,.cc-window,.cc-banner,#gdpr-banner,.gdpr-banner,.truste_overlay,.truste_box_overlay,#qc-cmp2-container,.fc-consent-root,[id*=\\'cookie-banner\\'],[class*=\\'cookie-banner\\'],[id*=\\'CookieConsent\\'],[id^=\\'sp_message_container\\']';if(document.getElementById('xs-ck')||!document.querySelector(sel))return;var s=document.createElement('style');s.id='xs-ck';s.textContent=sel+'{display:none!important}html,body{overflow:auto!important;position:static!important}';document.head.appendChild(s)}catch(e){}})();"
private const val DARK_ON_JS = "(function(){if(document.getElementById('xs-dk'))return;var s=document.createElement('style');s.id='xs-dk';s.textContent='html{filter:invert(1) hue-rotate(180deg)!important;background:#fff}img,video,picture,canvas,iframe{filter:invert(1) hue-rotate(180deg)!important}';document.head.appendChild(s)})();"
private const val DARK_OFF_JS = "(function(){var s=document.getElementById('xs-dk');if(s)s.remove()})();"

private const val EXTRACT_JS = """(function(){var r=document.querySelector('article')||document.querySelector('main')||document.body;var ps=[].slice.call(r.querySelectorAll('h1,h2,h3,p,li')).map(function(e){return (e.innerText||'').trim()}).filter(function(t){return t.length>25});var t=ps.join('\n\n');if(t.length<200)t=(r.innerText||'');return (document.title+'. \n\n'+t).slice(0,60000)})()"""
private const val READER_JS = """(function(){var r=document.querySelector('article')||document.querySelector('main')||document.body;var h='';[].slice.call(r.querySelectorAll('h1,h2,h3,p,li,blockquote,img')).forEach(function(e){if(e.tagName==='IMG'){if(e.naturalWidth>300&&e.src.indexOf('http')===0)h+='<img src="'+e.src+'">';return}var t=(e.innerText||'').trim();if(!t||(e.tagName==='P'&&t.length<25))return;var g=e.tagName.toLowerCase();h+='<'+g+'>'+t.replace(/&/g,'&amp;').replace(/</g,'&lt;')+'</'+g+'>'});if(h.length<300)return 'no';var ti=document.title.replace(/&/g,'&amp;').replace(/</g,'&lt;');document.open();document.write('<!doctype html><meta name=viewport content="width=device-width,initial-scale=1"><title>'+ti+'</title><style>body{max-width:680px;margin:0 auto;padding:20px;font:19px/1.7 Georgia,serif;background:#fbf8f1;color:#222}img{max-width:100%;height:auto;border-radius:8px;margin:12px 0}h1,h2,h3{line-height:1.25}@media(prefers-color-scheme:dark){body{background:#0E0F1C;color:#ECEBFF}}</style><body>'+h);document.close();return 'ok'})()"""
