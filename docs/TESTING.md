# Testing and preview status

## Home and Browser 0.7.0 · split routing

The [WireGuard job on Android TV 14](https://github.com/MarkArtemyev/momiji-tv/actions/runs/52603965058/job/162776814701) used a disposable emulator and a temporary peer on the runner's loopback interface. The peer has its own in-memory network stack and serves one endpoint. It does not forward traffic to the Internet. No personal VPN profile, public gateway or YouTube account is needed for this test.

The separate instrumentation APK imports an ephemeral profile, checks that an invalid replacement leaves the saved profile intact, then uses the remote to open WireGuard and connect. The emulator grants VPN consent to the debug app for this test. The test checks the handshake timestamp, a response available only over the tunnel, and a direct connection to the runner from both the native HTTP client and Android WebView while the VPN stays up. After shutdown a request assigned to the tunnel must fail. The workflow removes the test profile and uploads only the three settings screenshots from this job.

The network suite covers host classification and suffix boundaries, Cyrillic domains, LAN addresses, manual exceptions, SOCKS5, connection retries and simulated VPN failures. The **Проверить YouTube** button separately requests the two HTTPS status endpoints on demand. An HTTP 204 response confirms connectivity to that endpoint. Playback on a particular ISP, the Android file chooser and permission prompt, manufacturer-specific TV firmware, and traffic from a separately installed YouTube app require on-device testing.

## Home and Browser 0.6.0 · one-press resume

The [Android TV 14 run](https://github.com/MarkArtemyev/momiji-tv/actions/runs/52593732971) passed 39 network checks, 62 display and playback checks, 28 Chromium checks and 29 Home data checks. Both apps built in debug and release configurations. Debug lint passed with warnings.

The test opened a local episode alongside a looping 12-second preview. Browser offered the six-minute episode. After the first native playback, the test checked the card on Home, opened **Кино** and confirmed focus on the right series and episode. A single OK press reopened the original page and started Media3. The second first-frame event, profile, resume target within one second of the bookmark and subsequent playback progress were verified without another menu action.

WebView can reuse buffered media without sending another request. The regression tests cover an authorized return to an unchanged, same-origin source and a delayed response from Home. Another test verifies an in-place database upgrade with existing progress. Episode metadata and cover art in this run came from the local fixture.

The phone interface was exercised in Chromium. A separate local check paired the web controller with the JVM HTTP handler and a simulated player. Physical phone pairing, voice recognition, vendor-specific TV behavior, third-party streaming sites and an actual upgrade through the Android installer need separate checks.

## Home 0.5.0 and Browser 0.4.0 · resume from Cinema

The [Android TV 14 run](https://github.com/MarkArtemyev/momiji-tv/actions/runs/52579544366) passed 39 network checks, 46 display and playback checks, 25 Chromium checks and 26 Home data checks. Both apps built in debug and release configurations and passed debug lint with warnings.

On the 1920 × 1080 emulator the remote opened the six-minute feature alongside a looping preview. After 14 seconds the test left the native player, checked the profile's bookmark and found the title on both Home and **Кино**. The test used the accessibility tree to check focus and selection. It opened the original page again via the card, started the player through Menu and OK, then confirmed the same profile, a resume target within one second of the saved position and further playback.

The collection tests cover per-profile filtering, multiple episodes on one page, title and site search, the 200-item limit, manually completed items and stale edits. They run in Kotlin and against Android SQLite. The remote test uses local fixtures on an emulator. Real TV remotes and third-party sites need separate checks.

## Browser 0.4.0 · choosing the main video

The [Android TV 14 run](https://github.com/MarkArtemyev/momiji-tv/actions/runs/52570071738) passed 39 network checks, 40 display and playback checks, 25 Chromium checks and 23 Home data checks. It built the debug and release variants and verified the default prompt and playback on the 1080p emulator.

The display suite includes the stream catalog and the rules for offering a movie or starting it automatically. The Chromium suite covers actual input, frame geometry, open shadow roots, a canvas stream and changes of episode. It uses controlled metadata for the long-video, DRM and adaptive format cases.

The Android TV job also plays two silent VP8 files served over loopback. A 12-second muted loop appears first. The 360-second feature has no extension in its URL. The test waits for the prompt, presses Menu and OK, verifies a first frame from Media3 and checks the playback time and duration. This exercises the default prompt. Automatic handoff is tested separately in the decision logic. Neither fixture needs a public video service or an account.

The two files in `tests/fixtures` are generated entirely from color sources. To regenerate them with FFmpeg from the repository root, run

```sh
ffmpeg -f lavfi -i "color=c=0x182c46:s=256x144:r=2:d=360,drawbox=x=16:y=120:w=224:h=2:color=0xa4d5fb:t=fill" -an -c:v libvpx -g 12 -b:v 8k -threads 1 -speed 8 -map_metadata -1 tests/fixtures/feature.webm
ffmpeg -f lavfi -i "color=c=0xb35031:s=160x90:r=4:d=12" -an -c:v libvpx -g 12 -b:v 8k -threads 1 -speed 8 -map_metadata -1 tests/fixtures/clip.webm
```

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

To repeat the full remote and playback test locally, build both debug APKs and boot a fresh Android TV 14 emulator at 1920 × 1080. From the repository root, run

```sh
python tests/android_smoke.py --serial emulator-5554 --tv-screens
```

Omit `--tv-screens` for the shorter data, profile and tab checks. To run just Home's data checks, use `adb shell am start -n app.momiji.home/.HomeActivity --ez self_check true`. The debug build writes `store-self-check.json` to the app's files directory.

TLS-record fragmentation remains in the core suite for protocol regression coverage. Named Android WebView interoperability failed for that mode, so the product exposes only normal routing, TCP splitting and external SOCKS5. Legacy experimental TLS preferences migrate to TCP.

## Companion and device checks

- On a trusted network, open **Пульт** from the start page. Pair with the displayed code. Send a Cyrillic query from the phone and check that the TV receives it once.
- Start a video in the native player. Verify that the timeline and track controls replace the search field. Pause and seek. Return to the page and check that the phone shows the browser controls again. Disconnect and check that text and code fields are clear.
- Save an episode through **Смотреть позже**, reopen it from **На потом** and play past ten seconds. Confirm that a matching entry moves to **Досмотреть** in the same profile. Cancel the next-episode countdown with **Остаться**. Verify the result in another profile.
- On a test device with a compatible, older build, confirm an upgrade through Android. Verify that local profiles and bookmarks are preserved. A package signed with another key must never be offered to Android as an upgrade.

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
