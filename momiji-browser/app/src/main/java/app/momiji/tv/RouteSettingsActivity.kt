package app.momiji.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.webkit.WebViewFeature
import app.momiji.net.NetworkConfig
import app.momiji.net.SiteRouting
import java.net.URL
import java.util.concurrent.Executors

class RouteSettingsActivity : Activity() {
    private val prefs by lazy { ProtectionPreferences(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var body: LinearLayout
    private lateinit var buttons: LinearLayout
    private lateinit var summary: LinearLayout
    private val scopeIds = listOf("YOUTUBE","EXCEPT_RU","ALL")
    private val scopes = arrayOf("Только YouTube","Россия напрямую","Все сайты")
    private var profilePage = false
    private var busy = false
    private var snapshot = ""
    private var focus = 0
    private lateinit var scroll: ScrollView
    private fun dp(size: Int) = (size * resources.displayMetrics.density + .5f).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private val cream get() = getColor(R.color.cream)
    private val hint get() = getColor(R.color.hint)
    private val amber = 0xffffcb82.toInt()
    private val mint = 0xff93e3c6.toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        profilePage = state?.getBoolean("profile") ?: false
        scroll = ScrollView(this).apply { setBackgroundResource(R.drawable.setup_bg); isFillViewport = true }
        body = column().apply { setPadding(dp(42),dp(24),dp(42),dp(24)) }
        scroll.addView(body)
        setContentView(scroll)
        render()
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(),1f)
    }

    private fun action(text: String, enabled: Boolean = true, run: () -> Unit) {
        val index = buttons.childCount
        val b = label(text,16,cream,true).apply {
            setBackgroundResource(R.drawable.chip_bg)
            setTextColor(getColorStateList(R.color.chip_fg))
            setPadding(dp(17),dp(10),dp(15),dp(10))
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            isEnabled = enabled && !busy
            isFocusable = isEnabled
            isClickable = true
            setOnClickListener { focus = index; run() }
        }
        buttons.addView(b,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(7) })
    }

    private fun notes(text: String, color: Int = hint) {
        summary.addView(label(text,14,color),LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(10) })
    }

    private fun stateKey() = prefs.config().let { "${WireSession.state}|${WireSession.handshake}|${it.mode}|${it.scope}" }
    private val refresh = object : Runnable {
        override fun run() {
            if (snapshot != stateKey()) {
                focus = buttons.indexOfChild(currentFocus).coerceAtLeast(0)
                render()
            }
            body.postDelayed(this,1500L)
        }
    }
    override fun onResume() {
        super.onResume()
        refresh.run()
    }
    override fun onPause() { body.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) { out.putBoolean("profile",profilePage); super.onSaveInstanceState(out) }

    private fun render() {
        snapshot = stateKey()
        val cfg = prefs.config()
        val scope = scopes[scopeIds.indexOf(cfg.scope)]
        val vpn = cfg.mode == "WIREGUARD"
        val pending = WireSession.busy
        body.removeAllViews()
        val title = label(if (profilePage) "VPN WireGuard" else "YouTube и VPN",28,cream,true).apply {
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_leaf,0,0,0)
            compoundDrawablePadding = dp(12)
            gravity = Gravity.CENTER_VERTICAL
        }
        body.addView(title)
        body.addView(label(if (profilePage) "Личный профиль на этом телевизоре" else "Маршруты для сайтов и видеоплеера Momiji",15,hint),
            LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(4); bottomMargin = dp(18) })
        val row = LinearLayout(this)
        body.addView(row,LinearLayout.LayoutParams(-1,-2))
        buttons = column()
        summary = column().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xe61a3657.toInt(),0xea0b1a30.toInt())).apply {
                cornerRadius = dp(17).toFloat()
                setStroke(dp(1),0x504c7ba4)
            }
            setPadding(dp(19),dp(15),dp(19),dp(17))
        }
        row.addView(buttons,LinearLayout.LayoutParams(0,-2,1.05f).apply { marginEnd=dp(24) })
        row.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        if (profilePage) {
            val saved = WireProfile.exists(this)
            val canChange = !WireSession.active
            if (saved) {
                if (WireSession.active) action("Отключить VPN", !pending) { change(cfg.copy(mode="OFF")) }
                else action("Подключить VPN") { connect() }
            }
            action(if (saved) "Заменить профиль .conf" else "Выбрать файл .conf",canChange) { pickFile() }
            action("Маршрут  ·  $scope", !pending) { pickScope() }
            action("Приложение YouTube  ·  " + if (prefs.youtubeApp) "через VPN" else "как в системе", canChange) {
                if (!prefs.youtubeApp && !youtubeInstalled()) message("На телевизоре нет поддерживаемого приложения YouTube.")
                else { prefs.youtubeApp = !prefs.youtubeApp; render() }
            }
            if (saved) action("Удалить профиль",canChange) {
                AlertDialog.Builder(this).setTitle("Удалить профиль WireGuard?")
                    .setMessage("Для повторного подключения потребуется исходный файл.")
                    .setNegativeButton("Отмена",null).setPositiveButton("Удалить") { _,_ ->
                        work("Не удалось удалить профиль") {
                            WireProfile.clear(this)
                            if (prefs.config().mode == "WIREGUARD") prefs.setConfig(prefs.config().copy(mode="OFF"))
                            "Профиль удалён"
                        }
                    }.show()
            }
            summary.addView(label(if (saved) vpnStatus() else "Нужен сервер WireGuard",19,if (WireSession.handshake>0) mint else amber,true))
            if (saved) {
                if (vpn && WireSession.state == WireSession.State.UP) {
                    notes(when (cfg.scope) {
                        "YOUTUBE" -> "В туннеле только YouTube, его видеопотоки и обложки. Остальные сайты открываются напрямую."
                        "EXCEPT_RU" -> "Российские домены, известные сервисы и локальная сеть открываются напрямую. Остальные сайты идут через VPN."
                        else -> "Все сайты идут через VPN, кроме списка «Всегда напрямую»."
                    })
                    action("Проверить YouTube") { checkYoutube() }
                }
                notes(if (canChange) "Профиль зашифрован на телевизоре." else
                    "Профиль зашифрован на телевизоре. Для замены файла или смены приложений отключи VPN.")
            } else {
                notes("Импортируй .conf своего сервера или провайдера. Нужен один сервер с DNS и маршрутом 0.0.0.0/0.")
                notes("Профиль AmneziaWG с дополнительными параметрами не подходит.")
            }
            if (canChange) notes("При подключении Android запросит разрешение и может заменить другой VPN.")
            notes(when {
                prefs.youtubeApp -> "Приложение YouTube выбрано целиком. Исключения сайтов действуют только внутри Momiji."
                canChange -> "Чтобы направить весь трафик отдельного приложения YouTube через VPN, включи его перед подключением."
                else -> "VPN действует внутри Momiji. Отдельное приложение YouTube использует обычное подключение."
            })
            action("Назад") { showProfile(false) }
        } else {
            val quick = cfg.mode=="TCP" && cfg.scope=="YOUTUBE"
            action(if (quick) "Отключить режим YouTube" else "YouTube  ·  без профиля", !pending) {
                if (quick) change(cfg.copy(mode="OFF"))
                else confirm("Включить режим YouTube?", "Для YouTube и его видеосерверов Momiji включит TCP-разбиение. Остальные сайты будут открываться напрямую. IP не изменится. Результат зависит от провайдера." +
                        if (vpn) "\n\nПодключение WireGuard будет отключено." else "") {
                    change(cfg.copy(mode="TCP",scope="YOUTUBE"))
                }
            }
            action("Маршрут  ·  $scope", !pending) { pickScope() }
            action("VPN WireGuard  ·  " + when {
                WireSession.active -> "управление"
                WireProfile.exists(this) -> "подключить"
                else -> "импорт"
            }) { showProfile(true) }
            action("Тип подключения  ·  ${modeName(cfg)}", !pending) { pickMode(cfg) }
            action("Всегда напрямую  ·  ${cfg.directHosts.size}") { editDirect(cfg) }
            action("Проверить адрес") { checkAddress() }
            action("Проверить YouTube") { checkYoutube() }
            if (cfg.mode!="OFF" && !quick) action("Выключить обход",!pending) { change(cfg.copy(mode="OFF")) }
            summary.addView(label(if (vpn) vpnStatus() else modeName(cfg),19,if (vpn && WireSession.handshake==0L) amber else cream,true))
            val examples = listOf("YouTube" to "www.youtube.com","Видео YouTube" to "r1.googlevideo.com",
                "Яндекс" to "yandex.ru","ВКонтакте" to "vk.com", "Википедия" to "ru.wikipedia.org")
            for ((name,host) in examples) {
                val line = LinearLayout(this)
                val target = cfg.routed(host)
                line.addView(label(name,14,hint),LinearLayout.LayoutParams(0,-2,1f))
                line.addView(label(routeName(cfg,host),14,if (target) amber else mint,true))
                summary.addView(line,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
            }
            notes(when {
                cfg.mode=="OFF" -> "Выбери способ подключения. Без профиля можно попробовать TCP-разбиение для YouTube."
                cfg.scope=="YOUTUBE" -> "Только сайты YouTube, обложки и видеопотоки. Остальной трафик Momiji идёт напрямую."
                cfg.scope=="EXCEPT_RU" -> "Напрямую идут .ru, .рф, .su, другие российские зоны, известные сервисы и локальная сеть. Остальные домены можно добавить вручную."
                else -> "Выбранный способ применяется ко всем сайтам, кроме списка «Всегда напрямую»."
            })
            if (cfg.mode=="TCP") notes("TCP-разбиение не меняет IP и зависит от провайдера.")
            if (cfg.mode=="SOCKS5") notes("Прокси должен быть запущен. Адрес меняется в разделе «Сеть и защита Momiji».")
        }
        val target = buttons.getChildAt(focus.coerceIn(0,buttons.childCount-1))
        if (!target.requestFocus()) (0 until buttons.childCount).firstOrNull { buttons.getChildAt(it).requestFocus() }
    }

    private fun modeName(cfg: NetworkConfig) = when (cfg.mode) {
        "WIREGUARD" -> "WireGuard"
        "SOCKS5" -> "SOCKS5"
        "TCP" -> "TCP-разбиение"
        else -> "Напрямую"
    }
    private fun routeName(cfg: NetworkConfig, host: String) = when {
        !cfg.routed(host) -> "Напрямую"
        cfg.mode=="WIREGUARD" && WireSession.state != WireSession.State.UP -> "VPN отключён"
        cfg.mode=="TCP" -> "TCP"
        else -> modeName(cfg)
    }
    private fun vpnStatus() = when (WireSession.state) {
        WireSession.State.STARTING -> "Включаем VPN…"
        WireSession.State.UP -> if (WireSession.handshake>0) "Ответ сервера в " +
            android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(WireSession.handshake))
            else "VPN включён · ждём ответ"
        WireSession.State.STOPPING -> "Отключаем VPN…"
        WireSession.State.FAILED -> WireSession.error
        WireSession.State.OFF -> if (prefs.config().mode=="WIREGUARD") "VPN отключён · подключись снова" else "Профиль сохранён"
    }
    private fun showProfile(show: Boolean) {
        profilePage=show
        focus=if(show) 0 else 2
        scroll.scrollTo(0,0)
        render()
    }
    @Deprecated("TV remote navigation")
    override fun onBackPressed() { if(profilePage) showProfile(false) else finish() }
    private fun confirm(title: String, text: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton("Включить") { _,_-> yes() }
            .setNegativeButton("Отмена",null).show()
    }
    private fun message(text: String) {
        if (!isDestroyed && !isFinishing)
            AlertDialog.Builder(this).setMessage(text).setPositiveButton("Готово",null).show()
    }
    private fun supported(): Boolean {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return true
        message("Для раздельного подключения обнови Android System WebView на телевизоре.")
        return false
    }
    private fun change(cfg: NetworkConfig) {
        if(cfg.mode!="OFF" && !supported()) return
        if(cfg.mode!="WIREGUARD") WireSession.stop()
        prefs.setConfig(cfg)
        render()
    }
    private fun pickScope() {
        val cfg=prefs.config()
        AlertDialog.Builder(this).setTitle("Какие сайты направлять через обход")
            .setSingleChoiceItems(scopes,scopeIds.indexOf(cfg.scope)) { dialog,i ->
                dialog.dismiss()
                change(cfg.copy(scope=scopeIds[i]))
            }.setNegativeButton("Отмена",null).show()
    }
    private fun pickMode(cfg: NetworkConfig) {
        val modes = listOf("OFF","TCP","SOCKS5","WIREGUARD")
        val names = arrayOf("Напрямую","TCP-разбиение","SOCKS5 · ${cfg.socksHost}:${cfg.socksPort}","VPN WireGuard")
        AlertDialog.Builder(this).setTitle("Тип подключения").setSingleChoiceItems(names,modes.indexOf(cfg.mode)) { d,i ->
            d.dismiss()
            if (modes[i]=="WIREGUARD") showProfile(true) else change(cfg.copy(mode=modes[i]))
        }.setNegativeButton("Отмена",null).show()
    }
    private fun input(title: String, initial: String, lots: Boolean, save: (String) -> Unit) {
        val field=EditText(this,null,0,R.style.WinterField).apply {
            setText(initial)
            hint=if(lots) "Один домен в строке, например example.com" else "Адрес сайта или домен"
            minLines=if(lots) 3 else 1
            maxLines=if(lots) 7 else 1
            filters=arrayOf(InputFilter.LengthFilter(if(lots) 32768 else 2048))
            setSelectAllOnFocus(!lots)
        }
        val box=FrameLayout(this).apply { setPadding(dp(24),dp(12),dp(24),0); addView(field) }
        val dlg=AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton(if(lots) "Сохранить" else "Проверить",null).setNegativeButton("Отмена",null).create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try { save(field.text.toString()); dlg.dismiss() }
                catch (_: Exception) { field.error=if(lots) "До 256 доменов без https://, путей и звёздочек" else "Укажи адрес сайта" }
            }
        }
        dlg.show()
    }
    private fun editDirect(cfg:NetworkConfig) {
        input("Всегда напрямую · включая поддомены",cfg.directHosts.sorted().joinToString("\n"),true) { raw ->
            val list = raw.lineSequence().map(String::trim).filter(String::isNotEmpty).map(SiteRouting::normalize).toSet()
            require("" !in list && list.size<=256)
            change(prefs.config().copy(directHosts=list))
        }
    }
    private fun checkAddress() {
        input("Проверка маршрута без подключения","youtube.com",false) { raw ->
            val value=raw.trim()
            val uri=Uri.parse(if ("://" in value) value else "https://$value")
            require(uri.scheme in setOf("http","https") && uri.userInfo==null)
            val host=SiteRouting.normalize(uri.host.orEmpty())
            require(host.isNotEmpty())
            val cfg=prefs.config()
            message("$host\n\nМаршрут · ${routeName(cfg,host)}\n\nПроверены правила Momiji. Запрос на сайт не отправлялся.")
        }
    }
    private fun checkYoutube() {
        work("Не удалось проверить соединение.") {
            val cfg=prefs.config()
            val urls=listOf("https://www.youtube.com/generate_204","https://i.ytimg.com/generate_204")
            val result=urls.map { value ->
                val url=URL(value)
                val route=routeName(cfg,url.host)
                val response=runCatching {
                    val c=NetworkRoute.open(url)
                    c.instanceFollowRedirects=false
                    c.requestMethod="HEAD"
                    c.connectTimeout=7000
                    c.readTimeout=7000
                    try {
                        when (val code = c.responseCode) {
                            204 -> "доступен"
                            -1 -> "нет ответа"
                            else -> "неожиданный ответ HTTP $code"
                        }
                    } finally { c.disconnect() }
                }.getOrDefault("нет ответа")
                "${url.host} · $route · $response"
            }
            result.joinToString("\n")+"\n\nПроверены сайт и сервер обложек. Чтобы проверить воспроизведение, открой ролик."
        }
    }

    @Suppress("DEPRECATION")
    private fun youtubeInstalled()=listOf("com.google.android.youtube.tv","com.google.android.youtube")
        .any { runCatching { packageManager.getApplicationInfo(it,0) }.isSuccess }

    @Suppress("DEPRECATION")
    private fun pickFile() {
        fun picker(action: String)=Intent(action).apply { type="*/*"; addCategory(Intent.CATEGORY_OPENABLE) }
        try { startActivityForResult(picker(Intent.ACTION_OPEN_DOCUMENT),FILE) }
        catch (_: RuntimeException) {
            try { startActivityForResult(picker(Intent.ACTION_GET_CONTENT),FILE) }
            catch (_: RuntimeException) { message("На телевизоре нет приложения для выбора файла. Установи файловый менеджер с поддержкой Android и повтори импорт.") }
        }
    }
    @Suppress("DEPRECATION")
    private fun connect() {
        if (!supported() || WireSession.active) return
        try {
            val request=VpnService.prepare(this)
            if(request!=null) startActivityForResult(request,CONSENT) else startVpn()
        } catch (_: RuntimeException) { message("Не удалось запросить VPN. Проверь системные настройки телевизора.") }
    }
    private fun startVpn() {
        val old=prefs.config()
        try {
            prefs.setConfig(old.copy(mode="WIREGUARD"))
            WireSession.start(this)
        } catch (_: RuntimeException) {
            prefs.setConfig(old)
            message("Android не разрешил подключение. Проверь профиль и настройку VPN.")
        }
        render()
    }
    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode!=RESULT_OK) return
        if(requestCode==CONSENT) { startVpn(); return }
        if(requestCode!=FILE || WireSession.active) return
        val uri=data?.data?.takeIf { it.scheme=="content" } ?: return message("Выбери файл через системный проводник.")
        work("Не удалось прочитать профиль WireGuard.") {
            val stream = checkNotNull(contentResolver.openInputStream(uri))
            stream.use { WireProfile.save(this,it) }
            "Профиль WireGuard сохранён. Выбери «Подключить VPN»."
        }
    }

    private fun work(error: String, task: () -> String) {
        if (busy) return
        busy=true
        val pending = ProgressBar(this)
        summary.addView(pending,LinearLayout.LayoutParams(dp(28),dp(28)))
        buttons.isEnabled=false
        for (i in 0 until buttons.childCount) buttons.getChildAt(i).isEnabled=false
        worker.execute {
            val result=try { task() } catch (e: WireProfile.InvalidProfile) { e.message ?: error }
                catch (_: Exception) { error }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    busy=false
                    render()
                    message(result)
                }
            }
        }
    }
    companion object { private const val FILE=70; private const val CONSENT=71 }
}
