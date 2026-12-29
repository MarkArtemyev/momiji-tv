import app.momiji.net.LoopbackProxy
import app.momiji.net.NetworkConfig
import app.momiji.net.NetworkPath
import app.momiji.net.VpnTransport
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList

/** Hostnames occur only in proxy requests. Both the fake transport and SOCKS server stay on loopback. */
fun splitRouteChecks(test: (String, () -> Unit) -> Unit) {
    val local = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    fun listener() = ServerSocket(0, 8, local).apply { soTimeout = 5_000 }
    fun Socket.send(text: String) = getOutputStream().write(text.toByteArray(Charsets.US_ASCII))
    fun request(proxy: LoopbackProxy, host: String, port: Int, connect: Boolean = false): Socket {
        val client = Socket(Proxy.NO_PROXY)
        try {
            client.soTimeout = 5_000
            client.connect(InetSocketAddress(local, proxy.port), 5_000)
            val command = if (connect) "CONNECT $host:$port" else "GET http://$host:$port/film?q=7"
            client.send("$command HTTP/1.1\r\nHost: $host:$port\r\nAccept: */*\r\n\r\n")
            return client
        } catch (e: Exception) {
            client.close()
            throw e
        }
    }
    fun exchange(client: Socket, server: ServerSocket, host: String, connect: Boolean, socks: Boolean = false): Int {
        val reader = client.getInputStream().bufferedReader(Charsets.US_ASCII)
        server.accept().use { peer ->
            peer.soTimeout = 5_000
            if (socks) {
                val data = DataInputStream(peer.getInputStream())
                check(data.readNBytes(3).contentEquals(byteArrayOf(5, 1, 0)))
                peer.getOutputStream().write(byteArrayOf(5, 0))
                check(data.readNBytes(4).contentEquals(byteArrayOf(5, 1, 0, 3)))
                check(data.readNBytes(data.readUnsignedByte()).toString(Charsets.US_ASCII) == host)
                check(data.readUnsignedShort() == 443)
                peer.getOutputStream().write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
            }
            val upstream = peer.getInputStream().bufferedReader(Charsets.US_ASCII)
            if (connect) {
                check(reader.readLine() == "HTTP/1.1 200 Connection Established" && reader.readLine() == "")
                client.send("ping\r\n")
                check(upstream.readLine() == "ping")
                peer.send("pong\r\n")
                check(reader.readLine() == "pong")
            } else {
                check(upstream.readLine() == "GET /film?q=7 HTTP/1.1")
                check(upstream.readLine() == "Host: $host:${server.localPort}")
                while (checkNotNull(upstream.readLine()).isNotEmpty()) Unit
                peer.send("HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nok\r\n")
                check(reader.readLine() == "HTTP/1.1 200 OK")
                while (checkNotNull(reader.readLine()).isNotEmpty()) Unit
                check(reader.readLine() == "ok")
            }
            return peer.port
        }
    }
    test("vpn_http_and_connect_resolve_and_bind_the_same_route_before_connecting") {
        val events = CopyOnWriteArrayList<String>()
        val transport = VpnTransport { host, tunnel ->
            events += "resolve $host $tunnel"
            NetworkPath(listOf(local)) { socket ->
                check(!socket.isConnected)
                socket.bind(InetSocketAddress(local, 0))
                events += "bind $host $tunnel ${socket.localPort}"
            }
        }
        val config = NetworkConfig("WIREGUARD", scope = "YOUTUBE", directHosts = setOf("direct.youtube.com"))
        listener().use { destination ->
            LoopbackProxy(config, transport).use { proxy ->
                for ((host, tunnel) in listOf("www.youtube.com" to true, "media.googlevideo.com" to true,
                    "static.direct.youtube.com" to false, "youtube.com.example" to false)) {
                    for (connect in listOf(false, true)) {
                        events.clear()
                        val port = request(proxy, host, destination.localPort, connect).use {
                            exchange(it, destination, host, connect)
                        }
                        check(events == listOf("resolve $host $tunnel", "bind $host $tunnel $port")) { events }
                    }
                }
            }
        }
    }
    test("vpn_address_retry_rebinds_a_fresh_socket_on_the_original_path") {
        val attempts = CopyOnWriteArrayList<Socket>()
        val lookups = CopyOnWriteArrayList<Pair<String, Boolean>>()
        val transport = VpnTransport { host, tunnel ->
            lookups += host to tunnel
            NetworkPath(listOf(local, local)) { socket ->
                attempts += socket
                if (attempts.size == 1) throw IOException("First address unavailable")
                socket.bind(InetSocketAddress(local, 0))
            }
        }
        listener().use { destination ->
            LoopbackProxy(NetworkConfig("WIREGUARD"), transport).use { proxy ->
                val host = "retry.example"
                request(proxy, host, destination.localPort).use {
                    val port = exchange(it, destination, host, false)
                    check(lookups == listOf(host to true))
                    check(attempts.size == 2 && attempts[0] !== attempts[1] && attempts[0].isClosed)
                    check(attempts[1].localPort == port)
                }
            }
        }
    }
    test("vpn_lookup_or_binding_failure_never_falls_back_to_direct_traffic") {
        for (failLookup in listOf(true, false)) {
            val events = CopyOnWriteArrayList<String>()
            val transport = VpnTransport { host, tunnel ->
                events += "resolve $host $tunnel"
                if (tunnel && failLookup) throw IOException("VPN offline")
                NetworkPath(listOf(local)) {
                    events += "bind $host $tunnel"
                    if (tunnel) throw IOException("VPN lost")
                }
            }
            listener().use { destination ->
                LoopbackProxy(NetworkConfig("WIREGUARD"), transport).use { proxy ->
                    val host = "private.example"
                    request(proxy, host, destination.localPort, connect = !failLookup).use {
                        check(it.getInputStream().bufferedReader().readLine() == "HTTP/1.1 502 Bad Gateway")
                    }
                    val expected = if (failLookup) emptyList() else listOf("bind $host true")
                    check(events == listOf("resolve $host true") + expected) { events }
                    destination.soTimeout = 150
                    try {
                        destination.accept().use { error("Unbound connection reached the destination") }
                    } catch (_: SocketTimeoutException) { /* No connection was queued. */ }
                }
            }
        }
    }
    test("socks5_skips_russian_hosts_and_exceptions_but_resolves_other_names_remotely") {
        val direct = CopyOnWriteArrayList<String>()
        listener().use { socks ->
            listener().use { destination ->
                val config = NetworkConfig("SOCKS5", socksPort = socks.localPort, scope = "EXCEPT_RU",
                    directHosts = setOf("direct.example"))
                LoopbackProxy(config, resolve = { host -> direct += host; listOf(local) }).use { proxy ->
                    val bypass = listOf("film.example.ru", "cdn.example.xn--p1ai", "media.vk.com", "tv.direct.example")
                    for (host in bypass) {
                        request(proxy, host, destination.localPort).use { exchange(it, destination, host, false) }
                    }
                    val routed = "example.ru.outside.example"
                    request(proxy, routed, 443, connect = true).use { exchange(it, socks, routed, true, socks = true) }
                    check(direct == bypass) { direct }
                }
            }
        }
    }
}
