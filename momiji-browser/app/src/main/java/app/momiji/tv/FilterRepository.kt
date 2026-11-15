package app.momiji.tv

import android.app.ActivityManager
import android.content.Context
import android.util.AtomicFile
import android.util.Log
import app.momiji.net.CosmeticRules
import app.momiji.net.PublicSuffixes
import app.momiji.net.RequestRules
import app.momiji.net.readBytesBounded
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Offline-first immutable generations. Failed refreshes leave the active filters in place. */
object FilterRepository {
    private const val TAG = "MomijiFilters"
    private const val MAX_LIST_BYTES = 20 * 1024 * 1024
    private const val MAX_BINARY_BYTES = 64 * 1024 * 1024
    private const val MIN_COMPILE_HEAP = 80L * 1024 * 1024
    private const val UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
    private val generationName = Regex("g-[a-f0-9-]{36}")
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "Momiji-Filters").apply { isDaemon = true } }
    private val downloader = Executors.newSingleThreadExecutor { r -> Thread(r, "Momiji-FilterDownload").apply { isDaemon = true } }
    private val stateLock = Any()
    private val started = AtomicBoolean()
    private val updating = AtomicBoolean()
    private val ready = CountDownLatch(1)
    @Volatile var status = "Загрузка фильтров"; private set
    @Volatile var updatedAt = 0L; private set
    @Volatile var revision = 0L; private set
    @Volatile private var layer: RuleLayer? = null
    @Volatile private var psl: PublicSuffixes? = null
    private var installed: Generation? = null
    val advanced: RequestRules? get() = layer?.advanced
    val custom: RequestRules? get() = layer?.custom

    private class Generation(val directory: File?, val network: RequestRules, val cosmetic: String, val date: Long)
    private class RuleLayer(val advanced: RequestRules, val custom: RequestRules?, val cosmetic: CosmeticRules)

    /** The network object budget is spent on advertising rules before tracking rules. */
    private val lists = listOf("base", "mobile", "russian", "privacy")
    private val sources = linkedMapOf(
        "dns" to listOf("https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt"),
        "base" to listOf("https://filters.adtidy.org/extension/chromium/filters/2.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_2_Base/filter.txt"),
        "mobile" to listOf("https://filters.adtidy.org/extension/chromium/filters/11.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_11_Mobile/filter.txt"),
        "russian" to listOf("https://filters.adtidy.org/extension/chromium/filters/1.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_1_Russian/filter.txt"),
        "privacy" to listOf("https://filters.adtidy.org/extension/chromium/filters/3.txt", "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_3_Spyware/filter.txt")
    )

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        executor.execute {
            try {
                psl = app.assets.open("protection/publicsuffix.txt").bufferedReader().use { PublicSuffixes(it.readText()) }
                if (tryCachedGeneration(app)) {
                    status = "Фильтры из кэша"
                } else {
                    val date = app.assets.open("protection/manifest.json").use { manifest(it).getString("session_date") }
                    val time = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(date)?.time ?: System.currentTimeMillis()
                    val dns = AdBlock.bundledDns(app)
                    AdBlock.installDns(dns)
                    val bundled = load(app, null, time)
                    publish(bundled, buildLayer(app, bundled), dns)
                    status = "Встроенные фильтры"
                }
                saveSnapshot(app)
            } catch (error: Exception) {
                Log.e(TAG, "Filter bootstrap failed", error)
                status = "Часть фильтров недоступна; базовая защита работает"
            } catch (_: OutOfMemoryError) {
                status = "Часть фильтров недоступна; недостаточно памяти"
            } finally {
                ready.countDown()
            }
            if (System.currentTimeMillis() - updatedAt > UPDATE_INTERVAL_MS &&
                app.getSystemService(ActivityManager::class.java)?.isLowRamDevice == false && canCompile(app)) {
                update(app)
            }
        }
    }

    fun awaitReady() = waitFor(ready)
    fun site(host: String): String = psl?.site(host) ?: host
    fun awaitIdle(): Boolean {
        val barrier = CountDownLatch(1)
        executor.execute { barrier.countDown() }
        return waitFor(barrier)
    }

    private fun waitFor(latch: CountDownLatch): Boolean = try {
        latch.await(8, TimeUnit.SECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    fun rebuildCustom(context: Context) {
        val app = context.applicationContext
        executor.execute {
            synchronized(stateLock) {
                val generation = installed ?: return@synchronized
                try {
                    installLayer(buildLayer(app, generation))
                } catch (_: Exception) {
                    status = "Ошибка пользовательских правил"
                } catch (_: OutOfMemoryError) {
                    status = "Недостаточно памяти для пользовательских правил"
                }
            }
        }
    }

    fun update(context: Context, finished: ((Boolean) -> Unit)? = null) {
        if (!updating.compareAndSet(false, true)) {
            finished?.invoke(false)
            return
        }
        val app = context.applicationContext
        downloader.execute {
            val root = File(app.filesDir, "filters-v3")
            var directory: File? = null
            var success = false
            try {
                if (!canCompile(app)) {
                    status = "Недостаточно памяти для обновления; прежние фильтры сохранены"
                    return@execute
                }
                status = "Обновление фильтров"
                require(root.isDirectory || root.mkdirs())
                val staging = File(root, "g-" + UUID.randomUUID())
                require(staging.mkdir())
                directory = staging
                val time = System.currentTimeMillis()
                val hashes = JSONObject().put("time", time)
                for ((name, urls) in sources) {
                    val file = File(staging, "$name.txt.gz")
                    hashes.put(name, download(urls, file))
                }
                require(awaitReady())
                synchronized(stateLock) {
                    if (!canCompile(app)) {
                        status = "Недостаточно памяти для обновления; прежние фильтры сохранены"
                        return@execute
                    }
                    val fresh = load(app, staging, time)
                    require(fresh.network.count > 1000)
                    val dns = readDns(app, staging)
                    val rules = buildLayer(app, fresh)
                    val networkBinary = File(staging, "network.bin")
                    val cosmeticBinary = File(staging, "cosmetic.txt")
                    fresh.network.write(networkBinary.outputStream())
                    cosmeticBinary.writeText(fresh.cosmetic)
                    hashes.put("networkBinary", networkBinary.inputStream().use { hash(it, MAX_BINARY_BYTES) })
                    hashes.put("cosmeticBinary", cosmeticBinary.inputStream().use { hash(it, MAX_BINARY_BYTES) })
                    File(staging, "manifest.json").writeText(hashes.toString())
                    writePointer(root, staging.name)
                    publish(fresh, rules, dns)
                    success = true
                }
                status = "Фильтры обновлены"
                saveSnapshot(app)
                root.listFiles()?.filter { it.isDirectory && generationName.matches(it.name) && it != staging }
                    ?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { deleteGeneration(root, it) }
            } catch (_: Exception) {
                if (!success) status = "Обновление не удалось; прежние фильтры сохранены"
            } catch (_: OutOfMemoryError) {
                if (!success) status = "Недостаточно памяти для обновления; прежние фильтры сохранены"
            } finally {
                try {
                    if (!success) directory?.takeIf { it.name != readPointer(root) }?.let { deleteGeneration(root, it) }
                } finally {
                    updating.set(false)
                    finished?.invoke(success)
                }
            }
        }
    }

    private fun tryCachedGeneration(context: Context): Boolean = try {
        val root = File(context.filesDir, "filters-v3")
        val name = checkNotNull(readPointer(root))
        val directory = File(root, name).canonicalFile
        require(directory.parentFile == root.canonicalFile)
        val hashes = File(directory, "manifest.json").inputStream().use(::manifest)
        for (key in sources.keys) {
            require(openList(context, directory, key).use { hash(it, MAX_LIST_BYTES) } == hashes.getString(key))
        }
        for ((key, file) in listOf("networkBinary" to "network.bin", "cosmeticBinary" to "cosmetic.txt")) {
            if (hashes.has(key)) {
                require(File(directory, file).inputStream().use { hash(it, MAX_BINARY_BYTES) } == hashes.getString(key))
            }
        }
        val fresh = load(context, directory, hashes.getLong("time"))
        publish(fresh, buildLayer(context, fresh), readDns(context, directory))
        true
    } catch (_: Exception) {
        false
    } catch (_: OutOfMemoryError) {
        false
    }

    private fun load(context: Context, directory: File?, date: Long): Generation {
        val suffixes = checkNotNull(psl)
        val network = try {
            if (directory == null) RequestRules(context.assets.open("protection/network.bin"), suffixes)
            else File(directory, "network.bin").takeIf { it.isFile }?.inputStream()?.let { RequestRules(it, suffixes) }
        } catch (_: Exception) {
            null
        } ?: readNetworkText(context, directory, emptyList())
        val compiled = if (directory == null) context.assets.open("protection/cosmetic.txt").bufferedReader().use { it.readText() }
            else File(directory, "cosmetic.txt").takeIf { it.isFile }?.readText()
        val cosmetic = compiled?.takeIf { it.startsWith(CosmeticRules.HEADER + "\n") } ?: withLists(context, directory) {
            check(canCompile(context))
            CosmeticRules.compile(it)
        }
        return Generation(directory, network, cosmetic, date)
    }

    private fun buildLayer(context: Context, generation: Generation): RuleLayer {
        val lines = ProtectionPreferences(context).customRules.lines()
        val suffixes = checkNotNull(psl)
        val cosmetic = CosmeticRules(generation.cosmetic, lines, suffixes)
        return if (lines.any { it.contains("badfilter") }) {
            RuleLayer(readNetworkText(context, generation.directory, lines), null, cosmetic)
        } else {
            RuleLayer(generation.network, RequestRules(lines, suffixes), cosmetic)
        }
    }

    private fun readNetworkText(context: Context, directory: File?, additional: List<String>): RequestRules {
        check(canCompile(context))
        return withLists(context, directory) { lines ->
            // Directives reach the parser so platform hints and conditional blocks still apply.
            RequestRules(lines.filter { it.length in 2..8192 } + additional.asSequence(), checkNotNull(psl))
        }
    }

    private fun readDns(context: Context, directory: File): AdBlock.DnsRules =
        openList(context, directory, "dns").bufferedReader().useLines(AdBlock::prepareDns)

    private fun publish(generation: Generation, rules: RuleLayer, dns: AdBlock.DnsRules) {
        installed = generation
        AdBlock.installDns(dns)
        updatedAt = generation.date
        installLayer(rules)
    }

    private fun installLayer(fresh: RuleLayer) {
        layer = fresh
        Cosmetic.install(fresh.cosmetic)
        AdBlock.clearCaches()
        revision++
    }

    private fun canCompile(context: Context): Boolean {
        val device = ActivityManager.MemoryInfo()
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        manager.getMemoryInfo(device)
        val heap = Runtime.getRuntime()
        return !device.lowMemory && heap.maxMemory() - (heap.totalMemory() - heap.freeMemory()) >= MIN_COMPILE_HEAP
    }

    private fun <T> withLists(context: Context, directory: File?, read: (Sequence<String>) -> T): T {
        var open: BufferedReader? = null
        val lines = sequence {
            for (name in lists) {
                openList(context, directory, name).bufferedReader().use { reader ->
                    open = reader
                    yieldAll(reader.lineSequence())
                    open = null
                }
            }
        }
        // A failed consumer may stop while the sequence is suspended in yieldAll.
        return try { read(lines) } finally { open?.close() }
    }

    private fun openList(context: Context, directory: File?, name: String): InputStream {
        if (directory == null) return context.assets.open("protection/$name.txt")
        val compressed = File(directory, "$name.txt.gz").inputStream()
        return try { GZIPInputStream(compressed, 8192) } catch (error: Exception) {
            compressed.close()
            throw error
        }
    }

    private fun download(urls: List<String>, file: File): String {
        for (url in urls) {
            try {
                val connection = NetworkRoute.open(URL(url)).apply {
                    connectTimeout = 7000
                    readTimeout = 12000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "MomijiFilters/3")
                }
                val digest = try {
                    require(connection.responseCode == 200)
                    connection.inputStream.use { input ->
                        GZIPOutputStream(file.outputStream()).use { output -> hash(input, MAX_LIST_BYTES, output) }
                    }
                } finally {
                    connection.disconnect()
                }
                val valid = file.inputStream().use { raw ->
                    GZIPInputStream(raw, 8192).bufferedReader().useLines { lines ->
                        lines.filter { it.startsWith("||") || it.contains("##") }.take(501).count() == 501
                    }
                }
                require(valid)
                return digest
            } catch (_: Exception) {
                // Try the next published URL for this list.
            }
        }
        error("Filter source unavailable")
    }

    private fun manifest(input: InputStream) = JSONObject(input.readBytesBounded(8192).toString(Charsets.UTF_8))

    private fun hash(input: InputStream, limit: Int, copyTo: OutputStream? = null): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit)
            digest.update(buffer, 0, count)
            copyTo?.write(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writePointer(root: File, name: String) {
        val pointer = AtomicFile(File(root, "active"))
        val output = pointer.startWrite()
        var committed = false
        try {
            output.write(name.toByteArray())
            pointer.finishWrite(output)
            committed = true
        } finally {
            if (!committed) pointer.failWrite(output)
        }
    }

    private fun readPointer(root: File): String? = try {
        AtomicFile(File(root, "active")).openRead().use {
            it.readBytesBounded(80).toString(Charsets.UTF_8).takeIf(generationName::matches)
        }
    } catch (_: Exception) {
        null
    }

    private fun saveSnapshot(context: Context) {
        try {
            AdBlock.saveSnapshot(context)
        } catch (error: Exception) {
            Log.w(TAG, "Could not save DNS snapshot for Home", error)
        } catch (_: OutOfMemoryError) {
            Log.w(TAG, "DNS snapshot exceeds available memory")
        }
    }

    private fun deleteGeneration(root: File, directory: File) {
        try {
            val canonical = directory.canonicalFile
            if (canonical != File(root.canonicalFile, directory.name)) return
            directory.listFiles()?.filter { it.canonicalFile.parentFile == canonical }?.forEach { it.delete() }
            directory.delete()
        } catch (_: Exception) {
            // The active pointer does not depend on cleanup of unused files.
        }
    }
}
