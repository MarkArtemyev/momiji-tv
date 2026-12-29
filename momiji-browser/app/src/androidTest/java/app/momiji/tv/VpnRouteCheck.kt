package app.momiji.tv

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.File
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Runs only in the separate test APK on the disposable CI Android TV emulator. */
class VpnRouteCheck : Instrumentation() {
    private lateinit var args: Bundle
    private var stage = "start"

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        args = checkNotNull(arguments)
        start()
    }

    private fun until(seconds: Int, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L
        while (!test()) {
            check(SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(250)
        }
    }

    private fun request(url: URL, expected: String): Boolean {
        val connection = NetworkRoute.open(url)
        return try {
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.responseCode == 200 && connection.inputStream.bufferedReader().use { it.readText().trim() } == expected
        } finally {
            connection.disconnect()
        }
    }

    private fun shot(name: String) {
        waitForIdleSync()
        SystemClock.sleep(750)
        val image = checkNotNull(uiAutomation.takeScreenshot())
        try {
            File(targetContext.filesDir, name).outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    /** Exercise the same Chromium proxy override as MainActivity while the VPN is up. */
    private fun checkWebView(screen: Activity, direct: URL) {
        val done = CountDownLatch(1)
        val loaded = AtomicBoolean(false)
        lateinit var web: WebView
        runOnMainSync {
            web = WebView(screen)
            screen.addContentView(web, ViewGroup.LayoutParams(1, 1))
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (url == direct.toString()) {
                        loaded.set(view.title == "MOMIJI_WEB_DIRECT")
                        done.countDown()
                    }
                }
            }
            WebNetworkBinding(web).apply { ready ->
                if (ready) web.loadUrl(direct.toString()) else done.countDown()
            }
        }
        try {
            check(done.await(20, TimeUnit.SECONDS) && loaded.get())
        } finally {
            runOnMainSync { (web.parent as? ViewGroup)?.removeView(web); web.destroy() }
        }
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(BuildConfig.DEBUG && Build.HARDWARE in setOf("ranchu", "goldfish"))
            val ctx = targetContext
            val input = File(ctx.filesDir, "wire-test.conf")
            check(ctx.packageName == "app.momiji.tv" && input.isFile && !WireProfile.exists(ctx))
            val tunnel = URL(checkNotNull(args.getString("url")))
            check(tunnel.protocol == "http" && tunnel.host == "10.89.1.1" && tunnel.port == 8080)
            val port = checkNotNull(args.getString("directPort")).toInt()
            check(port in 1024..65535)
            val direct = URL("http://10.0.2.2:$port/direct")
            val prefs = ProtectionPreferences(ctx)
            val original = prefs.config()
            check(original.mode == "OFF" && !prefs.youtubeApp)
            var activity: Activity? = null
            try {
                stage = "import"
                input.inputStream().use { WireProfile.save(ctx, it) }
                check(input.delete())
                val rejected = runCatching {
                    WireProfile.save(ctx, "[Interface]\nPrivateKey = invalid-test-field".byteInputStream())
                }.exceptionOrNull()
                check(rejected is WireProfile.InvalidProfile && rejected.message?.contains("invalid-test-field") == false)
                check(WireProfile.load(ctx, false).`interface`.includedApplications == setOf(ctx.packageName))
                stage = "routes"
                prefs.setConfig(original.copy(mode = "TCP", scope = "YOUTUBE"))
                val screen = startActivitySync(Intent(ctx, RouteSettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                activity = screen
                until(10) { screen.hasWindowFocus() }
                shot("routes.png")
                stage = "remote"
                repeat(2) { sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN) }
                sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                waitForIdleSync()
                stage = "consent"
                check(VpnService.prepare(ctx) == null)
                prefs.setConfig(original.copy(scope = "ALL"))
                stage = "connect"
                sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                until(25) { WireSession.state in setOf(WireSession.State.UP, WireSession.State.FAILED) }
                check(WireSession.state == WireSession.State.UP)
                check(prefs.config().mode == "WIREGUARD")
                stage = "handshake"
                until(30) { WireSession.handshake > 0 }
                stage = "tunnel"
                until(25) { runCatching { request(tunnel, "MOMIJI_WIRE_OK") }.getOrDefault(false) }
                stage = "direct"
                prefs.setConfig(prefs.config().copy(scope = "EXCEPT_RU"))
                check(request(direct, "MOMIJI_DIRECT_OK"))
                stage = "webview"
                checkWebView(screen, URL(direct, "/web"))
                check(WireSession.state == WireSession.State.UP)
                stage = "status"
                SystemClock.sleep(1800)
                shot("vpn.png")
                sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                shot("split.png")
                stage = "disconnect"
                runOnMainSync { WireSession.stop() }
                until(15) { WireSession.state == WireSession.State.OFF }
                prefs.setConfig(prefs.config().copy(scope = "ALL"))
                check(!runCatching { request(direct, "MOMIJI_DIRECT_OK") }.getOrDefault(false))
                stage = "cleanup"
            } finally {
                input.delete()
                runOnMainSync { WireSession.stop(); activity?.finish() }
                prefs.setConfig(original)
                WireProfile.clear(ctx)
            }
            check(!WireProfile.exists(ctx))
            result.putString("result", "MOMIJI_WIRE_PASSED")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("result", "MOMIJI_WIRE_FAILED stage=$stage state=${WireSession.state} error=${e.javaClass.simpleName}")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
