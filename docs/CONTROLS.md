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

Open **Сеть и защита Momiji** from Home settings or **Меню → Ещё** in Browser. Routing defaults to off; filtering defaults to on. Start with defaults, then select TCP splitting or your own SOCKS5 server only when needed. DoH is a separate optional choice.

Site exceptions restore normal filtering behavior for a site. A custom rule exception can permit one resource while other rules stay active. If login or playback fails, try a site exception and check third-party cookie/popup settings. Reopen the player or reload the page after changing routing.
