import app.momiji.net.SiteRouting

fun siteRoutingChecks(test: (String, () -> Unit) -> Unit) = with(SiteRouting) {
    test("routing_normalizes_domains_and_rejects_non_hosts") {
        check(normalize("  WWW.YouTube.COM. ") == "www.youtube.com")
        check(normalize("Пример。РФ.") == "xn--e1afmkfd.xn--p1ai")
        check(normalize("XN--E1AFMKFD.XN--P1AI") == normalize("пример.рф"))
        for (bad in listOf("", ".", "a..ru", "x.ru..", ".vk.com", "-x.com", "a".repeat(64) + ".com",
            "https://youtube.com", "a@youtube.com", "youtu.be/watch", "*.com", "x.ru:80", "a b", "[::1]:9",
            "1111:2222:3333", "ab:::1", "::ffff:999.2.0.1", "192.168.1.300")) {
            check(normalize(bad).isEmpty()) { bad }
            check(!useTunnel(bad, "ALL")) { bad }
        }
    }
    test("routing_youtube_video_thumbnails_and_api_without_other_google_services") {
        for (host in listOf("YOUTUBE.COM.", "www.youtube.com", "music.youtube.com", "youtu.be", "yt.be",
            "www.youtube-nocookie.com", "www.youtubekids.com", "youtubeeducation.com", "youtube.ru", "www.youtube.co.uk",
            "rr2---sn-abc.googlevideo.com", "i.ytimg.com", "i9.ytimg.com", "s.ytimg.com", "yt3.ggpht.com",
            "yt3.googleusercontent.com", "youtube.googleapis.com", "youtubei.googleapis.com",
            "youtubeembeddedplayer.googleapis.com", "youtube-ui.l.google.com")) {
            check(isYouTube(host) && useTunnel(host, "YOUTUBE")) { host }
        }
        for (host in listOf("google.com", "mail.google.com", "play.google.com", "googleapis.com",
            "storage.googleapis.com", "fonts.gstatic.com", "ggpht.com", "lh3.googleusercontent.com",
            "notyoutube.com", "fakegooglevideo.com", "i.ytimg.com.other.org", "youtube.com.example",
            "youtubei.googleapis.com.ru", "уoutube.com", "youtube.com@other.test")) {
            check(!isYouTube(host) && !useTunnel(host, "YOUTUBE")) { host }
        }
    }
    test("routing_russian_suffixes_and_known_services_are_label_bounded") {
        for (host in listOf("shop.ru", "a.b.SU.", "пример.РФ", "xn--e1afmkfd.xn--p1ai", "регион.рус",
            "город.москва", "книги.дети", "site.tatar", "city.moscow", "go.yandex", "mail.yandex.com",
            "cdn.yandex.net", "yastatic.net", "disk.yadi.sk", "m.vk.com", "sun9.userapi.com",
            "cdn.vkuservideo.net", "vk.me", "cdn1.ozonusercontent.com", "www.ozon.com",
            "images.wbstatic.net", "okko.tv", "premier.one")) {
            check(isRussian(host) && !useTunnel(host, "EXCEPT_RU")) { host }
            check(useTunnel(host, "ALL")) { host }
        }
        for (host in listOf("example.ru.com", "ru.example.com", "other-vk.com", "fakeozon.com",
            "vk.com.example.org", "yandex.net.example", "страница.бел", "приклад.укр", "пример.com",
            "xn--p1ai.com", "example.su.org", "youtube.com", "example.com", "фильм.онлайн", "блог.сайт")) {
            check(!isRussian(host) && useTunnel(host, "EXCEPT_RU")) { host }
        }
    }
    test("routing_lan_ipv4_ipv6_and_local_names_are_direct_only_in_split_scopes") {
        for (host in listOf("printer", "localhost", "media.localhost", "box.local", "tv.lan", "router.home.arpa",
            "10.1.2.3", "127.0.0.2", "0.0.0.0", "100.64.10.2", "100.127.255.254", "169.254.1.2",
            "172.16.0.1", "172.31.255.254", "192.168.0.2", "224.0.0.251", "::", "[::1]", "0:0:0:0:0:0:0:1",
            "fe80::1%wlan0", "[febf::2]", "fc00::42", "fd98::17", "ff02::1", "::ffff:127.0.0.1",
            "[::ffff:c0a8:1201]")) {
            check(isLocal(host) && !useTunnel(host, "EXCEPT_RU") && !useTunnel(host, "YOUTUBE")) { host }
            check(useTunnel(host, "ALL")) { host }
        }
        for (host in listOf("localhost.example.org", "lan.test", "192.168.0.1.example",
            "100.63.0.1", "100.128.0.1", "172.15.0.1", "172.32.0.1", "192.169.1.1",
            "8.8.8.8", "::ffff:8.8.8.8", "[2606:4700:4700::1111]", "2001:db8::5")) {
            check(!isLocal(host) && useTunnel(host, "EXCEPT_RU")) { host }
        }
    }
    test("routing_explicit_direct_exclusions_win_for_every_scope") {
        val direct = setOf("YouTube.COM.", "Пример.COM", "8.8.8.8", "::1", "2001:db8::1", "googlevideo.com")
        for (scope in listOf("ALL", "YOUTUBE", "EXCEPT_RU")) {
            for (host in listOf("youtube.com", "m.youtube.com", "s.xn--e1afmkfd.com", "a.googlevideo.com",
                "8.8.8.8", "::ffff:8.8.8.8", "[::1]", "2001:0db8:0000:0:0:0:0:1")) {
                check(!useTunnel(host, scope, direct)) { "$scope $host" }
            }
            check(useTunnel("ytimg.com", scope, direct))
        }
        check(useTunnel("notyoutube.com", "ALL", direct))
        check(useTunnel("example.8.8.8.8", "ALL", direct))
        check(!useTunnel("www.youtube.com", "YOUTUBE", setOf("youtube.com")))
        check(useTunnel("other.youtube.com", "YOUTUBE", setOf("www.youtube.com")))
        check(useTunnel("youtube.com", "ALL", setOf("", "*.com", "http://youtube.com")))
        check(!useTunnel("youtube.com", "UNKNOWN"))
    }
}
