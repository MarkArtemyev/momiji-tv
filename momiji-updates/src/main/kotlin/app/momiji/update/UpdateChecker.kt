package app.momiji.update

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.provider.Settings
import android.text.format.Formatter
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import app.momiji.update.UpdatePolicy.Release
import app.momiji.update.UpdateRepository.Download
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException
import org.json.JSONException

/** A private, dialog-themed activity. Only opening it starts the metadata request. */
class UpdateChecker : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var repository: UpdateRepository
    private lateinit var panel: LinearLayout
    private lateinit var scroll: ScrollView
    private var downloaded: Download? = null
    private var waitingForPermission = false
    private var visible = false
    private var transferring = false
    private var sessionId = -1
    private var callback: PendingIntent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = UpdateRepository(applicationContext)
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(22), dp(26), dp(20))
        }
        scroll = ScrollView(this).apply { addView(panel) }
        setContentView(scroll)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        scroll.background = surface(0xff0c1c35.toInt(), 0xff415d7c.toInt(), 20)
        window.setLayout(minOf(dp(550), resources.displayMetrics.widthPixels * 9 / 10), WRAP_CONTENT)
        window.setDimAmount(.65f)
        checkUpdates()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        if (waitingForPermission) {
            waitingForPermission = false
            downloaded?.let(::ready)
        }
    }

    override fun onPause() { visible = false; super.onPause() }

    override fun onStop() {
        super.onStop()
        if (transferring) finish()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        callback?.cancel()
        downloaded?.file?.delete()
        super.onDestroy()
    }

    private fun active() = !isDestroyed && !isFinishing

    private fun work(task: () -> Unit) {
        worker.execute {
            try { task() }
            catch (e: Exception) {
                val message = when (e) {
                    is UpdateFailure -> e.reason
                    is SocketTimeoutException -> "GitHub не ответил вовремя. Попробуй ещё раз."
                    is SSLException -> "Не удалось установить защищённое соединение. Проверь дату и время на устройстве."
                    is JSONException -> "Не удалось прочитать список выпусков GitHub."
                    is SecurityException -> "Android ограничил установку приложений на этом устройстве."
                    is IOException -> "Проверь подключение к сети и свободное место на устройстве."
                    else -> "Не удалось завершить проверку. Повтори попытку позже."
                }
                runOnUiThread { if (active()) failure(message) }
            }
        }
    }

    private fun checkUpdates() {
        downloaded?.file?.delete()
        downloaded = null
        page("Обновления Momiji", "Проверяем выпуски на GitHub…")
        progress()
        close("Отменить")
        work {
            val rows = repository.check().sortedByDescending { it.app.id == packageName }
            runOnUiThread {
                if (!active()) return@runOnUiThread
                val installedApps = rows.filter { it.installed != null }
                val title = when {
                    installedApps.any { it.newer == true } -> "Доступно обновление"
                    installedApps.isNotEmpty() && installedApps.all { it.newer == false } -> "Новых версий нет"
                    else -> "Обновления Momiji"
                }
                page(title, "GitHub  ·  MarkArtemyev/momiji-tv")
                for (row in rows) {
                    val (app, installed, release) = row
                    val version = installed?.version ?: "не установлено"
                    val preview = if (release?.preview == true) " · Preview" else ""
                    val info = when {
                        installed == null -> "Приложение не установлено"
                        release == null -> "Установлено $version · Нет выпуска с контрольной суммой"
                        release.version == null -> "Установлено $version · Версия будет видна после проверки APK$preview"
                        else -> "Установлено $version · На GitHub ${release.version}$preview"
                    }
                    label(app.title, 19, true)
                    label(info)
                    if (installed != null && release != null && row.newer != false) {
                        button("Скачать ${app.title}  ·  ${size(release)}") { download(release) }
                    }
                }
                close()
            }
        }
    }

    private fun download(release: Release) {
        transferring = true
        page(release.app.title, "Скачиваем APK с GitHub  ·  ${size(release)}")
        val meter = progress().apply { isIndeterminate = false; max = 100 }
        val status = label("0 %")
        close("Отменить")
        work {
            val result = repository.download(release) { percent ->
                runOnUiThread {
                    if (!active()) return@runOnUiThread
                    meter.progress = percent
                    status.text = if (percent < 100) "$percent %" else "Проверяем файл, версию и подпись…"
                }
            }
            runOnUiThread {
                transferring = false
                if (active()) {
                    downloaded = result
                    ready(result)
                } else result.file.delete()
            }
        }
    }

    private fun ready(download: Download) {
        page("${download.release.app.title} ${download.version}", "Контрольная сумма, версия и подпись APK проверены.")
        if (runCatching { packageManager.canRequestPackageInstalls() }.getOrDefault(false)) {
            label("Обновление нужно подтвердить в системном окне Android.")
            button("Перейти к установке") {
                page("Подготовка обновления", "Передаём проверенный файл установщику Android…")
                progress()
                close("Отменить")
                work {
                    val id = repository.prepare(download)
                    runOnUiThread { commit(id) }
                }
            }
        } else {
            val source = applicationInfo.loadLabel(packageManager)
            label("В настройках Android разреши установку из источника «$source», затем вернись сюда.")
            button("Открыть настройки Android") {
                try {
                    waitingForPermission = true
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                } catch (_: RuntimeException) {
                    page("Разрешение на установку", "Открой настройки Android вручную и разреши установку неизвестных приложений для «$source».")
                    button("Проверить разрешение") { ready(download) }
                    close()
                }
            }
        }
        button("К списку приложений", ::checkUpdates)
        close()
    }

    private fun commit(id: Int) {
        val installer = packageManager.packageInstaller
        if (!active() || !visible) {
            runCatching { installer.abandonSession(id) }
            if (active()) downloaded?.let(::ready)
            return
        }
        try {
            sessionId = id
            // Android appends the session ID, status and system confirmation intent.
            val result = Intent(this, InstallResult::class.java).putExtra(CALLBACK, Callback(this))
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val receiver = PendingIntent.getBroadcast(this, id, result, flags or PendingIntent.FLAG_CANCEL_CURRENT)
            callback = receiver
            installer.openSession(id).use { it.commit(receiver.intentSender) }
            downloaded?.file?.delete()
            downloaded = null
            page("Установка обновления", "Ожидаем подтверждение Android…")
            close()
        } catch (_: Exception) {
            runCatching { installer.abandonSession(id) }
            callback?.cancel()
            sessionId = -1
            failure("Не удалось запустить установщик Android.")
        }
    }

    @Suppress("DEPRECATION")
    private fun result(status: Int, extras: Bundle) {
        if (!active() || sessionId < 0 || extras.getInt(PackageInstaller.EXTRA_SESSION_ID, -1) != sessionId) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = extras.getParcelable<Intent>(Intent.EXTRA_INTENT)
            if (visible && confirmation != null && runCatching { startActivity(confirmation) }.isSuccess) return
            runCatching { packageManager.packageInstaller.abandonSession(sessionId) }
            callback?.cancel()
            sessionId = -1
            failure("Подтверждение установки недоступно. Вернись в приложение и попробуй снова.")
            return
        }
        callback?.cancel()
        sessionId = -1
        if (status == PackageInstaller.STATUS_SUCCESS) {
            page("Обновление установлено", "Android завершил установку.")
            button("Проверить другие обновления", ::checkUpdates)
            close()
        } else failure(when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Установка отменена."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Недостаточно свободного места."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Настройки Android запрещают установку."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Версия или подпись не подходит для обновления."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Выпуск несовместим с этим устройством."
            else -> "Android не смог установить обновление."
        })
    }

    private fun failure(message: String) {
        transferring = false
        page("Обновления Momiji", message)
        button("Проверить ещё раз", ::checkUpdates)
        close()
    }

    private fun size(release: Release) = Formatter.formatShortFileSize(this, release.size)
    private fun dp(value: Int) = (resources.displayMetrics.density * value + .5f).toInt()
    private fun surface(fill: Int, border: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), border)
    }

    private fun page(title: String, message: String) {
        panel.removeAllViews()
        scroll.scrollTo(0, 0)
        label(title, 24, true)
        label(message)
    }

    private fun label(value: String, size: Int = 16, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(if (bold) 0xfff3f9ff.toInt() else 0xffbfd0e8.toInt())
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, if (bold && panel.childCount > 0) dp(12) else dp(2), 0, dp(4))
        panel.addView(this)
    }

    private fun progress() = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        isIndeterminate = true
        progressTintList = ColorStateList.valueOf(0xffff664d.toInt())
        indeterminateTintList = progressTintList
        panel.addView(this, -1, dp(22))
    }

    private fun button(title: String, action: () -> Unit) {
        val first = panel.findFocus() == null
        val focus = intArrayOf(android.R.attr.state_focused)
        val pressed = intArrayOf(android.R.attr.state_pressed)
        val idle = intArrayOf()
        Button(this).apply {
            text = title
            textSize = 17f
            isAllCaps = false
            isFocusable = true
            gravity = Gravity.CENTER
            background = StateListDrawable().apply {
                addState(pressed, surface(0xffff947c.toInt(), 0xffffbdaa.toInt(), 12))
                addState(focus, surface(0xffe2f3ff.toInt(), Color.WHITE, 12))
                addState(idle, surface(0xff172b45.toInt(), 0xff415d7c.toInt(), 12))
            }
            val ink = 0xff071327.toInt()
            setTextColor(ColorStateList(arrayOf(pressed, focus, idle), intArrayOf(ink, ink, Color.WHITE)))
            setOnClickListener { action() }
            panel.addView(this, LinearLayout.LayoutParams(-1, WRAP_CONTENT).apply { topMargin = dp(9) })
            if (first) requestFocus()
        }
    }

    private fun close(text: String = "Закрыть") = button(text) { finish() }

    private class Callback(owner: UpdateChecker) : ResultReceiver(Handler(Looper.getMainLooper())) {
        private val screen = WeakReference(owner)
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            if (resultData != null) screen.get()?.result(resultCode, resultData)
        }
    }

    companion object {
        internal const val CALLBACK = "app.momiji.update.CALLBACK"
        fun show(activity: Activity) = activity.startActivity(Intent(activity, UpdateChecker::class.java))
    }
}

/** Non-exported explicit target. The system installer fills in the result extras. */
class InstallResult : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val receiver = intent.getParcelableExtra<ResultReceiver>(UpdateChecker.CALLBACK) ?: return
        receiver.send(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE), intent.extras)
    }
}
