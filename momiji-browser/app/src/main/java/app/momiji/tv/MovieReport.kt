package app.momiji.tv

import org.json.JSONObject

/** The visible player can change without a navigation. Recompute exclusions on every poll. */
class MovieReport private constructor(
    val primary: MovieRadar.Video?,
    val streams: List<MediaCatalog.Stream>,
    val details: JSONObject? = null
) {
    val preferred = streams.firstOrNull { primary?.matches(it.url) == true }

    companion object {
        fun video(state: JSONObject?): MovieRadar.Video? {
            val v = state?.optJSONObject("primary") ?: return null
            return MovieRadar.Video(
                v.optString("source").takeIf { it.length <= 8192 }.orEmpty(),
                v.optDouble("duration", 0.0), v.optDouble("position", -1.0),
                v.optDouble("area", 0.0), v.optBoolean("playing"), v.optBoolean("eligible"),
                v.optBoolean("confident"), v.optBoolean("userSelected"), v.optBoolean("protected")
            )
        }

        fun read(state: JSONObject?, catalog: MediaCatalog): MovieReport {
            val primary = video(state)
            if (primary?.protectedContent == true) return MovieReport(primary, emptyList())
            val ignored = mutableSetOf<String>()
            state?.optJSONArray("excluded")?.let { urls ->
                for (i in 0 until minOf(urls.length(), 32)) {
                    val url = urls.optString(i)
                    if (url.length in 1..8192 && url != primary?.source) ignored.add(url)
                }
            }
            state?.optJSONArray("hints")?.let { hints ->
                for (i in 0 until minOf(hints.length(), 12)) {
                    val hint = hints.optJSONObject(i) ?: continue
                    val url = hint.optString("url")
                    if (url !in ignored && url.length in 1..8192)
                        catalog.capture(url, direct = true, mimeType = hint.optString("type"))
                }
            }
            state?.optJSONArray("sources")?.let { sources ->
                for (i in minOf(sources.length(), 12) - 1 downTo 0) {
                    val url = sources.optString(i)
                    if (url !in ignored && url.length in 1..8192) catalog.capture(url, direct = true)
                }
            }
            val source = primary?.takeIf { it.eligible }?.source?.takeIf { it.isNotBlank() }
            if (source != null) {
                catalog.capture(source, direct = true, mimeType = state?.optJSONObject("primary")?.optString("type"))
            }
            return MovieReport(primary, catalog.snapshot(source).filterNot { it.url in ignored }, state?.optJSONObject("cinema"))
        }
    }
}
