package app.momiji.tv

import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import com.wireguard.config.Config
import com.wireguard.config.Interface
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One local WireGuard client profile. The caller owns the import stream. */
object WireProfile {
    private const val LIMIT = 64 * 1024
    private const val IV_SIZE = 12
    private const val TAG_SIZE = 16
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "momiji.wireguard.v1"
    private const val CIPHER = "AES/GCM/NoPadding"
    private val youtubePackages = listOf("com.google.android.youtube.tv", "com.google.android.youtube")

    private fun file(context: Context) = File(context.noBackupFilesDir, "wireguard.v1")
    private fun pending(target: File) = File(target.parentFile, target.name + ".new")

    fun exists(context: Context): Boolean = file(context).isFile

    fun save(context: Context, input: InputStream) {
        val config = safe("Не удалось прочитать файл WireGuard. Выбери файл .conf ещё раз.") {
            val raw = read(input, LIMIT)
            try { parse(raw) } finally { raw.fill(0) }
        }
        safe("Не удалось сохранить профиль WireGuard на этом устройстве.") {
            // Persist only parsed settings. Discard comments and third-party application lists.
            val plain = config.toWgQuickString().toByteArray()
            try {
                if (plain.size > LIMIT) invalid("Профиль WireGuard слишком большой. Максимум 64 КБ.")
                write(file(context), plain)
            } finally {
                plain.fill(0)
            }
        }
    }

    @Synchronized
    fun load(context: Context, youtube: Boolean): Config = safe(
        "Не удалось открыть сохранённый профиль WireGuard. Импортируй файл .conf заново."
    ) {
        val sealed = file(context).inputStream().use { read(it, LIMIT + IV_SIZE + TAG_SIZE) }
        check(sealed.size > IV_SIZE + TAG_SIZE)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(TAG_SIZE * 8, sealed, 0, IV_SIZE))
        cipher.updateAAD(ALIAS.toByteArray())
        val plain = cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE)
        val config = try { parse(plain) } finally { plain.fill(0) }
        val source = config.`interface`
        val builder = Interface.Builder().setKeyPair(source.keyPair)
            .addAddresses(source.addresses)
            .addDnsServers(source.dnsServers)
            .addDnsSearchDomains(source.dnsSearchDomains)
            .includeApplication(context.packageName)
        source.listenPort.ifPresent { builder.setListenPort(it) }
        source.mtu.ifPresent { builder.setMtu(it) }
        if (youtube) {
            for (name in youtubePackages) {
                try {
                    @Suppress("DEPRECATION")
                    context.packageManager.getApplicationInfo(name, 0)
                    builder.includeApplication(name)
                } catch (_: PackageManager.NameNotFoundException) {
                    // The TV and phone editions are optional and installed independently.
                }
            }
        }
        Config.Builder().setInterface(builder.build()).addPeers(config.peers).build()
    }

    @Synchronized
    fun clear(context: Context) {
        safe("Не удалось удалить профиль WireGuard. Попробуй ещё раз.") {
            val target = file(context)
            for (path in listOf(pending(target), target)) check(!path.exists() || path.delete())
            val store = keyStore()
            if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS)
        }
    }

    private fun parse(raw: ByteArray): Config {
        val config = try {
            var inInterface = false
            var seenInterface = false
            val clean = buildString {
                for (row in raw.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF").lineSequence()) {
                    val line = row.substringBefore('#').trim()
                    if (line.isEmpty()) continue
                    if (line.startsWith('[')) {
                        inInterface = line.equals("[Interface]", ignoreCase = true)
                        if (inInterface && seenInterface) invalid("В профиле нужен один раздел [Interface].")
                        if (inInterface) seenInterface = true
                    }
                    when (line.substringBefore('=').trim().lowercase()) {
                        "includedapplications", "excludedapplications" -> if (inInterface) continue
                        "preup", "postup", "predown", "postdown" ->
                            invalid("Профили с командами подключения или отключения не поддерживаются.")
                    }
                    appendLine(line)
                }
            }
            Config.parse(clean.reader().buffered())
        } catch (e: InvalidProfile) {
            throw e
        } catch (_: Exception) {
            // BadConfigException and its causes can contain the offending line, including a key.
            invalid("Неверный файл WireGuard. Проверь разделы [Interface] и [Peer], адреса и ключи.")
        }
        val source = config.`interface`
        val peer = config.peers.singleOrNull() ?: invalid("В профиле нужен один сервер WireGuard [Peer].")
        if (!peer.endpoint.isPresent || peer.endpoint.get().port == 0)
            invalid("В разделе [Peer] укажи Endpoint с адресом и портом сервера.")
        if (source.addresses.none { it.address is Inet4Address } ||
            source.addresses.any { it.address.isAnyLocalAddress || it.address.isLoopbackAddress || it.address.isMulticastAddress })
            invalid("Проверь Address в [Interface]. Нужен IPv4-адрес клиента.")
        if (source.dnsServers.isEmpty() ||
            source.dnsServers.any { it.isAnyLocalAddress || it.isLoopbackAddress || it.isMulticastAddress })
            invalid("Укажи IP-адрес DNS-сервера в разделе [Interface].")
        if (peer.allowedIps.none { it.address is Inet4Address && it.mask == 0 && it.address.isAnyLocalAddress })
            invalid("Для всего IPv4-трафика нужен маршрут 0.0.0.0/0 в AllowedIPs.")
        val hasV6 = source.addresses.any { it.address is Inet6Address }
        if (!hasV6 && source.dnsServers.any { it is Inet6Address })
            invalid("Для DNS по IPv6 нужен IPv6-адрес клиента в Address.")
        if ((hasV6 || peer.allowedIps.any { it.address is Inet6Address }) &&
            peer.allowedIps.none { it.address is Inet6Address && it.mask == 0 && it.address.isAnyLocalAddress })
            invalid("Для всего IPv6-трафика нужен маршрут ::/0 в AllowedIPs.")
        return config
    }

    private fun read(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(limit + 1)
        try {
            var size = 0
            while (size <= limit) {
                val count = input.read(buffer, size, buffer.size - size)
                if (count == -1) return buffer.copyOf(size)
                check(count > 0)
                size += count
            }
            invalid("Профиль WireGuard слишком большой. Максимум 64 КБ.")
        } finally {
            buffer.fill(0)
        }
    }

    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val store = keyStore()
        if (store.containsAlias(ALIAS)) return store.getKey(ALIAS, null) as SecretKey
        check(create)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }

    @Synchronized
    private fun write(target: File, plain: ByteArray) {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(ALIAS.toByteArray())
        val iv = cipher.iv
        check(iv.size == IV_SIZE)
        val encrypted = cipher.doFinal(plain)
        val temp = pending(target)
        try {
            temp.outputStream().use {
                it.write(iv)
                it.write(encrypted)
                it.fd.sync()
            }
            // Same-directory rename is the sole commit point. A failed rename leaves the old file intact.
            Os.rename(temp.absolutePath, target.absolutePath)
        } finally {
            temp.delete()
        }
    }

    class InvalidProfile internal constructor(message: String) : IllegalArgumentException(message)
    private fun invalid(message: String): Nothing = throw InvalidProfile(message)

    private inline fun <T> safe(message: String, action: () -> T): T = try {
        action()
    } catch (e: InvalidProfile) {
        throw e
    } catch (_: Exception) {
        throw IllegalStateException(message)
    }
}
