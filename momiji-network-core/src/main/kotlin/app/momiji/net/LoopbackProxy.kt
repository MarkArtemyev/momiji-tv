package app.momiji.net

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class NetworkConfig(val mode: String="OFF",val dns: String="SYSTEM",val socksHost: String="127.0.0.1",val socksPort: Int=1080,
    val scope: String="ALL", val directHosts: Set<String> = emptySet()) {
    val active get()=mode!="OFF" || dns!="SYSTEM"
    fun routed(host: String) = mode != "OFF" && SiteRouting.useTunnel(host,scope,directHosts)
    init {
        require(mode in setOf("OFF","TLS","TCP","TLS_TCP","SOCKS5","WIREGUARD"))
        require(scope in setOf("ALL","YOUTUBE","EXCEPT_RU"))
        require(directHosts.size <= 256 && directHosts.all { it.isNotBlank() && SiteRouting.normalize(it) == it })
        require(dns in setOf("SYSTEM","CLOUDFLARE","GOOGLE"))
        require(socksPort in 1..65535)
        require(socksHost.length in 1..253 && socksHost.none { it.isWhitespace() || it in "/@?#" })
    }
}

/** Resolution and all connection attempts must use the same network, even if the TV
 * switches from Wi-Fi to Ethernet between these two operations. */
class NetworkPath(val addresses: List<InetAddress>, val bind: (Socket) -> Unit = {})
fun interface VpnTransport { fun path(host: String, tunnel: Boolean): NetworkPath }

/** Loopback-only proxy with bounded handshakes, tunnels and relay buffers. */
class LoopbackProxy private constructor(val config: NetworkConfig, private val resolve: (String)->List<InetAddress>,
    private val vpn: VpnTransport?) : AutoCloseable {
    constructor(config: NetworkConfig, resolve: (String)->List<InetAddress> = { InetAddress.getAllByName(it).toList() }) :
        this(config,resolve,null)
    constructor(config: NetworkConfig, vpn: VpnTransport) :
        this(config,{ error("VPN transport required") },vpn)
    private val server=ServerSocket(0,MAX_CONNECTIONS,InetAddress.getByName("127.0.0.1"))
    val port get()=server.localPort
    val proxy: Proxy get()=Proxy(Proxy.Type.HTTP,InetSocketAddress("127.0.0.1",port))
    private val closed=AtomicBoolean()
    private val count=AtomicInteger()
    val connections get()=count.get()
    private val sockets=ConcurrentHashMap.newKeySet<Socket>()
    private val workers=ThreadPoolExecutor(HANDSHAKE_WORKERS,HANDSHAKE_WORKERS,15,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(12),
        { r -> Thread(r,"Momiji-Handshake").apply { isDaemon=true } },ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private val lookupWorkers=ThreadPoolExecutor(HANDSHAKE_WORKERS,HANDSHAKE_WORKERS,15,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(HANDSHAKE_WORKERS),
        { r -> Thread(r,"Momiji-Resolve").apply { isDaemon=true } },ThreadPoolExecutor.AbortPolicy()).apply { allowCoreThreadTimeOut(true) }
    private class TransferState {
        val remaining=AtomicInteger(2)
        @Volatile var touched=System.nanoTime()
    }
    private val relayWorkers=ThreadPoolExecutor(0,MAX_CONNECTIONS*2+2,15,TimeUnit.SECONDS,SynchronousQueue<Runnable>(),
        { r -> Thread(r,"Momiji-Transfer").apply { isDaemon=true } },ThreadPoolExecutor.AbortPolicy())
    init { Thread({ relay() },"Momiji-Tunnels").apply { isDaemon=true; start() } }

    private class HandshakeInput(private val socket: Socket, var deadline: Long) : FilterInputStream(socket.getInputStream()) {
        private fun applyTimeout() {
            if (deadline != 0L) {
                val timeout = remainingMillis(deadline)
                if (socket.soTimeout != timeout) socket.soTimeout = timeout
            }
        }
        override fun read(): Int { applyTimeout(); return super.read() }
        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            applyTimeout()
            return super.read(bytes,offset,length)
        }
    }

    private inner class Handshake(private val client: Socket, private val acceptedAt: Long): Runnable {
        override fun run() = establish(client,acceptedAt)
        fun reject() {
            try { unavailable(client) }
            finally { release(client) }
        }
    }
    private fun line(input: InputStream): String {
        val bytes=ByteArrayOutputStream()
        while(bytes.size()<8192) { val b=input.read(); if(b<0) error("Incomplete proxy request")
            if(b==10) return bytes.toString("ISO-8859-1").removeSuffix("\r")
            require(b!=0); bytes.write(b)
        }; error("Proxy line too long")
    }
    private fun establish(client: Socket,acceptedAt: Long) {
        var upstream: Socket?=null; var handedOff=false; var replied=false
        try {
            val deadline=acceptedAt+TimeUnit.MILLISECONDS.toNanos(HANDSHAKE_TIMEOUT_MS)
            val clientInput=HandshakeInput(client,acceptedAt+TimeUnit.MILLISECONDS.toNanos(HEADERS_TIMEOUT_MS))
            client.tcpNoDelay=true
            val input=clientInput.buffered(); val request=line(input).split(' ')
            require(request.size==3 && request[2] in setOf("HTTP/1.0","HTTP/1.1"))
            val headers=ArrayList<String>(); var total=0
            while(true) { val h=line(input); if(h.isEmpty()) break; total+=h.length; require(total<=32768 && headers.size<100); require(h.contains(':')); headers.add(h) }
            val connect=request[0]=="CONNECT"
            val uri=if(connect) URI("https://${request[1]}") else URI(request[1])
            require(uri.userInfo==null && uri.fragment==null && (connect || uri.scheme=="http"))
            val host=uri.host ?: error("Missing host"); val targetPort=if(uri.port>=0) uri.port else if(connect) 443 else 80
            require(targetPort in 1..65535 && !(host in setOf("localhost","127.0.0.1","[::1]","::1") && targetPort==port))
            val routed=config.routed(host)
            val mode=if(routed) config.mode else "OFF"
            val useSocks=mode=="SOCKS5"
            val path=lookup(deadline) {
                when {
                    config.mode=="WIREGUARD" -> checkNotNull(vpn).path(host,routed)
                    useSocks -> NetworkPath(InetAddress.getAllByName(config.socksHost).toList())
                    else -> NetworkPath(resolve(host))
                }
            }
            upstream=connect(path,if(useSocks) config.socksPort else targetPort,deadline)
            if(useSocks) socks(upstream,host,targetPort,deadline)
            val output=upstream.getOutputStream()
            if(connect) {
                client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.ISO_8859_1)); replied=true
                if(mode in setOf("TLS","TCP","TLS_TCP")) {
                    clientInput.deadline=minOf(deadline,deadlineAfter(HELLO_TIMEOUT_MS))
                    val hello=TlsHello.read(input)
                    val literal=host.contains(':') || host.all { it in '0'..'9' || it=='.' }
                    val recordSplit=mode!="TCP" && !literal && !hello.original.contentEquals(hello.fragmented)
                    val bytes=if(recordSplit) hello.fragmented else hello.original
                    if(mode=="TLS" && recordSplit) output.write(bytes)
                    else { val at=if(recordSplit) minOf(6,bytes.size) else hello.splitAt
                        output.write(bytes,0,at); output.flush(); Thread.sleep(12); output.write(bytes,at,bytes.size-at) }
                    output.flush()
                }
            } else {
                val requestPath=(uri.rawPath?.ifEmpty { "/" } ?: "/")+(uri.rawQuery?.let { "?$it" } ?: "")
                val safe=headers.filter { it.substringBefore(':').lowercase() !in setOf("proxy-connection","proxy-authorization","connection","host") }
                val upgrade=headers.any { it.substringBefore(':').equals("Upgrade",true) }
                val authority=if(targetPort==80) host else "$host:$targetPort"
                output.write(("${request[0]} $requestPath HTTP/1.1\r\nHost: $authority\r\n"+safe.joinToString("\r\n")+"\r\nConnection: ${if(upgrade) "Upgrade" else "close"}\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
            }
            clientInput.deadline=0L
            handedOff=true; transferPair(client,upstream,input)
        } catch(_: SocketTimeoutException) {
            if(!replied) respond(client,"504 Gateway Timeout")
        } catch(_: RejectedExecutionException) {
            if(!replied) unavailable(client)
        } catch(_: Exception) {
            if(!replied) respond(client,"502 Bad Gateway")
        } finally {
            if(!handedOff) release(client,upstream)
        }
    }
    private fun lookup(deadline: Long,action: ()->NetworkPath): NetworkPath {
        val timeout=remainingMillis(minOf(deadline,deadlineAfter(LOOKUP_TIMEOUT_MS)))
        val lookup=FutureTask(Callable { action() })
        lookupWorkers.execute(lookup)
        return try { lookup.get(timeout.toLong(),TimeUnit.MILLISECONDS) }
        catch(_: TimeoutException) { throw SocketTimeoutException("Proxy DNS lookup timed out") }
        finally {
            if(!lookup.isDone) {
                lookup.cancel(true)
                lookupWorkers.remove(lookup)
            }
        }
    }
    private fun connect(path: NetworkPath,targetPort: Int,deadline: Long): Socket {
        val connectDeadline=minOf(deadline,deadlineAfter(CONNECT_TIMEOUT_MS))
        var failure: IOException?=null
        for(address in path.addresses.take(3)) {
            val timeout=minOf(remainingMillis(connectDeadline),PER_ADDRESS_TIMEOUT_MS)
            val upstream=Socket()
            sockets.add(upstream)
            try {
                check(!closed.get())
                upstream.tcpNoDelay=true
                path.bind(upstream)
                upstream.connect(InetSocketAddress(address,targetPort),timeout)
                return upstream
            } catch(error: Exception) {
                closeSocket(upstream)
                if(error !is IOException) throw error
                failure=error
            }
        }
        throw failure ?: UnknownHostException("Proxy DNS returned no addresses")
    }
    private fun socks(socket: Socket,host: String,port: Int,deadline: Long) {
        val output=socket.getOutputStream()
        val input=HandshakeInput(socket,minOf(deadline,deadlineAfter(HELLO_TIMEOUT_MS)))
        output.write(byteArrayOf(5,1,0)); require(input.read()==5 && input.read()==0) { "SOCKS5 needs authentication or is unavailable" }
        val name=IDN.toASCII(host.removePrefix("[").removeSuffix("]")).toByteArray(Charsets.US_ASCII)
        require(name.size in 1..253)
        output.write(byteArrayOf(5,1,0,3,name.size.toByte())+name+byteArrayOf((port ushr 8).toByte(),port.toByte()))
        require(input.read()==5 && input.read()==0); require(input.read()==0)
        val n=when(input.read()) { 1->4; 4->16; 3->input.read().also { require(it in 1..255) }; else->error("Invalid SOCKS address") }
        repeat(n+2) { require(input.read()>=0) }
    }
    private fun transferPair(a: Socket,b: Socket,clientInput: InputStream) {
        val state=TransferState()
        fun finish() {
            if(state.remaining.decrementAndGet()==0) {
                release(a,b)
            }
        }
        fun pump(source: Socket,destination: Socket,sourceInput: InputStream?=null) {
            try {
                source.soTimeout=2000
                val input=sourceInput ?: source.getInputStream()
                val output=destination.getOutputStream()
                val buffer=ByteArray(16384)
                while(!closed.get()) {
                    val n=try { input.read(buffer) } catch(_: SocketTimeoutException) {
                        if(System.nanoTime()-state.touched>120_000_000_000L) throw SocketTimeoutException("Idle proxy tunnel") else continue
                    }
                    if(n<0) break
                    if(n>0) { output.write(buffer,0,n); state.touched=System.nanoTime() }
                }
                runCatching { destination.shutdownOutput() }
            } catch(_: Exception) { runCatching { source.close() }; runCatching { destination.close() } }
            finally { finish() }
        }
        try { relayWorkers.execute { pump(a,b,clientInput) } }
        catch(_: RejectedExecutionException) { finish(); finish(); return }
        try { relayWorkers.execute { pump(b,a) } }
        catch(_: RejectedExecutionException) { runCatching { a.close() }; runCatching { b.close() }; finish() }
    }
    private fun closeSocket(socket: Socket) {
        sockets.remove(socket)
        runCatching { socket.close() }
    }
    private fun release(client: Socket,upstream: Socket?=null) {
        closeSocket(client)
        upstream?.let(::closeSocket)
        count.decrementAndGet()
    }
    private fun respond(client: Socket,status: String) {
        runCatching { client.getOutputStream().write("HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray()) }
    }
    private fun unavailable(client: Socket) = respond(client,"503 Service Unavailable")
    private fun relay() {
        try { while(!closed.get()) {
            val client=server.accept()
            if(count.get()>=MAX_CONNECTIONS) { unavailable(client); client.close(); continue }
            count.incrementAndGet()
            sockets.add(client)
            val handshake=Handshake(client,System.nanoTime())
            try { workers.execute(handshake) }
            catch(_: RejectedExecutionException) { handshake.reject() }
        } } catch(_: Exception) { /* Closing the accept socket is normal shutdown. */ }
        finally { sockets.forEach { runCatching { it.close() } }; runCatching { server.close() } }
    }
    override fun close() {
        if(!closed.compareAndSet(false,true)) return
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
        workers.shutdownNow().forEach { (it as Handshake).reject() }
        lookupWorkers.shutdownNow()
        relayWorkers.shutdownNow()
    }

    companion object {
        internal const val MAX_CONNECTIONS=36
        private const val HANDSHAKE_WORKERS=8
        private const val HANDSHAKE_TIMEOUT_MS=15000L
        private const val HEADERS_TIMEOUT_MS=4000L
        private const val LOOKUP_TIMEOUT_MS=6500L
        private const val CONNECT_TIMEOUT_MS=6000L
        private const val PER_ADDRESS_TIMEOUT_MS=3000
        private const val HELLO_TIMEOUT_MS=3000L

        private fun deadlineAfter(timeoutMs: Long)=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        private fun remainingMillis(deadline: Long): Int {
            val remaining=deadline-System.nanoTime()
            if(remaining<=0) throw SocketTimeoutException("Proxy handshake timed out")
            return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1).toInt()
        }
    }
}
