import app.momiji.tv.MediaCatalog
import app.momiji.tv.MovieRadar
import app.momiji.tv.MovieRadar.Action

fun movieChecks(test: (String, () -> Unit) -> Unit) {
    val movie = MediaCatalog.Stream("https://media.example/watch?id=25", null, "Movie")
    val next = movie.copy(url = "https://media.example/watch?id=26")
    val current = MovieRadar.Video(movie.url, 1500.0, 10.0, 0.45, playing = true,
        eligible = true, confident = true, userSelected = true, protectedContent = false)

    fun second(video: MovieRadar.Video, auto: Boolean = false, input: Boolean = false,
               observed: Boolean = true): Action {
        val radar = MovieRadar()
        if (input) radar.interacted(500)
        check(radar.sample(video, movie, 1000, auto, observed) == Action.NONE)
        return radar.sample(video.copy(position = video.position + 2), movie, 3000, auto, observed)
    }
    test("offer_only_for_a_stable_visible_movie") {
        check(second(current) == Action.OFFER)
        for (reject in listOf(current.copy(duration = 20.0), current.copy(duration = 299.9),
            current.copy(duration = Double.POSITIVE_INFINITY), current.copy(duration = 0.0),
            current.copy(position = Double.NaN), current.copy(position = 1500.0),
            current.copy(playing = false), current.copy(area = 0.09), current.copy(confident = false),
            current.copy(eligible = false), current.copy(protectedContent = true),
            current.copy(source = ""), current.copy(source = next.url))) {
            check(second(reject, auto = true, input = true) == Action.NONE)
        }
    }
    test("late_home_authorization_rechecks_only_the_selected_movie") {
        val radar = MovieRadar()
        radar.handled(movie)
        radar.handled(next)
        radar.reconsider(movie.contentId)
        check(radar.sample(current, movie, 1000, false, false) == Action.NONE)
        check(radar.sample(current.copy(position=12.0), movie, 3000, false, false) == Action.OFFER)
        // A canceled handoff must not consume the next valid sample.
        check(radar.sample(current.copy(position=14.0), movie, 5000, false, false) == Action.OFFER)
        radar.handled(movie)
        check(radar.sample(current.copy(position=16.0), movie, 7000, false, false) == Action.NONE)
        val other = current.copy(source=next.url)
        radar.sample(other, next, 9000, false, false)
        check(radar.sample(other.copy(position=12.0), next, 11000, false, false) == Action.NONE)
    }
    test("auto_requires_opt_in_device_action_selection_and_exact_request") {
        check(second(current, auto = true, input = true) == Action.START)
        check(second(current, auto = false, input = true) == Action.OFFER)
        check(second(current, auto = true, input = false) == Action.OFFER)
        check(second(current.copy(userSelected = false), auto = true, input = true) == Action.OFFER)
        check(second(current, auto = true, input = true, observed = false) == Action.OFFER)
        val radar = MovieRadar()
        radar.interacted(100)
        radar.sample(current, movie, 15000, true, true)
        check(radar.sample(current.copy(position = 12.0), movie, 17000, true, true) == Action.OFFER)
    }
    test("prefetch_stalls_and_seeks_do_not_trigger_an_offer") {
        val radar = MovieRadar()
        check(radar.sample(current, next, 0, true, true) == Action.NONE)
        check(radar.sample(current, movie, 2000, true, true) == Action.NONE)
        check(radar.sample(current.copy(position = 1190.0), movie, 4000, true, true) == Action.NONE)
        check(radar.sample(current.copy(position = 10.0), movie, 6000, true, true) == Action.NONE)
        check(radar.sample(current.copy(position = 12.0), movie, 16000, true, true) == Action.NONE)
    }
    test("native_return_does_not_loop_and_a_new_episode_can_be_offered") {
        val radar = MovieRadar()
        radar.handled(movie)
        radar.suspendSampling()
        check(radar.sample(current, movie, 2000, false, true) == Action.NONE)
        check(radar.sample(current.copy(position = 12.0), movie, 4000, false, true) == Action.NONE)
        check(radar.sample(current.copy(source = next.url), next, 6000, false, true) == Action.NONE)
        check(radar.sample(current.copy(source = next.url, position = 12.0), next, 8000, false, true) == Action.OFFER)
        radar.reset()
        radar.sample(current, movie, 10000, false, true)
        check(radar.sample(current.copy(position = 12.0), movie, 12000, false, true) == Action.OFFER)
    }
    test("a_rotating_signature_does_not_repeat_a_movie_prompt") {
        val radar = MovieRadar()
        radar.handled(movie)
        val signed = movie.copy(url = movie.url + "&token=b")
        radar.sample(current.copy(source = signed.url), signed, 1000, false, true)
        check(radar.sample(current.copy(source = signed.url, position = 12.0), signed, 3000, false, true) == Action.NONE)
    }
}
