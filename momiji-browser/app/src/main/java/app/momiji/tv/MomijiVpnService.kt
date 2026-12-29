package app.momiji.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Process
import app.momiji.net.NetworkPath
import app.momiji.net.VpnTransport
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A VPN is an explicit session. Never start a service as a side effect of visiting a site. */
object WireSession : VpnTransport {
    enum class State { OFF, STARTING, UP, STOPPING, FAILED }
    @Volatile var state = State.OFF
        internal set
    @Volatile var handshake = 0L
        internal set
    @Volatile var error = ""
        internal set
    @Volatile internal var service: MomijiVpnService? = null
    @Volatile private var connectivity: ConnectivityManager? = null
    val busy get() = state == State.STARTING || state == State.STOPPING
    val active get() = busy || state == State.UP

    fun install(context: Context) {
        if (connectivity == null) connectivity = context.getSystemService(ConnectivityManager::class.java)
    }

    fun start(context: Context) {
        if (active) return
        require(WireProfile.exists(context))
        check(VpnService.prepare(context) == null)
        state = State.STARTING
        handshake = 0
        error = ""
        try {
            val intent = Intent(context, MomijiVpnService::class.java).setAction(MomijiVpnService.START)
            checkNotNull(context.startForegroundService(intent))
        } catch (e: RuntimeException) {
            fail("Android не разрешил запуск VPN. Проверь разрешения и повтори подключение.")
            throw e
        }
    }

    internal fun fail(message: String) {
        error = message
        state = State.FAILED
    }

    fun stop() {
        if (active) {
            state = State.STOPPING
            service?.shutdown()
        } else state = State.OFF
    }

    @Suppress("DEPRECATION")
    private fun select(cm: ConnectivityManager, tunnel: Boolean): Network {
        val networks = (listOfNotNull(cm.activeNetwork) + cm.allNetworks).distinct()
        return networks.firstOrNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@firstOrNull false
            if (tunnel) {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (Build.VERSION.SDK_INT < 30 || caps.ownerUid == Process.myUid())
            } else {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        } ?: throw IOException("Requested network unavailable")
    }

    override fun path(host: String, tunnel: Boolean): NetworkPath {
        val cm = connectivity ?: throw IOException("No Android network")
        val owner = service
        if (tunnel && (owner == null || state != State.UP)) throw IOException("VPN not running")
        val network = select(cm, tunnel)
        val addresses = network.getAllByName(host.removeSurrounding("[", "]")).toList()
        return NetworkPath(addresses) { socket ->
            if (tunnel && (owner !== service || state != State.UP)) throw IOException("VPN stopped")
            // Bind only this socket. The rest of the process and the provider's own UDP
            // transport must never inherit an exception made for a Russian site.
            if (!tunnel && owner != null && !owner.protect(socket)) throw IOException("Direct route unavailable")
            network.bindSocket(socket)
        }
    }
}

/** The WireGuard Android library owns establishment, key exchange, TUN and shutdown. */
class MomijiVpnService : GoBackend.VpnService() {
    private val worker = Executors.newSingleThreadScheduledExecutor { task -> Thread(task,"Momiji-VPN") }
    @Volatile private var stopping = false
    private var backend: GoBackend? = null
    private val tunnel = object : Tunnel {
        override fun getName() = "Momiji"
        override fun onStateChange(newState: Tunnel.State) {
            if (WireSession.service !== this@MomijiVpnService) return
            if (newState == Tunnel.State.UP && !stopping) WireSession.state = WireSession.State.UP
            if (newState == Tunnel.State.DOWN && !stopping && WireSession.state == WireSession.State.UP)
                WireSession.fail("Android отключил VPN. Подключись снова или выбери прямое соединение.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        WireSession.install(applicationContext)
        WireSession.service = this
    }

    private fun settingsIntent() = PendingIntent.getActivity(this, 10,
        Intent(this, RouteSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    override fun getBuilder(): android.net.VpnService.Builder = super.getBuilder().setConfigureIntent(settingsIntent())

    private fun updateNotification(manager: NotificationManager, message: String) {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) manager.notify(ID, notification(message))
    }

    private fun notification(text: String): Notification {
        val open = settingsIntent()
        val stop = PendingIntent.getService(this, 11, Intent(this, MomijiVpnService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle("Momiji · WireGuard").setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, "Отключить", stop).build()).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            val prefs = ProtectionPreferences(this)
            if (prefs.config().mode == "WIREGUARD") prefs.setConfig(prefs.config().copy(mode = "OFF"))
            shutdown()
            return Service.START_NOT_STICKY
        }
        if (intent?.action != START || WireSession.state != WireSession.State.STARTING || stopping) {
            if (WireSession.state != WireSession.State.UP) stopSelf()
            return Service.START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "VPN Momiji", NotificationManager.IMPORTANCE_LOW))
            startForeground(ID, notification("Подключаемся к серверу"))
        } catch (_: RuntimeException) {
            WireSession.fail("Android не разрешил работу VPN в фоне.")
            stopSelf()
            return Service.START_NOT_STICKY
        }
        worker.execute {
            try {
                val prefs = ProtectionPreferences(this)
                val config = WireProfile.load(this, prefs.youtubeApp)
                if (stopping || prefs.config().mode != "WIREGUARD") { shutdown(); return@execute }
                val engine = GoBackend(applicationContext)
                backend = engine
                check(engine.setState(tunnel,Tunnel.State.UP,config) == Tunnel.State.UP)
                if (stopping) return@execute
                updateNotification(manager, "Интерфейс включён · ждём ответ сервера")
                worker.scheduleWithFixedDelay({
                    if (stopping || WireSession.service !== this) return@scheduleWithFixedDelay
                    runCatching {
                        val stats = engine.getStatistics(tunnel)
                        val latest = stats.peers().maxOfOrNull { stats.peer(it)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
                        if (latest != WireSession.handshake) {
                            WireSession.handshake = latest
                            if (latest > 0) updateNotification(manager, "Сервер ответил · настройки маршрутов в Momiji")
                        }
                    }
                }, 1, 5, TimeUnit.SECONDS)
            } catch (_: Exception) {
                failed()
            } catch (_: LinkageError) {
                failed()
            }
        }
        return Service.START_NOT_STICKY
    }

    private fun failed() {
        if (!stopping && WireSession.service === this)
            WireSession.fail("Не удалось включить WireGuard. Проверь профиль, сеть и разрешение VPN.")
        shutdown()
    }

    @Synchronized internal fun shutdown() {
        if (stopping) return
        stopping = true
        if (WireSession.state != WireSession.State.FAILED) WireSession.state = WireSession.State.STOPPING
        worker.execute {
            runCatching { backend?.setState(tunnel, Tunnel.State.DOWN, null) }
            stopSelf()
        }
    }

    override fun onRevoke() {
        WireSession.fail("Разрешение VPN отозвано. Выбери прямое соединение или подключись снова.")
        shutdown()
    }

    override fun onDestroy() {
        stopping = true
        worker.shutdownNow()
        if (WireSession.service === this) {
            WireSession.service = null
            WireSession.handshake = 0L
            if (WireSession.state != WireSession.State.FAILED) WireSession.state = WireSession.State.OFF
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val START = "app.momiji.tv.WIRE_START"
        private const val STOP = "app.momiji.tv.WIRE_STOP"
        private const val CHANNEL = "momiji-vpn"
        private const val ID = 701
    }
}
