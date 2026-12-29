package app.momiji.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.webkit.WebView
import org.json.JSONObject

/** The stream picker and the handoff must refer to the same document, including SPA changes. */
class BrowserPlayback(private val activity: Activity, private val web: WebView) {
    private var dialog: AlertDialog? = null
    private var continuePage: String? = null
    private var content: String? = null
    private var pendingHint = false
    private var playingPage: String? = null

    fun external(intent: Intent, page: String) {
        continuePage = page.takeIf { intent.getBooleanExtra("momiji_continue", false) }
        content = intent.getStringExtra("momiji_content")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        pendingHint = continuePage != null
    }

    fun clear() {
        dismiss()
        continuePage = null
        content = null
        pendingHint = false
        playingPage = null
    }

    fun dismiss() { dialog?.dismiss(); dialog = null }

    fun hint(page: String): Boolean {
        if (continuePage != page || !pendingHint) return false
        pendingHint = false
        return true
    }

    fun refreshPage(): String? = playingPage?.takeIf { it == web.url }

    @Suppress("DEPRECATION")
    fun choose(streams: List<MediaCatalog.Stream>, title: String, valid: () -> Boolean, beforePlay: () -> Unit) {
        val page = web.url ?: return
        val fromHome = page == continuePage
        val wanted = content.takeIf { fromHome }
        val ordered = if (wanted == null) streams else streams.sortedByDescending { it.contentId == wanted }
        val missing = wanted != null && ordered.none { it.contentId == wanted }
        fun play(stream: MediaCatalog.Stream) {
            if (!valid() || page != web.url) return
            val script = "window.__momijiPage ? window.__momijiPage.state(true) : null"
            web.evaluateJavascript(script) { raw ->
                if (!valid() || page != web.url) return@evaluateJavascript
                val report = runCatching { JSONObject(raw) }.getOrNull()
                val positions = report?.optJSONArray("positions")
                val active = report?.optJSONObject("playback")
                val point = active?.takeIf { it.optString("source") == stream.url }
                    ?: (0 until minOf(positions?.length() ?: 0, 12)).firstNotNullOfOrNull { index ->
                        positions?.optJSONObject(index)?.takeIf { it.optString("source") == stream.url }
                    }
                    ?: active?.takeIf { !it.optString("source").isNullOrEmpty() || positions?.length() == 0 }
                val target = Intent(activity, PlayerActivity::class.java)
                    .putExtra("url", stream.url).putExtra("referer", stream.referer ?: page)
                    .putExtra("page", page).putExtra("title", title)
                    .putExtra("from_home", fromHome && (wanted == null || wanted == stream.contentId))
                    .putExtra("web_source", point?.optString("source"))
                    .putExtra("web_choice_count", streams.size)
                    .putExtra("web_position", ((point?.optDouble("position", -1.0) ?: -1.0) * 1000).toLong())
                    .putExtra("web_duration", ((point?.optDouble("duration", -1.0) ?: -1.0) * 1000).toLong())
                    .putExtra("ua", web.settings.userAgentString)
                beforePlay()
                playingPage = page
                continuePage = null
                activity.startActivityForResult(target, REQUEST)
            }
        }
        if (ordered.size == 1 && !missing) return play(ordered.first())
        val labels = ordered.map {
            if (wanted != null && it.contentId == wanted) "Продолжить · " + it.label else it.label
        }
        dialog = AlertDialog.Builder(activity)
            .setTitle(if (missing) R.string.other_stream else R.string.choose_stream)
            .setItems(labels.toTypedArray()) { _, which -> play(ordered[which]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    companion object { const val REQUEST = 8 }
}
