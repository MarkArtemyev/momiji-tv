# Testing and preview status

## Winter build · Browser 0.3.3 and Home 0.4.3

The [Android TV verification run](https://github.com/MarkArtemyev/momiji-tv/actions/runs/52564740146) builds both debug and release variants, runs lint, and exercises the debug apps on an Android TV 14 emulator at 1920 × 1080. It covers 39 core checks, 30 display checks, 13 web checks and 23 Home data checks. The browser also opens a local page and saves it to the active profile's recent sites and tabs.

The CI screen capture waits for Browser to render its home page before sending D-pad input. Its screenshots cover search, a focused shortcut, the browser toolbar and the launcher. Physical TV performance still needs verification.

## Previous preview

The historical verification table below covers Home **0.4.1** and Browser **0.3.1**.

### Verified locally

| Area | Verification |
| --- | --- |
| Android builds | Debug and R8 release APKs for both apps |
| Static checks | `lintDebug` with zero errors; existing warnings remain |
| Filtering | PSL/private suffixes, host boundaries, resource types, party/domain restrictions, case matching, priority, exceptions and supported badfilter behavior |
| Filter loading | Compiled-rule roundtrip and offline bundled snapshots |
| Proxy | Real validated TLS, large duplex transfer, HTTP POST/Range, SOCKS5, connection bounds and shutdown |
| Certificate handling | Wrong-host certificate rejected |
| Named SNI | Native and WebView HTTPS through TCP mode with a validated certificate and matching SHA-256 for a 128 KiB ranged body |
| Web filtering | Ad script/image/fetch blocked; useful script and large body preserved; cosmetic block hidden |
| Exceptions | One resource restored by an exception; all fixture resources restored by a site exception |
| Companion link | Home HTTPS artwork, signature-protected settings exchange and unauthorized caller rejection |
| Native video | HTTPS playback through TCP, playback position advances, range bytes match the original |
| DNS | Optional Cloudflare and Google DoH were reachable in the local environment |
| Release UI | Clean app cards, Home-to-settings navigation and real HTTPS rendering in the minified browser |
| Release contents | Matching companion signatures; no local fixture CA, diagnostic activity or private key in release APKs |

Android checks used an API 35 x86_64 emulator at 1280×720. It used a phone system image with the landscape TV layout. Screenshots are emulator previews; timing and memory figures from that environment do not predict physical-TV performance.

## Run the portable core suite

```sh
./momiji-browser/gradlew -p tests/network-core networkCheck --max-workers=1
```

The 39-check suite starts local loopback fixtures and generates a short-lived PKCS12 certificate under its ignored build directory. It does not connect to a TV or use a production key. The pure-JVM suite covers filtering (list directives and platform hints, `$popup`, `$redirect`, page exceptions, `$replace`/`$hls`/`$jsonprune`), cosmetic and scriptlet compilation, HLS ad pruning, the browser's merge of page, custom and DNS-table decisions, and transport. It also compiles the bundled lists with the new engine and checks the heap they need (about 25 MiB on the JVM). It does not substitute for Android WebView/media checks or test public resolver reachability.

## Run the screen and frame-rate checks

```sh
./momiji-browser/gradlew -p tests/display displayCheck --max-workers=1
```

These pure-JVM checks run Home's screen logic against a reported 4K Mini-LED panel. They cover:

- what each preset sets;
- that the refresh rate rises only seamlessly and at the same resolution;
- which system settings are skipped because they already match or this Android version lacks them;
- the panel report, including 23.976 Hz;
- the picture-menu advice.

They also check the native player's frame-rate choice:

- rates snap to film and broadcast rates, with 23.976 kept apart from 24;
- an adaptive quality switch keeps a display rate that already fits;
- the rate is measured from microsecond and 90 kHz MPEG-TS timestamps, ignoring dropped frames and seeks, and variable-rate video is left alone.

The suite also checks stream catalog rollover, signed URL refresh, episode labels, adaptive playlist ordering, playback position handoff and credential scope for HTTPS media.

They do not touch a display. Whether a vendor's firmware honours each setting still needs a real TV.

## Run the shield suite in Chromium

```sh
npm ci --prefix tests/web-shield
npx --prefix tests/web-shield playwright install chromium
node tests/web-shield/run.js
node tests/web-shield/navigation.js
```

The navigation check uses the browser's home assets and D-pad script in Chromium at 960×540, 1280×720 and 1920×1080. It exercises short and long OK, history commands, removal, offline Home, external requests and nested horizontal scrolling. Set MOMIJI_CHROMIUM to a local Chromium executable if necessary.

Run the shield test after the core suite, which writes the real payloads the Kotlin core builds for some hosts. The suite installs exactly the document-start script the browser uses (AdGuard Scriptlets, ExtendedCss and `shield.js`) with a mock of the Kotlin bridge, and checks scriptlet timing, hiding (including iframes and strict CSP), HLS and `$jsonprune` rewriting for fetch and XHR players, popups, the AdGuard IMA stand-in, and that every scriptlet and raw JS rule in the bundled lists resolves and parses. A cross-origin video fixture also verifies timestamp handoff and expiry after its iframe is removed. Chromium is not Android WebView; WebView-specific behavior still needs a device.

After changing the bundled lists or the engine, rebuild the compiled filters with `./momiji-browser/gradlew -p tests/network-core compileProtection`, and the vendored AdGuard libraries with `tools/vendor-adguard.mjs`.

The Build workflow installs both debug APKs on an Android TV 14 emulator. It runs Home's data checks, opens a local page in Browser and checks that the page appears in recent sites and tabs under the same Home profile. Tagged releases must pass this check before publishing. The other Android scenarios in the table above were tested separately.

To repeat the smoke check locally, build both debug APKs, boot an Android 8+ emulator and run:

```sh
python tests/android_smoke.py --serial emulator-5554
```

To run just Home's data checks, use `adb shell am start -n app.momiji.home/.HomeActivity --ez self_check true`. The debug build writes `store-self-check.json` to the app's files directory.

TLS-record fragmentation remains in the core suite for protocol regression coverage. Named Android WebView interoperability failed for that mode, so the product exposes only normal routing, TCP splitting and external SOCKS5. Legacy experimental TLS preferences migrate to TCP.

## Hardware checks still needed

- Cold start, focus/cursor behavior, remote mappings and text entry on real TV firmware.
- Frame pacing, artwork scrolling, low-RAM behavior, memory pressure and long-session thermals.
- Sleep/wake, launcher return, HDMI, service cards, notifications and gamepad handling.
- Website-specific login/DRM/stream compatibility and behavior after network changes.
- Full public-filter update memory/time on low-end TVs.
- Screen presets on Mini-LED TVs from different vendors: seamless refresh switching, HDR window mode with an Ultra HDR wallpaper, and whether the firmware honours the granted system settings without a restart.
- Native player frame-rate switching with "Always": blank time per vendor, whether the 1.5 s pause covers it, and HDMI receivers in between.
- Shield cost per frame on old WebView builds (the document-start script is about 650 KB), popup confirmation on real remotes, and HLS pruning with real SSAI streams.
- Provider-specific usefulness and overhead of TCP splitting, external proxies and DoH.

When reporting a failure, include app version, device model, Android and WebView versions, the interaction sequence and the observed result. Remove personal URLs, cookies, tokens and viewing history from logs and screenshots.
