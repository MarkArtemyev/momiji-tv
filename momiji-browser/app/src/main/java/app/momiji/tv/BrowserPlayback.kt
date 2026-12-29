package app.momiji.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import org.json.JSONObject

/** The stream picker and the handoff must refer to the same document, including SPA changes. */
class BrowserPlayback(private val activity: Activity, private val web: WebView) {
    private var dialog: AlertDialog? = null
    private var continuePage: String? = null
    private var content: String? = null
    private var pendingHint = false
    private var playingPage: String? = null
    private var playingContent: String? = null
    private var following: CinemaRoute? = null

    fun takeNext(): CinemaRoute? {
        val route = following?.takeIf { playingPage == web.url }
        following = null
        return route
    }

    fun external(intent: Intent, page: String) {
        following = null
        playingPage = null
        playingContent = null
        continuePage = page.takeIf { intent.getBooleanExtra("momiji_continue", false) }
        content = intent.getStringExtra("momiji_content")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) }
        pendingHint = continuePage != null
    }

    fun clear() {
        following = null
        dismiss()
        continuePage = null
        content = null
        pendingHint = false
        playingPage = null
        playingContent = null
    }

    fun dismiss() { dialog?.dismiss(); dialog = null }

    fun canOffer(page: String?, stream: MediaCatalog.Stream) =
        dialog?.isShowing != true && (continuePage != page || content == null || content == stream.contentId)

    fun hint(page: String): Boolean {
        if (continuePage != page || !pendingHint) return false
        pendingHint = false
        return true
    }

    /** Called after MainActivity has checked the active profile. Reload the source page,
     *  not the expired link, and keep the same episode selected across signature changes. */
    fun refreshRequest(): Intent? {
        val page = playingPage?.takeIf { it == web.url } ?: return null
        val id = playingContent ?: return null
        playingPage = null
        playingContent = null
        return Intent(Intent.ACTION_VIEW, Uri.parse(page))
            .putExtra("momiji_continue", true).putExtra("momiji_content", id)
    }

    @Suppress("DEPRECATION")
    fun choose(
        streams: List<MediaCatalog.Stream>, title: String, preferred: MediaCatalog.Stream?,
        automatic: Boolean, route: CinemaRoute?, autoNext: Boolean,
        valid: () -> Boolean, beforePlay: (MediaCatalog.Stream) -> Unit
    ) {
        val page = web.url ?: return
        if (automatic && (preferred == null || !canOffer(page, preferred))) return
        val fromHome = page == continuePage
        val wanted = content.takeIf { fromHome }
        val ordered = if (wanted == null) streams else streams.sortedByDescending { it.contentId == wanted }
        val missing = wanted != null && ordered.none { it.contentId == wanted }
        fun play(stream: MediaCatalog.Stream, selected: Boolean) {
            if (!valid() || page != web.url) return
            val script = "window.__momijiPage ? window.__momijiPage.state(true) : null"
            web.evaluateJavascript(script) { raw ->
                if (!valid() || page != web.url) return@evaluateJavascript
                val report = runCatching { JSONObject(raw) }.getOrNull()
                val current = MovieReport.video(report)
                val cinema = report?.optJSONObject("cinema")
                if (route != null && !route.matches(page, stream.contentId, cinema?.optString("series").orEmpty(),
                        cinema?.optInt("season") ?: 0, cinema?.optInt("episode") ?: 0)) return@evaluateJavascript
                if (current?.protectedContent == true || (!selected && (current?.matches(stream.url) != true ||
                        automatic && (!current.playing || (route == null && !current.userSelected))))) {
                    if (!automatic) android.widget.Toast.makeText(activity, R.string.movie_changed,
                        android.widget.Toast.LENGTH_SHORT).show()
                    return@evaluateJavascript
                }
                val rows = report?.optJSONArray("positions")
                val active = report?.optJSONObject("playback")
                val positions = (0 until minOf(rows?.length() ?: 0, 12)).mapNotNull { rows?.optJSONObject(it) }
                val point = PlaybackHandoff.point(stream.url, active, positions) { it.optString("source") }
                val same = current?.source == stream.url
                val info = cinema.takeIf { same }
                val details = PageCinema.details(info).apply {
                    putBoolean("exclude", cinema?.optBoolean("exclude") == true ||
                        (current != null && !current.eligible && !same))
                }
                following = PageCinema.next(page,info)
                val target = Intent(activity, PlayerActivity::class.java)
                    .putExtra("url", stream.url)
                    .putExtra("referer", stream.referer ?: page.takeUnless { automatic })
                    .putExtra("media_mime", stream.mimeType)
                    .putExtra("page", page).putExtra("title", PageCinema.title(info,title))
                    .putExtra("cinema_details", details)
                    .putExtra("has_next_episode", following != null)
                    .putExtra("auto_next", autoNext)
                    .putExtra("from_home", fromHome && (wanted == null || wanted == stream.contentId))
                    .putExtra("web_source", point?.optString("source"))
                    .putExtra("web_choice_count", streams.size)
                    .putExtra("web_position", ((point?.optDouble("position", -1.0) ?: -1.0) * 1000).toLong())
                    .putExtra("web_duration", ((point?.optDouble("duration", -1.0) ?: -1.0) * 1000).toLong())
                    .putExtra("ua", web.settings.userAgentString)
                beforePlay(stream)
                playingPage = page
                playingContent = stream.contentId
                continuePage = null
                activity.startActivityForResult(target, REQUEST)
            }
        }
        if (preferred != null && (wanted == null || wanted == preferred.contentId)) {
            return play(preferred, selected = false)
        }
        // For a blob, an ambiguous player or a changed episode even a single network
        // candidate needs confirmation. It might be the next episode preloading.
        val labels = ordered.map {
            if (wanted != null && it.contentId == wanted) "Продолжить · " + it.label else it.label
        }
        dialog = AlertDialog.Builder(activity)
            .setTitle(if (missing) R.string.other_stream else R.string.choose_stream)
            .setItems(labels.toTypedArray()) { _, which -> play(ordered[which], true) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    companion object { const val REQUEST = 8 }
}
