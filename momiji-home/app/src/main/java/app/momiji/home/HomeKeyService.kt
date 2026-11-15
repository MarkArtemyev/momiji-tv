package app.momiji.home

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Google TV keeps its own launcher on HOME regardless of the preferred home, so HOME is taken over here. */
class HomeKeyService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { homePreferences(this) }
    private var longPress = false
    private var lastPackage = ""
    private var interceptPress = false
    private var fallbackForPress: Intent? = null
    private var launchInFlight = false
    private val startupDeadline = Runnable {
        launchInFlight = false
        if (redirectPaused() && (lastPackage == packageName || lastPackage.isEmpty())) {
            systemHomeIntent(this)?.let { launch(this, it) }
        }
    }
    private val queue = ArrayDeque<StopJob>()
    private var job: StopJob? = null

    private class StopJob(val pkg: String, val then: (() -> Unit)?) {
        var step = 0
        var started = 0L
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun redirectPaused(): Boolean =
        prefs.getBoolean(START_PENDING, false) || prefs.getBoolean(SYSTEM_HOME, false)

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val bypass = !launchInFlight && redirectPaused()
            fallbackForPress = if (bypass) systemHomeIntent(this) else null
            interceptPress = !bypass || fallbackForPress != null
            longPress = false
        }
        if (!interceptPress) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (!longPress && event.repeatCount > 0 &&
                event.eventTime - event.downTime >= LONG_PRESS_MS) {
                longPress = true
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            }
            KeyEvent.ACTION_UP -> {
                if (!longPress && !event.isCanceled) {
                    val fallback = fallbackForPress
                    if (fallback != null) launch(this, fallback) else openHome()
                }
                interceptPress = false
                fallbackForPress = null
            }
        }
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in TRANSIENT) return
        val entering = pkg == GOOGLE_HOME && lastPackage != GOOGLE_HOME
        lastPackage = pkg
        if (entering && job == null && event.className?.toString().orEmpty().endsWith(".home.HomeActivity")) {
            openHome()
        }
    }

    private fun openHome() {
        if (redirectPaused()) return
        // Save before launching: Android can restart this service after a crash in HomeActivity.
        if (!prefs.edit().putBoolean(START_PENDING, true).commit()) return
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            .setClass(this, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        launchInFlight = launch(this, intent)
        if (launchInFlight) main.postDelayed(startupDeadline, STARTUP_TIMEOUT_MS)
        else systemHomeIntent(this)?.let { launch(this, it) }
    }

    private fun clearStartupDeadline() {
        launchInFlight = false
        main.removeCallbacks(startupDeadline)
    }

    fun restart(pkg: String) {
        stop(pkg) {
            val launch = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) runCatching { startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** Android 14 lets apps kill only their own processes, so the stop goes through the system "Остановить" button. */
    private fun stop(pkg: String, then: (() -> Unit)?) {
        queue.add(StopJob(pkg, then))
        if (job == null) next()
    }

    private fun next() {
        val j = queue.removeFirstOrNull() ?: return
        job = j
        j.started = SystemClock.uptimeMillis()
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${j.pkg}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try { startActivity(details) } catch (_: Exception) { return finish(j) }
        main.postDelayed(::step, 400)
    }

    private fun step() {
        val j = job ?: return
        if (SystemClock.uptimeMillis() - j.started > 8000) return finish(j)
        val root = rootInActiveWindow
        if (root?.packageName == SETTINGS) {
            when (j.step) {
                0 -> find(root, STOP_LABELS)?.let { button ->
                    if (!button.isEnabled) return finish(j)
                    if (button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) j.step = 1
                }
                1 -> find(root, OK_LABELS)?.let { if (it.performAction(AccessibilityNodeInfo.ACTION_CLICK)) j.step = 2 }
                2 -> if (find(root, OK_LABELS) == null) return finish(j)
            }
        }
        main.postDelayed(::step, 250)
    }

    private fun finish(j: StopJob) {
        if (rootInActiveWindow?.packageName == SETTINGS) performGlobalAction(GLOBAL_ACTION_BACK)
        main.postDelayed({
            job = null
            j.then?.invoke()
            next()
        }, 600)
    }

    private fun find(root: AccessibilityNodeInfo, labels: Set<String>): AccessibilityNodeInfo? {
        for (label in labels) for (node in root.findAccessibilityNodeInfosByText(label)) {
            if (node.text?.toString()?.trim() != label) continue
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            if (target != null) return target
        }
        return null
    }

    override fun onInterrupt() {}

    companion object {
        private const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx"
        private const val SETTINGS = "com.android.tv.settings"
        private const val LONG_PRESS_MS = 500L
        private const val STARTUP_TIMEOUT_MS = 8_000L
        private const val START_PENDING = "home_start_pending"
        private const val SYSTEM_HOME = "system_home_selected"
        private val TRANSIENT = setOf("com.android.systemui", "android")
        private val STOP_LABELS = setOf("Остановить", "Принудительно остановить", "Force stop")
        private val OK_LABELS = setOf("ОК", "OK", "Ок")

        @Volatile var instance: HomeKeyService? = null
            private set

        private fun homePreferences(context: Context) =
            context.getSharedPreferences("home_keys", Context.MODE_PRIVATE)

        internal fun homeReady(context: Context) {
            val prefs = homePreferences(context)
            if (prefs.contains(START_PENDING) || prefs.contains(SYSTEM_HOME)) {
                prefs.edit().remove(START_PENDING).remove(SYSTEM_HOME).apply()
            }
            instance?.clearStartupDeadline()
        }

        internal fun openSystemHome(context: Context): Boolean {
            val intent = systemHomeIntent(context) ?: return false
            val prefs = homePreferences(context)
            val wasPaused = prefs.getBoolean(SYSTEM_HOME, false)
            if (!prefs.edit().putBoolean(SYSTEM_HOME, true).commit()) return false
            if (launch(context, intent)) return true
            if (!wasPaused) prefs.edit().remove(SYSTEM_HOME).apply()
            return false
        }

        private fun systemHomeIntent(context: Context): Intent? {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val launchers = context.packageManager.queryIntentActivities(
                intent, PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY,
            ).mapNotNull { it.activityInfo }
                .filter { it.exported && it.packageName != context.packageName }
            val launcher = launchers.firstOrNull { it.packageName == GOOGLE_HOME }
                ?: launchers.firstOrNull() ?: return null
            return intent.setClassName(launcher.packageName, launcher.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        private fun launch(context: Context, intent: Intent): Boolean =
            runCatching { context.startActivity(intent) }.isSuccess
    }
}
