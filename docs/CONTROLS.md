# Controls and customization

## Home

Use D-pad arrows and OK to navigate. Long-press a card for its actions. The header provides Home, Cinema, Apps, Games, profile selection and Settings. Menu opens settings. Search or Ctrl+F opens text search. The Apps page also offers the system voice recognizer.

### Cinema

From the first favorite app, press **Up → Right → OK** to open **Кино**. Choose the full list, unfinished titles, watched items or **На потом** for saved pages. **Сериалы** lists identified shows and seasons grouped by site. Open **Поиск** and choose **Голосом** to use Android's speech recognizer. Searches match words across the title, site and available metadata. Back clears the query, then the filter, then returns Home.

Press **OK** on a movie. Home opens the original page and authorizes a single handoff for the saved stream. Browser checks the active profile, page, media identity and actual playback. If the site requires a click or the stream has changed, start playback on the website and choose **Видеоплеер**. Home skips the saved position for completed items. The site can still supply its own position. Use the player's restart action to watch from the beginning.

Hold **OK** to change the watch status, open the page without requesting a resume, or delete the bookmark. **Вернуть в продолжение** restores a manually completed item when its saved position is still eligible for resuming.

### Appearance and display

Select the profile in the header to change its avatar. In **Настройки → Времена года и освещение** choose a season, follow the calendar or switch daylight adjustment off. Choose winter with the snow effect to animate the village. Power saving, reduced motion and economy mode suspend animation.

In appearance settings, choose card size, columns, font, accent, corners and wallpaper. App labels are hidden by default; **Подписи приложений** restores them. Accessibility names remain available even when the visual title is hidden. Cards without artwork keep a readable fallback.

**Атмосферные эффекты** offers snow, maple leaves, fireflies and stars. Color, density and speed are profile-specific. The effects are off by default and stop when the screen is hidden, when power-saving/reduced-motion rules apply, or when animations are disabled. Use economy mode to reduce focus animation on slower devices.

**Экран и Mini-LED** (first item in Home settings) shows what the panel reports: modes, refresh rates reachable without blanking, HDR formats, peak and average brightness, wide colour and ALLM. It also offers presets: **Mini-LED · кино в темноте**, **Mini-LED · светлая комната**, **Mini-LED · игры** and **Как в системе**. A preset always sets Home's own window: wide colour, HDR for an Ultra HDR wallpaper on Android 14+, and the fastest refresh rate the panel reaches without blanking. The cinema preset also turns atmospheric effects off, because small bright particles on a dark background bloom on local-dimming panels. Each preset lists what to set in the TV's own picture menu (picture mode, local dimming, backlight, Dolby Vision, HGiG and HDMI 2.1). Android apps cannot change those settings.

Three system-wide settings need a one-time grant from a computer: match content frame rate, automatic HDR formats and ALLM. Run `adb shell pm grant app.momiji.home android.permission.WRITE_SECURE_SETTINGS`, then pick the preset again. Momiji remembers each value it replaces, and **Как в системе** puts them back. Some firmware reads these settings only at startup, so restart the TV if nothing changes. To withdraw access, run `pm revoke` with the same arguments.

Select **Настройки → Фон** to switch between the winter scene, autumn and an imported image. Under **Настройки → Атмосферные эффекты → Эффект**, select **Снег** for snowfall. Home keeps imported images when switching to a built-in scene.

Layouts export through Android's file picker as JSON. Import creates a profile rather than overwriting an existing one. History, website sessions, wallpapers and private artwork are not included in the layout export.

## Browser

- **Заставка** hides all controls for a full-screen view of the winter scene. Press OK, an arrow, Back or click to return. Use **Меню → Ещё** to disable animated effects. The scene also stops when Browser is inactive.

- Use **Меню**, the Menu key or a long OK press to open controls. **Ещё** groups less frequent actions, including reload, zoom, site options, network settings and remote pairing.
- **Изменить** lets you remove a favorite or recent site after confirmation. Back exits editing. **История** controls recording and clearing.
- **Вкладки** keeps up to eight distinct pages. Choose a saved page to open or close it. Switching reloads the page and tries to restore vertical scroll. Form input, navigation stacks and live sessions are not saved in suspended tabs. **Продолжить** on the browser start page reopens the most recently saved tab.
- Choose input mode, desktop view and image loading on a website to override defaults for that host. Choose them on the start page to change the defaults. Use **Ещё → Сбросить вид и управление для сайта** to remove overrides.
- **Element mode** moves focus among page elements.
- **Cursor mode** uses the D-pad as a pointer for mouse-oriented sites.
- Standard keyboard Tab, arrows and Enter remain available for forms and navigation.
- Play/pause and seeking keys control supported web video or the native player.
- Start the film on the site. While **Смотреть в Momiji** is visible, press **Menu → OK** to open the main video. With no Menu key, hold OK to open the toolbar. You can also click the prompt.
- The prompt requires an identifiable direct source, playback progress across two samples, a duration of at least five minutes and at least 12% of the screen. It appears once per identified video on a page. Short clips, live video and unclear matches can still be selected manually from **Меню → Видеоплеер** or **Меню → Ещё → Все найденные потоки** when a usable stream is available.
- To opt in on one website, choose **Меню → Ещё → Автоматически открывать фильмы в Momiji на этом сайте**. The player only opens automatically after a recent input and a matching video request observed by WebView. If a device omits this request information, use the prompt. Turn the option off in the same menu or reset the site's preferences.
- When a site uses a protected or opaque source, keep watching on the website. Play, pause and seek work where supported by the web player.
- Save a page through **Меню → Ещё → Смотреть позже**. A matching native playback replaces the saved entry with a bookmark when progress is recorded.
- In the native player, Menu offers quality, audio, subtitles and **Вернуть автоподбор**. Identifiable track choices are remembered for the same profile and site. An ambiguous choice applies only to the current video.
- For a recognized episode with an explicit same-site next-episode link, the player can ask to continue when playback ends. Enable automatic progression in the site's **Ещё** menu for a ten-second countdown. Choose **Остаться** to cancel. Browser checks the new episode before switching players.
- When Android's **Match content frame rate** is set to **Always** (the cinema preset in Home sets it), the native player switches the screen to the video's own rate, such as 23.976, 24, 25 or 50 Hz. If the stream does not declare its rate, the player measures it over the first frames. Playback pauses for 1.5 s while the screen changes mode. If the screen already shows a multiple of the new rate, for example 50 Hz for 25 fps, a quality change keeps the current mode. With other settings, the player only asks for seamless switches, as before. Statistics show the screen's refresh rate and the rate the player asked for.

Native playback history belongs to the profile captured when playback starts. The picker marks the matching stream with **Продолжить** when the site exposes a stable identity. If the saved stream is missing, choose a replacement explicitly.

## Phone and computer controller

Choose **Пульт с телефона и ПК** from Browser or open pairing in the player. On a phone or computer on the same trusted network, visit the address on the TV and enter the code within five minutes. The control panel follows the active Momiji window. Use the touchpad or arrows for browsing and the timeline and track controls during native playback. Use the phone keyboard for dictation where available. Disconnect to revoke access. Issuing a new code replaces existing pairing.

The controller uses local HTTP on port 8791. It is not intended for exposure to the public internet and is not a system-wide keyboard driver for third-party TV apps.

## Updates

Open **Обновления Momiji** in Home settings or in Browser's **Ещё** menu. Choose an available update and confirm installation in Android. Android can require permission to install from the selected source. An APK signed by a different key cannot upgrade the existing installation. Keep the matching build pair to preserve data.

## Network & protection

Open **Меню → Ещё → YouTube и VPN** in Browser. From Home, use **Настройки → Сеть и защита Momiji → YouTube и VPN** with Browser installed. If split routing is unavailable, update Android System WebView. The TV's WebView must support proxy overrides.

### Choose a route

On a new installation, routing is off and filtering is on. The preselected scope is **Россия напрямую**. Existing installations with a saved connection mode and no scope retain **Все сайты**.

- **YouTube · без профиля** switches to TCP splitting and selects **Только YouTube**. Confirm the change. It disconnects an active Momiji WireGuard session. Select **Отключить режим YouTube** to return to a direct connection. TCP splitting leaves your public IP visible, has no effect on the standalone YouTube app and may not help on every network.
- **Тип подключения** selects direct access, TCP splitting, an external SOCKS5 proxy or WireGuard. To use SOCKS5, start your proxy and set **Адрес SOCKS5** under **Сеть и защита**.
- **Маршрут** chooses which supported requests use that connection. Selecting a scope alone leaves an inactive connection off.

| Scope | What the rule matches |
| --- | --- |
| **Только YouTube** | Known YouTube sites and short links, embedded players, API endpoints, thumbnail hosts and video streams. Other Google services stay direct. |
| **Россия напрямую** | Local hosts, Russian domain zones and listed services use a direct connection. Other hosts use the selected connection. |
| **Все сайты** | All supported hosts, including local addresses, use the selected connection unless excluded. |

The classifier uses the hostname of each request. It recognizes Russian suffixes such as `.ru`, `.su`, `.рф`, `.рус`, `.москва` and `.дети`, plus selected domains such as `yandex.net`, `vk.com` and `ozon.com`. An address like `example.ru.com` falls outside the `.ru` rule. This offline list cannot determine server location or identify every Russian service.

**Всегда напрямую** overrides every scope. Enter up to 256 hostnames, one per line, without a scheme, port, path or wildcard. Adding `example.com` includes `video.example.com`. Add a separate entry for a video or image host on another domain. Reload the page or reopen the player after a route change.

### WireGuard

Supply your own server or provider account. Momiji includes a client only. Keep the original client file private because it contains the private key.

1. Open **VPN WireGuard → Выбрать файл .conf** and use Android's file picker. Choose a standard UTF-8 WireGuard configuration up to 64 KiB. Import saves a local encrypted copy. Connecting is a separate step.
2. Set **Маршрут** for Momiji web pages, native playback and companion Home artwork. **Приложение YouTube** defaults to **как в системе**. Choose **через VPN** before connecting to include the installed official Android TV or Android YouTube app. Its entire traffic goes through WireGuard, independent of Momiji's hostname rules, direct exceptions and ad filters.
3. Select **Подключить VPN** and approve Android's request. This can replace another VPN for the current Android user. **VPN включён · ждём ответ** means the interface is up. **Ответ сервера в …** shows the latest handshake time.
4. Use **Отключить VPN** on the profile page or **Отключить** in the VPN notification. Disconnect before changing the YouTube app option, replacing the profile or choosing **Удалить профиль**. If Android stops the session, reconnect explicitly or choose **Напрямую**.

| Configuration | Requirements |
| --- | --- |
| One `[Interface]` | `PrivateKey`, a client IPv4 address in `Address` and a DNS server IP in `DNS`. IPv6 DNS also requires a client IPv6 address. |
| One `[Peer]` | `PublicKey`, `Endpoint` with host and port, and `AllowedIPs` containing `0.0.0.0/0`. Add `::/0` if the configuration specifies an IPv6 address or route. |

Momiji ignores application lists in the file and rejects connection scripts and extra AmneziaWG parameters. The profile routes allow the VPN to carry selected destinations. The separate **Маршрут** setting determines which Momiji requests enter it. In WireGuard mode those requests use the profile's DNS, while direct connections use the TV network's DNS. **DNS вне туннеля** applies again after leaving WireGuard mode.

### Check a connection

- **Проверить адрес** accepts a hostname or HTTP(S) URL and shows the local routing decision. It sends no request to the site.
- **Проверить YouTube** sends HTTPS HEAD requests to `www.youtube.com` and `i.ytimg.com`. An HTTP response shows that the endpoint answered. Video playback still depends on the stream and network.
- **Меню → Ещё → Сеть и защита → Исключения для сайтов** controls filtering separately from routing. For a login or playback issue, check the site's filter exception, third-party cookies and popup settings.
