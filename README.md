<div align="center">

<img src="docs/images/banner.png" width="240" alt="Momiji TV">

# Momiji TV

Momiji Home is an Android TV launcher with local profiles and customizable layouts. Momiji Browser works with a TV remote and opens videos in a native player.

[![Build](https://github.com/MarkArtemyev/momiji-tv/actions/workflows/build.yml/badge.svg)](https://github.com/MarkArtemyev/momiji-tv/actions/workflows/build.yml)
![Android 8+](https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?logo=kotlin&logoColor=white)
[![License](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)
![Status](https://img.shields.io/badge/status-preview-e8a44d)

[Download preview](https://github.com/MarkArtemyev/momiji-tv/releases) · [Русский](README.ru.md) · [Build](docs/BUILDING.md) · [Controls](docs/CONTROLS.md) · [Roadmap](docs/ROADMAP.md)

</div>

<img src="docs/images/browser.png" width="100%" alt="Momiji Browser with search, website shortcuts and a fox overlooking a moonlit mountain village">

*Browser and Home 0.6.0 captured on a 1080p Android TV 14 emulator. Installed apps and available content vary by device.*

## One home, two companion apps

| Component | What it does | Version |
| --- | --- | --- |
| **Momiji Home** | TV launcher with seasonal scenes, avatars, saved movies and episode history | **0.7.0** |
| **Momiji Browser** | TV browser with native playback, a paired remote and optional WireGuard | **0.7.0** |
| **Network core** | Shared filtering, routing by hostname and optional encrypted DNS | Shared source |

These versions describe this source tree. Check the tag on the [download page](https://github.com/MarkArtemyev/momiji-tv/releases) for published builds.

Both apps can run independently. Install the pair to share network settings and resume native playback from Home. Companion access requires matching APK signatures.

## Make the home screen yours

![Momiji Home with app banners over the winter valley](docs/images/home.png)

- Arrange, rename and hide applications; build your own categories and favorites.
- Give each local profile its own layout, appearance, game shortcuts and playback history.
- Open **Кино** for up to 200 items per profile. Search by title, site, year or genre. **На потом** lists saved pages and **Сериалы** groups identified episodes by show and season. Hold OK on a card to change its status.
- **Времена года и освещение** can follow the calendar or keep a favorite scene. Choose winter and the snow effect for lit windows and chimney smoke.
- Choose card sizes, grid density, accent colors, fonts, corners and custom backgrounds.
- Keep app cards clean with centered icons and optional labels. Content titles stay readable.
- Choose a winter village, spring blossoms, a summer bay, autumn mountains or a personal wallpaper. Switching to a built-in scene preserves the imported image.
- Turn on snow, falling maple leaves, fireflies or stars, with per-profile speed, density and color controls.
- Tune a Mini-LED TV with presets for a dark room, a bright room and games. Home reads the panel's modes, HDR formats and brightness. It sets refresh rate, wide colour and HDR for its own window. After a one-time ADB grant, it also sets the system's frame-rate matching, HDR formats and ALLM. Each preset comes with a checklist for the TV's picture menu.
- Use a dedicated games view with gamepad detection and a shortcut to Bluetooth settings.
- Import and export layout settings without exporting history or account data.

Home uses Android Views and Canvas. Artwork loading is limited to visible cards, responses and caches are bounded, and background work is cancelled when the screen leaves the foreground. Low-RAM and reduced-motion settings are respected; atmospheric effects are off by default.

## Browse from the couch

The winter scene, icons and fonts are included in Browser. Choose **Заставка** to enjoy the valley without controls. Press OK or Back to return. For a still image, disable effects from **Меню → Ещё**.

- Use **Вкладки** to keep up to eight pages with one active WebView. Return to a saved page with **Продолжить**.
- Set the input mode, desktop view and image loading for individual sites. Manage recent pages via **История** and **Изменить**.
- Switch between element focus and a free cursor for websites that need mouse-style navigation.
- Start a film or episode on a website. When **Смотреть в Momiji** appears, press **Menu → OK** to continue in the Media3 player. The browser checks which video is actually playing before suggesting a switch.
- Enable automatic switching for the current website in **Меню → Ещё**. It is off by default. **Все найденные потоки** offers manual selection if the site has several sources.
- With Android's frame-rate matching set to Always, the native player switches the screen to the film's own rate (24, 23.976, 25, 50 Hz…). It measures the rate when the stream does not declare it and pauses while the screen changes mode.
- Continue native playback through a profile-scoped Home history.
- Pair a phone or computer over the local network for pointer, keyboard, search, playback and track controls.
- Open **Меню → Ещё → Смотреть позже** to save a page in Home. Pick an identified episode in Home to resume it in one press when the site loads a matching video. On an unfamiliar source, use the stream picker.
- Open **Обновления Momiji** from Home settings or Browser's **Ещё** menu to check for compatible versions on GitHub.
- Keep the normal HttpEngine path for native playback when custom routing is off, using HTTP/2 or HTTP/3 when supported by the device and server.

DRM stays in the website's player and may require granting protected playback to its HTTPS origin. Support depends on the device's WebView and the site's requirements. Opaque blob/MSE streams and some authenticated players also need the website's player. Local Home profiles do not switch website cookies or third-party service accounts.

## YouTube and split routing

![Android TV routing screen with YouTube on WireGuard and Yandex and VK going directly](docs/images/routes.png)

Open **Меню → Ещё → YouTube и VPN** in Browser. From Home, open **Настройки → Сеть и защита Momiji → YouTube и VPN** with Browser installed. The default connection is direct. Split routing requires an Android System WebView that supports proxy overrides.

For a quick start, choose **YouTube · без профиля**. This switches to TCP splitting for YouTube in Momiji and disconnects Momiji WireGuard if active. TCP splitting needs no VPN server and leaves your public IP visible. Results depend on the network. This mode does not affect the separate YouTube app.

For TCP splitting, your own SOCKS5 proxy or WireGuard, choose **Маршрут** to set which hosts use that connection.

| Route | Requests using the selected connection |
| --- | --- |
| **Только YouTube** | Known YouTube sites, embedded players, short links, APIs, thumbnails and video hosts. Other Google services stay direct. |
| **Россия напрямую** | Hosts outside known Russian zones and services, with local destinations kept direct. The list is offline and cannot determine server location. |
| **Все сайты** | All supported destinations, including local hosts, except manual exclusions. |

**Всегда напрямую** takes priority in all three modes. Enter up to 256 hostnames, one per line. Each entry covers its subdomains. Momiji checks each page and media host separately, so an embedded video may use a different route from its page.

**WireGuard requires a personal client profile and a server you provide.** Open **VPN WireGuard → Выбрать файл .conf**, import a standard single-peer profile, choose the route and select **Подключить VPN**. Approve the Android VPN prompt. This can replace another active VPN. Browser encrypts the stored profile on the TV with a key in Android Keystore.

The rules cover Momiji's browser, native player and companion Home artwork requests. You can also opt in to routing the entire supported Android YouTube app through WireGuard. Momiji's domain exceptions and ad filters do not apply inside that app. See [profile requirements, diagnostics and disconnect controls](docs/CONTROLS.md#wireguard) and [network privacy](PRIVACY.md#wireguard).

## Network & protection

Open **Меню → Ещё → Сеть и защита** in Browser to manage offline domain filtering, contextual URL rules, cosmetic hiding, custom rules, site exceptions, popups and third-party cookies.

The browser reads the AdGuard Base, Mobile Ads, Russian and Tracking Protection lists the way the AdGuard Chromium extension does, and runs AdGuard's own open-source page engines for them:

- **Scriptlets** (AdGuard Scriptlets, AdGuard `#%#//scriptlet` and uBO `##+js` syntax) run in every frame before page scripts, without eval, so strict-CSP sites are covered too.
- **Stand-ins instead of errors**: blocked ad SDKs, VAST/VMAP, clips and pixels are answered with AdGuard's no-op resources (`$redirect`, `$redirect-rule`, plus built-in fallbacks for IMA, GPT, AdSense and analytics), so players skip straight to the video.
- **Video ads**: HLS VOD playlists lose server-inserted ad segments (SCTE-35 cues, `$hls` rules, blocked ad hosts) in web players and in the native player; JSON player APIs are cleaned with `$jsonprune`, and `$replace` rewrites VAST and scripts.
- **Popups and popunders**: `$popup` rules, plus a confirmation before a script on another site may replace the page.
- **Hiding**: element hiding, ExtendedCss (`:has-text`, `:upward`, `:remove`...), CSS injection, and the 14k generic selectors applied only for classes and ids a page really uses.

Filtering is on by default. **Адрес SOCKS5** sets the address of a running proxy such as ByeDPI. **DNS вне туннеля** offers system DNS or optional DNS over HTTPS through Cloudflare or Google. In WireGuard mode, tunneled connections use the profile's DNS and direct connections use the TV network's DNS.

TCP splitting changes the initial HTTPS send pattern without decrypting traffic. It cannot increase your bandwidth or guarantee access over networks with IP or protocol restrictions. Ads embedded in a live stream without markers can remain.

<details>
<summary><strong>See network settings</strong></summary>

<img src="docs/images/network.png" width="100%" alt="Shared Momiji network settings with ad filtering, exceptions, TCP routing and DNS options">

</details>

## Try the preview

1. Download both APKs from [Releases](https://github.com/MarkArtemyev/momiji-tv/releases).
2. Install them using Android's package installer or the explicit-device ADB commands in [Installation](docs/INSTALLATION.md).
3. Open Momiji Home, then choose apps and appearance. Keep the original launcher available while evaluating the preview.
4. Open Browser and use **Меню → Ещё** to reach **YouTube и VPN** or **Сеть и защита**.

The interface is currently Russian. Android 8+ is supported by the manifests; device-specific launcher behavior, remote keys, HDMI, channels, sleep/resume and long-session performance still need validation on physical televisions. The published preview uses the existing development signing certificate. See [signing and update compatibility](docs/BUILDING.md#signing).

## Build and verify

```sh
# JDK 17+, Android SDK 35
./momiji-browser/gradlew -p momiji-browser :app:assembleRelease :app:lintDebug --max-workers=1
./momiji-home/gradlew -p momiji-home :app:assembleRelease :app:lintDebug --max-workers=1

# Pure JVM network and filter integration tests; no TV required
./momiji-browser/gradlew -p tests/network-core networkCheck --max-workers=1
```

Keep all four source directories together. [Building](docs/BUILDING.md) covers Android Studio, Windows, SDK paths, memory limits and signing. [Testing](docs/TESTING.md) records verified scenarios and the remaining hardware checks.

## Project map

```text
momiji-home/           Native launcher, profiles, appearance and artwork
momiji-browser/        Browser, phone and PC controls and native player
momiji-network-core/   Shared networking and filtering sources
momiji-updates/        Shared release checks and Android installation flow
tests/network-core/   Local TLS, proxy and filtering integration suite
docs/                 Setup, controls, privacy, testing and roadmap
```

## Privacy, contributions and licenses

Profiles, settings and watch history are stored locally. There is no Momiji account requirement. [Privacy](PRIVACY.md) explains which requests can reach websites, filter providers, chosen network services and optional voice services.

Bug reports with the TV model, Android/WebView versions and reproducible steps are welcome. See [Contributing](CONTRIBUTING.md) and [Security](SECURITY.md).

Momiji TV is distributed under [GPL-3.0](LICENSE). Bundled AdGuard lists retain their licenses and source snapshots; the Public Suffix List is MPL-2.0. Credits and exact upstream sources are in [Third-party notices](THIRD_PARTY_NOTICES.md).
