import app.momiji.home.media.CinemaLibrary
import app.momiji.home.media.CinemaLibrary.Section
import app.momiji.home.media.WatchRecord

fun cinemaChecks(test: (String, () -> Unit) -> Unit) {
    val pageId = "1".repeat(64)
    val one = "a".repeat(64)
    val two = "b".repeat(64)
    val first = WatchRecord("$pageId:$one", "main", "Чёрный лёд", "https://WWW.Film.Example/privatepath?token=secret#chapter",
        position = 900_000, duration = 3_600_000, updated = 100, completed = false)
    val second = first.copy(id = "$pageId:$two", updated = 200, completed = true)

    test("cinema_filters_profiles_and_invalid_durations_before_deduplication") {
        val other = first.copy(profileId = "other", title = "Другой фильм", completed = true)
        val rows = listOf(other, first.copy(duration = 0), first, second.copy(duration = -1))
        val main = CinemaLibrary("main", rows)
        check(main.recent.single().record == first && main.watched.isEmpty())
        check(main.find(query = "Другой").isEmpty())
        check(CinemaLibrary("other", rows).watched.single().record == other)
        check(CinemaLibrary("missing", rows).find().isEmpty())
    }
    test("cinema_search_matches_title_and_site_words_without_private_url_parts") {
        val film = first.copy(id = pageId, title = "Далекие звезды")
        val library = CinemaLibrary("main", listOf(first, film))
        check(library.recent.all { it.site == "film.example" })
        check(library.find(query = "  ЛЕД\t FILM.Example  черный ").single().record == first)
        check(library.find(query = "ЗВЁЗДЫ example").single().record == film)
        check(library.find(query = "лёд звезды").isEmpty())
        check(library.find(query = "  \n ") == library.recent)
        for (hidden in listOf("https", "www.", "privatepath", "token", "secret", "chapter", one, first.page))
            check(library.find(query = hidden).isEmpty())
    }
    test("cinema_keeps_independent_episodes_on_one_page_and_filters_sections") {
        val library = CinemaLibrary("main", listOf(second, first, second.copy(completed = false, updated = 50)))
        check(library.find().map { it.record.contentId } == listOf(two, one))
        check(library.find(Section.WATCHED, "лед").single().record == second)
        check(library.find(Section.CONTINUE, "лёд").single().record == first)
        check(first.copy(id = pageId).contentId.isEmpty())
        check(library.watched.single().progress == 1f && library.continuing.single().progress == .25f)
        check(library.watched.single().record.position == first.position)
    }
    test("cinema_restore_matches_minimum_position_and_both_end_thresholds") {
        fun canRestore(position: Long, duration: Long) = second.copy(position = position, duration = duration).canRestore
        check(!first.canRestore && second.canRestore)
        check(!canRestore(9_999, 300_000) && canRestore(10_000, 300_000))
        check(canRestore(269_999, 300_000) && !canRestore(270_000, 300_000))
        check(canRestore(1_939_999, 2_000_000) && !canRestore(1_940_000, 2_000_000))
        check(!canRestore(299_999, 300_000) && !canRestore(300_000, 300_000))
    }
    test("cinema_time_rounds_remaining_minutes_up_and_shows_total_for_watched") {
        for ((ms, expected) in listOf(-1L to "0 мин", 0L to "0 мин", 1L to "1 мин", 60_000L to "1 мин",
            60_001L to "2 мин", 3_540_000L to "59 мин", 3_540_001L to "1 ч", 3_600_000L to "1 ч",
            3_600_001L to "1 ч 1 мин", 7_200_000L to "2 ч")) {
            check(CinemaLibrary.durationLabel(ms) == expected) { "duration: $ms" }
        }
        val library = CinemaLibrary("main", listOf(first, second))
        check(library.continuing.single().subtitle == "Осталось 45 мин")
        check(library.watched.single().subtitle.endsWith("1 ч"))
    }
    test("cinema_limit_preserves_the_first_200_unique_records_in_input_order") {
        val rows = (0..205).map { index ->
            first.copy(id = index.toString(16).padStart(64, '0'), updated = (index % 7).toLong(), completed = index % 2 == 0)
        }
        val input = listOf(rows.first().copy(profileId = "other"), rows.first(), rows.first().copy(title = "Старая запись")) + rows
        val library = CinemaLibrary("main", input)
        check(library.recent.map { it.record } == rows.take(200))
        check(library.watched.map { it.record } == rows.take(200).filter { it.completed })
        check(library.continuing.map { it.record } == rows.take(200).filterNot { it.completed })
    }
}
