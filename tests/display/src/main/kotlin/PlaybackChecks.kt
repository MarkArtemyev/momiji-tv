import app.momiji.tv.MediaCatalog
import app.momiji.tv.MediaOrigin
import app.momiji.tv.PlaybackHandoff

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
}
