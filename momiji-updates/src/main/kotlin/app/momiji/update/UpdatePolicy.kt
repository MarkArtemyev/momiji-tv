package app.momiji.update

import java.net.URI
import java.security.MessageDigest

/** Only artifacts of the two known apps can become installation candidates. */
object UpdatePolicy {
    const val RELEASES = "https://api.github.com/repos/MarkArtemyev/momiji-tv/releases?per_page=20"
    private const val DOWNLOADS = "https://github.com/MarkArtemyev/momiji-tv/releases/download"
    private val tagPattern = Regex("""v\d{1,8}\.\d{1,8}\.\d{1,8}(?:-[a-zA-Z0-9.-]{1,40})?""")
    private val versionPattern = Regex("""\d{1,8}\.\d{1,8}\.\d{1,8}""")
    private val digestPattern = Regex("sha256:[a-fA-F0-9]{64}")

    enum class App(val id: String, val title: String, val stem: String) {
        HOME("app.momiji.home", "Momiji Home", "momiji-home"),
        BROWSER("app.momiji.tv", "Momiji Browser", "momiji-browser")
    }

    data class Release(val app: App, val version: String?, val preview: Boolean, val url: String,
        val size: Long, val sha256: String)
    data class Build(val id: String, val version: String, val code: Long, val signers: Set<String>, val minSdk: Int)

    fun release(tag: String, preview: Boolean, name: String, url: String, size: Long, digest: String): Release? {
        if (!tagPattern.matches(tag) || url != "$DOWNLOADS/$tag/$name" ||
            size !in 1..128L * 1024 * 1024 || !digestPattern.matches(digest)) return null
        for (app in App.entries) {
            // A tag describes the pair. It is never a version number for either app.
            val version = when {
                name == "${app.stem}.apk" -> null
                name.startsWith("${app.stem}-") && name.endsWith(".apk") ->
                    name.removePrefix("${app.stem}-").removeSuffix(".apk").takeIf(versionPattern::matches) ?: return null
                else -> continue
            }
            return Release(app, version, preview, url, size, digest.substringAfter(':').lowercase())
        }
        return null
    }

    // The signed CDN URL is supplied by GitHub, not by the release notes.
    fun allowedRedirect(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.port == -1 && uri.rawUserInfo == null && uri.fragment == null &&
            uri.host in setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")
    }.getOrDefault(false)

    fun newer(version: String?, installed: String): Boolean? {
        if (version == null || !versionPattern.matches(version) || !versionPattern.matches(installed)) return null
        val next = version.split('.').map(String::toInt)
        val current = installed.split('.').map(String::toInt)
        val difference = next.indices.firstOrNull { next[it] != current[it] } ?: return false
        return next[difference] > current[difference]
    }

    // GitHub returns recent releases first. A legacy unversioned APK needs an explicit
    // download to read its version. For versioned assets choose the highest per app.
    fun latest(releases: List<Release>, app: App): Release? {
        val choices = releases.filter { it.app == app }
        var best = choices.firstOrNull() ?: return null
        if (best.version == null) return best
        for (next in choices.drop(1)) {
            if (newer(next.version, best.version.orEmpty()) == true ||
                (next.version == best.version && best.preview && !next.preview)) best = next
        }
        return best
    }

    enum class Rejection { PACKAGE, SIGNATURE, VERSION, OLDER, ANDROID }

    fun reject(release: Release, current: Build, apk: Build, sdk: Int): Rejection? = when {
        current.id != release.app.id || apk.id != current.id -> Rejection.PACKAGE
        current.signers.isEmpty() || apk.signers != current.signers -> Rejection.SIGNATURE
        !versionPattern.matches(apk.version) || release.version != null && apk.version != release.version -> Rejection.VERSION
        apk.code <= current.code || newer(apk.version, current.version) == false -> Rejection.OLDER
        apk.minSdk > sdk -> Rejection.ANDROID
        else -> null
    }

    fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}
