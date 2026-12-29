package app.momiji.home

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputFilter
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.momiji.home.data.AppCatalog
import app.momiji.home.data.HomeStore
import app.momiji.home.data.StoreSelfCheck
import app.momiji.home.data.OwnedAssets
import app.momiji.home.media.CinemaLibrary
import app.momiji.home.media.CinemaLaunch
import app.momiji.home.ui.CinemaBackdrop
import app.momiji.home.ui.ProfilePicker
import app.momiji.home.ui.HomeScenes
import app.momiji.home.media.CinemaLibrary.Section
import app.momiji.home.media.MediaRepository
import app.momiji.home.media.WatchHistory
import app.momiji.home.media.WatchRecord
import app.momiji.home.model.*
import app.momiji.home.ui.ArtworkLoader
import app.momiji.home.ui.HomeBackdrop
import app.momiji.home.ui.HomePalette
import app.momiji.home.ui.HomeTileView
import app.momiji.home.ui.CustomizeDialogs
import app.momiji.home.ui.VisibleArtwork
import app.momiji.home.ui.AmbientView
import app.momiji.home.ui.AmbientEffect
import app.momiji.home.display.DisplayProbe
import app.momiji.home.display.Preset
import app.momiji.home.display.ScreenFacts
import app.momiji.home.display.ScreenPlan
import app.momiji.home.display.ScreenTuner
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ThreadPoolExecutor

class HomeActivity : Activity() {
    private enum class Page { HOME, CINEMA, APPS, GAMES }
    private lateinit var store: HomeStore
    private lateinit var catalog: AppCatalog
    private lateinit var media: MediaRepository
    private lateinit var artwork: ArtworkLoader
    private lateinit var visibleArtwork: VisibleArtwork
    private lateinit var ownedAssets: OwnedAssets
    private lateinit var ambient: AmbientView
    private lateinit var backdrop: HomeBackdrop
    private lateinit var cinemaBackdrop: CinemaBackdrop
    private val scenes by lazy { HomeScenes(this, store) }
    private lateinit var customize: CustomizeDialogs
    private lateinit var history: WatchHistory
    private var library = CinemaLibrary("", emptyList())
    private var movieSection = Section.ALL
    private var movieQuery = ""
    private var historyJob: Future<*>? = null
    private var historyLoading = true
    private var historyFailed = false
    private lateinit var shell: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    private var appJob: Future<*>? = null
    private var feedJob: Future<*>? = null
    private var wallpaperJob: Future<*>? = null
    private var wallpaperVersion = 0
    private var gridPage = 0
    private var categoryFilter: String? = null
    private var currentLayout = HomeLayout()
    private var currentAliases: Map<String, String> = emptyMap()
    private var currentIcons: Map<String,String> = emptyMap()
    private var pendingIcon: Pair<String,String>? = null
    private val iconVersions=HashMap<String,Int>()
    private var currentGames: Set<String> = emptySet()
    private var pendingExportToken: String? = null
    private var hoveredTile: HomeTileView? = null
    private var restoreFocusPending = false
    private var observersRegistered = false
    private val motionObserver=object : ContentObserver(main) { override fun onChange(selfChange: Boolean) { syncAmbient() } }
    private val powerReceiver=object : BroadcastReceiver() { override fun onReceive(context: Context?,intent: Intent?) { syncAmbient() } }
    private val tiles = ArrayList<HomeTileView>()
    private var apps = emptyList<AppEntry>()
    private var inputs = emptyList<InputEntry>()
    private var feeds = emptyList<FeedSection>()
    private var page = Page.HOME
    private var search = ""
    private var pointerMode = false
    private var loading = true
    private var feedsLoading = true
    private var active = false
    private var leavingForSystemHome = false
    private var loadVersion = 0
    private var renderVersion = 0
    private var savedScroll = 0
    private var savedFocusTag: String? = null
    private var clock: TextView? = null
    private var winter = false
    private var animateTiles = false
    private val white get() = if (winter) HomePalette.SNOW else Color.rgb(248, 245, 239)
    private val muted get() = if (winter) HomePalette.FROST else Color.rgb(191, 195, 201)
    private val confirmHomeReady = Runnable {
        if (active && hasWindowFocus()) HomeKeyService.homeReady(this)
    }
    private val minuteTick = object : Runnable {
        override fun run() {
            clock?.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            if (active && scenes.timeChanged()) {
                val wasWinter = winter
                applyWallpaper()
                if (wasWinter != winter) render(true) else syncAmbient()
            }
            if (active) main.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        store = HomeStore(this)
        val firstRun=getSharedPreferences("home_ui",MODE_PRIVATE)
        if (!firstRun.getBoolean("performance_configured",false)) {
            if (getSystemService(android.app.ActivityManager::class.java).isLowRamDevice) store.performanceMode=PerformanceMode.LITE
            firstRun.edit().putBoolean("performance_configured",true).apply()
        }
        catalog = AppCatalog(this)
        media = MediaRepository(this)
        history = WatchHistory(this)
        artwork = ArtworkLoader(this)
        visibleArtwork = VisibleArtwork(artwork) { active && !isDestroyed }
        ownedAssets=OwnedAssets(this,store)
        customize = CustomizeDialogs(this, store, { apps }) { render(true) }
        restoreUiState(savedInstanceState)
        runDebugCheck(intent)
        val root = FrameLayout(this)
        backdrop = HomeBackdrop(this)
        backdrop.onHdrChanged = { if (active) applyScreen() }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        ambient=AmbientView(this)
        root.addView(ambient,FrameLayout.LayoutParams(-1,-1))
        cinemaBackdrop = CinemaBackdrop(this)
        root.addView(cinemaBackdrop,FrameLayout.LayoutParams(-1,-1))
        shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(40), dp(20), dp(40), 0)
        }
        root.addView(shell, FrameLayout.LayoutParams(-1, -1))
        header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        shell.addView(header, LinearLayout.LayoutParams(-1, dp(44)))
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setOnScrollChangeListener { _,_,_,_,_ -> visibleArtwork.updateSoon() }
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(20), 0, dp(40))
        }
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        registerMotionObservers()
        io.submit { ownedAssets.pruneOrphans(); pruneOldExports() }
        // No render here: onResume always follows and refresh() renders straight away.
    }

    override fun onResume() {
        super.onResume()
        app.momiji.home.media.HomeNetwork.invalidate()
        active = true
        leavingForSystemHome = false
        artwork.resume()
        applyWallpaper()
        backdrop.setMode(store.performanceMode)
        applyScreen()
        main.removeCallbacks(minuteTick)
        minuteTick.run()
        refresh()
        syncAmbient()
        if (hasWindowFocus()) scheduleHomeReady()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        syncAmbient()
        if (hasFocus && active) scheduleHomeReady() else main.removeCallbacks(confirmHomeReady)
    }

    private fun scheduleHomeReady() {
        main.removeCallbacks(confirmHomeReady)
        if (!leavingForSystemHome) main.postDelayed(confirmHomeReady, 1_500)
    }

    override fun onPause() {
        active = false
        main.removeCallbacks(confirmHomeReady)
        if (::ambient.isInitialized) ambient.setRunning(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runDebugCheck(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            page = Page.HOME
            search = ""
            movieSection = Section.ALL
            movieQuery = ""
            savedScroll = 0
            savedFocusTag = null
            restoreFocusPending=false
            categoryFilter=null; gridPage=0
            if (active) {
                render(false)
                if (hasWindowFocus()) scheduleHomeReady()
            }
        }
    }

    private fun runDebugCheck(request: Intent) {
        if (BuildConfig.DEBUG && request.getBooleanExtra("self_check", false)) {
            val result = StoreSelfCheck.run(this)
            File(filesDir, "store-self-check.json").writeText(result)
            android.util.Log.i("MomijiHomeCheck", result)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("uiProfile",store.activeProfile().id)
        outState.putString("page",page.name); outState.putString("search",search.take(120))
        outState.putString("movieSection",movieSection.name)
        outState.putString("movieQuery",movieQuery.take(120))
        outState.putString("category",categoryFilter); outState.putInt("gridPage",gridPage)
        outState.putInt("scroll",if (content.childCount>0) scroll.scrollY else savedScroll)
        outState.putString("focus",currentFocus?.tag as? String ?: savedFocusTag)
        outState.putBoolean("pointer",pointerMode)
        pendingIcon?.let { outState.putString("iconProfile",it.first); outState.putString("iconKey",it.second) }
        outState.putString("exportToken",pendingExportToken)
        super.onSaveInstanceState(outState)
    }

    private fun restoreUiState(state: Bundle?) {
        state ?: return
        val iconProfile=state.getString("iconProfile")
        val iconKey=state.getString("iconKey")
        if (iconProfile != null && store.profiles().any { it.id==iconProfile } && !iconKey.isNullOrBlank() && iconKey.length<=1024)
            pendingIcon=iconProfile to iconKey
        pendingExportToken=state.getString("exportToken")?.takeIf { exportFile(it)?.isFile==true }
        if (state.getString("uiProfile") != store.activeProfile().id) return
        page=runCatching { Page.valueOf(state.getString("page").orEmpty()) }.getOrDefault(Page.HOME)
        search=state.getString("search").orEmpty().take(120)
        movieSection=runCatching { Section.valueOf(state.getString("movieSection").orEmpty()) }.getOrDefault(Section.ALL)
        movieQuery=state.getString("movieQuery").orEmpty().take(120)
        categoryFilter=state.getString("category")?.take(80)
        gridPage=state.getInt("gridPage").coerceIn(0,10000)
        savedScroll=state.getInt("scroll").coerceIn(0,100000)
        savedFocusTag=state.getString("focus")?.take(2048)
        pointerMode=state.getBoolean("pointer")
        restoreFocusPending=true
    }

    private fun registerMotionObservers() {
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),false,motionObserver)
        val filter=IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT>=33) registerReceiver(powerReceiver,filter,Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(powerReceiver,filter)
        observersRegistered=true
    }

    private fun syncAmbient() {
        if (!::ambient.isInitialized) return
        val profile=store.activeProfile(); val layout=store.layout(profile.id)
        val permitted=store.animationsEnabled && store.performanceMode!=PerformanceMode.LITE &&
            ValueAnimator.areAnimatorsEnabled() && !getSystemService(PowerManager::class.java).isPowerSaveMode &&
            !ScreenPlan.tuning(store.screenPreset).calmAmbient
        scenes.sync(ambient, layout, profile.accent, permitted, page == Page.HOME, active && hasWindowFocus())
    }

    override fun onStop() {
        savedScroll = scroll.scrollY
        (currentFocus?.tag as? String)?.let { savedFocusTag = it }
        restoreFocusPending=true
        active = false
        loadVersion++
        renderVersion++
        main.removeCallbacks(minuteTick)
        cancelLoads()
        ambient.setRunning(false)
        cinemaBackdrop.clear()
        visibleArtwork.clear()
        artwork.pause()
        artwork.trim()
        content.removeAllViews()
        header.removeAllViews(); clock=null
        tiles.clear()
        hoveredTile=null
        super.onStop()
    }

    override fun onDestroy() {
        wallpaperVersion++
        wallpaperJob?.cancel(true)
        main.removeCallbacksAndMessages(null)
        io.shutdownNow()
        visibleArtwork.clear()
        artwork.close()
        backdrop.close()
        ambient.close()
        history.close()
        if (observersRegistered) {
            contentResolver.unregisterContentObserver(motionObserver)
            unregisterReceiver(powerReceiver)
        }
        if (isFinishing) pendingExportToken?.let { exportFile(it)?.delete() }
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        if (level >= TRIM_MEMORY_RUNNING_LOW) artwork.trim()
        super.onTrimMemory(level)
    }

    private fun refresh() {
        feedsLoading=true
        cancelLoads()
        val generation = ++loadVersion
        val profileId = store.activeProfile().id
        val switched = library.profileId.isNotEmpty() && library.profileId != profileId
        if (switched) {
            movieSection = Section.ALL
            movieQuery = ""
            search = ""
            categoryFilter = null
            gridPage = 0
            savedScroll = 0
            savedFocusTag = null
            restoreFocusPending = false
        }
        if (profileId != library.profileId) library = CinemaLibrary(profileId, emptyList())
        historyLoading = true
        historyFailed = false
        render(!switched)
        // Local bookmarks should not wait for third-party TV providers.
        historyJob = io.submit {
            val loaded = runCatching {
                CinemaLibrary(profileId, history.list(profileId, unfinishedOnly = false, limit = 200))
            }.getOrNull()
            main.post {
                if (!isCurrent(generation, profileId)) return@post
                historyFailed = loaded == null
                historyLoading = false
                val changed = loaded?.recent != library.recent
                library = loaded ?: CinemaLibrary(profileId, emptyList())
                if (page == Page.CINEMA && loaded != null && loaded.recent.isEmpty()) {
                    movieQuery = ""
                    movieSection = Section.ALL
                    gridPage = 0
                }
                if (changed || restoreFocusPending || page == Page.CINEMA || search.isNotEmpty()) render(true)
                else reportCinemaReady()
            }
        }
        appJob = io.submit {
            val foundApps = runCatching { catalog.loadApps() }.getOrDefault(emptyList())
            val foundInputs = runCatching { catalog.inputs() }.getOrDefault(emptyList())
            main.post {
                if (!isCurrent(generation, profileId)) return@post
                val firstApps = apps.isEmpty()
                // Every render rebuilds the whole screen, so skip it when the reload found
                // nothing new; a pending focus/scroll restore still needs one.
                val changed = loading || foundApps != apps || foundInputs != inputs
                apps = foundApps
                inputs = foundInputs
                loading = false
                val seeded = seedFavorites(profileId)
                if (changed || seeded || restoreFocusPending) render(!firstApps || page != Page.HOME)
                else reportCinemaReady()
            }
        }
        feedJob = io.submit {
            val foundFeeds = runCatching { media.load(if (store.performanceMode == PerformanceMode.LITE) 8 else 12) }
                .getOrDefault(emptyList())
            main.post {
                if (!isCurrent(generation, profileId)) return@post
                val changed = foundFeeds != feeds
                feeds = foundFeeds
                feedsLoading=false
                if (changed || restoreFocusPending || (page == Page.APPS && search.isNotBlank())) render(true)
                else reportCinemaReady()
            }
        }
    }

    private fun cancelLoads() {
        appJob?.cancel(true)
        feedJob?.cancel(true)
        historyJob?.cancel(true)
        (io as? ThreadPoolExecutor)?.purge()
    }

    private fun isCurrent(generation: Int, profileId: String): Boolean =
        active && !isDestroyed && generation == loadVersion && store.activeProfile().id == profileId

    /** Returns true when it filled the profile's favorites. */
    private fun seedFavorites(profileId: String): Boolean {
        val uiPrefs = getSharedPreferences("home_ui", MODE_PRIVATE)
        val seeded = uiPrefs.getStringSet("seeded_profiles", emptySet())!!.toMutableSet()
        if (profileId in seeded || apps.isEmpty()) return false
        val empty = store.favorites(profileId).isEmpty()
        if (empty) {
            // Only the companion browser and the stock YouTube app are singled out; the rest are
            // whatever TV apps this device has.
            val packages = listOf("app.momiji.tv", "com.google.android.youtube.tv")
            val preferred = packages.mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }.map { it.key }
            val tvApps = apps.filter { it.isTv }.ifEmpty { apps }
            store.setFavorites(profileId, (preferred + tvApps.take(6).map { it.key }).distinct().take(6))
        }
        seeded.add(profileId)
        uiPrefs.edit().putStringSet("seeded_profiles", seeded).apply()
        return empty
    }

    private fun render(preserveFocus: Boolean) {
        if (!::content.isInitialized) return
        animateTiles = store.animationsEnabled && store.performanceMode != PerformanceMode.LITE &&
            ValueAnimator.areAnimatorsEnabled() && !getSystemService(PowerManager::class.java).isPowerSaveMode
        val focusedTag = if (preserveFocus || restoreFocusPending) (if (restoreFocusPending) savedFocusTag else currentFocus?.tag as? String ?: savedFocusTag) else null
        val movieIndex = if (focusedTag?.startsWith("watch:") == true)
            tiles.filter { it.tag.toString().startsWith("watch:") }.indexOfFirst { it.tag == focusedTag } else -1
        val y = if (!restoreFocusPending && preserveFocus && content.childCount > 0) scroll.scrollY else savedScroll
        renderVersion++
        visibleArtwork.clear()
        cinemaBackdrop.clear()
        hoveredTile=null
        tiles.clear()
        header.removeAllViews()
        content.removeAllViews()
        // The scrollable row itself is the window onto its longer strip of cards.
        // Keep room inside each window for the focused card to grow.
        content.clipChildren = winter && page == Page.HOME
        val profile = store.activeProfile()
        currentLayout = store.layout(profile.id)
        currentAliases = store.aliases(profile.id)
        currentIcons = store.icons(profile.id)
        currentGames = store.gameApps(profile.id)
        syncAmbient()
        val accent = profile.accent
        val brand = text(if (resources.configuration.screenWidthDp < 850) "MOMIJI" else "MOMIJI  HOME", 13f, white).apply {
            letterSpacing = .14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            if (winter) {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.home_maple_mark, 0, 0, 0)
                compoundDrawablePadding = dp(8)
                gravity = Gravity.CENTER_VERTICAL
            }
        }
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        headerAction("Домой", 72, accent, "nav:home") { changePage(Page.HOME) }
        headerAction("Кино", 63, accent, "nav:cinema") { changePage(Page.CINEMA) }
        headerAction("Приложения", 102, accent, "nav:apps") { changePage(Page.APPS) }
        headerAction("Игры", 65, accent, "nav:games") { changePage(Page.GAMES) }
        headerAction(profile.name.take(15), 112, accent, "nav:profile") { showProfiles() }
        headerAction("Настройки", 94, accent, "nav:settings") { showSettings() }
        clock = text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()), 23f, white).apply {
            setPadding(dp(12), 0, 0, 0)
        }
        header.addView(clock, LinearLayout.LayoutParams(-2, -2))
        addHero(profile)
        when (page) {
            Page.HOME -> renderHome(profile)
            Page.CINEMA -> renderCinema(profile)
            Page.APPS -> renderApps(profile, false)
            Page.GAMES -> renderApps(profile, true)
        }
        val home = tiles.first { it.tag == "nav:home" }
        val cinema = tiles.first { it.tag == "nav:cinema" }
        home.nextFocusRightId = cinema.id
        cinema.nextFocusLeftId = home.id
        val firstContent = tiles.firstOrNull { !it.tag.toString().startsWith("nav:") }
        if (page == Page.HOME && firstContent != null) {
            firstContent.nextFocusUpId = home.id
            home.nextFocusDownId = firstContent.id
        }
        val focusGeneration=renderVersion
        main.post {
            if (!active || focusGeneration != renderVersion) return@post
            if (restoreFocusPending && focusedTag!=null && tiles.none { it.tag==focusedTag } && (loading || feedsLoading || historyLoading)) {
                visibleArtwork.updateSoon(); return@post
            }
            val movies = tiles.filter { it.tag.toString().startsWith("watch:") }
            val firstMovie = movies.firstOrNull()
            val nearby = movies.getOrNull(movieIndex.coerceAtMost(movies.lastIndex))
            val target = tiles.firstOrNull { it.tag == focusedTag } ?: nearby ?: when (page) {
                Page.CINEMA -> firstMovie ?: tiles.firstOrNull { it.tag == "cinema:open" }
                    ?: tiles.firstOrNull { it.tag == "cinema:${movieSection.name}" } ?: cinema
                Page.HOME -> firstContent
                Page.APPS, Page.GAMES -> firstMovie ?: tiles.firstOrNull { it.tag.toString().startsWith("app:") }
            } ?: tiles.firstOrNull { it.tag.toString().startsWith("media:") } ?: tiles.firstOrNull()
            if (!pointerMode) {
                if (target?.requestFocus() == true) restoreFocusPending=false
                scroll.scrollTo(0,if (target?.tag==focusedTag) y.coerceAtLeast(0) else 0)
                if (target != null && focusedTag?.startsWith("watch:") == true && target in movies) {
                    target.post {
                        if (target.isFocused && target.isAttachedToWindow) {
                            val frame = android.graphics.Rect(0, 0, target.width, target.height)
                            frame.inset(-dp(5), -dp(5))
                            target.requestRectangleOnScreen(frame, true)
                        }
                    }
                }
                reportCinemaReady()
            } else { scroll.scrollTo(0, y.coerceAtLeast(0)); if (!loading && !feedsLoading && !historyLoading) restoreFocusPending=false }
            visibleArtwork.updateSoon()
        }
    }

    private fun reportCinemaReady() {
        if (!BuildConfig.DEBUG || pointerMode || loading || historyLoading || feedsLoading || library.continuing.isEmpty()) return
        val focus = currentFocus ?: return
        if (page == Page.HOME && focus === tiles.firstOrNull { it.tag.toString().startsWith("app:") })
            android.util.Log.d("MomijiCinema", "Home ready")
        if (page == Page.CINEMA && focus === tiles.firstOrNull { it.tag.toString().startsWith("watch:") })
            android.util.Log.d("MomijiCinema", "Library ready")
    }

    private fun addHero(profile: HomeProfile) {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val greeting = when (hour) { in 5..11 -> "Доброе утро"; in 12..16 -> "Добрый день"; in 17..22 -> "Добрый вечер"; else -> "Тихой ночи" }
        val title = when (page) { Page.HOME -> greeting; Page.CINEMA -> "Моя коллекция"; Page.APPS -> "Твои приложения"; Page.GAMES -> "Игровая комната" }
        content.addView(text(title, if (winter) 35f else 32f, white).apply {
            typeface = Typeface.create(if (winter) "sans-serif" else "sans-serif-light", Typeface.NORMAL)
        })
        val mode = modeLabel(store.performanceMode)
        val caption = when (page) {
            Page.HOME -> "${SimpleDateFormat("EEEE, d MMMM", Locale("ru")).format(Date())}  ·  $mode  ·  ${networkLabel()}"
            Page.CINEMA -> when {
                historyFailed -> "Не удалось загрузить историю просмотра"
                historyLoading && library.recent.isEmpty() -> "Загружаем историю просмотра…"
                library.recent.isEmpty() -> "Здесь появятся фильмы и серии из плеера Momiji"
                else -> "${profile.name}  ·  В процессе ${library.continuing.size}  ·  Просмотрено ${library.watched.size}  ·  На потом ${library.later.size}"
            }
            Page.APPS -> if (search.isEmpty()) "${categoryFilter?.let { id -> store.categories(profile.id).firstOrNull { it.id == id }?.name } ?: "Все приложения"}  ·  Удерживай OK для настройки карточки" else "Поиск: $search"
            Page.GAMES -> "Игры и быстрый запуск  ·  Фон Momiji приостанавливается во время игры"
        }
        content.addView(text(caption, if (winter) 13f else 12f, muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(if (winter) 21 else 22) })
    }

    private fun renderHome(profile: HomeProfile) {
        val hidden = store.hiddenApps(profile.id)
        val available = apps.filter { it.key !in hidden }.associateBy { it.key }
        val favoriteApps = store.favorites(profile.id).mapNotNull { available[it] }
        if (favoriteApps.isNotEmpty()) appRow("Быстрый доступ", favoriteApps, profile)
        else actionRow(if (loading) "Подключаем твой экран" else "Быстрый доступ", listOf(
            Triple("Все приложения", "Выбери и закрепи любимые", { changePage(Page.APPS) })
        ), profile)

        if (library.profileId == profile.id && library.continuing.isNotEmpty())
            watchRow("Продолжить просмотр", library.continuing.take(12), profile)

        store.categories(profile.id).forEach { category ->
            val entries = category.appKeys.mapNotNull { available[it] }
            if (entries.isNotEmpty()) {
                val row = newRow(category.name)
                entries.take(12).forEach { row.addView(appTile(it, profile,"category:${category.id}"), appRowParams()) }
                val more = makeTile("Вся категория", "${entries.size} приложений", "action", profile.accent, "category:${category.id}")
                more.setOnClickListener { categoryFilter = category.id; page = Page.APPS; search = ""; gridPage = 0; savedScroll = 0; render(false) }
                row.addView(more, appRowParams())
            }
        }

        val now = runCatching { media.nowPlaying() }.getOrNull()
        if (now != null) {
            sectionTitle("Сейчас проигрывается")
            content.addView(text(now.title.take(100), 17f, white), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            actionRow(null, listOf(
                Triple("Назад", now.subtitle.take(30), { runCatching { now.controller.transportControls.skipToPrevious() }; Unit }),
                Triple(if (now.isPlaying) "Пауза" else "Продолжить", "Управление воспроизведением", {
                    runCatching { if (now.isPlaying) now.controller.transportControls.pause() else now.controller.transportControls.play() }
                    main.postDelayed({ if (active) render(true) }, 300); Unit
                }),
                Triple("Дальше", "Следующая запись", { runCatching { now.controller.transportControls.skipToNext() }; Unit })
            ), profile)
        }
        val watch = feeds.firstOrNull { it.key == "watch_next" }
        if (watch != null && currentLayout.showServices) mediaRow(watch, profile)
        val recent = store.recentLaunches(profile.id).mapNotNull { available[it.appKey] }.distinctBy { it.key }.take(10)
        if (recent.isNotEmpty() && currentLayout.showRecent) appRow("Недавно открывали · ${profile.name}", recent, profile)
        if (currentLayout.showServices) feeds.filter { it.key != "watch_next" }.take(4).forEach { mediaRow(it, profile) }
        if (!media.hasTvPermission() && currentLayout.showServices) actionRow("Твой контент", listOf(
            Triple("Карточки ТВ", "Из приложений", { requestTvCards() })
        ), profile)
        val games = available.values.filter { isGame(it) }
        if (games.isNotEmpty()) appRow("Можно поиграть", games.take(8), profile)
        if (inputs.isNotEmpty() && currentLayout.showInputs) {
            val row = newRow("Входы телевизора")
            inputs.forEach { input ->
                val tile = makeTile(input.label, if (input.connected) "Подключён" else "Внешний источник", "input", profile.accent, "input:${input.id}")
                tile.badge = "HDMI"
                tile.setOnClickListener { if (!catalog.launchInput(input)) toast("Не удалось открыть этот вход") }
                row.addView(tile, rowParams(142, 86))
            }
        }
        actionRow("Под рукой", listOf(
            Triple("Профили", "История и избранное", { showProfiles() }),
            Triple("Оформление", modeLabel(store.performanceMode), { showSettings() }),
            Triple("Поиск", "Приложения и кино", { showSearch() })
        ), profile)
    }

    private fun movieWidth(): Int {
        val screen = resources.displayMetrics.widthPixels
        return if (page == Page.CINEMA || (winter && page == Page.HOME)) (screen * .70f).toInt() - dp(48) else screen - dp(88)
    }

    private fun movieColumns() = ((movieWidth() + dp(16)) / dp(240)).coerceIn(1, 5)
    private fun movieHeight() = dp(if (currentLayout.largeText) 122 else 110)

    private fun watchRow(title: String, movies: List<CinemaLibrary.Item>, profile: HomeProfile) {
        val row = newRow(title)
        val columns = movieColumns()
        val width = (movieWidth() - dp(16) * (columns - 1)) / columns
        movies.forEach { item ->
            row.addView(watchTile(item, profile), LinearLayout.LayoutParams(width, movieHeight()).apply { rightMargin = dp(16) })
        }
    }

    private fun watchTile(item: CinemaLibrary.Item, profile: HomeProfile): HomeTileView {
        val record = item.record
        return makeTile(item.title, item.subtitle, "watch", profile.accent, "watch:${record.id}").apply {
            episodeLabel = record.info.episodeLabel
            progress = item.progress
            completed = record.completed
            badge = item.site
            val key = "${record.profileId}:${record.id}:${record.updated}"
            if (record.hasPoster) visibleArtwork.bind(this) { ready ->
                artwork.poster(key, { history.poster(record) }) { image ->
                    ready(image)
                    if (isFocused && isAttachedToWindow && page == Page.CINEMA) cinemaBackdrop.show(record, image)
                }
            }
            if (page == Page.CINEMA) {
                onFocusChangeListener = View.OnFocusChangeListener { tile, focused ->
                    if (focused && active) {
                        cinemaBackdrop.select(record,animateTiles)
                        if (record.hasPoster) artwork.poster(key, { history.poster(record) }) { image ->
                            if (tile.isFocused && tile.isAttachedToWindow) cinemaBackdrop.show(record, image)
                        }
                    }
                }
            }
            setOnClickListener { openWatch(record, true) }
            setOnLongClickListener { showWatchMenu(record); true }
        }
    }

    private fun openWatch(record: WatchRecord, resume: Boolean) {
        if (store.activeProfile().id != record.profileId) return
        val request = Intent(Intent.ACTION_VIEW, Uri.parse(record.page)).setPackage("app.momiji.tv")
        if (resume) request.putExtra("momiji_continue", true).putExtra("momiji_content", record.contentId)
            .putExtra("momiji_ticket", CinemaLaunch.issue(record))
        launchIntent(request)
    }

    private fun showWatchMenu(record: WatchRecord) {
        if (store.activeProfile().id != record.profileId) return
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (!record.later && (!record.completed || record.canRestore)) {
            val label = if (record.completed) "Вернуть в продолжение" else "Отметить просмотренным"
            actions.add(label to { editWatch(record, remove = false) })
        }
        val episodes = library.shows.firstOrNull { show -> show.any { it.record.id == record.id } }
        if (episodes != null) actions.add("Сезоны и серии" to { showEpisodes(episodes) })
        actions.add("Открыть страницу" to { openWatch(record, false) })
        actions.add((if (record.later) "Убрать из отложенных" else "Удалить из истории") to {
            val dialog = AlertDialog.Builder(this).setTitle(if (record.later) "Убрать из отложенных?" else "Удалить из истории?")
                .setMessage(if (record.later) record.title else "Позиция просмотра «${record.title}» будет удалена из этого профиля.")
                .setPositiveButton("Удалить") { _, _ -> editWatch(record, remove = true) }
                .setNegativeButton("Отмена", null).show()
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus()
            Unit
        })
        AlertDialog.Builder(this).setTitle(record.title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showSeries() {
        val shows = library.shows
        val labels = shows.map { "${it.first().record.info.series}  ·  ${it.first().site}" }
        AlertDialog.Builder(this).setTitle("Сериалы").setItems(labels.toTypedArray()) { _, which ->
            showEpisodes(shows[which])
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun showEpisodes(items: List<CinemaLibrary.Item>) {
        val title = items.first().record.info.series
        val seasons = items.groupBy { it.record.info.season }
        fun choose(group: List<CinemaLibrary.Item>) {
            val labels = group.map { "${it.record.info.episodeLabel}  ·  ${it.subtitle}" }
            AlertDialog.Builder(this).setTitle(title).setItems(labels.toTypedArray()) { _, index ->
                openWatch(group[index].record,true)
            }.setNegativeButton("Закрыть",null).show()
        }
        if (seasons.size == 1) return choose(items)
        val labels = seasons.keys.map { if (it == 0) "Без номера сезона" else "Сезон $it" }
        AlertDialog.Builder(this).setTitle(title).setItems(labels.toTypedArray()) { _, index ->
            choose(seasons.values.elementAt(index))
        }.setNegativeButton("Закрыть",null).show()
    }

    private fun editWatch(record: WatchRecord, remove: Boolean) {
        if (store.activeProfile().id != record.profileId) return
        io.submit {
            val updated = runCatching {
                if (remove) history.removeIfCurrent(record) else history.setCompleted(record, !record.completed)
            }.getOrNull()
            main.post {
                if (!active || store.activeProfile().id != record.profileId) return@post
                when (updated) {
                    null -> toast("Не удалось изменить историю просмотра")
                    false -> toast("Запись уже изменилась. История обновлена")
                    true -> toast(when {
                        remove -> "Запись удалена"
                        record.completed -> "Можно продолжить с прежнего места"
                        else -> "Перенесено в просмотренные"
                    })
                }
                refresh()
            }
        }
    }

    private fun filterMovies(section: Section = movieSection, query: String = movieQuery) {
        movieSection = section
        movieQuery = query
        gridPage = 0
        savedScroll = 0
        savedFocusTag = null
        restoreFocusPending = false
        render(false)
    }

    private fun renderCinema(profile: HomeProfile) {
        if (library.profileId != profile.id) return
        if (library.recent.isEmpty()) {
            if (historyLoading) return
            val browser = apps.firstOrNull { it.packageName == "app.momiji.tv" && it.key !in store.hiddenApps(profile.id) }
            if (!historyFailed && browser == null) {
                if (!loading) content.addView(text("Для просмотра нужен доступ к Momiji Browser.", 15f, white))
                return
            }
            val label = if (historyFailed) "Повторить" else "Открыть браузер"
            val tile = makeTile(label, "", "action", profile.accent, "cinema:open")
            tile.setOnClickListener {
                if (historyFailed) refresh()
                else if (browser != null && catalog.launch(browser)) store.recordLaunch(profile.id, browser)
                else toast("Не удалось открыть Momiji Browser")
            }
            newRow(null).addView(tile, rowParams(168, 40))
            return
        }

        val filters = newRow(null)
        fun control(label: String, key: String, width: Int, selected: Boolean = false, action: () -> Unit) {
            val tile = makeTile(label, "", "action", profile.accent, "cinema:$key")
            tile.isSelected = selected
            tile.setOnClickListener { action() }
            filters.addView(tile, rowParams(width, 36))
        }
        for (section in Section.entries) {
            val width = when (section) {
                Section.ALL -> 52
                Section.LATER -> 84
                Section.CONTINUE -> 106
                Section.WATCHED -> 116
            }
            control(section.title, section.name, width, section == movieSection) {
                filterMovies(section)
            }
        }
        if (library.shows.isNotEmpty()) control("Сериалы", "series", 88) { showSeries() }
        control("Поиск", "search", 72, movieQuery.isNotEmpty()) { showSearch() }
        if (movieQuery.isNotEmpty()) control("Сбросить", "clear", 96) { filterMovies(query = "") }
        val matches = library.find(movieSection, movieQuery)
        if (movieQuery.isNotEmpty()) {
            content.addView(text("Найдено ${matches.size}  ·  $movieQuery", 15f, white).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(movieWidth(), -2).apply { bottomMargin = dp(14) })
        }
        if (matches.isEmpty()) {
            val message = when {
                movieQuery.isNotEmpty() -> "Попробуй другое название или сайт"
                movieSection == Section.LATER -> "В браузере выбери «Меню» → «Ещё» → «Смотреть позже»"
                movieSection == Section.WATCHED -> "Пока нет просмотренных фильмов и серий"
                else -> "Все фильмы и серии просмотрены"
            }
            content.addView(text(message, 16f, white))
            return
        }
        val columns = movieColumns()
        val cardWidth = (movieWidth() - dp(16) * (columns - 1)) / columns
        val pageSize = columns * 4
        val pages = (matches.size + pageSize - 1) / pageSize
        gridPage = gridPage.coerceIn(0, pages - 1)
        val grid = GridLayout(this).apply { columnCount = columns; clipChildren = false; clipToPadding = false }
        matches.drop(gridPage * pageSize).take(pageSize).forEachIndexed { index, item ->
            grid.addView(watchTile(item, profile), GridLayout.LayoutParams().apply {
                width = cardWidth
                height = movieHeight()
                columnSpec = GridLayout.spec(index % columns)
                rowSpec = GridLayout.spec(index / columns)
                rightMargin = if (index % columns == columns - 1) 0 else dp(16)
                bottomMargin = dp(14)
            })
        }
        content.addView(grid, LinearLayout.LayoutParams(-1, -2))
        if (pages > 1) actionRow("Страница ${gridPage + 1} из $pages", listOf(
            Triple("Назад", "Предыдущая страница", { gridPage = (gridPage - 1 + pages) % pages; render(false) }),
            Triple("Вперёд", "Следующая страница", { gridPage = (gridPage + 1) % pages; render(false) })
        ), profile)
        content.addView(text("Удерживай OK на карточке, чтобы открыть меню", 13f, muted))
    }

    private fun renderApps(profile: HomeProfile, gamesOnly: Boolean) {
        val hidden = store.hiddenApps(profile.id)
        val category = categoryFilter?.let { id -> store.categories(profile.id).firstOrNull { it.id == id } }
        val visible = apps.filter { it.key !in hidden && (!gamesOnly || isGame(it)) &&
            (category == null || it.key in category.appKeys) &&
            (search.isEmpty() || (currentAliases[it.key] ?: it.label).contains(search, true) || it.label.contains(search, true)) }
        if (!gamesOnly) actionRow(null, listOf(
            Triple("Найти", if (search.isEmpty()) "Приложения и кино" else "Изменить запрос", { showSearch() }),
            Triple("Голосом", "Поиск через Android", { voiceSearch() }),
            Triple("Категории", "Свои ряды приложений", { customize.categories() })
        ), profile)
        if (gamesOnly) {
            val gamepad = android.view.InputDevice.getDeviceIds().map { android.view.InputDevice.getDevice(it) }.filterNotNull()
                .firstOrNull { (it.sources and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD }
            actionRow(null, listOf(
                Triple("Геймпад", gamepad?.name?.take(32) ?: "Подключить по Bluetooth", { launchIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }),
                Triple("Добавить игру", "Удерживай OK на приложении", { changePage(Page.APPS) }),
                Triple("Режим экрана", modeLabel(store.performanceMode), { showPerformance() })
            ), profile)
        }
        val searching = !gamesOnly && search.isNotBlank()
        val movies = if (searching && library.profileId == profile.id) library.find(query = search) else emptyList()
        if (movies.isNotEmpty()) watchRow("Кино в Momiji", movies.take(12), profile)
        val matchingFeeds = if (searching) feeds.map { section ->
            section.copy(cards = section.cards.filter { it.title.contains(search,true) || it.subtitle.contains(search,true) })
        }.filter { it.cards.isNotEmpty() }.take(5) else emptyList()
        if (visible.isEmpty() && movies.isEmpty() && matchingFeeds.isEmpty() && !(searching && (historyLoading || feedsLoading))) {
            content.addView(text(if (loading) "Загружаем приложения…" else if (gamesOnly) "Установленные игры появятся здесь" else "Ничего не найдено", 19f, white))
        }
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val columns = if (currentLayout.columns >= 3) currentLayout.columns else if (widthDp >= 900) 5 else 4
        val tileWidth = ((widthDp - 80 - (columns - 1) * 12) / columns).toInt()
        val pageSize = columns * 4
        val pages = ((visible.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        gridPage = gridPage.coerceIn(0, pages - 1)
        val grid = GridLayout(this).apply { columnCount = columns; clipChildren = false; clipToPadding = false }
        visible.drop(gridPage * pageSize).take(pageSize).forEachIndexed { index, app ->
            val tile = appTile(app, profile)
            val params = GridLayout.LayoutParams().apply {
                width = dp(tileWidth); height = dp(intArrayOf(86,104,128)[currentLayout.cardSize])
                columnSpec = GridLayout.spec(index % columns)
                rowSpec = GridLayout.spec(index / columns)
                rightMargin = if (index % columns == columns - 1) 0 else dp(12)
                bottomMargin = dp(14)
            }
            grid.addView(tile, params)
        }
        content.addView(grid, LinearLayout.LayoutParams(-1, -2))
        if (pages > 1) actionRow("Страница ${gridPage+1} из $pages", listOf(
            Triple("Назад", "Предыдущие приложения", { gridPage = (gridPage-1+pages)%pages; savedScroll=0; render(false) }),
            Triple("Вперёд", "Следующие приложения", { gridPage = (gridPage+1)%pages; savedScroll=0; render(false) })
        ), profile)
        matchingFeeds.forEach { mediaRow(it, profile) }
    }

    private fun appRow(title: String, entries: List<AppEntry>, profile: HomeProfile) {
        val row = newRow(title)
        entries.take(16).forEach { row.addView(appTile(it, profile,"row:$title"), appRowParams()) }
    }
    private fun appRowParams(): LinearLayout.LayoutParams {
        val size = currentLayout.cardSize
        if (!winter || page != Page.HOME) return rowParams(intArrayOf(132,156,190)[size], intArrayOf(86,104,128)[size])
        // Match the 16:9 TV banners. Use the full row between the left safe margin
        // and the artwork, with room for the focus outline on both ends.
        val metrics = resources.displayMetrics
        val room = (metrics.widthPixels * .70f).toInt() - dp(48)
        val count = ((room + dp(12)) / dp(intArrayOf(128,156,208)[size])).coerceIn(2, 8)
        val width = ((room - dp(12) * (count - 1)) / count).coerceAtLeast(dp(78))
        val height = (width * 9 + 8) / 16
        return LinearLayout.LayoutParams(width, height).apply { rightMargin = dp(12) }
    }
    private fun isGame(app: AppEntry) = app.isGame || app.key in currentGames

    private fun appTile(app: AppEntry, profile: HomeProfile,scope: String="grid"): HomeTileView {
        val tile = makeTile(currentAliases[app.key] ?: app.label, if (isGame(app)) "Игра" else "", "app", profile.accent, "app:$scope:${app.key}")
        val custom=currentIcons[app.key]
        val showLabel=currentLayout.showAppLabels
        visibleArtwork.bind(tile) { ready ->
            if (custom == null) artwork.loadApp(app,showLabel,ready)
            else artwork.loadUri(custom) { bitmap ->
                if (bitmap != null) ready(bitmap) else artwork.loadApp(app,showLabel,ready)
            }
        }
        tile.setOnClickListener {
            savedFocusTag = tile.tag as? String
            val owner = store.activeProfile().id
            if (catalog.launch(app)) {
                store.recordLaunch(owner, app)
                if (app.isGame) artwork.trim()
            } else toast("Не удалось открыть ${app.label}")
        }
        tile.setOnLongClickListener { showAppMenu(app, profile.id); true }
        return tile
    }

    private fun mediaRow(section: FeedSection, profile: HomeProfile) {
        if (section.cards.isEmpty()) return
        val row = newRow(section.title)
        section.cards.forEach { card ->
            val tile = makeTile(card.title, card.subtitle, "media", profile.accent, "media:${section.key}:${card.id}")
            if (card.durationMs > 0) tile.progress = (card.positionMs.toFloat() / card.durationMs).coerceIn(0f, 1f)
            card.posterUri?.let { uri -> visibleArtwork.bind(tile) { ready -> artwork.loadUri(uri,ready) } }
            tile.setOnClickListener { if (!media.open(card)) toast("Открой запись в приложении сервиса") }
            row.addView(tile, rowParams(202, 132))
        }
        if (section.key == "watch_next") content.addView(text("Карточки сервисов общие; аккаунт выбирается в самом сервисе", 10f, muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(-9); bottomMargin = dp(16) })
    }

    private fun actionRow(title: String?, actions: List<Triple<String, String, () -> Unit>>, profile: HomeProfile) {
        val row = newRow(title)
        actions.forEach { (label, subtitle, action) ->
            val tile = makeTile(label, subtitle, "action", profile.accent, "action:$label")
            tile.setOnClickListener { action() }
            val compact = winter && page == Page.HOME && !currentLayout.largeText
            row.addView(tile, rowParams(194, if (compact) 65 else 76))
        }
    }

    private fun newRow(title: String?): LinearLayout {
        if (title != null) sectionTitle(title)
        // Leave the fox and the lantern unobstructed on the winter home screen.
        // The full app and game grids still span the entire TV.
        val scene = (winter && page == Page.HOME) || page == Page.CINEMA
        val inset = dp(if (scene) 8 else 5)
        val viewport = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(inset, dp(5), inset, dp(8))
            setOnScrollChangeListener { _,_,_,_,_ -> visibleArtwork.updateSoon() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        viewport.addView(row, FrameLayout.LayoutParams(-2, -2))
        content.addView(viewport, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = -inset
            rightMargin = if (scene) (resources.displayMetrics.widthPixels * .30f).toInt() - dp(40) else -inset
            bottomMargin = dp(if (scene) 8 else 15)
        })
        return row
    }

    private fun sectionTitle(title: String) {
        content.addView(text(title, 15f, white).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (winter && page == Page.HOME) 7 else 9) })
    }

    private fun makeTile(label: String, sub: String, kind: String, tint: Int, tag: String): HomeTileView = HomeTileView(this, winter).apply {
        title = label
        subtitle = sub
        accent = tint
        this.kind = kind
        this.tag = tag
        roundCards = currentLayout.roundCards
        largeText = currentLayout.largeText
        showAppLabel=currentLayout.showAppLabels
        fontFamily = arrayOf("sans-serif-medium","sans-serif-condensed","serif","monospace")[currentLayout.fontStyle]
        id = View.generateViewId()
        performanceMode = if (animateTiles) store.performanceMode else PerformanceMode.LITE
        setPointerMode(pointerMode)
        setOnHoverListener { view,event ->
            if (event.actionMasked==MotionEvent.ACTION_HOVER_EXIT) { if (hoveredTile===view) hoveredTile=null }
            else if (pointerMode) hoveredTile=this
            false
        }
        tiles.add(this)
    }

    private fun headerAction(label: String, width: Int, tint: Int, tag: String, action: () -> Unit) {
        val tile = makeTile(label, "", "action", tint, tag)
        tile.isSelected = tag == "nav:${page.name.lowercase(Locale.ROOT)}"
        if (tag == "nav:profile") tile.setAvatar(ProfilePicker.avatar(this,store.activeProfile().id))
        tile.setOnClickListener { action() }
        header.addView(tile, LinearLayout.LayoutParams(dp(width), dp(36)).apply { leftMargin = dp(5) })
    }

    private fun changePage(value: Page) {
        restoreFocusPending=false
        movieQuery = ""
        movieSection = Section.ALL
        page = value
        gridPage = 0
        categoryFilter = null
        if (value != Page.APPS) search = ""
        savedScroll = 0
        savedFocusTag = null
        render(false)
    }

    private fun restartApp(pkg: String) {
        val service = HomeKeyService.instance
        if (service != null) {
            toast("Перезапускаю…")
            service.restart(pkg)
        } else {
            toast("Включи «Кнопка Home: Momiji» в спецвозможностях, а пока нажми «Остановить» сам")
            launchIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
    }

    private fun showAppMenu(app: AppEntry, profileId: String) {
        val favorites = store.favorites(profileId)
        val index = favorites.indexOf(app.key)
        val labels = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun add(label: String, action: () -> Unit) { labels.add(label); actions.add(action) }
        add(if (index >= 0) "Убрать из быстрого доступа" else "Закрепить в быстром доступе") {
            store.setFavorites(profileId, if (index >= 0) favorites.filter { it != app.key } else favorites + app.key)
            render(true)
        }
        if (index > 0) add("Передвинуть влево") {
            val reordered = favorites.toMutableList(); java.util.Collections.swap(reordered, index, index - 1)
            store.setFavorites(profileId, reordered); render(true)
        }
        if (index >= 0 && index < favorites.lastIndex) add("Передвинуть вправо") {
            val reordered = favorites.toMutableList(); java.util.Collections.swap(reordered, index, index + 1)
            store.setFavorites(profileId, reordered); render(true)
        }
        add("Скрыть в этом профиле") { store.setHidden(profileId, app.key, true); render(true) }
        add("Добавить в категорию") { customize.appCategories(profileId, app) }
        add("Название карточки") { customize.renameApp(profileId, app) }
        add("Своя картинка карточки") { chooseAppIcon(profileId,app.key) }
        if (app.key in store.icons(profileId)) add("Вернуть картинку приложения") {
            val requestKey="$profileId|${app.key}"; iconVersions[requestKey]=(iconVersions[requestKey] ?: 0)+1
            val old=store.icons(profileId)[app.key]; store.setIcon(profileId,app.key,null); deletePrivateIcon(old); render(true)
        }
        if (!app.isGame) add(if (app.key in store.gameApps(profileId)) "Убрать из игровой комнаты" else "В игровую комнату") {
            store.setGame(profileId, app.key, app.key !in store.gameApps(profileId)); render(true)
        }
        if (app.packageName != packageName) add("Перезапустить") { restartApp(app.packageName) }
        add("О приложении") { launchIntent(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.packageName}"))) }
        AlertDialog.Builder(this).setTitle(app.label).setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun showProfiles() {
        ProfilePicker(this,store).show(
            onSelect = { id -> store.selectProfile(id); savedScroll = 0; refresh() },
            onCreate = { editProfileName(null) }, onManage = { manageProfile() }, onAvatar = { render(true) })
    }

    private fun editProfileName(id: String?) {
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = "Имя профиля"
            filters = arrayOf(InputFilter.LengthFilter(24))
            if (id != null) setText(store.profiles().firstOrNull { it.id == id }?.name.orEmpty())
            setSelectAllOnFocus(true)
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), dp(8)); addView(input, FrameLayout.LayoutParams(-1, -2)) }
        val dialog = AlertDialog.Builder(this).setTitle(if (id == null) "Новый профиль" else "Имя профиля").setView(box)
            .setPositiveButton("Сохранить", null).setNegativeButton("Отмена", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isBlank()) { input.error = "Введи имя"; return@setOnClickListener }
                try {
                    if (id == null) store.selectProfile(store.createProfile(name).id) else store.renameProfile(id, name)
                } catch (error: IllegalArgumentException) {
                    input.error = error.message ?: "Не удалось сохранить профиль"
                    return@setOnClickListener
                }
                dialog.dismiss(); savedScroll = 0; refresh()
            }
        }
        dialog.show()
        input.requestFocus()
    }

    private fun manageProfile() {
        val profile = store.activeProfile()
        AlertDialog.Builder(this).setTitle(profile.name).setItems(arrayOf("Изменить имя", "Очистить недавние запуски", "Удалить профиль", "Как работают профили", "Очистить просмотр Momiji")) { _, which ->
            when (which) {
                0 -> editProfileName(profile.id)
                1 -> { store.clearHistory(profile.id); render(true) }
                2 -> AlertDialog.Builder(this).setTitle("Удалить ${profile.name}?")
                    .setMessage("Избранное, недавние запуски и история просмотра этого профиля будут удалены.")
                    .setPositiveButton("Удалить") { _, _ ->
                        val oldIcons=store.icons(profile.id).values.toList()
                        if (store.deleteProfile(profile.id)) {
                            ProfilePicker.forget(this,profile.id)
                            io.submit { history.clear(profile.id); oldIcons.forEach { ownedAssets.removeUnusedIcon(it) } }
                            refresh()
                        } else toast("Нужно оставить хотя бы один профиль")
                    }.setNegativeButton("Отмена", null).show()
                3 -> AlertDialog.Builder(this).setTitle("Локальные профили")
                    .setMessage("У каждого профиля свои категории, оформление, избранное, скрытые приложения и коллекция кино. Чтобы продолжить просмотр, выбери карточку и запусти «Видеоплеер» в браузере. Аккаунты сторонних сервисов выбираются в самих приложениях. Их карточки могут быть общими.")
                    .setPositiveButton("Понятно", null).show()
                4 -> AlertDialog.Builder(this).setTitle("Очистить просмотр · ${profile.name}?")
                    .setMessage("Из коллекции этого профиля будут удалены все фильмы, серии и позиции просмотра.")
                    .setPositiveButton("Очистить") { _, _ -> io.submit { history.clear(profile.id); main.post { if (active) refresh() } } }
                    .setNegativeButton("Отмена",null).show()
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun showSettings() {
        val labels = arrayOf(
            "Экран и Mini-LED · ${store.screenPreset.title}", "Оформление профиля", "Мои категории", "Профили", "Перенос настроек",
            "Производительность · ${modeLabel(store.performanceMode)}",
            "Анимации · ${if (store.animationsEnabled) "включены" else "выключены"}",
            "Фон · ${scenes.title(store.wallpaperChoice)}", "Свои обои", "Скрытые приложения",
            "Карточки сервисов", "Медиапульт и уведомления", "Настройки Android", "Открыть системный лаунчер", "О Momiji Home", "Состояние устройства", "Атмосферные эффекты", "Сеть и защита Momiji",
            "Времена года и освещение", "Обновления Momiji"
        )
        AlertDialog.Builder(this).setTitle("Настроить свой экран").setItems(labels) { _, which ->
            when (which) {
                0 -> showScreen()
                1 -> customize.appearance()
                2 -> customize.categories()
                3 -> showProfiles()
                4 -> showBackup()
                5 -> showPerformance()
                6 -> { store.animationsEnabled = !store.animationsEnabled; render(true) }
                7 -> chooseScene()
                8 -> chooseWallpaper()
                9 -> showHiddenApps()
                10 -> requestTvCards()
                11 -> launchIntent(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                12 -> launchIntent(Intent(Settings.ACTION_SETTINGS))
                13 -> {
                    main.removeCallbacks(confirmHomeReady)
                    leavingForSystemHome = HomeKeyService.openSystemHome(this)
                    if (!leavingForSystemHome) {
                        if (hasWindowFocus()) scheduleHomeReady()
                        toast("Системный лаунчер недоступен")
                    }
                }
                14 -> AlertDialog.Builder(this).setTitle("Momiji Home ${BuildConfig.VERSION_NAME}")
                    .setMessage("Выбери «Кино», чтобы найти фильм или серию из плеера Momiji. Удерживай OK на карточке для управления историей или на приложении для его настройки.\n\nSearch или Ctrl+F открывает поиск, Menu — настройки. При запуске игры фоновые загрузки и оформление Momiji останавливаются.\n\nЛокальные профили Momiji не переключают аккаунты других сервисов.")
                    .setPositiveButton("Хорошо", null).show()
                15 -> showDeviceInfo()
                16 -> showAmbientSettings()
                17 -> {
                    try { startActivity(Intent().setClassName("app.momiji.tv","app.momiji.tv.NetworkSettingsActivity")) }
                    catch(_: Exception) { toast("Нужна новая версия Momiji Browser с настройками сети") }
                }
                18 -> scenes.showSettings(store.wallpaperChoice) { applyWallpaper(); render(true) }
                19 -> app.momiji.update.UpdateChecker.show(this)
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun applyScreen() {
        runCatching { ScreenTuner.applyWindow(this, store.screenPreset, DisplayProbe.facts(this), backdrop.hdrWallpaper) }
    }

    /** Presets, what the panel reports, the TV picture menu checklist and system-wide display settings. */
    private fun showScreen() {
        val facts = runCatching { DisplayProbe.facts(this) }.getOrNull() ?: run { toast("Система не отдала данные экрана"); return }
        val preset = store.screenPreset
        val pending = ScreenPlan.changes(preset, facts)
        val restorePending = preset == Preset.SYSTEM && ScreenTuner.needsRestore(this)
        val system = when {
            restorePending -> if (facts.canWriteSettings) "Восстановить прежние настройки экрана"
                else "Восстановить прежние настройки экрана · нужен доступ по ADB"
            preset == Preset.SYSTEM -> "Настройки экрана для всех приложений · не меняются"
            !facts.canWriteSettings -> "Настройки экрана для всех приложений · нужен доступ по ADB"
            pending.isEmpty() -> "Настройки экрана для всех приложений · применены"
            else -> "Настройки экрана для всех приложений · применить (${pending.size})"
        }
        AlertDialog.Builder(this).setTitle("Экран и Mini-LED").setItems(arrayOf("Пресет · ${preset.title}", "Что умеет этот экран",
            "Как настроить картинку в меню ТВ", system, "Открыть настройки экрана Android")) { _, which ->
            when (which) {
                0 -> chooseScreenPreset(facts)
                1 -> AlertDialog.Builder(this).setTitle("Что умеет экран").setMessage(ScreenPlan.report(facts)).setPositiveButton("Готово", null).show()
                2 -> AlertDialog.Builder(this).setTitle(preset.title).setMessage(ScreenPlan.advice(preset, facts))
                    .setPositiveButton("Открыть настройки") { _, _ -> openDisplaySettings() }.setNegativeButton("Закрыть", null).show()
                3 -> if (restorePending || preset != Preset.SYSTEM) {
                    if (facts.canWriteSettings) applySystemScreen(preset, facts) else showScreenAccess()
                }
                4 -> openDisplaySettings()
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun chooseScreenPreset(facts: ScreenFacts) {
        val presets = Preset.entries
        AlertDialog.Builder(this).setTitle("Пресет экрана").setSingleChoiceItems(presets.map { "${it.title}\n${it.subtitle}" }.toTypedArray(),
            presets.indexOf(store.screenPreset)) { dialog, which ->
            dialog.dismiss()
            val preset = presets[which]
            store.screenPreset = preset
            applyScreen()
            syncAmbient()
            when {
                facts.canWriteSettings -> applySystemScreen(preset, facts)
                preset == Preset.SYSTEM && ScreenTuner.needsRestore(this) -> showScreenAccess()
                ScreenPlan.changes(preset, facts).isNotEmpty() -> showScreenAccess()
                else -> toast("Пресет «${preset.title}» включён")
            }
        }.setNegativeButton("Отмена", null).show()
    }

    private fun applySystemScreen(preset: Preset, facts: ScreenFacts) {
        io.submit {
            val outcome = ScreenTuner.applySystem(this, preset, facts)
            main.post {
                if (isDestroyed) return@post
                val text = buildString {
                    append(when {
                        preset != Preset.SYSTEM -> "Пресет «${preset.title}» включён."
                        outcome.failed.isNotEmpty() -> "Не удалось полностью восстановить прежние настройки экрана."
                        else -> "Активны системные настройки экрана."
                    })
                    if (preset != Preset.SYSTEM && outcome.applied.isNotEmpty()) append("\n\n").append(outcome.applied.joinToString("\n") { "✓ $it" })
                    if (outcome.failed.isNotEmpty()) append("\n\nНе получилось: ").append(outcome.failed.joinToString(", ")).append(".")
                    if (preset == Preset.SYSTEM && outcome.failed.isNotEmpty()) {
                        append(" Повтори восстановление в меню экрана. Если доступ был отозван, сначала выдай его снова.")
                    }
                    if (outcome.applied.isNotEmpty()) append("\n\nЕсли частота или HDR не переключились сразу, перезагрузи телевизор: некоторые прошивки читают эти настройки только при старте.")
                }
                AlertDialog.Builder(this).setTitle("Экран").setMessage(text).setPositiveButton("Готово", null).show()
            }
        }
    }

    private fun showScreenAccess() {
        AlertDialog.Builder(this).setTitle("Экран для всех приложений")
            .setMessage("Окно Momiji уже настроено. Чтобы подстройка частоты под видео, все HDR-форматы и игровой режим ALLM работали во всех приложениях " +
                "(YouTube, онлайн-кинотеатры, плеер Momiji), разреши это один раз с компьютера, как при установке Momiji:\n\n${ScreenTuner.ADB_GRANT}\n\n" +
                "Потом снова выбери пресет. Отозвать доступ:\n${ScreenTuner.ADB_REVOKE}")
            .setPositiveButton("Понятно", null).show()
    }

    private fun openDisplaySettings() {
        val display = Intent(Settings.ACTION_DISPLAY_SETTINGS)
        launchIntent(if (display.resolveActivity(packageManager) != null) display else Intent(Settings.ACTION_SETTINGS))
    }

    private fun showAmbientSettings() {
        val id=store.activeProfile().id
        val layout=store.layout(id)
        val effectNames=arrayOf("Выключены","Кленовые листья","Светлячки","Звёзды","Снег")
        val effectValues=arrayOf("OFF","MAPLE","FIREFLIES","STARS","SNOW")
        val densityNames=arrayOf("Редкие","Средние","Густые")
        val speedNames=arrayOf("Медленно","Обычно","Быстро")
        val colorNames=arrayOf(if (layout.ambientEffect == "SNOW") "Снежный белый" else "Цвет профиля","Янтарь","Нефрит","Лаванда","Лёд")
        val effectIndex=effectValues.indexOf(layout.ambientEffect).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Атмосфера · ${store.activeProfile().name}")
            .setItems(arrayOf("Эффект · ${effectNames[effectIndex]}","Плотность · ${densityNames[layout.ambientIntensity]}",
                "Скорость · ${speedNames[layout.ambientSpeed]}","Цвет · ${colorNames[layout.ambientColor]}","Когда работают эффекты")) { _, which ->
                fun choose(title: String,choices: Array<String>,selected: Int,apply: (Int)->HomeLayout) {
                    AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(choices,selected) { dialog,index ->
                        if (store.profiles().any { it.id==id }) { store.setLayout(id,apply(index)); syncAmbient() }
                        dialog.dismiss()
                    }.setNegativeButton("Отмена",null).show()
                }
                when(which) {
                    0 -> choose("Выбрать эффект",effectNames,effectIndex) { layout.copy(ambientEffect=effectValues[it]) }
                    1 -> choose("Плотность",densityNames,layout.ambientIntensity) { layout.copy(ambientIntensity=it) }
                    2 -> choose("Скорость",speedNames,layout.ambientSpeed) { layout.copy(ambientSpeed=it) }
                    3 -> choose("Цвет",colorNames,layout.ambientColor) { layout.copy(ambientColor=it) }
                    4 -> AlertDialog.Builder(this).setTitle("Лёгкая атмосфера")
                        .setMessage("Эффект виден на главном экране. Уход в приложение, игра, экономный режим, системное отключение анимаций и выключатель «Анимации» останавливают его.\n\nВыбор сохраняется отдельно для каждого профиля. На слабом ТВ начни с редкой плотности.")
                        .setPositiveButton("Понятно",null).show()
                }
            }.setNegativeButton("Закрыть",null).show()
    }

    private fun showPerformance() {
        val modes = PerformanceMode.entries.toTypedArray()
        AlertDialog.Builder(this).setTitle("Режим оформления").setSingleChoiceItems(
            arrayOf("Экономный · минимум эффектов", "Сбалансированный · плавный фокус", "Кинотеатр · выразительное оформление"),
            modes.indexOf(store.performanceMode)
        ) { dialog, which ->
            store.performanceMode = modes[which]
            backdrop.setMode(modes[which]); artwork.trim(); dialog.dismiss(); refresh()
        }.setNegativeButton("Закрыть", null).show()
    }
    private fun showDeviceInfo() {
        val manager=getSystemService(android.app.ActivityManager::class.java)
        val memory=android.app.ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        val mib=1024*1024
        AlertDialog.Builder(this).setTitle("Состояние устройства")
            .setMessage("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\nAndroid ${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}\n\nСеть: ${networkLabel()}\nОЗУ свободно: ${memory.availMem/mib} из ${memory.totalMem/mib} МБ\nЛимит памяти Momiji: ${manager.memoryClass} МБ\nРежим: ${modeLabel(store.performanceMode)}\n\nСистема управляет ресурсами игр. Momiji останавливает свои загрузки и анимации при уходе с главного экрана.")
            .setPositiveButton("Готово",null).show()
    }

    private fun showHiddenApps() {
        val profileId = store.activeProfile().id
        val hidden = store.hiddenApps(profileId)
        val choices = apps.toList()
        AlertDialog.Builder(this).setTitle("Скрыть для ${store.activeProfile().name}")
            .setMultiChoiceItems(choices.map { it.label }.toTypedArray(), choices.map { it.key in hidden }.toBooleanArray()) { _, which, checked ->
                if (store.profiles().any { it.id == profileId }) store.setHidden(profileId, choices[which].key, checked)
            }.setPositiveButton("Готово") { _, _ -> render(true) }.show()
    }

    private fun showSearch() {
        val movies = page == Page.CINEMA
        if (movies && library.recent.isEmpty()) {
            toast(when {
                historyLoading -> "Загружаем историю просмотра…"
                historyFailed -> "Не удалось загрузить историю просмотра"
                else -> "В коллекции пока нет фильмов и серий"
            })
            return
        }
        val input = EditText(this).apply {
            setSingleLine(true)
            hint = if (movies) "Название фильма, серии или сайт" else "Приложение, фильм или сайт"
            filters = arrayOf(InputFilter.LengthFilter(120))
            setText(if (movies) movieQuery else search)
            setSelection(text.length)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), dp(8)); addView(input) }
        val dialog = AlertDialog.Builder(this).setTitle(if (movies) "Поиск в коллекции" else "Найти на своём экране").setView(box)
            .setPositiveButton("Найти") { _, _ -> applySearch(input.text.toString()) }
            .setNeutralButton("Голосом") { _, _ -> voiceSearch() }.setNegativeButton("Отмена", null).show()
        input.setOnEditorActionListener { _, action, _ ->
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) false
            else { dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); true }
        }
        input.requestFocus()
    }
    private fun applySearch(query: String) {
        if (page == Page.CINEMA) {
            filterMovies(query = query.trim().take(120))
            return
        }
        search = query.trim().take(120); categoryFilter = null; gridPage = 0
        page = Page.APPS; savedScroll = 0; render(false)
    }
    private fun voiceSearch() {
        try { startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU").putExtra(RecognizerIntent.EXTRA_PROMPT, "Что найти в Momiji?"), 41)
        } catch (_: Exception) { toast("Голосовой поиск недоступен. Можно ввести запрос с клавиатуры"); showSearch() }
    }

    private fun requestTvCards() {
        if (media.hasTvPermission()) { refresh(); toast("Обновляем доступные карточки сервисов"); return }
        AlertDialog.Builder(this).setTitle("Карточки сервисов")
            .setMessage("Разреши чтение доступных телепрограмм, чтобы показать продолжение просмотра и ряды из установленных приложений.")
            .setPositiveButton("Разрешить") { _, _ -> requestPermissions(arrayOf("android.permission.READ_TV_LISTINGS"), 21) }
            .setNegativeButton("Позже", null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 21) refresh()
    }

    private fun applyWallpaper() {
        winter = scenes.apply(backdrop, store.wallpaperChoice, store.wallpaperUri)
    }

    private fun chooseScene() {
        val choices = HomeWallpaper.entries.filter { it != HomeWallpaper.CUSTOM || store.wallpaperUri != null }
        AlertDialog.Builder(this).setTitle("Фон главного экрана")
            .setSingleChoiceItems(choices.map { it.title }.toTypedArray(), choices.indexOf(store.wallpaperChoice)) { dialog, which ->
                wallpaperVersion++
                wallpaperJob?.cancel(true)
                store.wallpaperChoice = choices[which]
                scenes.useWallpaper()
                applyWallpaper()
                dialog.dismiss()
                render(true)
            }.setNegativeButton("Закрыть", null).show()
    }

    private fun chooseWallpaper() {
        val labels = mutableListOf("Выбрать файл", "Из папки Momiji")
        if (store.wallpaperUri != null) labels.add("Убрать сохранённую фотографию")
        AlertDialog.Builder(this).setTitle("Свои обои").setItems(labels.toTypedArray()) { _, which ->
            when (which) {
                0 -> chooseWallpaperDocument()
                1 -> chooseMediaFolderWallpaper()
                2 -> AlertDialog.Builder(this).setTitle("Убрать фотографию из Momiji?")
                    .setMessage("Momiji удалит свою копию. Чтобы сохранить фотографию и выбрать другой фон, открой «Фон» в настройках.")
                    .setPositiveButton("Убрать") { _, _ -> resetWallpaper() }
                    .setNegativeButton("Отмена", null).show()
            }
        }.setNegativeButton("Закрыть", null).show()
    }

    private fun chooseWallpaperDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try { startActivityForResult(intent, 31) } catch (_: Exception) { chooseMediaFolderWallpaper() }
    }

    private fun chooseMediaFolderWallpaper() {
        val folder = externalMediaDirs.firstOrNull() ?: run { toast("Папка изображений недоступна"); return }
        folder.mkdirs()
        val choices = folder.listFiles()?.filter {
            it.isFile && it.length() in 1..20L * 1024 * 1024 &&
                it.extension.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png", "webp")
        }?.sortedBy { it.name.lowercase(Locale.getDefault()) }.orEmpty().take(100)
        if (choices.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Папка Momiji")
                .setMessage("Добавь JPG, PNG или WebP в папку:\n\n${folder.absolutePath}\n\nПосле этого выбери здесь своё изображение. Размер файла — до 20 МБ.")
                .setPositiveButton("Понятно", null).show()
        } else AlertDialog.Builder(this).setTitle("Изображения в папке Momiji")
            .setItems(choices.map { it.name }.toTypedArray()) { _, which -> importWallpaper { choices[which].inputStream() } }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun importWallpaper(open: () -> InputStream?) {
        wallpaperJob?.cancel(true)
        val generation = ++wallpaperVersion
        toast("Сохраняем обои…")
        wallpaperJob = io.submit {
            val directory = File(filesDir, "wallpapers").apply { mkdirs() }
            val file = File(directory, "wallpaper-${java.util.UUID.randomUUID()}.img")
            try {
                val source = open() ?: throw IllegalArgumentException("Не удалось открыть изображение")
                source.use { input -> file.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var count = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val size = input.read(buffer)
                        if (size < 0) break
                        count += size
                        require(count <= 20L * 1024 * 1024) { "Изображение больше 20 МБ" }
                        output.write(buffer, 0, size)
                    }
                } }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                require(bounds.outWidth in 1..32768 && bounds.outHeight in 1..32768) { "Не удалось прочитать изображение" }
                main.post {
                    if (isDestroyed || generation != wallpaperVersion) { file.delete(); return@post }
                    val old = store.wallpaperUri
                    store.wallpaperUri = Uri.fromFile(file).toString()
                    scenes.useWallpaper()
                    applyWallpaper()
                    render(true)
                    old?.let { previous -> runCatching {
                        val uri = Uri.parse(previous)
                        if (uri.scheme == "file") {
                            val oldFile = File(uri.path.orEmpty()).canonicalFile
                            if (oldFile.parentFile == directory.canonicalFile && oldFile != file) oldFile.delete()
                        }
                    } }
                    toast("Обои применены")
                }
            } catch (error: Exception) {
                file.delete()
                if (error !is InterruptedException) main.post { if (!isDestroyed && generation == wallpaperVersion) toast(error.message ?: "Не удалось сохранить обои") }
            }
        }
    }

    private fun resetWallpaper() {
        wallpaperVersion++; wallpaperJob?.cancel(true)
        val previous = store.wallpaperUri
        val oldChoice = store.wallpaperChoice
        store.wallpaperUri = null
        if (oldChoice == HomeWallpaper.AUTUMN) store.wallpaperChoice = oldChoice
        applyWallpaper()
        render(true)
        previous?.let { runCatching {
            val uri = Uri.parse(it)
            if (uri.scheme == "file") {
                val file = File(uri.path.orEmpty()).canonicalFile
                if (file.parentFile == File(filesDir,"wallpapers").canonicalFile) file.delete()
            }
        } }
    }

    private fun chooseAppIcon(profileId: String, key: String) {
        AlertDialog.Builder(this).setTitle("Картинка карточки")
            .setItems(arrayOf("Выбрать файл", "Из папки Momiji")) { _, which ->
                if (which == 1) chooseFolderIcon(profileId,key)
                else {
                    pendingIcon=profileId to key
                    try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),34) }
                    catch (_: Exception) { pendingIcon=null; chooseFolderIcon(profileId,key) }
                }
            }.setNegativeButton("Отмена",null).show()
    }
    private fun chooseFolderIcon(profileId: String,key: String) {
        val folder=externalMediaDirs.firstOrNull() ?: return
        folder.mkdirs()
        val choices=folder.listFiles()?.filter { it.isFile && it.length() in 1..4L*1024*1024 && it.extension.lowercase(Locale.ROOT) in setOf("png","jpg","jpeg","webp") }
            ?.sortedBy { it.name }?.take(100).orEmpty()
        if (choices.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Картинки Momiji").setMessage("Добавь JPG, PNG или WebP до 4 МБ в:\n\n${folder.absolutePath}")
                .setPositiveButton("Понятно",null).show(); return
        }
        AlertDialog.Builder(this).setTitle("Картинки карточки").setItems(choices.map { it.name }.toTypedArray()) { _, index ->
            importAppIcon(profileId,key) { choices[index].inputStream() }
        }.setNegativeButton("Отмена",null).show()
    }
    private fun importAppIcon(profileId: String,key: String,open: () -> InputStream?) {
        val requestKey="$profileId|$key"; val generation=(iconVersions[requestKey] ?: 0)+1
        iconVersions[requestKey]=generation
        io.submit {
            val directory=File(filesDir,"icons").apply { mkdirs() }
            val file=File(directory,"icon-${java.util.UUID.randomUUID()}.img")
            try {
                (open() ?: error("Файл недоступен")).use { input -> file.outputStream().use { output ->
                    val buffer=ByteArray(8192); var total=0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val size=input.read(buffer); if (size<0) break
                        total+=size; require(total <= 4L*1024*1024) { "Картинка больше 4 МБ" }; output.write(buffer,0,size)
                    }
                } }
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }; BitmapFactory.decodeFile(file.absolutePath,bounds)
                require(bounds.outWidth in 1..20000 && bounds.outHeight in 1..20000) { "Не удалось прочитать картинку" }
                main.post {
                    if (isDestroyed || iconVersions[requestKey] != generation || store.profiles().none { it.id == profileId }) { file.delete(); return@post }
                    val old=store.icons(profileId)[key]
                    store.setIcon(profileId,key,Uri.fromFile(file).toString()); deletePrivateIcon(old)
                    if (active) render(true); toast("Картинка сохранена")
                }
            } catch (error: Exception) {
                file.delete()
                if (error !is InterruptedException) main.post { if (!isDestroyed) toast(error.message ?: "Не удалось сохранить картинку") }
            }
        }
    }
    private fun deletePrivateIcon(uri: String?) {
        if (uri != null) io.submit { ownedAssets.removeUnusedIcon(uri) }
    }

    private fun showBackup() {
        AlertDialog.Builder(this).setTitle("Перенос настроек")
            .setMessage("Файл хранит оформление текущего профиля, категории и ярлыки. История запусков, аккаунты и изображения в него не входят. Импорт создаёт отдельный профиль.")
            .setPositiveButton("Экспорт") { _, _ ->
                prepareExport()
            }.setNeutralButton("Импорт") { _, _ ->
                try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),33)
                } catch (_: Exception) { importFromFolder() }
            }.setNegativeButton("Закрыть", null).show()
    }
    private fun exportFile(token: String): File? = runCatching {
        if (!token.matches(Regex("profile-[a-f0-9-]{36}\\.json"))) return null
        val directory=File(cacheDir,"exports").canonicalFile
        File(directory,token).canonicalFile.takeIf { it.parentFile==directory }
    }.getOrNull()

    private fun pruneOldExports() {
        val directory=File(cacheDir,"exports").canonicalFile
        directory.listFiles()?.forEach { file ->
            if (Thread.currentThread().isInterrupted) return
            val owned=exportFile(file.name)
            if (owned!=null && owned==file.canonicalFile && owned.isFile && System.currentTimeMillis()-owned.lastModified()>86_400_000) owned.delete()
        }
    }

    private fun prepareExport() {
        val profileId=store.activeProfile().id
        io.submit {
            var snapshot: File?=null
            try {
                val bytes=store.exportProfile(profileId).toByteArray(Charsets.UTF_8)
                require(bytes.size<=262_144) { "Настройки больше 256 КБ" }
                val token="profile-${java.util.UUID.randomUUID()}.json"
                snapshot=exportFile(token) ?: error("Папка экспорта недоступна")
                snapshot.parentFile?.mkdirs(); snapshot.writeBytes(bytes)
                val prepared=snapshot
                main.post {
                    if (isDestroyed || !active) { prepared.delete(); return@post }
                    pendingExportToken?.let { exportFile(it)?.delete() }
                    pendingExportToken=token
                    try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json").putExtra(Intent.EXTRA_TITLE,"Momiji-profile.json"),32)
                    } catch (_: Exception) { exportToFolder() }
                }
            } catch (error: Exception) {
                snapshot?.delete()
                main.post { if (!isDestroyed) toast(error.message ?: "Не удалось подготовить настройки") }
            }
        }
    }

    private fun exportToFolder() {
        val token=pendingExportToken ?: return; pendingExportToken=null
        val snapshot=exportFile(token) ?: return
        val folder = externalMediaDirs.firstOrNull() ?: run { snapshot.delete(); toast("Папка Momiji недоступна"); return }
        io.submit { runCatching {
            require(snapshot.isFile && snapshot.length() in 1..262_144)
            folder.mkdirs(); val file = File(folder,"Momiji-profile-${System.currentTimeMillis()}.json"); snapshot.copyTo(file)
            main.post { if (!isDestroyed) AlertDialog.Builder(this).setTitle("Настройки сохранены").setMessage(file.absolutePath).setPositiveButton("Готово",null).show() }
        }.onFailure { main.post { if (!isDestroyed) toast("Не удалось сохранить файл") } }; snapshot.delete() }
    }
    private fun importFromFolder() {
        val folder = externalMediaDirs.firstOrNull() ?: return
        val choices = folder.listFiles()?.filter { it.isFile && it.extension.equals("json",true) && it.length() in 1..262_144 }
            ?.sortedBy { it.name }?.take(100).orEmpty()
        if (choices.isEmpty()) { toast("Добавь файл настроек JSON в ${folder.absolutePath}"); return }
        AlertDialog.Builder(this).setTitle("Импорт профиля").setItems(choices.map { it.name }.toTypedArray()) { _, which ->
            readProfileFile { choices[which].inputStream() }
        }.setNegativeButton("Отмена",null).show()
    }
    private fun readProfileFile(open: () -> InputStream?) {
        io.submit {
            try {
                val payload = (open() ?: throw IllegalArgumentException("Файл недоступен")).use { stream ->
                    val bytes = java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
                    while (true) { val count=stream.read(buffer); if (count<0) break
                        require(bytes.size()+count <= 262_144) { "Файл больше 256 КБ" }; bytes.write(buffer,0,count) }
                    bytes.toString("UTF-8")
                }
                val root = org.json.JSONObject(payload)
                require(root.optString("format") == "momiji-home-profile" && root.optInt("version") == 1) { "Это не файл настроек Momiji" }
                val name = root.getJSONObject("profile").optString("name","Профиль").take(40)
                main.post { if (!isDestroyed) AlertDialog.Builder(this).setTitle("Добавить профиль «$name»?")
                    .setMessage("Текущие профили сохранятся.").setPositiveButton("Импортировать") { _, _ ->
                        try {
                            val imported = store.importProfile(payload)
                            val prefs=getSharedPreferences("home_ui",MODE_PRIVATE)
                            val seeded=prefs.getStringSet("seeded_profiles",emptySet())!!.toMutableSet()
                            seeded.add(imported.id)
                            prefs.edit().putStringSet("seeded_profiles",seeded).apply()
                            savedScroll=0
                            refresh()
                            toast("Профиль добавлен")
                        } catch (error: Exception) { toast(error.message ?: "Не удалось импортировать профиль") }
                    }.setNegativeButton("Отмена",null).show() }
            } catch (error: Exception) { main.post { if (!isDestroyed) toast(error.message ?: "Не удалось прочитать настройки") } }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 31 && resultCode == RESULT_OK) data?.data?.let { uri ->
            if (uri.scheme != "content") { toast("Выбери изображение через файловый менеджер"); return@let }
            importWallpaper { contentResolver.openInputStream(uri) }
        }
        if (requestCode == 32) {
            val snapshot=pendingExportToken?.let { exportFile(it) }; pendingExportToken=null
            val uri=data?.data?.takeIf { it.scheme=="content" }
            if (resultCode==RESULT_OK && uri!=null && snapshot!=null) {
                io.submit { runCatching {
                    require(snapshot.isFile && snapshot.length() in 1..262_144) { "Снимок настроек недоступен; повтори экспорт" }
                    snapshot.inputStream().use { source -> (contentResolver.openOutputStream(uri,"wt") ?: error("Файл недоступен")).use { source.copyTo(it) } }
                }
                    .onSuccess { main.post { if (!isDestroyed) toast("Настройки сохранены") } }
                    .onFailure { main.post { if (!isDestroyed) toast(it.message ?: "Не удалось сохранить настройки") } }; snapshot.delete() }
            } else { snapshot?.delete(); if (resultCode==RESULT_OK) toast("Снимок настроек недоступен; повтори экспорт") }
        }
        if (requestCode == 33 && resultCode == RESULT_OK) data?.data?.takeIf { it.scheme == "content" }?.let { uri -> readProfileFile { contentResolver.openInputStream(uri) } }
        if (requestCode == 34) {
            val target=pendingIcon; pendingIcon=null
            if (resultCode == RESULT_OK && target != null) data?.data?.takeIf { it.scheme == "content" }?.let { uri ->
                importAppIcon(target.first,target.second) { contentResolver.openInputStream(uri) }
            }
        }
        if (requestCode == 41 && resultCode == RESULT_OK) data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { applySearch(it) }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) &&
            (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE || event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_SCROLL)) {
            setPointerMode(true)
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) setPointerMode(true)
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE)) {
            val target=if (pointerMode) hoveredTile else null
            setPointerMode(false)
            if (target?.isAttachedToWindow==true && target.isShown) target.requestFocusFromTouch()
        }
        if (event.keyCode==KeyEvent.KEYCODE_BUTTON_A && currentFocus is HomeTileView) {
            if (event.action==KeyEvent.ACTION_UP && !event.isCanceled) currentFocus?.performClick()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) { showSettings(); return true }
        if (event.keyCode == KeyEvent.KEYCODE_SEARCH && event.action == KeyEvent.ACTION_UP) { showSearch(); return true }
        if (event.isCtrlPressed && event.keyCode == KeyEvent.KEYCODE_F && event.action == KeyEvent.ACTION_UP) { showSearch(); return true }
        return super.dispatchKeyEvent(event)
    }

    private fun setPointerMode(value: Boolean) {
        if (pointerMode == value) return
        pointerMode = value
        tiles.forEach { it.setPointerMode(value) }
        if (!value) hoveredTile=null
        window.decorView.pointerIcon = PointerIcon.getSystemIcon(this, if (value) PointerIcon.TYPE_DEFAULT else PointerIcon.TYPE_NULL)
    }

    override fun onBackPressed() {
        when {
            page == Page.CINEMA && library.recent.isNotEmpty() && movieQuery.isNotEmpty() -> filterMovies(query = "")
            page == Page.CINEMA && library.recent.isNotEmpty() && movieSection != Section.ALL -> filterMovies(Section.ALL)
            page != Page.HOME -> changePage(Page.HOME)
            scroll.scrollY > dp(20) -> scroll.smoothScrollTo(0, 0)
            else -> super.onBackPressed()
        }
    }

    private fun launchIntent(intent: Intent) {
        try { startActivity(intent) } catch (_: Exception) { toast("Этот экран недоступен на телевизоре") }
    }

    private fun networkLabel(): String = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "Без сети"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "Сеть через VPN"
            else -> "В сети"
        }
    }.getOrDefault("В сети")

    private fun modeLabel(mode: PerformanceMode): String = when (mode) {
        PerformanceMode.LITE -> "Экономный"
        PerformanceMode.BALANCED -> "Сбалансированный"
        PerformanceMode.CINEMA -> "Кинотеатр"
    }
    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value; textSize = size; setTextColor(color); includeFontPadding = false
        if (winter) setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), 0xdd071327.toInt())
    }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()
    private fun rowParams(width: Int, height: Int) = LinearLayout.LayoutParams(dp(width), dp(height)).apply { rightMargin = dp(12) }
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_SHORT).show()
}
