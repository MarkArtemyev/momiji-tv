import app.momiji.tv.PlayerPreferencePolicy as Pref
import app.momiji.tv.PlayerPreferencePolicy.Kind

fun playerPreferenceChecks(test: (String, () -> Unit) -> Unit) {
    val page = "https://watch.test/season/1?token=private"
    test("track_preferences_use_site_and_verified_profile_only") {
        val key = checkNotNull(Pref.siteKey(page, "main", false))
        check(key.matches(Regex("[a-f0-9]{64}")))
        check(key == Pref.siteKey("https://WATCH.test:443/episode/2", "main", false))
        check(key != Pref.siteKey(page, "child", false))
        check(key != Pref.siteKey(page, null, true))
        check(key != Pref.siteKey("https://other.test/", "main", false))
        check(key != Pref.siteKey("https://watch.test:8443/", "main", false))
        check(key != Pref.siteKey("http://watch.test/", "main", false))
    }
    test("track_preferences_fail_closed_if_home_is_unavailable") {
        check(Pref.siteKey(page, null, false) == null)
        check(Pref.siteKey(page, "main", true) == null)
        check(Pref.siteKey(page, "bad|profile", false) == null)
        check(Pref.siteKey("https://user:secret@example.org", "main", false) == null)
        check(Pref.siteKey("content://file", null, true) == null)
        check(Pref.siteKey(null, "main", false) == null)
    }
    test("track_quality_matches_height_then_frame_rate_and_bitrate") {
        val preferred = checkNotNull(Pref.video(1080, 5_000_000, 23.976f))
        val sd = Pref.video(480, 700_000, 24f)
        val fast = Pref.video(1080, 5_000_000, 60f)
        val low = Pref.video(1080, 1_500_000, 24f)
        val near = Pref.video(1080, 4_600_000, 24f)
        check(Pref.choose(Kind.VIDEO, preferred, listOf(sd, fast, near, low)) == 2)
        check(Pref.choose(Kind.VIDEO, preferred, listOf(sd, fast)) == 1)
        check(Pref.choose(Kind.VIDEO, preferred, listOf(sd, null)) == null)
        check(Pref.video(-1, -1, Float.NaN) == null)
    }
    test("native_audio_never_substitutes_another_dub_or_commentary") {
        val preferred = checkNotNull(Pref.language(Kind.AUDIO, "ru-RU", "Дубляж A", 0, false, 2))
        val other = Pref.language(Kind.AUDIO, "ru-RU", "Дубляж B", 0, false, 2)
        val commentary = Pref.language(Kind.AUDIO, "ru-RU", "Дубляж A", 8, false, 2)
        val surround = Pref.language(Kind.AUDIO, "ru-RU", "Дубляж A", 0, false, 6)
        val again = Pref.language(Kind.AUDIO, "ru_RU", "  дубляж   A ", 0, false, 2)
        check(Pref.choose(Kind.AUDIO, preferred, listOf(other, commentary, surround)) == null)
        check(Pref.choose(Kind.AUDIO, preferred, listOf(again, other)) == 0)
        check(Pref.choose(Kind.AUDIO, preferred, listOf(again, again)) == null)
        check(Pref.language(Kind.AUDIO, "und", "Track 3", 0, false) == null)
    }
    test("forced_captions_full_subtitles_and_disabled_remain_distinct") {
        val full = checkNotNull(Pref.language(Kind.TEXT, "ru", null, 0, false))
        val forced = Pref.language(Kind.TEXT, "ru", null, 0, true)
        check(Pref.choose(Kind.TEXT, full, listOf(forced, full)) == 1)
        check(Pref.choose(Kind.TEXT, full, listOf(forced)) == null)
        check(Pref.choose(Kind.TEXT, Pref.subtitlesOff, listOf(full, forced)) == null)
    }
}
