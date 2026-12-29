import app.momiji.update.UpdatePolicy
import app.momiji.update.UpdatePolicy.App
import app.momiji.update.UpdatePolicy.Build
import app.momiji.update.UpdatePolicy.Rejection

fun updateChecks(test: (String, () -> Unit) -> Unit) {
    val tag = "v0.4.1-preview.1"
    val root = "https://github.com/MarkArtemyev/momiji-tv/releases/download/$tag"
    val digest = "sha256:" + "a".repeat(64)
    fun asset(name: String, url: String = "$root/$name", bytes: Long = 16_106_422, hash: String = digest) =
        UpdatePolicy.release(tag, true, name, url, bytes, hash)
    val browser = checkNotNull(asset("momiji-browser-0.3.1.apk"))
    val home = checkNotNull(asset("momiji-home-0.4.1.apk"))
    val installed = Build(App.HOME.id, "0.4.0", 7, setOf("local"), 26)
    val next = installed.copy(version = "0.4.1", code = 8)

    test("updates_use_package_versions_instead_of_the_shared_preview_tag") {
        val releases = listOf(browser, home, checkNotNull(asset("momiji-browser-0.3.0.apk")))
        check(UpdatePolicy.latest(releases, App.BROWSER)?.version == "0.3.1")
        check(UpdatePolicy.latest(releases, App.HOME)?.version == "0.4.1")
        check(UpdatePolicy.latest(listOf(home), App.BROWSER) == null)
        check(browser.preview && home.preview && browser.sha256 == digest.substringAfter(':'))
        check(UpdatePolicy.newer("0.10.0", "0.9.9") == true)
        check(UpdatePolicy.newer("0.4.1", "0.4.1") == false)
        check(UpdatePolicy.newer("0.4.1", "1.0.0") == false)
        check(UpdatePolicy.newer("preview", "0.4.1") == null)
        val stable = browser.copy(preview = false)
        check(UpdatePolicy.latest(releases + stable, App.BROWSER) == stable)
    }
    test("updates_unversioned_asset_requires_reading_the_actual_apk") {
        val unversioned = checkNotNull(asset("momiji-home.apk"))
        check(UpdatePolicy.latest(listOf(unversioned, home), App.HOME) == unversioned)
        check(UpdatePolicy.newer(unversioned.version, installed.version) == null)
        check(UpdatePolicy.reject(unversioned, installed, next, 26) == null)
        check(UpdatePolicy.reject(unversioned, installed, installed, 26) == Rejection.OLDER)
    }
    test("updates_only_accept_hashed_bounded_assets_of_the_official_release") {
        val name = "momiji-browser-0.3.1.apk"
        for (url in listOf("$root/$name?alt", "$root/../$name", "https://example.org/$name",
            browser.url.replace("https:", "http:"), browser.url.replace("MarkArtemyev", "Other"),
            browser.url.replace(tag, "v0.4.1"), home.url)) check(asset(name, url) == null)
        for (invalid in listOf("momiji-other.apk", "momiji-home-2.apk", "momiji-home-../app.apk",
            "momiji-browser.apk.txt", "momiji-browser-debug.apk", "SHA256SUMS.txt")) check(asset(invalid) == null)
        for (invalid in listOf("", "sha256:abc", digest.replace("sha256", "md5"), digest + "0"))
            check(asset(name, hash = invalid) == null)
        check(asset(name, bytes = 0) == null && asset(name, bytes = 128L * 1024 * 1024 + 1) == null)
    }
    test("updates_restrict_asset_redirects_to_github_https_hosts") {
        val host = "release-assets.githubusercontent.com"
        check(UpdatePolicy.allowedRedirect("https://$host/release?sig=abc"))
        check(UpdatePolicy.allowedRedirect("https://objects.githubusercontent.com/asset"))
        for (url in listOf("http://$host/x", "https://$host.other.example/x", "https://$host@evil.example/x",
            "https://user@$host/x", "https://$host:8080/x", "file:///tmp/x", "//evil.example/x", "not a url"))
            check(!UpdatePolicy.allowedRedirect(url))
    }
    test("updates_require_exact_current_signers_including_development_builds") {
        fun verify(candidate: Build, old: Build = installed) = UpdatePolicy.reject(home, old, candidate, 35)
        check(verify(next) == null)
        check(verify(next.copy(signers = setOf("release"))) == Rejection.SIGNATURE)
        check(verify(next.copy(signers = setOf("local", "other"))) == Rejection.SIGNATURE)
        check(verify(next.copy(signers = emptySet()), installed.copy(signers = emptySet())) == Rejection.SIGNATURE)
        check(verify(next.copy(id = App.BROWSER.id)) == Rejection.PACKAGE)
        check(verify(next, installed.copy(id = App.BROWSER.id)) == Rejection.PACKAGE)
        check(verify(next.copy(version = "0.4.2")) == Rejection.VERSION)
        check(verify(next.copy(code = 7)) == Rejection.OLDER)
        check(verify(next.copy(code = 6)) == Rejection.OLDER)
        check(verify(next.copy(minSdk = 36)) == Rejection.ANDROID)
    }
}
