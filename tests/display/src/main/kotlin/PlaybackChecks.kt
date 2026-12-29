import app.momiji.tv.MediaCatalog
import app.momiji.tv.MediaOrigin
import app.momiji.tv.PlaybackHandoff
import app.momiji.tv.PlaybackIdentity
import app.momiji.tv.PlaybackScopePolicy
import app.momiji.tv.PlaybackScopePolicy.HomeState
import app.momiji.tv.PlaybackScopePolicy.Snapshot

fun playbackChecks(test: (String, () -> Unit) -> Unit) {
    test("new_episode_survives_full_stream_catalog") {
        val catalog = MediaCatalog()
        repeat(40) { catalog.capture("https://cdn.example/old/$it/master.m3u8") }
        val current = "https://cdn.example/current/master.m3u8?signature=new"
        catalog.capture(current)
        catalog.capture("https://cdn.example/current/index-f1-v1-a1.m3u8")
        check(catalog.snapshot().first().url == current)
        check(catalog.snapshot().size <= 12)
    }
    test("refreshed_signature_replaces_old_stream_without_stripping_query") {
        val catalog = MediaCatalog()
        val url = "https://cdn.example/episode/master.m3u8"
        catalog.capture("$url?token=old")
        catalog.capture("$url?token=new", mapOf("referer" to "https://player.example/episode"))
        check(catalog.snapshot().single().url == "$url?token=new")
        check(catalog.snapshot().single().referer == "https://player.example/episode")
    }
    test("episodes_with_the_same_path_keep_independent_signed_urls") {
        val catalog = MediaCatalog()
        val base = "https://cdn.example/stream.m3u8"
        catalog.capture("$base?episode=1&token=old", mapOf("Referer" to "https://watch.example/1"))
        catalog.capture("$base?episode=2&token=old")
        catalog.capture("$base?token=new&episode=1")
        val streams = catalog.snapshot()
        check(streams.map { it.url } == listOf("$base?token=new&episode=1", "$base?episode=2&token=old"))
        check(streams.first().referer == "https://watch.example/1")
        check(streams.map { it.label.substringBefore(" ·") } == listOf("Эпизод 1", "Эпизод 2"))
    }
    test("ambiguous_stream_labels_are_numbered_without_exposing_query_values") {
        val catalog = MediaCatalog()
        val url = "https://cdn.example/stream.m3u8"
        catalog.capture("$url?season=1&ep=03&token=private")
        check(catalog.snapshot().single().label == "HLS · cdn.example · stream.m3u8")
        catalog.capture("$url?season=2&ep=3")
        catalog.capture("$url?episode=private")
        catalog.capture("$url?ref=private")
        val entries = catalog.snapshot()
        check(entries.map { it.label }.distinct().size == 4)
        check(entries.all { "private" !in it.label })
        check(entries.filter { "season=" in it.url }.all { "Эпизод 3" in it.label })
        check(entries.filter { "season=" !in it.url }.all { it.label.startsWith("Поток ") })
    }
    test("current_adaptive_playlist_precedes_quality_variant_and_previous_episode") {
        val catalog = MediaCatalog()
        catalog.capture("https://cdn.example/previous/master.m3u8")
        catalog.capture("https://cdn.example/current/master.m3u8")
        catalog.capture("https://cdn.example/current/index-f3-v1-a1.m3u8")
        check(catalog.snapshot().first().url == "https://cdn.example/current/master.m3u8")
        catalog.clear()
        check(catalog.snapshot().isEmpty())
    }
    test("segments_and_invalid_sources_do_not_replace_playable_streams") {
        val catalog = MediaCatalog()
        listOf("blob:https://player.example/123", "https://cdn.example/seg-1.ts", "file:///movie.mp4",
            "https://bad host/master.m3u8", "https://cdn.example/" + "x".repeat(8193)).forEach { catalog.capture(it) }
        check(catalog.snapshot().isEmpty())
    }
    test("extensionless_manifests_use_canonical_mime_and_survive_untyped_reports") {
        val catalog = MediaCatalog()
        val hls = "https://cdn.example/start?episode=2&sig=secret"
        val dash = "https://cdn.example/manifest"
        catalog.capture(hls)
        catalog.capture(dash, mimeType = "application/dash+xml-invalid")
        check(catalog.snapshot().isEmpty())
        catalog.capture(hls, direct = true, mimeType = " Application/Vnd.Apple.MpegURL ; charset=UTF-8")
        catalog.capture(hls, direct = true)
        catalog.capture(dash, mimeType = "application/dash+xml")
        catalog.capture("https://cdn.example/video.M3U8")
        catalog.capture("https://cdn.example/video.mpd")
        val types = catalog.snapshot().associate { it.url to it.mimeType }
        check(types[hls] == "application/x-mpegURL" && types[dash] == "application/dash+xml")
        check(types["https://cdn.example/video.M3U8"] == types[hls])
        check(types["https://cdn.example/video.mpd"] == types[dash])
        check(catalog.snapshot().none { "secret" in it.label })
    }
    test("video_observation_requires_exact_network_destination_and_expires_with_page") {
        val catalog = MediaCatalog()
        val url = "https://cdn.example/watch?token=fresh"
        val video = mapOf("sec-FETCH-dest" to "Video")
        catalog.capture(url, video, direct = true)
        catalog.capture(url, mapOf("Sec-Fetch-Dest" to "empty"))
        check(!catalog.observedVideo(url))
        catalog.capture(url, video)
        catalog.capture(url, direct = true)
        check(catalog.observedVideo(url))
        check(!catalog.observedVideo(url.replace("fresh", "other")))
        catalog.clear()
        check(!catalog.observedVideo(url))
        catalog.capture(url, video)
        check(catalog.snapshot().single().url == url)
        repeat(128) { catalog.capture("https://cdn.example/$it", video) }
        check(!catalog.observedVideo(url))
    }
    test("preferred_direct_source_wins_without_rolling_back_signed_request") {
        val catalog = MediaCatalog()
        val old = "https://cdn.example/play?episode=1&sig=old"
        val current = old.replace("old", "new")
        val other = "https://cdn.example/episode2/master.m3u8"
        catalog.capture(old, mimeType = "application/x-mpegURL")
        catalog.capture(current, mapOf("Referer" to "https://watch.example", "Sec-Fetch-Dest" to "video"))
        catalog.capture(old, mapOf("Sec-Fetch-Dest" to "video"))
        catalog.capture(other)
        check(catalog.snapshot(old).first().url == current)
        catalog.capture(old, direct = true)
        check(catalog.snapshot(old).first().url == old)
        check(catalog.snapshot(current).first().url == current)
        check(catalog.snapshot().map { it.url } == listOf(other, current))
        check(catalog.snapshot(old).first().mimeType == "application/x-mpegURL")
        check(catalog.snapshot(current).first().referer == "https://watch.example")
        catalog.clear()
        catalog.capture(old, mapOf("Sec-Fetch-Dest" to "video"))
        catalog.capture(current, direct = true, mimeType = "application/dash+xml")
        catalog.capture(current, direct = true)
        check(catalog.snapshot(current).single().mimeType == "application/dash+xml")
        check(!catalog.observedVideo(current))
    }
    test("quality_flood_preserves_master_other_episodes_and_explicit_rendition") {
        val catalog = MediaCatalog()
        val base = "https://cdn.example/show"
        val master = "$base/master.m3u8?episode=3"
        val previous = "$base/master.m3u8?episode=2"
        catalog.capture(previous)
        catalog.capture(master)
        repeat(50) { catalog.capture("$base/index-f$it-v1-a1.m3u8?episode=3") }
        val choice = "$base/720p/index.m3u8?episode=3"
        catalog.capture(choice)
        catalog.capture("$master&quality=1080p")
        check(catalog.snapshot().take(2).map { it.url } == listOf(master, previous))
        check(catalog.snapshot().size <= 4)
        check(catalog.snapshot(choice).first().url == choice)
        check(catalog.snapshot(choice).any { it.url == master })
    }
    test("noise_and_credentials_are_rejected_even_for_direct_video_sources") {
        val catalog = MediaCatalog()
        val noise = listOf("https://user:pass@cdn.example/video.mp4", "https://ads.example/video.mp4") +
            listOf("ads/master.m3u8", "pre-roll/movie.mp4", "video-teaser.mp4", "preview/clip.webm",
                "movie.mp4?type=trailer", "muted.mp4", "thumbnails/small.mp4", "sprite.mp4",
                "init.mp4", "seg001.mp4", "chunk-01.mp4", "segment.12.ts", "part.m4s", "audio/en.m3u8",
                "index-f2-a1.m3u8", "sound.m4a", "poster.jpg", "captions.vtt").map { "https://cdn.example/$it" }
        for (url in noise) {
            catalog.capture(url, direct = true)
            catalog.capture(url, mapOf("Sec-Fetch-Dest" to "video"))
            check(!catalog.observedVideo(url))
        }
        catalog.capture("https://cdn.example/stream", direct = true, mimeType = "audio/mp4")
        check(catalog.snapshot().isEmpty())
        val movies = listOf("https://cdn.example/adventure/leads.MKV?token=preview",
            "https://cdn.example/initial/Movie.mov", "https://cdn.example/playlist-f1-v1-a1.m3u8")
        movies.forEach { catalog.capture(it) }
        check(catalog.snapshot().map { it.url }.toSet() == movies.toSet())
    }
    test("native_credentials_are_limited_to_the_exact_https_origin") {
        val origin = MediaOrigin.https("https://Video.example/watch")
        check(origin != null)
        check(origin == MediaOrigin.https("https://video.example:443/live/master.m3u8"))
        check(origin != MediaOrigin.https("https://video.example:8443/live/master.m3u8"))
        check(origin != MediaOrigin.https("https://cdn.video.example/live/master.m3u8"))
        check(MediaOrigin.https("http://video.example/live/master.m3u8") == null)
        check(MediaOrigin.https("https://video.example@elsewhere.example/live/master.m3u8") == null)
    }
    test("browser_timestamp_only_applies_to_matching_episode_duration") {
        check(PlaybackHandoff.position(560_000, 1_487_200, 1_487_180) == 560_000L)
        check(PlaybackHandoff.position(0, 1_487_200, 1_487_180) == 0L)
        check(PlaybackHandoff.position(10_000, 30_000, 1_487_200) == null)
        check(PlaybackHandoff.position(-1, 1_487_200, 1_487_200) == null)
        check(PlaybackHandoff.position(1_487_200, 1_487_200, 1_487_200) == null)
        check(PlaybackHandoff.position(560_000, 1_487_200, -1) == null)
    }
    val page = "https://watch.example/show"
    val ep1 = "https://video.example/master.m3u8?season=1&episode=1&token=old"
    val ep2 = ep1.replace("episode=1", "episode=2")
    val refreshed = ep1.replace("token=old", "signature=new&expires=900")
    test("content_keys_hide_temporary_signatures_and_preserve_episode_season_and_unknown_fields") {
        val first = PlaybackIdentity.id(ep1)
        check(first.matches(Regex("[a-f0-9]{64}")))
        check(first == PlaybackIdentity.id(refreshed))
        check(first == PlaybackIdentity.id("$refreshed&X-Amz-Signature=signed&X-Amz-Date=today"))
        check(first != PlaybackIdentity.id(ep2))
        check(first != PlaybackIdentity.id(ep1.replace("season=1", "season=2")))
        check(first != PlaybackIdentity.id("$ep1&language=ja"))
        val catalog = MediaCatalog()
        catalog.capture(ep1); catalog.capture(ep2); catalog.capture(refreshed)
        check(catalog.snapshot().map { it.contentId } == listOf(first, PlaybackIdentity.id(ep2)))
        check(catalog.snapshot().first().label.startsWith("Сезон 1 · Эпизод 1"))
    }
    test("starting_web_player_cannot_erase_a_bookmark_or_override_home_continue") {
        val saved = 1_920_456L
        fun start(web: Long, home: Boolean = false) =
            PlaybackHandoff.start(saved, 4_000_000, home, ep1, ep1, 1, web, 4_000_000)
        check(start(0) == saved && start(4_000) == saved && start(39_000) == saved)
        check(start(2_200_000, home = true) == saved)
        check(start(2_200_000) == 2_200_000L)
        check(!PlaybackHandoff.shouldSave(0, false) && !PlaybackHandoff.shouldSave(9_999, false))
        check(PlaybackHandoff.shouldSave(3_000, true) && PlaybackHandoff.shouldSave(10_000, false))
    }
    test("equal_duration_never_transfers_between_distinct_known_sources") {
        fun start(source: String?, choices: Int, duration: Long = 1_800_000) =
            PlaybackHandoff.start(0, 1_800_000, false, ep1, source, choices, 300_000, duration)
        check(start(ep2, 1) == 0L && start(ep2, 2) == 0L)
        check(start(null, 2) == 0L && start("", 1) == 300_000L)
        check(start(ep1, 2) == 300_000L && start(refreshed, 2) == 300_000L)
        check(start(ep1, 1, 1_806_000) == 0L)
    }
    test("stream_picker_keeps_the_selected_episode_when_signatures_rotate_or_the_page_changes") {
        fun point(active: String?, vararg positions: String) =
            PlaybackHandoff.point(ep1, active, positions.toList()) { it }
        check(point(ep2, refreshed) == refreshed)
        check(point(refreshed, ep1) == ep1)
        check(point(ep2, ep2) == null && point(ep2) == null)
        check(point("", ep2) == null && point("") == "")
        check(point(null, ep1, ep2) == ep1)
    }
    test("standalone_progress_survives_signature_changes_and_old_scope_migration") {
        val policy = PlaybackScopePolicy
        fun restore(saved: Snapshot, source: String) =
            policy.decide(policy.request(saved, page), saved, source, page, HomeState.ABSENT, null, null)
        val modern = Snapshot(policy.standaloneScope(ep1), null, null, 300_000)
        check(restore(modern, refreshed).restorePosition && !restore(modern, ep2).restorePosition)
        check("token" !in modern.scope.orEmpty())
        val legacy = Snapshot("standalone|$ep1", null, null, 300_000)
        check(restore(legacy, ep1).restorePosition && !restore(legacy, ep2).restorePosition)
    }
    test("missing_home_or_a_new_profile_cannot_receive_a_captured_session") {
        val policy = PlaybackScopePolicy
        val saved = Snapshot(policy.profileScope("alice", page), "alice", page, 300_000)
        val request = policy.request(saved, page)
        fun decide(home: HomeState, profile: String?) =
            policy.decide(request, saved, ep1, page, home, profile, page)
        check(decide(HomeState.AVAILABLE,"alice").restorePosition)
        for (decision in listOf(decide(HomeState.AVAILABLE,"bob"), decide(HomeState.ABSENT,null),
            decide(HomeState.UNAVAILABLE,null))) {
            check(!decision.restorePosition && !decision.useSession && decision.localKey == null)
        }
    }
}
