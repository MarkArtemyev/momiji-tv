package app.momiji.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import app.momiji.update.UpdatePolicy.App
import app.momiji.update.UpdatePolicy.Rejection
import app.momiji.update.UpdatePolicy.Release
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal class UpdateFailure(val reason: String) : Exception(reason)

/** A single user-initiated check. No account, embedded browser cookies or public storage. */
internal class UpdateRepository(context: Context) {
    private val pm = context.packageManager
    private val cache = File(context.cacheDir, "momiji-updates")
    private val installer = pm.packageInstaller
    data class Row(val app: App, val installed: UpdatePolicy.Build?, val release: Release?) {
        val newer = installed?.let { UpdatePolicy.newer(release?.version, it.version) }
    }
    data class Download(val file: File, val release: Release, val version: String)

    private fun <T> request(release: Release? = null, read: (InputStream) -> T): T {
        var url = release?.url ?: UpdatePolicy.RELEASES
        repeat(4) {
            checkCancelled()
            val connection = (URL(url).openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 20_000
                useCaches = false
                setRequestProperty("User-Agent", "Momiji-TV-Updates")
                setRequestProperty("Accept", if (release == null) "application/vnd.github+json" else "application/octet-stream")
                setRequestProperty("Accept-Encoding", "identity")
            }
            try {
                when (connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        val next = connection.getHeaderField("Location").orEmpty()
                        if (release == null || !UpdatePolicy.allowedRedirect(next))
                            throw UpdateFailure("GitHub перенаправил запрос на неизвестный адрес. Загрузка остановлена.")
                        url = next
                    }
                    403, 429 -> throw UpdateFailure("GitHub ограничил доступ. Повтори проверку позже.")
                    404 -> throw UpdateFailure("Выпуск больше недоступен. Проверь обновления заново.")
                    else -> throw UpdateFailure("GitHub не отвечает. Повтори проверку позже.")
                }
            } finally { connection.disconnect() }
        }
        throw UpdateFailure("Не удалось получить файл с GitHub.")
    }

    fun check(): List<Row> {
        // A process can have been killed during an earlier transfer.
        cache.listFiles()?.filter { it.name.startsWith("update-") && it.lastModified() < System.currentTimeMillis() - 86_400_000 }
            ?.forEach { it.delete() }
        val data = request { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                checkCancelled()
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > 1024 * 1024) throw UpdateFailure("Список выпусков GitHub слишком большой.")
                out.write(buffer, 0, n)
            }
            JSONArray(out.toString("UTF-8"))
        }
        val releases = ArrayList<Release>()
        for (index in 0 until data.length()) {
            val release = data.getJSONObject(index)
            if (release.optBoolean("draft", true)) continue
            val assets = release.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("state") != "uploaded") continue
                UpdatePolicy.release(release.getString("tag_name"), release.optBoolean("prerelease", true),
                    asset.optString("name"), asset.optString("browser_download_url"), asset.optLong("size"),
                    asset.optString("digest"))?.let(releases::add)
            }
        }
        return App.entries.map { Row(it, installed(it), UpdatePolicy.latest(releases, it)) }
    }

    @Suppress("DEPRECATION")
    private val signatureFlags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun PackageInfo.details(): UpdatePolicy.Build {
        // Compare actual signers, not the union of every key in a signing lineage.
        val certificates = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
        val code = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
        return UpdatePolicy.Build(packageName, versionName.orEmpty(), code,
            certificates.orEmpty().map { UpdatePolicy.sha256(it.toByteArray()) }.toSet(),
            applicationInfo?.minSdkVersion ?: Int.MAX_VALUE)
    }

    @Suppress("DEPRECATION")
    private fun installed(app: App): UpdatePolicy.Build? = try {
        pm.getPackageInfo(app.id, signatureFlags).details()
    } catch (_: PackageManager.NameNotFoundException) { null }

    @Suppress("DEPRECATION")
    private fun verify(file: File, release: Release): String {
        val current = installed(release.app) ?: throw UpdateFailure("Приложение больше не установлено.")
        val apk = pm.getPackageArchiveInfo(file.absolutePath, signatureFlags)?.details()
            ?: throw UpdateFailure("Android не смог проверить APK. Установка остановлена.")
        val error = when (UpdatePolicy.reject(release, current, apk, Build.VERSION.SDK_INT)) {
            Rejection.PACKAGE -> "Этот APK предназначен для другого приложения."
            Rejection.SIGNATURE -> "Подпись APK отличается от установленной сборки. Нужен выпуск с тем же сертификатом."
            Rejection.VERSION -> "Версия внутри APK не совпадает с выпуском GitHub."
            Rejection.OLDER -> "На устройстве уже установлена эта или более новая версия."
            Rejection.ANDROID -> "Для этого выпуска нужна более новая версия Android."
            null -> return apk.version
        }
        throw UpdateFailure(error)
    }

    private fun checkCancelled() {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
    }

    // Check the exact bytes a second time while staging them for the installer.
    private fun copyVerified(input: InputStream, output: OutputStream, release: Release, progress: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        var last = -1
        while (true) {
            checkCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > release.size) throw UpdateFailure("Размер APK отличается от указанного на GitHub.")
            output.write(buffer, 0, n)
            digest.update(buffer, 0, n)
            val percent = (total * 100 / release.size).toInt()
            if (percent != last) { progress(percent); last = percent }
        }
        if (total != release.size || UpdatePolicy.hex(digest.digest()) != release.sha256)
            throw UpdateFailure("Контрольная сумма APK не совпала с GitHub. Загрузи файл заново.")
    }

    fun download(release: Release, progress: (Int) -> Unit): Download {
        if (!cache.isDirectory && !cache.mkdirs()) throw UpdateFailure("Не удалось открыть кэш приложения.")
        if (cache.usableSpace < release.size * 2) throw UpdateFailure("Для обновления не хватает свободного места.")
        val file = File.createTempFile("update-", ".apk", cache)
        try {
            request(release) { input -> file.outputStream().use { copyVerified(input, it, release, progress) } }
            return Download(file, release, verify(file, release))
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    /** Prepare a session only after the separate Install action. Commit on the visible screen. */
    fun prepare(download: Download): Int {
        val (file, release) = download
        verify(file, release)
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(release.app.id)
            setSize(release.size)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, release.size).use { out ->
                    file.inputStream().use { input -> copyVerified(input, out, release) {} }
                    session.fsync(out)
                }
            }
            return id
        } catch (failure: Exception) {
            runCatching { installer.abandonSession(id) }
            throw failure
        }
    }
}
