package com.whitekid.xsearch

import android.Manifest
import android.app.Activity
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

        web = WebView(this)
        refresh = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Color.parseColor("#6F5BFF"))
            addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnRefreshListener { web.reload() }
            setOnChildScrollUpCallback { _, _ -> web.scrollY > 0 }
        }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        val root = FrameLayout(this)
        root.addView(refresh, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (3 * resources.displayMetrics.density).toInt()))
        setContentView(root)

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setGeolocationEnabled(true)
        s.userAgentString = s.userAgentString + " XSearchApp/" + BuildConfig.VERSION_NAME

        web.addJavascriptInterface(Bridge(), "XSApp")
        web.webViewClient = Client()
        web.webChromeClient = Chrome()

        // Downloads (PDFs, files) are handed to the phone's download handler
        web.setDownloadListener { url, _, _, _, _ -> openExternal(Uri.parse(url)) }

        // Long-press a link: open / open in browser / copy / share
        web.setOnLongClickListener {
            val r = web.hitTestResult
            val link = if (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) r.extra else null
            if (link.isNullOrBlank()) {
                false
            } else {
                showLinkMenu(link)
                true
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState != null) web.restoreState(savedInstanceState) else handleIntent(intent)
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
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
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
        val items = arrayOf("Open", "Open in browser", "Copy link", "Share link")
        AlertDialog.Builder(this)
            .setTitle(link.take(80))
            .setItems(items) { _, which ->
                if (which == 0) {
                    web.loadUrl(link)
                } else if (which == 1) {
                    openExternal(Uri.parse(link))
                } else if (which == 2) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("link", link))
                    Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show()
                } else {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                    startActivity(Intent.createChooser(send, null))
                }
            }
            .show()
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
                Thread {
                    val out = try {
                        AiEngine.run(applicationContext, cmd ?: "ai", q ?: "", key, base, model)
                    } catch (e: Exception) {
                        JSONObject().put("error", "AI failed. Please try again.").toString()
                    }
                    runOnUiThread {
                        web.evaluateJavascript("window.xsAiDone && window.xsAiDone(" + JSONObject.quote(rid) + "," + JSONObject.quote(out) + ")", null)
                    }
                }.start()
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

        override fun onPageFinished(view: WebView?, url: String?) {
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
