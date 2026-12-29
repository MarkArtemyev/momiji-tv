package app.momiji.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Read the profile on every foreground transition, without blocking WebView or the UI thread. */
class BrowserProfileReader(context: Context) {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var version = 0

    fun read(done: (String?) -> Unit) {
        val ticket = ++version
        fun deliver(scope: String?) {
            if (ticket != version) return
            version++
            main.removeCallbacksAndMessages(null)
            done(scope)
        }
        main.postDelayed({ deliver(null) }, 3500)
        worker.execute {
            val result = runCatching { lookup() }.getOrNull()
            main.post { deliver(result) }
        }
    }

    private fun lookup(): String? {
        val pm = app.packageManager
        val home = "app.momiji.home"
        try { pm.getApplicationInfo(home, 0) }
        catch (_: PackageManager.NameNotFoundException) { return "standalone" }
        if (pm.checkSignatures(app.packageName, home) != PackageManager.SIGNATURE_MATCH) return null
        val data = app.contentResolver.call(Uri.parse("content://app.momiji.home.history"), "profile", null, null)
        if (data?.getInt("protocol") != 1) return null
        val id = data.getString("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return null
        return "home.$id"
    }

    fun cancel() { version++; main.removeCallbacksAndMessages(null) }
    fun cinema(method: String, scope: String?, data: android.os.Bundle, complete: (Boolean) -> Unit) {
        if (scope == null || !scope.startsWith("home.")) { complete(false); return }
        val ticket = version
        worker.execute {
            val ok = runCatching {
                if (scope != lookup()) return@runCatching false
                data.putString("profile",scope.removePrefix("home."))
                app.contentResolver.call(Uri.parse("content://app.momiji.home.history"), method, null, data)
                    ?.getBoolean("ok") == true
            }.getOrDefault(false)
            main.post { if (ticket == version) complete(ok) }
        }
    }
    fun close() { cancel(); worker.shutdownNow() }
}

/** A failed Home lookup always creates an in-memory session. Never borrow another profile. */
class BrowserSession(context: Context, val scope: String?) {
    private val prefs = context.getSharedPreferences("momiji", Context.MODE_PRIVATE)
    private val recentKey = if (scope == "standalone") "recent" else "recent.$scope"
    private val tabsKey = "tabs.$scope"
    private val enabledKey = "remember.$scope"
    val remember: Boolean get() = scope != null && prefs.getBoolean(enabledKey, true)
    var tabs = readTabs()
        private set
    val recent: List<BrowserPage> get() = if (remember) read(recentKey) else emptyList()

    private fun readTabs() = BrowserTabs(if (remember) read(tabsKey) else emptyList())

    fun setRemember(value: Boolean) {
        if (scope == null || remember == value) return
        prefs.edit().putBoolean(enabledKey, value).apply()
        tabs = readTabs()
    }

    fun visit(title: String, url: String, scroll: Int) {
        if (!valid(url)) return
        val page = BrowserPage(title.take(180), url, scroll.coerceAtLeast(0))
        tabs.open(page)
        if (!remember) return
        val host = Store.hostOf(url)
        val updated = (listOf(page) + recent.filterNot { Store.hostOf(it.url) == host }).take(12)
        prefs.edit().putString(recentKey, json(updated).toString())
            .putString(tabsKey, json(tabs.entries).toString()).apply()
    }

    fun saveScroll(url: String?, scroll: Int) {
        val page = tabs.active ?: return
        if (page.url != url || page.scroll == scroll) return
        tabs.open(page.copy(scroll = scroll.coerceAtLeast(0)))
        saveTabs()
    }

    fun forget(url: String) {
        if (!remember) return
        prefs.edit().putString(recentKey, json(recent.filterNot { it.url == url }).toString()).apply()
        closeTab(url)
    }

    fun clear() {
        if (scope == null) return
        prefs.edit().remove(recentKey).remove(tabsKey).apply()
        tabs = BrowserTabs()
    }

    fun closeTab(url: String) {
        tabs.forget(url)
        saveTabs()
    }

    fun resume(page: BrowserPage) {
        tabs.select(page)
        saveTabs()
    }

    private fun saveTabs() {
        if (remember) prefs.edit().putString(tabsKey, json(tabs.entries).toString()).apply()
    }

    fun homeData() = JSONObject()
        .put("recent", json(recent))
        .put("historyAvailable", scope != null)
        .put("rememberRecent", remember)
        .put("resume", if (remember) tabs.last?.let { item(it) } ?: JSONObject.NULL else JSONObject.NULL)

    private fun valid(url: String): Boolean {
        if (url.length !in 1..8192 || url.any(Char::isISOControl)) return false
        val uri = Uri.parse(url)
        return uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && uri.host != "appassets.androidplatform.net"
    }

    private fun read(key: String): List<BrowserPage> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until minOf(12, arr.length())).mapNotNull { index ->
            val obj = arr.optJSONObject(index) ?: return@mapNotNull null
            val url = obj.optString("url")
            if (!valid(url)) return@mapNotNull null
            BrowserPage(obj.optString("title").take(180), url, obj.optInt("y").coerceAtLeast(0))
        }
    }

    private fun item(page: BrowserPage) = JSONObject().put("url", page.url).put("title", page.title).put("y", page.scroll)
    private fun json(pages: List<BrowserPage>) = JSONArray().also { array -> pages.forEach { array.put(item(it)) } }
}

class TabMenu(private val activity: Activity, private val session: BrowserSession,
              private val navigate: (BrowserPage?) -> Unit) {
    private var dialog: AlertDialog? = null
    fun dismiss() { dialog?.dismiss(); dialog = null }

    fun show() {
        val pages = session.tabs.entries
        val names = pages.map {
            val prefix = if (it == session.tabs.active) "✓ " else ""
            prefix + it.title.ifBlank { Store.hostOf(it.url) }.take(75) + "  ·  " + Store.hostOf(it.url)
        }
        val title = if (session.remember) "Вкладки" else "Вкладки до выхода"
        dialog = AlertDialog.Builder(activity).setTitle(title)
            .setItems((listOf("＋ Новая вкладка") + names).toTypedArray()) { _, which ->
                if (which == 0) {
                    if (pages.size < BrowserTabs.LIMIT) navigate(null)
                    else full()
                } else options(pages[which - 1])
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun full() {
        dialog = AlertDialog.Builder(activity).setMessage("Открыто 8 вкладок. Сначала закрой одну из них.")
            .setPositiveButton("К вкладкам") { _, _ -> show() }.show()
    }

    private fun options(page: BrowserPage) {
        dialog = AlertDialog.Builder(activity).setTitle(page.title.take(70))
            .setItems(arrayOf("Открыть", "Закрыть вкладку")) { _, choice ->
                if (choice == 0) navigate(page)
                else {
                    val current = page == session.tabs.active
                    session.closeTab(page.url)
                    if (current) navigate(session.tabs.last) else show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }
}
