package app.momiji.tv

import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs

/** Stable metadata only. Playlist indices, signed URLs and track IDs change between episodes. */
object PlayerPreferencePolicy {
    enum class Kind { VIDEO, AUDIO, TEXT }
    data class Hint(val key: String, val bitrate: Int = 0, val fps: Int = 0)
    val subtitlesOff = Hint("off")

    fun siteKey(page: String?, profile: String?, standalone: Boolean): String? {
        val owner = when {
            standalone && profile == null -> "standalone"
            !standalone && profile != null && profile.matches(Regex("[A-Za-z0-9_-]{1,64}")) -> "profile|$profile"
            else -> return null
        }
        val uri = runCatching { URI(page ?: return null) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("https", "http") || uri.rawUserInfo != null) return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return null
        val port = if (uri.port == -1) (if (scheme == "https") 443 else 80) else uri.port
        if (port !in 1..65535 || host.isBlank()) return null
        return hash("$owner|$scheme|$host|$port")
    }

    fun video(height: Int, bitrate: Int, frameRate: Float): Hint? {
        if (height !in 1..32768) return null
        val fps = if (frameRate in 1f..1000f) (frameRate + .5f).toInt() else 0
        return Hint("v$height", bitrate.coerceAtLeast(0), fps)
    }

    fun language(kind: Kind, language: String?, label: String?, roles: Int, forced: Boolean, channels: Int = 0): Hint? {
        require(kind != Kind.VIDEO)
        val tag = language.orEmpty().replace('_','-').trim().lowercase(Locale.ROOT)
            .takeIf { it.matches(Regex("[a-z]{2,3}(-[a-z0-9]{1,8})*")) && it !in setOf("und", "zxx", "mul") }.orEmpty()
        val name = label.orEmpty().trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
            .takeUnless { it.matches(Regex("(?:track|audio|subtitle|дорожка)?[ #_-]*\\d+")) }.orEmpty()
        if (tag.isBlank() && name.isBlank()) return null
        // A same-language commentary, forced captions or another dub is a different choice.
        return Hint(hash("$kind|$tag|$roles|$forced|${channels.coerceAtLeast(0)}|$name"))
    }

    fun choose(kind: Kind, saved: Hint, available: List<Hint?>): Int? {
        val matches = available.indices.filter { available[it]?.key == saved.key }
        if (kind != Kind.VIDEO) return matches.singleOrNull()
        return matches.minWithOrNull(compareBy<Int> {
            if (saved.fps == 0) 0 else abs(available[it]!!.fps - saved.fps)
        }.thenBy {
            if (saved.bitrate == 0) 0L else abs(available[it]!!.bitrate.toLong() - saved.bitrate)
        })
    }

    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
