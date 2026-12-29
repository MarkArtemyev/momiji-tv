package app.momiji.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceError
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.momiji.net.NetworkConfig
import app.momiji.tv.agent.SetupActivity
import app.momiji.tv.agent.VoiceActivity
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.Executors
import kotlin.math.min

class MainActivity : Activity(), RemoteControl.Target {
    private lateinit var protection: ProtectionPreferences
    private lateinit var webNetwork: WebNetworkBinding
    private var navigationVersion=0
    private data class ProtectionState(
        val adBlock: Boolean,
        val allowedHosts: Set<String>,
        val blockPopups: Boolean,
        val blockThirdPartyCookies: Boolean,
        val network: NetworkConfig,
        val customRules: String,
        val filterRevision: Long
    )

    private var protectionState: ProtectionState? = null
    private var externalNavigationPending=false
    @Volatile private var documentUrl=""
    private var historyIndex = -1
    private var drmRequest: PermissionRequest? = null
    private var drmDialog: AlertDialog? = null
    private var drmAskedOnPage = false
    private val requestHints=RequestHints()
    private val shieldBridge=ShieldBridge(requestHints)

    private lateinit var store: Store
    private lateinit var web: WebView
    private lateinit var profiles: BrowserProfileReader
    private lateinit var playback: BrowserPlayback
    private var session: BrowserSession? = null
    private var tabMenu: TabMenu? = null
    private var firstStart = true
    private var savedBrowser: Bundle? = null
    private var requested: Intent? = null
    private var restoredTab: BrowserPage? = null
    private var clearBackStack = false
    private var readyForInput = false
    private lateinit var cursor: CursorView
    private lateinit var progress: ProgressBar
    private lateinit var fullscreen: FrameLayout
    private lateinit var toolbar: View
    private lateinit var address: EditText
    private lateinit var hint: TextView
    private lateinit var chipStar: TextView
    private lateinit var chipFocus: TextView
    private lateinit var chipPlayer: TextView
    private val media = MediaCatalog()
    private val filters = Executors.newSingleThreadExecutor { r -> Thread(r, "page-filters").apply { isDaemon = true } }
    private val assetsLoader by lazy { WebViewAssetLoader.Builder().addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build() }
    private val pageScript by lazy { assets.open("browser/page.js").bufferedReader().use { it.readText() } }
    private var startScript: ScriptHandler? = null
    private val shieldScripts = ArrayList<ScriptHandler>()
    private var scriptsRevision = -1L
    private var pageEpoch = 0L
    private var cleanedEpoch = -1L
    private var lastFrameAt = 0L
    private var resumed = false
    private var remoteClickAt = 0L
    private var pointerMode = false
    private var mediaPollDelay = 2000L

    @Volatile private var adBlock = true
    @Volatile private var onHome = false
    private val blocked = AtomicInteger()
    private var webAlive = true
    private var lastUrl: String? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var toolbarOpen = false
    private var pageFailed = false
    private var defaultUa = ""

    private val held = BooleanArray(4)
    private val heldSince = LongArray(4)
    private val lastArrow = LongArray(4)
    private var ticking = false
    private var okLong = false
    private var topPushSince = 0L
    private var lastBack = 0L

    private val density by lazy { resources.displayMetrics.density }
    private val vFactor by lazy { ViewConfiguration.get(this).scaledVerticalScrollFactor }
    private val hFactor by lazy { ViewConfiguration.get(this).scaledHorizontalScrollFactor }
    private val imm by lazy { getSystemService(InputMethodManager::class.java) }

    private val ticker = object : Runnable {
        override fun run() {
            if (held.none { it }) {
                ticking = false
                lastFrameAt = 0L
                return
            }
            step()
            cursor.postOnAnimation(this)
        }
    }

    private val mediaPoll = object : Runnable {
        override fun run() {
            if (!resumed || !webAlive) return
            if (!onHome) {
                val epoch = pageEpoch
                web.evaluateJavascript("window.__momijiPage ? window.__momijiPage.state() : null") { raw ->
                    if (!webAlive || !resumed || epoch != pageEpoch) return@evaluateJavascript
                    val state = try { JSONObject(raw) } catch (_: Exception) { null }
                    mediaPollDelay = if (state?.optBoolean("hasMedia", true) == false) 6000L else 2000L
                    web.keepScreenOn = state?.optBoolean("playing") == true || customView != null
                    state?.optJSONArray("sources")?.let { sources ->
                        for (i in 0 until min(sources.length(), 12)) media.capture(sources.optString(i), direct = true)
                    }
                    if (toolbarOpen) refreshChips()
                }
            }
            web.postDelayed(this, mediaPollDelay)
        }
    }

    private val hideHint = Runnable {
        hint.animate().alpha(0f).setDuration(300).withEndAction { hint.visibility = View.GONE }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)
        protection=ProtectionPreferences(this)
        NetworkRoute.configure(protection.config())
        adBlock = store.adBlock
        AdBlock.init(this)
        Cosmetic.init(this)

        web = findViewById(R.id.web)
        webNetwork=WebNetworkBinding(web)
        profiles = BrowserProfileReader(this)
        playback = BrowserPlayback(this, web)
        web.isSaveEnabled = false // Restore WebView state only after checking its profile.
        web.alpha = 0f
        cursor = findViewById(R.id.cursor)
        progress = findViewById(R.id.progress)
        fullscreen = findViewById(R.id.fullscreen)
        toolbar = findViewById(R.id.toolbar)
        address = findViewById(R.id.address)
        hint = findViewById(R.id.hint)
        chipStar = findViewById(R.id.chip_star)
        chipFocus = findViewById(R.id.chip_focus)
        chipPlayer = findViewById(R.id.chip_player)

        setupWeb()
        setupToolbar()

        savedBrowser = savedInstanceState
        if (savedInstanceState == null) requested = intent

        val launches = store.launches
        store.launches = launches + 1
        if (launches < 3) say(getString(R.string.hint_controls), 8000)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (externalUrl(intent) != null) {
            requested = intent
            if (readyForInput && resumed) openRequestedPage()
        }
    }

    private fun openRequestedPage(): Boolean {
        val request = requested ?: return false
        requested = null
        val url = externalUrl(request) ?: return false
        externalNavigationPending = true
        playback.external(request, url)
        if (toolbarOpen) hideToolbar()
        load(url)
        return true
    }

    private fun bindProfile(scope: String?) {
        if (!resumed || !webAlive || isFinishing || isDestroyed) return
        val previous = session
        val changed = previous != null && previous.scope != scope
        if (previous == null || changed) {
            session = BrowserSession(this, scope)
            if (changed) {
                playback.clear()
                if (toolbarOpen) hideToolbar()
                exitFullscreen()
                web.stopLoading()
                clearBackStack = true
                restoredTab = null
                media.clear()
            }
        }
        readyForInput = true
        val saved = savedBrowser?.takeIf { scope != null && it.getString("scope") == scope && session?.remember == true }
        savedBrowser = null
        val external = openRequestedPage()
        if (firstStart && !external) {
            saved?.getString("url")?.let { applySite(it) }
            val restored = saved?.getBundle("web_state")?.let { web.restoreState(it) }
            if (restored == null) load(saved?.getString("url") ?: HOME)
            else web.url?.let {
                track(it)
                session?.tabs?.entries?.find { page -> page.url == it }?.let { page -> session?.resume(page) }
            }
        } else if (changed && !external) load(HOME)
        firstStart = false
        if (!changed) {
            web.alpha = 1f
            if (onHome) renderHome()
        }
        resumeBrowser()
    }

    private fun currentProtectionState() = ProtectionState(
        store.adBlock, protection.allowedHosts, protection.blockPopups,
        protection.blockThirdPartyCookies, protection.config(), protection.customRules,
        FilterRepository.revision
    )

    override fun onResume() {
        super.onResume()
        resumed = true
        if (webAlive) {
            web.onResume()
            profiles.read(::bindProfile)
        }
    }

    private fun resumeBrowser() {
        if (webAlive) {
            val next = currentProtectionState()
            if (protectionState != null && protectionState != next) {
                adBlock=store.adBlock; AdBlock.clearCaches(); installStartScript(); refreshChips()
                if(!externalNavigationPending) webNetwork.apply { okay -> if(okay && webAlive) load(web.url ?: HOME) else say("Прокси недоступен: проверь настройки сети Momiji") }
            }
            protectionState=next
            externalNavigationPending=false
            web.evaluateJavascript("window.momiji&&window.momiji.setActive(true)", null)
            setPointerMode(pointerMode, force = true)
            web.removeCallbacks(mediaPoll)
            web.post(mediaPoll)
        }
        RemoteControl.attach(this)
    }

    override fun onPause() {
        resumed = false
        readyForInput = false
        profiles.cancel()
        optionsDialog?.dismiss()
        tabMenu?.dismiss()
        playback.dismiss()
        if (webAlive) {
            if (!onHome && !pageFailed) session?.saveScroll(web.url, web.scrollY)
            web.alpha = 0f
        }
        closeDrmPrompt()
        RemoteControl.detach(this)
        resetHeld()
        if (webAlive) {
            web.removeCallbacks(mediaPoll)
            web.evaluateJavascript("window.__momijiPage&&window.__momijiPage.pauseAll();window.momiji&&window.momiji.setActive(false)", null)
            web.keepScreenOn = false
            web.onPause()
        }
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        closeDrmPrompt()
        resetHeld()
        hint.removeCallbacks(hideHint)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) { startScript?.remove(); shieldScripts.forEach { it.remove() } }
        profiles.close()
        filters.shutdownNow()
        ServiceWorkerController.getInstance().setServiceWorkerClient(null)
        if (webAlive) {
            webAlive = false
            requestHints.clear(); web.removeJavascriptInterface("MomijiShield")
            web.destroy()
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (session?.remember != true) return
        outState.putString("scope", session?.scope)
        lastUrl?.let { outState.putString("url", it) }
        if (webAlive) Bundle().also { web.saveState(it); outState.putBundle("web_state", it) }
    }

    private fun resetHeld() {
        held.fill(false)
        ticking = false
        lastFrameAt = 0L
        topPushSince = 0L
        if (::cursor.isInitialized) {
            cursor.removeCallbacks(ticker)
            cursor.setPressedLook(false)
        }
    }

    private fun inputConfig() = "{focus:${store.focusMode},pointer:$pointerMode}"

    /** A pointer and keyboard selection must never own the page at the same time. */
    private fun setPointerMode(pointer: Boolean, force: Boolean = false) {
        if (!force && pointerMode == pointer) {
            if (!pointer) cursor.hideNow()
            return
        }
        pointerMode = pointer
        resetHeld()
        if (!pointer) {
            cursor.hideNow()
            this.pointer(MotionEvent.ACTION_HOVER_EXIT, cursor.cx, cursor.cy)
        } else if (!toolbarOpen) {
            web.requestFocusFromTouch()
        }
        if (webAlive) web.evaluateJavascript(
            "window.__momijiPage&&window.__momijiPage.configure(${inputConfig()});" +
                "window.momiji&&window.momiji.setInputMode('${if (pointer) "pointer" else "keys"}')", null)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::cursor.isInitialized && event.isFromSource(InputDevice.SOURCE_MOUSE) &&
            event.actionMasked in intArrayOf(MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_SCROLL)) {
            setPointerMode(true)
            // A real mouse already has the Android system pointer.
            cursor.hideNow()
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::cursor.isInitialized && event.actionMasked == MotionEvent.ACTION_DOWN) {
            setPointerMode(true)
            cursor.hideNow()
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) resetHeld()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BrowserPlayback.REQUEST && resultCode == RESULT_FIRST_USER) {
            if (webAlive) playback.refreshPage()?.let { requested = Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
            return
        }
        if (requestCode != REQ_VOICE || resultCode != RESULT_OK) return
        val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        go(text)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        WebView.setWebContentsDebuggingEnabled((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
        web.setBackgroundColor(getColor(R.color.dusk))
        val s = web.settings
        defaultUa = s.userAgentString.replace("; wv)", ")").replace(Regex("Version/\\d+\\.\\d+ "), "")
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.loadsImagesAutomatically = true
        s.blockNetworkImage = false
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        // New windows go through onCreateWindow, where popunders are filtered instead of replacing the page.
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        // вне touch mode каждый web.requestFocus() переводит фокус на первый элемент страницы и прокручивает её наверх
        @Suppress("DEPRECATION")
        s.setNeedInitialFocus(false)
        applyUa()

        CookieManager.getInstance().setAcceptCookie(true)
        web.addJavascriptInterface(shieldBridge,"MomijiShield")
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, !(adBlock && protection.blockThirdPartyCookies))

        installStartScript()
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = protect(request)
        })

        web.webViewClient = Client()
        web.webChromeClient = Chrome()
        web.setDownloadListener { _, _, _, _, _ -> say(getString(R.string.no_downloads)) }
        web.requestFocus()
    }

    /**
     * Three document-start scripts: the shield first (scriptlets must run before page code), then the
     * remote-input page script, then the lists' raw JS rules on their own domains. They are separate
     * so a script an old WebView cannot parse never takes remote input down with it.
     */
    private fun installStartScript() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        startScript?.remove(); startScript = null
        shieldScripts.forEach { it.remove() }; shieldScripts.clear()
        scriptsRevision = FilterRepository.revision
        shieldBridge.blockPopups = protection.blockPopups
        if (adBlock) {
            ShieldScript.siteExceptions(protection.allowedHosts)?.let { exceptions ->
                shieldScripts.add(WebViewCompat.addDocumentStartJavaScript(web, exceptions, setOf("*")))
            }
            runCatching { shieldScripts.add(WebViewCompat.addDocumentStartJavaScript(web, ShieldScript.shield(this), setOf("*"))) }
                .onFailure { android.util.Log.e("MomijiFilters", "Shield script rejected", it) }
            ShieldScript.raw(Cosmetic.scripts())?.let { raw ->
                runCatching { shieldScripts.add(WebViewCompat.addDocumentStartJavaScript(web, raw.code, raw.origins)) }
                    .recoverCatching { shieldScripts.add(WebViewCompat.addDocumentStartJavaScript(web, raw.code, setOf("*"))) }
            }
        }
        startScript = WebViewCompat.addDocumentStartJavaScript(web,
            "(function(){if(!/^https?:$/.test(location.protocol)||location.hostname==='appassets.androidplatform.net')return;" +
                pageScript + ";window.__momijiPage&&window.__momijiPage.configure(${inputConfig()});})();",
            setOf("*"))
    }

    /** Blocked subresources get a stand-in (no-op SDK, empty VAST, blank clip...) or an empty 204; `$replace` rules rewrite the rest. */
    private fun protect(request: WebResourceRequest): WebResourceResponse? {
        if (!adBlock || request.isForMainFrame) return null
        val filter = filterRequest(request)
        val verdict = AdBlock.verdict(filter)
        if (!verdict.blocked) return ContentRewriter.rewrite(request, filter)
        blocked.incrementAndGet()
        return verdict.redirect?.let { RedirectResources.response(it, request) }
            ?: WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }
    private fun filterRequest(request: WebResourceRequest): app.momiji.net.FilterRequest {
        val headers=request.requestHeaders.entries.associate { it.key.lowercase() to it.value.lowercase() }
        val path=request.url.path.orEmpty().lowercase(); val dest=headers["sec-fetch-dest"].orEmpty()
        val hint=requestHints.consume(request.url.toString(),request.method)
        val type=hint?.type ?: when {
            request.isForMainFrame->app.momiji.net.ResourceType.DOCUMENT
            dest in setOf("iframe","frame") -> app.momiji.net.ResourceType.SUBDOCUMENT
            dest=="script" || path.endsWith(".js") || path.endsWith(".mjs")->app.momiji.net.ResourceType.SCRIPT
            dest=="style" || path.endsWith(".css")->app.momiji.net.ResourceType.STYLESHEET
            dest=="image" || headers["accept"].orEmpty().startsWith("image/") || IMAGE_EXTENSION.containsMatchIn(path)->app.momiji.net.ResourceType.IMAGE
            dest=="font" || FONT_EXTENSION.containsMatchIn(path)->app.momiji.net.ResourceType.FONT
            dest in setOf("video","audio") || MEDIA_EXTENSION.containsMatchIn(path)->app.momiji.net.ResourceType.MEDIA
            headers["x-requested-with"]=="xmlhttprequest" || headers["sec-fetch-mode"] in setOf("cors","same-origin")->app.momiji.net.ResourceType.XMLHTTPREQUEST
            else->app.momiji.net.ResourceType.OTHER
        }
        // Pages can call MomijiShield themselves, so the initiator never comes from a hint.
        val initiator=request.requestHeaders.entries.firstOrNull { it.key.equals("Referer",true) }?.value ?: documentUrl
        return app.momiji.net.FilterRequest(request.url.toString(),initiator,type)
    }

    private fun applySite(url: String, force: Boolean = false) {
        if (!store.selectSite(url) && !force) return
        val lite = store.site != null && store.liteMode
        web.settings.blockNetworkImage = lite
        web.settings.loadsImagesAutomatically = !lite
        applyUa()
        installStartScript()
    }

    private fun applyUa() {
        web.settings.userAgentString = if (store.desktop) desktopUa() else defaultUa
    }

    private fun desktopUa(): String {
        val chrome = Regex("Chrome/[\\d.]+").find(defaultUa)?.value ?: "Chrome/130.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }

    private fun setupToolbar() {
        address.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (enter || actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                go(address.text.toString())
                true
            } else {
                false
            }
        }
        onClick(R.id.btn_voice) { voice() }
        onClick(R.id.chip_back) { if (web.canGoBack()) web.goBack(); hideToolbar() }
        onClick(R.id.chip_home) { saveCurrentTab(); load(HOME); hideToolbar() }
        onClick(R.id.chip_tabs) { showTabs() }
        onClick(R.id.chip_more) { showMore() }
        onClick(R.id.chip_star) { toggleStar() }
        onClick(R.id.chip_focus) {
            store.focusMode = !store.focusMode
            setPointerMode(!onHome && !store.focusMode, force = true)
            installStartScript()
            refreshChips()
            hideToolbar()
            say(getString(if (store.focusMode) R.string.focus_hint else R.string.cursor_hint), 4500)
        }
        onClick(R.id.chip_player) { openPlayer() }
        pop(toolbar)
    }

    private fun onClick(id: Int, action: () -> Unit) {
        findViewById<View>(id).setOnClickListener { action() }
    }

    private fun pop(v: View) {
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) pop(v.getChildAt(i))
        } else if (v.isFocusable && v !is EditText) {
            v.setOnFocusChangeListener { view, has ->
                val s = if (has) 1.08f else 1f
                view.animate().scaleX(s).scaleY(s).setDuration(120).start()
            }
        }
    }

    private fun refreshChips() {
        val url = web.url
        val page = !onHome && url != null && url.startsWith("http")
        chipStar.isEnabled = page
        chipStar.setText(if (page && store.hasTile(url!!)) R.string.unstar else R.string.star)
        chipFocus.setText(if (store.focusMode) R.string.focus_on else R.string.focus_off)
        chipPlayer.isEnabled = media.snapshot().isNotEmpty()
        chipPlayer.alpha = if (chipPlayer.isEnabled) 1f else .45f
    }

    private fun saveCurrentTab() {
        if (webAlive && !onHome && !pageFailed) session?.saveScroll(web.url, web.scrollY)
    }

    private fun showTabs() {
        val current = session ?: return
        saveCurrentTab()
        hideToolbar()
        tabMenu = TabMenu(this, current, ::switchTab).also { it.show() }
    }

    private fun switchTab(page: BrowserPage?) {
        val current = session ?: return
        if (!readyForInput || !webAlive) return
        if (page != null && page == current.tabs.active && page.url == web.url) return
        playback.clear()
        if (page == null) current.tabs.begin() else current.resume(page)
        restoredTab = page
        clearBackStack = true
        load(page?.url ?: HOME)
    }

    private var optionsDialog: AlertDialog? = null

    private fun showMore() {
        val site = store.site
        val cut = blocked.get()
        val ads = when {
            !store.adBlock -> getString(R.string.ads_off)
            cut > 0 -> getString(R.string.ads_on_count, cut)
            else -> getString(R.string.ads_on)
        }
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        fun item(label: String, run: () -> Unit) { actions.add(label to run) }
        item(getString(R.string.reload)) { web.reload(); hideToolbar() }
        if (web.canGoForward()) item(getString(R.string.forward)) { web.goForward(); hideToolbar() }
        item(getString(R.string.zoom_in)) { web.zoomIn() }
        item(getString(R.string.zoom_out)) { web.zoomOut() }
        item(getString(if (store.desktop) R.string.desktop_on else R.string.desktop_off)) {
            store.desktop = !store.desktop
            val before = web.settings.userAgentString
            applyUa()
            if (before == web.settings.userAgentString) web.reload()
        }
        item(getString(if (store.liteMode) R.string.lite_on else R.string.lite_off)) {
            store.liteMode = !store.liteMode
            applySite(documentUrl, true)
            web.reload()
        }
        if (site != null) item(getString(R.string.site_defaults)) {
            store.resetSite()
            val before = web.settings.userAgentString
            applySite(documentUrl, true)
            refreshChips()
            if (before == web.settings.userAgentString) web.reload()
        }
        item(ads) {
            store.adBlock = !store.adBlock
            adBlock = store.adBlock
            protectionState = protectionState?.copy(adBlock = adBlock)
            installStartScript()
            web.reload()
        }
        item(getString(R.string.network_settings)) {
            startActivity(Intent(this, NetworkSettingsActivity::class.java).putExtra("page", documentUrl))
        }
        val engine = if (store.engine == "yandex") R.string.engine_yandex else R.string.engine_google
        item(getString(R.string.engine, getString(engine))) {
            store.engine = if (store.engine == "yandex") "google" else "yandex"
            if (onHome) renderHome()
        }
        item(getString(if (store.effects) R.string.effects_on else R.string.effects_off)) {
            store.effects = !store.effects
            if (onHome) renderHome()
        }
        item(getString(R.string.remote_title)) { connectRemote() }
        optionsDialog = AlertDialog.Builder(this).setTitle(site ?: getString(R.string.browser_options))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                if (site == store.site && webAlive && readyForInput) actions[which].second()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun openPlayer() {
        val streams = media.snapshot()
        if (streams.isEmpty()) { say(getString(R.string.no_stream)); return }
        val epoch = pageEpoch
        playback.choose(streams, titleOf(web.url ?: streams.first().url),
            { webAlive && readyForInput && resumed && epoch == pageEpoch }, ::hideToolbar)
    }

    private fun connectRemote() {
        try {
            val pairing = RemoteControl.start(applicationContext)
            AlertDialog.Builder(this).setTitle(R.string.remote_title)
                .setMessage(getString(R.string.remote_pair, pairing.urls.joinToString("\n"), pairing.code))
                .setPositiveButton(R.string.remote_ready, null)
                .setNegativeButton(R.string.remote_stop) { _, _ -> RemoteControl.stop() }.show()
        } catch (e: Exception) {
            say(e.message ?: getString(R.string.remote_unavailable), 6000)
        }
    }

    override fun remoteInput(events: org.json.JSONArray) {
        if (!resumed || !webAlive) return
        for (i in 0 until events.length().coerceAtMost(20)) {
            val e = events.optJSONObject(i) ?: continue
            when (e.optString("type")) {
                "move" -> {
                    val x = e.optDouble("x"); val y = e.optDouble("y")
                    if (!x.isFinite() || !y.isFinite()) continue
                    setPointerMode(true)
                    cursor.moveTo(x.toFloat().coerceIn(0f, 1f) * (cursor.width - 1).coerceAtLeast(0),
                        y.toFloat().coerceIn(0f, 1f) * (cursor.height - 1).coerceAtLeast(0))
                    cursor.show()
                    pointer(MotionEvent.ACTION_HOVER_MOVE, cursor.cx, cursor.cy)
                }
                "click" -> {
                    setPointerMode(true)
                    if (!toolbarOpen) web.requestFocusFromTouch()
                    val down = SystemClock.uptimeMillis()
                    remoteClickAt = down
                    val x = cursor.cx; val y = cursor.cy
                    val receiver = if (toolbarOpen) window.decorView else target()
                    touch(receiver, MotionEvent.ACTION_DOWN, down, x, y)
                    cursor.postDelayed({
                        if (resumed && webAlive) touch(receiver, MotionEvent.ACTION_UP, down, x, y)
                    }, 40)
                }
                "scroll" -> {
                    setPointerMode(true)
                    val x = e.optDouble("x", 0.0); val y = e.optDouble("y", 0.0)
                    if (x.isFinite() && y.isFinite()) pointer(MotionEvent.ACTION_SCROLL, cursor.cx, cursor.cy,
                        -y.toFloat().coerceIn(-6f, 6f), x.toFloat().coerceIn(-6f, 6f))
                }
                "text" -> {
                    val text = e.optString("text").take(4096)
                    if (toolbarOpen && address.hasFocus()) {
                        val start = address.selectionStart.coerceAtLeast(0)
                        val end = address.selectionEnd.coerceAtLeast(start)
                        address.text.replace(start, end, text)
                    } else {
                        val epoch = pageEpoch
                        web.postDelayed({
                            if (!resumed || !webAlive || epoch != pageEpoch) return@postDelayed
                            web.evaluateJavascript("window.__momijiPage?window.__momijiPage.type(${JSONObject.quote(text)}):false") { handled ->
                                if (handled != "true" && resumed && webAlive && epoch == pageEpoch) {
                                    web.onCreateInputConnection(EditorInfo())?.commitText(text, 1)
                                }
                            }
                        }, (remoteClickAt + 400 - SystemClock.uptimeMillis()).coerceAtLeast(0L))
                    }
                }
                "open" -> {
                    val url = resolve(e.optString("text").take(4096))
                    if (Uri.parse(url).scheme in setOf("http", "https")) go(url)
                }
                "key" -> {
                    val key = REMOTE_KEYS[e.optString("key")] ?: continue
                    if (key == KeyEvent.KEYCODE_ESCAPE) { if (toolbarOpen) hideToolbar() else back(); continue }
                    setPointerMode(false)
                    val meta = if (e.optBoolean("shift")) KeyEvent.META_SHIFT_ON else 0
                    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                        val event = KeyEvent(0, SystemClock.uptimeMillis(), action, key, 0, meta)
                        if (toolbarOpen) dispatchKeyEvent(event) else web.dispatchKeyEvent(event)
                    }
                }
                "command" -> when (val command = e.optString("command")) {
                    "back" -> if (toolbarOpen) hideToolbar() else back()
                    "home" -> { saveCurrentTab(); hideToolbar(); load(HOME) }
                    "menu" -> showToolbar(false)
                    "play_pause", "seek_back", "seek_forward" ->
                        web.evaluateJavascript("window.__momijiPage&&window.__momijiPage.media('$command')", null)
                }
            }
        }
    }

    private fun toggleStar() {
        val url = web.url ?: return
        if (onHome || !url.startsWith("http")) return
        if (store.hasTile(url)) {
            store.removeTile(url)
            say(getString(R.string.unstarred))
        } else {
            store.addTile(Tile(titleOf(url), url))
            say(getString(R.string.starred))
        }
        refreshChips()
    }

    private fun titleOf(url: String): String {
        val t = web.title
        return if (t.isNullOrBlank() || t.startsWith("http")) Store.hostOf(url) else t
    }

    private fun showToolbar(typing: Boolean) {
        resetHeld()
        // The native toolbar owns keyboard selection until it closes.
        if (webAlive) web.evaluateJavascript(
            "window.__momijiPage&&window.__momijiPage.configure({focus:${store.focusMode},pointer:true});" +
                "window.momiji&&window.momiji.setInputMode('pointer')", null)
        refreshChips()
        val url = web.url
        address.setText(if (url == null || url.startsWith(HOME)) "" else url)
        if (!toolbarOpen) {
            toolbarOpen = true
            toolbar.animate().cancel()
            toolbar.visibility = View.VISIBLE
            toolbar.alpha = 0f
            toolbar.translationY = -20 * density
            toolbar.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }
        cursor.hideNow()
        address.requestFocus()
        address.setSelection(address.text.length)
        if (typing) address.postDelayed({ imm.showSoftInput(address, InputMethodManager.SHOW_IMPLICIT) }, 120)
    }

    private fun hideToolbar() {
        if (!toolbarOpen) return
        toolbarOpen = false
        imm.hideSoftInputFromWindow(address.windowToken, 0)
        toolbar.animate().cancel()
        toolbar.animate().alpha(0f).translationY(-20 * density).setDuration(140)
            .withEndAction { toolbar.visibility = View.GONE }.start()
        if (pointerMode) web.requestFocusFromTouch() else web.requestFocus()
        setPointerMode(pointerMode, force = true)
        if (pointerMode) cursor.show()
    }

    private fun say(text: String, duration: Long = 2500) {
        hint.text = text
        hint.removeCallbacks(hideHint)
        hint.animate().cancel()
        hint.visibility = View.VISIBLE
        hint.animate().alpha(1f).setDuration(200).start()
        hint.postDelayed(hideHint, duration)
    }

    private fun voice() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(intent).setPackage(VoiceActivity.KATNISS), REQ_VOICE)
        } catch (e: ActivityNotFoundException) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_VOICE)
            } catch (e2: ActivityNotFoundException) {
                say(getString(R.string.no_voice))
            }
        }
    }

    private fun go(text: String) {
        hideToolbar()
        load(resolve(text))
    }

    private fun load(url: String) {
        if(!webAlive) return
        val version=++navigationVersion
        webNetwork.apply { okay ->
            if(!webAlive || version!=navigationVersion) return@apply
            if(!okay) { say("Этот WebView не поддерживает прокси или он недоступен. Отключи обход в настройках сети Momiji.",7000); return@apply }
            applySite(url)
            if(url == HOME || !adBlock) web.loadUrl(url)
            else filters.execute {
                var ready=false
                while(!ready && !Thread.currentThread().isInterrupted) ready=FilterRepository.awaitReady() && FilterRepository.awaitIdle()
                if(ready && !Thread.currentThread().isInterrupted) web.post {
                    if(!webAlive || version!=navigationVersion) return@post
                    // Raw JS rules are registered per filter generation; the first load may come before filters were ready.
                    if(scriptsRevision!=FilterRepository.revision) installStartScript()
                    web.loadUrl(url)
                }
            }
        }
    }

    private fun resolve(input: String): String {
        val s = input.trim()
        if (s.isEmpty()) return HOME
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(s)) return s
        if (!s.contains(' ') && ((s.contains('.') && !s.endsWith('.')) || s.startsWith("localhost"))) return "https://$s"
        val q = URLEncoder.encode(s, "UTF-8")
        return if (store.engine == "yandex") "https://yandex.ru/search/?text=$q" else "https://www.google.com/search?q=$q"
    }

    private fun externalUrl(intent: Intent?): String? {
        val data = intent?.data ?: return null
        return if (data.scheme == "http" || data.scheme == "https") data.toString() else null
    }

    private fun track(url: String) {
        val home = url == HOME
        val changed = home != onHome
        onHome = home
        lastUrl = url
        if (changed) {
            if (!home) cursor.center()
            setPointerMode(!home && !store.focusMode, force = true)
            if (pointerMode && !toolbarOpen) cursor.show()
        }
    }

    private fun renderHome() {
        if (!webAlive || !readyForInput || !onHome || web.url != HOME) return
        val current = session ?: return
        val data = current.homeData()
            .put("tiles", Store.json(store.tiles))
            .put("engine", store.engine)
            .put("reducedMotion", !store.effects || getSystemService(ActivityManager::class.java).isLowRamDevice)
        web.evaluateJavascript("window.momiji&&momiji.render($data)", null)
    }

    private fun command(uri: Uri) {
        val current = session ?: return
        if (!readyForInput || web.url != HOME) return
        when (uri.host) {
            "resume" -> if (current.remember) current.tabs.last?.let(::switchTab)
            "forget" -> uri.getQueryParameter("url")?.let { current.forget(it); renderHome() }
            "clear-recent" -> { current.clear(); web.clearHistory(); renderHome() }
            "remember" -> {
                when (uri.getQueryParameter("enabled")) {
                    "0" -> current.setRemember(false)
                    "1" -> current.setRemember(true)
                    else -> return
                }
                web.clearHistory()
                renderHome()
            }
            "search" -> showToolbar(true)
            "voice" -> voice()
            "agent" -> startActivity(Intent(this, SetupActivity::class.java))
            "remote" -> connectRemote()
            "menu" -> showToolbar(false)
            "engine" -> {
                store.engine = if (store.engine == "yandex") "google" else "yandex"
                renderHome()
            }
            "remove" -> uri.getQueryParameter("url")?.let {
                store.removeTile(it)
                renderHome()
            }
        }
    }

    private fun openIntent(raw: String) {
        val intent = try {
            Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
        } catch (e: Exception) {
            return
        }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        if (!openExternal(intent)) {
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (fallback != null && fallback.startsWith("http")) load(fallback) else say(getString(R.string.no_app))
        }
    }

    /**
     * Single-view browser: an allowed new window replaces the page, as before. Filtered popups are dropped,
     * and a script on another site opening a window (the classic popunder) has to ask first.
     */
    private fun openWindow(url: String, opener: String, link: String?, gesture: Boolean) {
        if (!webAlive) return
        val uri = Uri.parse(url)
        if (uri.scheme !in setOf("http", "https")) {
            if (!gesture) say(getString(R.string.app_blocked))
            else if (uri.scheme == "intent") openIntent(url)
            else if (!openExternal(Intent(Intent.ACTION_VIEW, uri))) say(getString(R.string.no_app))
            return
        }
        if (adBlock && AdBlock.popupBlocked(url, opener)) {
            blocked.incrementAndGet()
            say(getString(R.string.popup_blocked))
            return
        }
        val sameSite = FilterRepository.site(uri.host.orEmpty()) == FilterRepository.site(Uri.parse(opener).host.orEmpty())
        if (!adBlock || !protection.blockPopups || sameSite || link == url) { load(url); return }
        val dialog = AlertDialog.Builder(this).setTitle(R.string.popup_title).setMessage(getString(R.string.popup_ask, uri.host))
            .setPositiveButton(R.string.popup_open) { _, _ -> load(url) }
            .setNegativeButton(R.string.popup_stay, null).show()
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
    }

    private fun openExternal(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (!readyForInput && (isOk(code) || code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_SEARCH)) return true
        val up = e.action == KeyEvent.ACTION_UP
        if (okLong && isOk(code)) {
            if (up) okLong = false
            return true
        }
        if (toolbarOpen) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_MENU) {
                if (up) hideToolbar()
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (up && !e.isCanceled) back()
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (up) showToolbar(false)
                return true
            }
            KeyEvent.KEYCODE_SEARCH -> {
                if (up) showToolbar(true)
                return true
            }
        }
        val navigation = isOk(code) || code in intArrayOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_TAB)
        val keyboard = e.isFromSource(InputDevice.SOURCE_KEYBOARD) &&
            e.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
        if (!up && navigation) setPointerMode(!keyboard && (customView != null || (!onHome && !store.focusMode)))
        if (onHome && customView == null) return super.dispatchKeyEvent(e)
        val mediaAction = when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "play_pause"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP -> "pause"
            KeyEvent.KEYCODE_MEDIA_REWIND -> "seek_back"
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "seek_forward"
            else -> null
        }
        if (mediaAction != null) {
            if (up) web.evaluateJavascript("window.__momijiPage&&window.__momijiPage.media('$mediaAction')", null)
            return true
        }
        // An alphabetic Bluetooth/USB keyboard needs normal caret, Tab and Enter behavior.
        if (keyboard) return super.dispatchKeyEvent(e)
        if (store.focusMode && customView == null) {
            if (isOk(code) && !up && e.repeatCount > 0 && e.eventTime - e.downTime >= LONG_PRESS) {
                okLong = true
                showToolbar(false)
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        return when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> arrow(e)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> ok(e)
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                if (!up) page(-1)
                true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                if (!up) page(1)
                true
            }
            else -> super.dispatchKeyEvent(e)
        }
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

    private fun arrow(e: KeyEvent): Boolean {
        val i = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
            KeyEvent.KEYCODE_DPAD_UP -> UP
            KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
            else -> DOWN
        }
        val now = SystemClock.uptimeMillis()
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (!held[i]) {
                if (now - lastArrow[i] > REPRESS) {
                    heldSince[i] = now
                    nudge(i)
                }
                held[i] = true
                if (!ticking) {
                    ticking = true
                    cursor.postOnAnimation(ticker)
                }
            }
            lastArrow[i] = now
            cursor.show()
        } else if (e.action == KeyEvent.ACTION_UP) {
            held[i] = false
            lastArrow[i] = now
            cursor.scheduleHide()
        }
        return true
    }

    private fun nudge(i: Int) {
        val n = NUDGE * density
        when (i) {
            LEFT -> move(-n, 0f)
            UP -> move(0f, -n)
            RIGHT -> move(n, 0f)
            else -> move(0f, n)
        }
    }

    private fun step() {
        val now = SystemClock.uptimeMillis()
        val frame = if (lastFrameAt == 0L) 1f else (now - lastFrameAt).coerceIn(0L, 40L) / (1000f / 60f)
        lastFrameAt = now
        var dx = 0f
        var dy = 0f
        for (i in 0..3) {
            if (!held[i]) continue
            val t = now - heldSince[i] - HOLD_DELAY
            if (t <= 0) continue
            val v = min(MAX_SPEED, BASE_SPEED + t * ACCEL) * density * frame
            when (i) {
                LEFT -> dx -= v
                UP -> dy -= v
                RIGHT -> dx += v
                else -> dy += v
            }
        }
        if (dx != 0f || dy != 0f) move(dx, dy)
    }

    private fun move(dx: Float, dy: Float) {
        val x = cursor.cx + dx
        val y = cursor.cy + dy
        val nx = x.coerceIn(0f, cursor.width - 1f)
        val ny = y.coerceIn(0f, cursor.height - 1f)
        cursor.moveTo(nx, ny)
        pointer(MotionEvent.ACTION_HOVER_MOVE, nx, ny)
        val sx = x - nx
        val sy = y - ny
        if (sx != 0f || sy != 0f) pointer(MotionEvent.ACTION_SCROLL, nx, ny, -sy / vFactor, sx / hFactor)
        if (sy < 0f && web.scrollY == 0 && customView == null) {
            val now = SystemClock.uptimeMillis()
            if (topPushSince == 0L) topPushSince = now
            else if (now - topPushSince > TOP_PUSH) showToolbar(false)
        } else {
            topPushSince = 0L
        }
    }

    private fun page(dir: Int) {
        cursor.show()
        pointer(MotionEvent.ACTION_SCROLL, cursor.cx, cursor.cy, -dir * cursor.height * 0.8f / vFactor)
    }

    private fun ok(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.repeatCount == 0) {
                cursor.show()
                cursor.setPressedLook(true)
            } else if (e.isLongPress || e.eventTime - e.downTime >= LONG_PRESS) {
                okLong = true
                cursor.setPressedLook(false)
                showToolbar(false)
            }
        } else if (e.action == KeyEvent.ACTION_UP) {
            cursor.setPressedLook(false)
            if (!e.isCanceled) tap()
        }
        return true
    }

    private fun target(): View = customView ?: web

    private fun tap() {
        val v = target()
        if (v === web) web.requestFocusFromTouch()
        val x = cursor.cx
        val y = cursor.cy
        val down = SystemClock.uptimeMillis()
        touch(v, MotionEvent.ACTION_DOWN, down, x, y)
        cursor.postDelayed({ touch(v, MotionEvent.ACTION_UP, down, x, y) }, 40)
    }

    private fun touch(v: View, action: Int, down: Long, x: Float, y: Float) {
        val ev = motion(action, down, x, y, InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.TOOL_TYPE_FINGER)
        v.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun pointer(action: Int, x: Float, y: Float, v: Float = 0f, h: Float = 0f) {
        val ev = motion(action, SystemClock.uptimeMillis(), x, y, InputDevice.SOURCE_MOUSE, MotionEvent.TOOL_TYPE_MOUSE, v, h)
        target().dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun motion(action: Int, down: Long, x: Float, y: Float, source: Int, tool: Int, v: Float = 0f, h: Float = 0f): MotionEvent {
        val props = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = tool
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
            if (v != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, v)
            if (h != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, h)
        }
        return MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, source, 0)
    }

    private fun back() {
        if (customView != null) {
            exitFullscreen()
            return
        }
        if (onHome) {
            web.evaluateJavascript("window.momiji?momiji.back():false") { if (it != "true") leave() }
            return
        }
        leave()
    }

    private fun leave() {
        val now = SystemClock.uptimeMillis()
        when {
            web.canGoBack() -> web.goBack()
            !onHome -> { saveCurrentTab(); load(HOME) }
            now - lastBack < 2000 -> finish()
            else -> {
                lastBack = now
                say(getString(R.string.press_back_again))
            }
        }
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        customView = null
        fullscreen.removeView(view)
        fullscreen.visibility = View.GONE
        web.keepScreenOn = false
        customCallback?.onCustomViewHidden()
        customCallback = null
        if (pointerMode) web.requestFocusFromTouch() else web.requestFocus()
        setPointerMode(!onHome && !store.focusMode, force = true)
    }

    private inner class Client : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            return when (uri.scheme?.lowercase()) {
                "http", "https" -> {
                    val adRedirect = adBlock && request.isForMainFrame && AdBlock.blocks(filterRequest(request))
                    if (adRedirect) {
                        blocked.incrementAndGet()
                        if (request.hasGesture()) say(getString(R.string.navigation_blocked, uri.host.orEmpty()))
                    }
                    adRedirect
                }
                "about", "data", "blob", "javascript", "file" -> false
                "momiji" -> {
                    if (onHome && request.isForMainFrame) command(uri)
                    true
                }
                // Like Chrome, a page may hand off to another app only from a user gesture,
                // so ads and scripted redirects cannot launch the Play Store or other apps.
                "intent" -> {
                    if (request.hasGesture()) openIntent(uri.toString()) else say(getString(R.string.app_blocked))
                    true
                }
                else -> {
                    if (!request.hasGesture()) say(getString(R.string.app_blocked))
                    else if (!openExternal(Intent(Intent.ACTION_VIEW, uri))) say(getString(R.string.no_app))
                    true
                }
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            closeDrmPrompt()
            drmAskedOnPage = false
            historyIndex = -1
            documentUrl=url
            applySite(url)
            CookieManager.getInstance().setAcceptThirdPartyCookies(web,!(adBlock && protection.blockThirdPartyCookies && !protection.siteAllowed(Uri.parse(url).host.orEmpty())))
            pageEpoch++
            mediaPollDelay = 2000L
            media.clear()
            resetHeld()
            web.keepScreenOn = false
            pageFailed = false
            blocked.set(0)
            track(url)
            setPointerMode(!onHome && !store.focusMode, force = true)
            progress.visibility = View.VISIBLE
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (request.isForMainFrame && errorResponse.statusCode >= 400) pageFailed = true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) pageFailed = true
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            val index = view.copyBackForwardList().currentIndex
            // A replaceState keeps the same entry and may run just after the master playlist is seen.
            // A new SPA entry or a back/forward traversal can switch episodes without loading a document.
            if (!isReload && historyIndex >= 0 && index >= 0 && index != historyIndex &&
                documentUrl.substringBefore('#') != url.substringBefore('#')) {
                media.clear()
                pageEpoch++
            }
            historyIndex = index
            documentUrl = url
            track(url)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            cleanUp(view, url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (!webAlive || url != view.url) return
            if (clearBackStack) {
                view.clearHistory()
                clearBackStack = false
            }
            if (readyForInput) view.alpha = 1f
            val restore = restoredTab?.takeIf { it.url == url }
            restoredTab = null
            if (url == HOME) {
                renderHome()
            } else if (url.startsWith("http") && !pageFailed && readyForInput) {
                val y = restore?.scroll ?: view.scrollY
                session?.visit(titleOf(url), url, y)
                if (restore != null && y > 0) view.post {
                    if (webAlive && view.url == url && readyForInput) view.scrollTo(0, y)
                }
                if (playback.hint(url)) say(getString(R.string.resume_in_player), 6500)
            }
            cleanUp(view, url)
        }

        private fun cleanUp(view: WebView, url: String) {
            if (!webAlive || !url.startsWith("http") || cleanedEpoch == pageEpoch) return
            cleanedEpoch = pageEpoch
            view.evaluateJavascript(pageScript + ";window.__momijiPage&&window.__momijiPage.configure(${inputConfig()});" +
                "window.momiji&&window.momiji.setInputMode('${if (pointerMode) "pointer" else "keys"}')", null)
            // Without document-start scripts the shield can only arrive late, and only in the main frame.
            if (!adBlock || WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
                protection.siteAllowed(Uri.parse(url).host.orEmpty())) return
            val epoch = pageEpoch
            filters.execute {
                val script = ShieldScript.shield(this@MainActivity)
                view.post { if (webAlive && epoch == pageEpoch && adBlock) view.evaluateJavascript(script, null) }
            }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            assetsLoader.shouldInterceptRequest(request.url)?.let { return it }
            protect(request)?.let { return it }
            media.capture(request.url.toString(), request.requestHeaders)
            return null
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (webAlive) {
                webAlive = false
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
            recreate()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {

        /** A throwaway view only learns where the new window wants to go; nothing is rendered in it. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val opener = view.url ?: return false
            val hit = view.hitTestResult
            val link = hit.extra.takeIf { hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE }
            val catcher = WebView(this@MainActivity)
            var handled = false
            fun take(url: String) {
                if (handled) return
                handled = true
                catcher.stopLoading()
                // The catcher is never attached, so its own post() would wait forever; the page view runs these.
                web.post { catcher.destroy() }
                openWindow(url, opener, link, isUserGesture)
            }
            catcher.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean { take(request.url.toString()); return true }
                override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) { if (url != "about:blank") take(url) }
            }
            web.postDelayed({ if (!handled) { handled = true; catcher.destroy() } }, 10_000)
            (resultMsg.obj as WebView.WebViewTransport).webView = catcher
            resultMsg.sendToTarget()
            return true
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progress.progress = newProgress
            progress.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customCallback = callback
            fullscreen.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fullscreen.visibility = View.VISIBLE
            cursor.scheduleHide()
            web.keepScreenOn = true
        }

        override fun onHideCustomView() {
            exitFullscreen()
        }

        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        override fun onPermissionRequest(request: PermissionRequest) {
            val origin = request.origin
            val page = Uri.parse(documentUrl)
            if (!resumed || !webAlive || onHome || drmRequest != null || drmAskedOnPage ||
                !secureDrmOrigin(origin) || !secureDrmOrigin(page) ||
                PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID !in request.resources) {
                request.deny()
                return
            }

            drmAskedOnPage = true
            drmRequest = request
            drmDialog = AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.drm_permission_title)
                .setMessage(getString(R.string.drm_permission_message, origin.toString(), page.host))
                .setPositiveButton(R.string.drm_permission_allow) { _, _ -> closeDrmPrompt(allow = true) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> closeDrmPrompt() }
                .setOnCancelListener { closeDrmPrompt() }
                .show()
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            if (drmRequest === request) closeDrmPrompt(canceled = true)
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            callback.invoke(origin, false, false)
        }
    }

    private fun secureDrmOrigin(uri: Uri): Boolean =
        uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.host != "appassets.androidplatform.net"

    private fun closeDrmPrompt(allow: Boolean = false, canceled: Boolean = false) {
        val request = drmRequest ?: return
        drmRequest = null
        val dialog = drmDialog
        drmDialog = null
        if (!canceled) {
            if (allow && resumed && webAlive) request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
            else request.deny()
        }
        dialog?.dismiss()
    }

    private companion object {
        val IMAGE_EXTENSION = Regex("\\.(png|jpe?g|gif|webp|svg|ico|avif)$")
        val FONT_EXTENSION = Regex("\\.(woff2?|ttf|otf)$")
        val MEDIA_EXTENSION = Regex("\\.(mp4|m3u8|mpd|webm|mp3|m4a|ts)$")
        const val HOME = "https://appassets.androidplatform.net/assets/home/index.html"
        const val REQ_VOICE = 7
        const val LEFT = 0
        const val UP = 1
        const val RIGHT = 2
        const val DOWN = 3
        const val HOLD_DELAY = 200L
        const val REPRESS = 150L
        const val BASE_SPEED = 3f
        const val ACCEL = 0.012f
        const val MAX_SPEED = 15f
        const val NUDGE = 7f
        const val LONG_PRESS = 550L
        const val TOP_PUSH = 1000L
        val REMOTE_KEYS = mapOf("ArrowLeft" to KeyEvent.KEYCODE_DPAD_LEFT, "ArrowRight" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ArrowUp" to KeyEvent.KEYCODE_DPAD_UP, "ArrowDown" to KeyEvent.KEYCODE_DPAD_DOWN,
            "Enter" to KeyEvent.KEYCODE_ENTER, "Escape" to KeyEvent.KEYCODE_ESCAPE, "Backspace" to KeyEvent.KEYCODE_DEL,
            "Delete" to KeyEvent.KEYCODE_FORWARD_DEL, "Tab" to KeyEvent.KEYCODE_TAB,
            "Home" to KeyEvent.KEYCODE_MOVE_HOME, "End" to KeyEvent.KEYCODE_MOVE_END)
    }
}
