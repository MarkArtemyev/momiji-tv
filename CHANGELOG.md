# Changelog

## Unreleased

### Home and Browser 0.7.0

- **Меню → Ещё → YouTube и VPN** in Browser adds a TCP shortcut for YouTube without a profile. It disconnects an active Momiji WireGuard session and leaves the public IP visible.
- **Только YouTube**, **Россия напрямую** and **Все сайты** select hosts for TCP splitting, SOCKS5 or WireGuard. **Всегда напрямую** overrides the scope for up to 256 hosts and their subdomains. The rules apply separately to web pages, native playback and companion Home artwork.
- Browser can import one personal WireGuard `.conf` and encrypt its local copy with an Android Keystore key. The user provides a server and approves the Android VPN connection. The official Android YouTube app can optionally send all its traffic through the tunnel.
- **Проверить адрес** previews a route offline. **Проверить YouTube** contacts the website and thumbnail host without starting playback.

### Home and Browser 0.6.0

- Selecting a saved episode in Home can start the native player in one press. Browser checks a short-lived Home authorization, the active profile, page, stream identity and observed playback. A changed or ambiguous source still needs manual selection.
- **Смотреть позже** adds an item to the current profile. Home groups known episodes by show and season, displays local cover images and a synopsis, and supports voice search in the collection. The database upgrades existing bookmarks in place.
- The player remembers explicit track choices per site and profile. The next-episode prompt has an optional ten-second countdown for supported sites.
- Home adds six local avatars, seasonal scenes, lighting by time of day and winter village animation. Low-memory TVs use a smaller artwork cache.
- The paired phone and computer controller can operate the native player. Both apps can check GitHub Releases on request and submit verified, same-signer upgrades to Android's installer.

### Home 0.5.0

- **Кино** lists films and episodes from Momiji's native player. Each local profile has its own collection, search and filters for unfinished and watched items.
- The Home row shows time remaining, site and progress. Global search now includes the active profile's movies alongside apps and service cards.
- Long-press OK to mark a film as watched, restore a saved position, open its page or delete one entry. Changes apply only if the bookmark still matches the version on screen.

### Browser 0.4.0

- Browser ranks visible players before limiting the list of streams. It handles open shadow roots and embedded players, checks for actual playback progress, and suppresses offers for recognizable ads, teasers and looping thumbnails.
- The **Смотреть в Momiji** prompt offers a direct handoff with Menu and OK. Automatic switching requires an explicit preference on that website, a recent viewer action and an observed video request matching the active source.
- The native player receives declared HLS and DASH media types even when the URL has no file extension. Uncertain sources still require a manual choice. Protected players stay on the site.

### Browser 0.3.3 and Home 0.4.3

- The winter start page and launcher share a moonlit mountain village and fox. Browser adds a full-screen landscape, snowfall, reflected light, a new toolbar and TV focus styles. The scene pauses when hidden and respects reduced motion.
- Browser shows the landscape during a cold start and waits for the first rendered home frame before accepting D-pad navigation.
- Home offers a winter background, the original autumn scene and an optional snow effect. Imported wallpapers remain selected on upgrade.
- Long OK and a visible menu open browser controls. Favorites and recent sites have explicit edit and history controls. Bundled icons and initials replace external icon requests.
- D-pad navigation follows horizontally scrolling rows. Site preferences persist for focus, desktop view and images. Up to eight lightweight tabs and recent sites follow the active Home profile.
- Browser matches playback positions to streams and drops detached players. Home tracks separate stream identities on a shared page. Updated startup logic preserves progress and distinguishes expired links, network problems and unsupported video.
- Basic remote commands run locally after speech recognition. Gemini settings include a screenshot switch and a way to remove the saved key.
- Browser and Home use new version codes. Install the matched pair to enable the updated playback history.

### Other changes since the previous preview

- Home falls back to the system launcher if its automatic start fails, and respects an explicit return to the system launcher. Changing VPN connections no longer launches Settings or stops YouTube.
- Display presets keep any settings they could not restore so restoration can be retried.
- Automatic filter refresh checks available memory. Downloads and compilation are streamed and the current filters stay active if a refresh fails.
- The local proxy establishes more connections in parallel and limits time spent in DNS, connect and handshake stages.
- Changing the ad switch reloads once. Explicit blocked links show a message, and replacing the current SPA history entry preserves captured streams.
- The browser asks for protected playback permission for HTTPS sites. The native player has a media session, a retry action and same-origin cookie support.
- The agent saves credentials through TV settings and cancels in-flight requests when a voice command is canceled.
- A release tag builds and publishes both APKs with the same configured signing key.

## Preview 0.4.1 — Home 0.4.1 / Browser 0.3.1

### Native playback handoff

- Newly discovered streams replace old entries even after the catalog fills up. Refreshed signed URLs replace expired copies; adaptive master playlists appear before quality variants in the same stream family.
- The browser passes the visible video's position to the native player, including cross-origin embedded players. A duration check keeps an advert's timestamp from being applied to the episode.
- SPA page changes clear the previous page's stream choices.
- Response rewriting leaves cross-origin cookie decisions and redirects to WebView; full site exceptions also disable response and playlist rewriting.

### Screen and Mini-LED

- **Экран и Mini-LED** reports the panel's modes, seamless refresh rates, HDR formats, brightness in nits, wide colour and ALLM. 23.976 Hz is listed separately from 24 Hz.
- Presets for a dark room, a bright room and games:
  - Home's window gets wide colour, HDR for Ultra HDR wallpapers and the fastest seamless refresh rate.
  - The cinema preset switches off particle effects, which cause blooming on local dimming.
- After a one-time ADB grant, presets also set the system's match content frame rate, automatic HDR formats and ALLM. The original values are remembered and restored by **Как в системе**.
- Each preset includes a checklist for the TV's own picture menu, covering local dimming, backlight and picture mode, which apps cannot change.
- With **Always** frame-rate matching, the native Browser player puts the screen on the video's rate (23.976/24/25/29.97/50/59.94 Hz and more). Rates are measured when a stream does not declare them. Playback waits 1.5 s for the mode change, and an adaptive quality change does not blank the screen again. Statistics show the screen's rate and the rate requested; 23.976 fps is no longer shown as 23.

### Ad blocking engine

- Lists are read as the AdGuard Chromium extension reads them: `!#if` blocks and `!+ PLATFORM` hints are applied, so Safari/iOS workarounds no longer leak in. AdGuard Mobile Ads is added; ad lists load before the tracking list.
- Network rules gain `$popup`, `$all`, `$redirect`, `$redirect-rule`, `$denyallow`, `example.*` domains, page-wide exceptions and response rules. Rules now kept: about 465k instead of 152k; 259k image-pixel rules live in a compact hash table.
- AdGuard Scriptlets (101 scriptlets, AdGuard and uBO syntax) and ExtendedCss run in every frame before page scripts, without eval; raw JS rules run only on their domains.
- Blocked ad SDKs, VAST, clips and pixels get AdGuard's stand-in resources, so web players continue to the video. `$replace` rewrites VAST and scripts.
- HLS VOD playlists lose server-inserted ad segments in web players and in the native player; JSON player APIs are pruned by `$jsonprune`. The native player no longer fails a stream mid-playback because a segment matched a filter.
- `$popup` rules filter new windows; a script on another site must ask before it can replace the page.
- Generic hiding covers all 14k generic selectors by serving only those whose class or id the page uses.

## Preview 0.4.0 — Home 0.4.0 / Browser 0.3.0

### Home

- Centered application icons and optional app-card labels, hidden by default.
- Per-profile layouts, categories, appearance, shortcuts and native playback history.
- Optional Canvas atmosphere with maple leaves, fireflies and stars, respecting lifecycle and reduced motion.
- Shared network settings and filtered artwork loading through the companion browser.

### Browser and network

- TCP ClientHello splitting, external SOCKS5 and optional DNS over HTTPS.
- Offline domain/context filters, custom rules, site exceptions and cosmetic hiding.
- Filtering for supported WebView background requests and native media requests.
- Proxy-aware range loading while keeping the normal HttpEngine path when routing is off.
- Improved navigation after protection changes and background waiting for cold filter initialization.

### Validation and limits

- Android debug/release builds and lint, 18 pure-JVM integration checks, Android WebView/native-media/companion scenarios and minified UI checks.
- Experimental TLS-record modes excluded from the product after Android interoperability failures.
- Physical-TV performance, firmware behavior and provider-specific circumvention remain to be validated.
