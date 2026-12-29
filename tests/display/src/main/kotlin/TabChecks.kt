import app.momiji.tv.BrowserPage
import app.momiji.tv.BrowserTabs

fun tabChecks(test: (String, () -> Unit) -> Unit) {
    fun page(n: Int) = BrowserPage("Series $n", "https://example.test/video/$n", n * 100)
    test("a_new_tab_preserves_the_previous_document_and_scroll") {
        val tabs = BrowserTabs()
        tabs.open(page(1))
        tabs.open(page(2))
        tabs.begin()
        tabs.open(page(3))
        check(tabs.entries == listOf(page(3), page(2)))
        tabs.select(page(2))
        check(tabs.active?.scroll == 200 && tabs.last == page(2))
        tabs.open(page(2).copy(scroll = 375))
        check(tabs.entries.map { it.scroll } == listOf(375, 300))
    }
    test("cold_start_and_close_never_reopen_forgotten_pages") {
        val tabs = BrowserTabs(listOf(page(1), page(2)))
        check(tabs.active == null && tabs.last == page(1))
        tabs.select(page(1))
        tabs.forget(page(1).url)
        tabs.select(page(1))
        check(tabs.active == null && tabs.last == page(2))
        tabs.forget(page(2).url)
        check(BrowserTabs(tabs.entries).last == null)
    }
    test("tabs_are_bounded_and_are_independent_between_profiles") {
        val liked = BrowserTabs((1..12).map(::page))
        val other = BrowserTabs()
        check(liked.entries.size == BrowserTabs.LIMIT)
        other.open(page(12))
        check(page(12) !in liked.entries)
        check(other.entries == listOf(page(12)))
    }
}
