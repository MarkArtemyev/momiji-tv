package app.momiji.tv

/** A suspended tab holds a document and scroll offset, never a second running WebView. */
data class BrowserPage(val title: String, val url: String, val scroll: Int = 0)

class BrowserTabs(saved: List<BrowserPage> = emptyList()) {
    private val pages = saved.take(LIMIT).toMutableList()
    var active: BrowserPage? = null
        private set
    val entries: List<BrowserPage> get() = pages.toList()
    val last: BrowserPage? get() = pages.firstOrNull()

    fun begin() { active = null }

    fun open(page: BrowserPage) {
        active?.let { pages.remove(it) }
        // Resuming a document from a cold start must not create another copy of that tab.
        pages.removeAll { it.url == page.url }
        pages.add(0, page)
        active = page
        if (pages.size > LIMIT) pages.removeAt(pages.lastIndex)
    }

    fun select(page: BrowserPage) {
        if (page !in pages) return
        begin()
        open(page)
    }

    fun forget(url: String) {
        pages.removeAll { it.url == url }
        if (active?.url == url) begin()
    }

    companion object { const val LIMIT = 8 }
}
