package app.momiji.tv

import android.content.Context
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import app.momiji.net.*

object AdBlock {

    private val builtIn = hashSetOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagservices.com",
        "adservice.google.com",
        "amazon-adsystem.com",
        "adnxs.com",
        "criteo.com",
        "criteo.net",
        "taboola.com",
        "outbrain.com",
        "scorecardresearch.com",
        "quantserve.com",
        "moatads.com",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "casalemedia.com",
        "adsrvr.org",
        "popads.net",
        "popcash.net",
        "propellerads.com",
        "exoclick.com",
        "adform.net",
        "smartadserver.com",
        "teads.tv",
        "media.net",
        "hotjar.com",
        "an.yandex.ru",
        "mc.yandex.ru",
        "yandexadexchange.net",
        "adfox.ru",
        "adfox.yandex.ru",
        "top-fwz1.mail.ru",
        "ad.mail.ru",
        "adriver.ru",
        "betweendigital.com",
        "buzzoola.com",
        "otm-r.com",
        "relap.io",
        "tns-counter.ru",
        "smi2.ru",
        "24smi.info",
        "directadvert.ru",
        "mediametrics.ru",
        "admitad.com",
        "hybrid.ai",
        "sape.ru",
        "marketgid.com",
        "mgid.com",
        "lentainform.com",
    )

    private val rule = Regex("^(@@)?\\|\\|([a-z0-9._-]+)\\^\\|?(?:\\$(.*))?$")
    internal class DnsRules(val blocked: LongArray = LongArray(0), val allowed: LongArray = LongArray(0), val offline: DomainTable? = null)

    @Volatile
    private var rules = DnsRules()
    private val initialized = AtomicBoolean()
    @Volatile private var preferences: ProtectionPreferences?=null

    val size get() = rules.let { maxOf(it.blocked.size,it.offline?.size ?: 0) } + builtIn.size

    /** [redirect] is a stand-in from [RedirectResources] to serve instead of an error, when one fits. */
    data class Verdict(val blocked: Boolean,val redirect: String?=null)
    private val flagCache=object: LinkedHashMap<String,Int>(64,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Int>?)=size>64
    }

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        preferences=ProtectionPreferences(context)
        RedirectResources.init(context)
        FilterRepository.start(context)
    }

    internal fun bundledDns(context: Context) = DnsRules(offline=DomainTable(context.assets.open("protection/domains.bin")))
    internal fun prepareDns(lines: Sequence<String>): DnsRules = parse(lines).also { require(it.blocked.size>1000) }
    internal fun installDns(fresh: DnsRules) { rules=fresh }
    fun saveSnapshot(context: Context) {
        val file=File(context.filesDir,"dns-table.bin.gz")
        val atomic=android.util.AtomicFile(file); val output=atomic.startWrite()
        try {
            val table=rules
            if(table.offline!=null) { val gzip=java.util.zip.GZIPOutputStream(output); context.assets.open("protection/domains.bin").use { it.copyTo(gzip) }; gzip.finish() }
            else { val gzip=java.util.zip.GZIPOutputStream(output); val data=DataOutputStream(gzip.buffered(65536))
                data.writeInt(0x4d444e31); data.writeInt(table.blocked.size); data.writeInt(table.allowed.size)
                table.blocked.forEach(data::writeLong); table.allowed.forEach(data::writeLong); data.flush(); gzip.finish() }
            atomic.finishWrite(output)
        } catch(error: Exception) { atomic.failWrite(output); throw error }
        catch(error: OutOfMemoryError) { atomic.failWrite(output); throw error }
    }
    fun blocks(request: FilterRequest): Boolean = verdict(request).blocked

    fun verdict(request: FilterRequest, respectSiteExceptions: Boolean = true): Verdict {
        if (respectSiteExceptions && preferences?.siteAllowed(request.documentHost) == true) return Verdict(false)
        val base=FilterRepository.advanced; val custom=FilterRepository.custom
        val contextual=RuleDecision.stronger(base?.decision(request),custom?.decision(request))
        // DNS-style domain lists describe hosts, not new windows; popups follow `$popup` rules only.
        val host=if(request.type==ResourceType.POPUP) null else domainDecision(request.host)
        val final=RuleDecision.stronger(contextual,host)
        if(final?.blocked!=true) return Verdict(false)
        val redirect=final.redirect ?: custom?.redirectRule(request) ?: base?.redirectRule(request) ?: Surrogates.fallback(request.url,request.type)
        return Verdict(true,redirect?.takeIf(RedirectResources::has))
    }

    /** A new window is refused when a `$popup` rule names it or its address is blocked as a page. */
    fun popupBlocked(url: String,opener: String)=
        verdict(FilterRequest(url,opener,ResourceType.POPUP)).blocked || verdict(FilterRequest(url,opener,ResourceType.DOCUMENT)).blocked

    /** [PageFlags] for a document: list exceptions plus the user's own site exceptions. */
    fun pageFlags(url: String, respectSiteExceptions: Boolean = true): Int {
        if (respectSiteExceptions && preferences?.siteAllowed(FilterRequest(url).host) == true) return PageFlags.ALL
        synchronized(flagCache) { flagCache[url]?.let { return it } }
        val flags = (FilterRepository.advanced?.pageFlags(url) ?: 0) or (FilterRepository.custom?.pageFlags(url) ?: 0)
        synchronized(flagCache) { flagCache[url]=flags }
        return flags
    }
    fun clearCaches() { synchronized(flagCache) { flagCache.clear() } }

    private fun content(request: FilterRequest, kind: ContentKind, respectSiteExceptions: Boolean = true): List<String> {
        if (pageFlags(request.documentUrl, respectSiteExceptions) and (PageFlags.DOCUMENT or PageFlags.CONTENT) != 0)
            return emptyList()
        return ((FilterRepository.advanced?.content(request,kind) ?: emptyList())+
            (FilterRepository.custom?.content(request,kind) ?: emptyList())).distinct()
    }

    fun jsonPrune(url: String, page: String, respectSiteExceptions: Boolean = true): List<String> =
        content(FilterRequest(url,page,ResourceType.XMLHTTPREQUEST), ContentKind.JSONPRUNE, respectSiteExceptions)
    fun hasJsonPrune(page: String)=FilterRepository.advanced?.hasContentFor(page,ContentKind.JSONPRUNE)==true || FilterRepository.custom?.hasContentFor(page,ContentKind.JSONPRUNE)==true
    fun replaceRules(request: FilterRequest): List<Triple<String,String,String>> = content(request,ContentKind.REPLACE).mapNotNull(RequestRules::replaceParts)

    /** HLS media playlist without its ad segments (cue markers, `$hls` rules, blocked hosts), or null to keep it. */
    fun prunePlaylist(text: String, url: String, page: String, respectSiteExceptions: Boolean = true): String? {
        if (pageFlags(page, respectSiteExceptions) and (PageFlags.DOCUMENT or PageFlags.CONTENT) != 0) return null
        val rules = content(FilterRequest(url,page,ResourceType.XMLHTTPREQUEST), ContentKind.HLS, respectSiteExceptions)
            .mapNotNull(HlsPruner::rule)
        return HlsPruner.prune(text, url, rules) { segment ->
            verdict(FilterRequest(segment,page,ResourceType.MEDIA), respectSiteExceptions).blocked
        }?.text
    }
    private fun domainDecision(value: String): RuleDecision? {
        val normalized=DomainTable.normalizeHost(value)
        val table=rules
        table.offline?.let { return it.decision(normalized) ?: if(builtIn.any { normalized==it || normalized.endsWith(".$it") }) RuleDecision(true,1) else null }
        var block=false; var host=normalized
        while(host.isNotEmpty()) {
            val key=DomainTable.hash(host)
            // Any matching exception wins, including a permitted child of a blocked parent.
            if(table.allowed.binarySearch(key)>=0) return RuleDecision(false,2)
            if(host in builtIn || table.blocked.binarySearch(key)>=0) block=true
            val at=host.indexOf('.'); if(at<0) break; host=host.substring(at+1)
        }
        return if(block) RuleDecision(true,1) else null
    }

    private fun parse(lines: Sequence<String>): DnsRules {
        val blocked = Longs()
        val allowed = Longs()
        val disabledBlocks = HashSet<Long>()
        val disabledAllows = HashSet<Long>()
        for (line in lines) {
            val m = rule.matchEntire(line.trim()) ?: continue
            val options = m.groupValues[3]
            // This host matcher has no request-type, document, party or DNS context.
            // Unsupported modifiers must never become unconditional blocks or exceptions.
            if (options.isNotEmpty() && options != "badfilter") continue
            val key = DomainTable.hash(m.groupValues[2])
            val exception = m.groupValues[1].isNotEmpty()
            if (options == "badfilter") {
                (if (exception) disabledAllows else disabledBlocks).add(key)
            } else if (exception) allowed.add(key) else blocked.add(key)
        }
        return DnsRules(blocked.sortedWithout(disabledBlocks),allowed.sortedWithout(disabledAllows))
    }

    private class Longs {
        private var data = LongArray(1 shl 16)
        private var n = 0

        fun add(v: Long) {
            if (n == data.size) data = data.copyOf(n * 2)
            data[n++] = v
        }

        fun sortedWithout(disabled: Set<Long>): LongArray {
            java.util.Arrays.sort(data,0,n)
            var kept=0
            for(index in 0 until n) {
                val value=data[index]
                if((kept==0 || value!=data[kept-1]) && (disabled.isEmpty() || value !in disabled)) data[kept++]=value
            }
            return data.copyOf(kept)
        }
    }
}
