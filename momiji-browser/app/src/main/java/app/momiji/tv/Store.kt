package app.momiji.tv

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class Tile(val title: String, val url: String)

class Store(context: Context) {

    private val prefs = context.getSharedPreferences("momiji", Context.MODE_PRIVATE)

    var tiles: List<Tile>
        get() = read("tiles") ?: DEFAULT_TILES
        set(value) = write("tiles", value)

    // The home screen edits the defaults. Web pages override only settings changed on that host.
    var site: String? = null
        private set
    fun selectSite(url: String): Boolean {
        val uri = Uri.parse(url)
        val next = uri.host?.lowercase()?.takeIf {
            uri.scheme in setOf("http", "https") && it.isNotBlank() && it != "appassets.androidplatform.net"
        }
        if (site == next) return false
        site = next
        return true
    }

    private fun option(name: String): Boolean {
        val default = prefs.getBoolean(name, false)
        return site?.let { prefs.getBoolean("site.$it.$name", default) } ?: default
    }

    private fun setOption(name: String, value: Boolean) {
        prefs.edit().putBoolean(site?.let { "site.$it.$name" } ?: name, value).apply()
    }

    fun resetSite() {
        val host = site ?: return
        val edit = prefs.edit()
        for (name in listOf("desktop", "focus_mode", "lite_mode", "auto_movie", "auto_next")) edit.remove("site.$host.$name")
        edit.apply()
    }

    var engine: String
        get() = prefs.getString("engine", "google") ?: "google"
        set(value) = prefs.edit().putString("engine", value).apply()

    var adBlock: Boolean
        get() = prefs.getBoolean("adblock", true)
        set(value) = prefs.edit().putBoolean("adblock", value).apply()

    var desktop: Boolean
        get() = option("desktop")
        set(value) = setOption("desktop", value)

    var focusMode: Boolean
        get() = option("focus_mode")
        set(value) = setOption("focus_mode", value)

    var liteMode: Boolean
        get() = option("lite_mode")
        set(value) = setOption("lite_mode", value)

    // Opt in one site at a time. Never enable automatic handoff for an unknown site.
    var autoMovie: Boolean
        get() = site != null && option("auto_movie")
        set(value) { if (site != null) setOption("auto_movie", value) }

    var autoNext: Boolean
        get() = site != null && option("auto_next")
        set(value) { if (site != null) setOption("auto_next", value) }

    var effects: Boolean
        get() = prefs.getBoolean("effects", true)
        set(value) = prefs.edit().putBoolean("effects", value).apply()

    var controlsHintShown: Boolean
        get() = prefs.getBoolean("controls_hint_shown", prefs.getInt("launches", 0) > 0)
        set(value) = prefs.edit().putBoolean("controls_hint_shown", value).apply()

    fun hasTile(url: String) = tiles.any { it.url == url }

    fun addTile(tile: Tile) {
        tiles = tiles.filterNot { it.url == tile.url } + tile
    }

    fun removeTile(url: String) {
        tiles = tiles.filterNot { it.url == url }
    }

    private fun read(key: String): List<Tile>? {
        val raw = prefs.getString(key, null) ?: return null
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        return (0 until arr.length()).mapNotNull {
            val o = arr.optJSONObject(it) ?: return@mapNotNull null
            val url = o.optString("url")
            if (Uri.parse(url).scheme in setOf("https", "http")) Tile(o.optString("title"), url) else null
        }
    }

    private fun write(key: String, list: List<Tile>) {
        prefs.edit().putString(key, json(list).toString()).apply()
    }

    companion object {
        val DEFAULT_TILES = listOf(
            Tile("YouTube", "https://www.youtube.com/"),
            Tile("VK Видео", "https://vkvideo.ru/"),
            Tile("Rutube", "https://rutube.ru/"),
            Tile("Twitch", "https://www.twitch.tv/"),
            Tile("Shikimori", "https://shikimori.io/"),
            Tile("Яндекс", "https://ya.ru/"),
            Tile("Google", "https://www.google.com/"),
            Tile("Википедия", "https://ru.wikipedia.org/"),
            Tile("Reddit", "https://www.reddit.com/"),
            Tile("Pinterest", "https://www.pinterest.com/"),
            Tile("Пикабу", "https://pikabu.ru/"),
            Tile("Дзен", "https://dzen.ru/"),
        )

        fun hostOf(url: String): String = Uri.parse(url).host?.removePrefix("www.") ?: url

        fun json(list: List<Tile>): JSONArray {
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("title", it.title).put("url", it.url)) }
            return arr
        }
    }
}
