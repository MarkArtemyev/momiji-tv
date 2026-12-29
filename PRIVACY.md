# Data and permissions

## Local data

Home stores profiles, layouts, categories, app shortcuts, imported artwork and native-player history in its private storage. Browser stores settings, its WebView website data, paired-controller credentials and applicable standalone playback state. An app account is not required. Home profiles are not Android users and do not isolate website cookies or third-party accounts.

Browser favorites and site preferences are shared on the device. The start page uses bundled artwork, fonts and icons. It draws initials for other sites locally. Recent sites and saved tabs use separate storage for each active Home profile. Without Home, the browser uses standalone storage, including the older unscoped recent list. When Home is installed but unavailable, Browser does not expose that list or persist the new session. Switching profiles does not sign out of websites.

**История** controls recent sites and saved tabs. Disabling it hides stored records until re-enabled and keeps new tabs in memory. Clearing removes the active profile's recent sites and saved tabs. Removing a recent entry also closes the matching saved tab. These actions leave WebView site data, cookies, favorites, host preferences and native video progress in place.

History records the source page. If a user opens a direct signed media URL, that page can itself contain temporary query parameters. Do not share app databases or private storage as diagnostics. Layout export excludes history, account data and private images.

Browser ranks visible media locally using playback state, screen coverage, recent controls and media requests on the page. The list of candidate streams is held in memory and cleared on navigation. There is no remote video discovery service. Automatic handoff to the native player is off by default and can be enabled for individual websites. Like other site preferences, this setting is shared on the device. The native player contacts the selected media server for playback.

## Network requests

- Browsing contacts the chosen websites and their resources under the configured filter rules.
- Artwork downloads contact the providers exposed by installed services or chosen card sources.
- Cinema reads available titles, episode information and cover images on the website. When needed, Browser requests a cover from the page's origin. Home stores a small JPEG, description, page address and bookmark locally. Deleting the entry deletes its artwork. Each profile can keep up to 200 saved pages and history entries in total.
- Opening **Обновления Momiji** contacts GitHub for release information. Selecting an update requests its APK from GitHub. Installation goes through the Android installer after file, version and signature checks.
- Filter updates contact the fixed AdGuard sources listed in the bundled manifests.
- Optional DNS over HTTPS sends lookups to the selected Cloudflare or Google resolver outside WireGuard mode. An external SOCKS5 proxy receives the destination host and port for requests sent through it.
- **Проверить адрес** evaluates the route locally. **Проверить YouTube** sends HTTPS HEAD requests to `www.youtube.com/generate_204` and `i.ytimg.com`. **Проверить подключение** contacts the address entered in the network settings.
- Android's speech recognizer may use the network. After recognition, basic commands such as pause, back and volume use local controls without Gemini or screen capture.
- With a Gemini key configured, other commands send the key, command, device and app context, available TV apps, recent conversation (up to three turns) and action results over HTTPS to Google. Screen sharing is optional on supported devices. New setups start with screenshots off. Existing key holders keep the previous setting until changed under **Пульт ИИ → Настройки Gemini**. Removing the key stops the active task and clears the conversation held in memory. This operation affects the local key only.

The project does not require a central Momiji account or a bundled remote analytics service. Websites and optional third-party services have their own privacy policies. The **YouTube · без профиля** shortcut uses TCP splitting inside Momiji. It keeps TLS end to end and leaves the device's public IP visible.

## WireGuard

WireGuard is optional. You supply a personal client configuration and a server or provider. Browser stores one parsed profile in its private no-backup directory, encrypted with AES-256-GCM. The encryption key is kept in [Android Keystore](https://developer.android.com/privacy-and-security/keystore). The connection settings, domain exclusions and VPN profile are shared across local Home profiles on that Android user. The private key is used by the WireGuard client. Home receives no configuration file or key.

Keep the source `.conf` private. Disconnect and select **VPN WireGuard → Удалить профиль** to delete the stored copy and its encryption key. The original file stays wherever you selected it. Disconnecting alone keeps the profile for reuse.

Connecting requires Android VPN consent when prompted. [Android allows one active VPN service per user or work profile](https://developer.android.com/develop/connectivity/vpn), so starting Momiji WireGuard can replace a previous connection. Browser runs a foreground VPN service with a disconnect action. If Android revokes the session, reconnect or choose a direct connection. Momiji does not provide always-on VPN protection.

Momiji applies hostname rules separately to supported browser requests, native player streams and companion Home artwork. The local classifier does not submit hostnames to a remote classification service. For a tunneled connection, the configured WireGuard server handles traffic and the profile's DNS resolver receives lookups. A direct route uses the underlying TV network and its DNS. The destination can see that network's public IP. The **Всегда напрямую** list takes priority over all three routing scopes. Filtering exceptions are separate.

The **Приложение YouTube** option is off by default. Enabling it includes the entire installed YouTube app for Android TV (`com.google.android.youtube.tv`) or Android (`com.google.android.youtube`) in WireGuard. Momiji ignores application lists in the imported file. Its website filters and direct exceptions do not apply to the separate YouTube app. Other third-party apps are outside this VPN.

## Companion exchange

Home and Browser exchange supported history and settings through signature-protected providers with package checks. Both APKs must be signed with the same certificate. The network provider shares connection mode, scope, direct and filtering exceptions, DNS and proxy settings, and a read-only domain snapshot. In WireGuard mode it also shares the local proxy port so Home can request artwork through Browser. This interface does not export browsing history.

## Optional permissions and helpers

- TV listing access enables content exposed by compatible system providers.
- Notification access enables controls for compatible active media sessions.
- The optional Home accessibility helper intercepts Home on compatible firmware. It can observe the active package and use Android's app-info screen to stop or restart supported apps.
- The optional voice accessibility service can inspect and operate the screen when the user enables it.

The main launcher and browser do not require enabling every optional helper. Review each service in Android settings and disable it there when not needed.

## Phone and computer control

The paired controller can poll playback status while open, including time, duration and available controls. It does not receive the current URL or profile from the status endpoint. Phone keyboards and Android speech recognition may use their own network services.

The controller uses authenticated, unencrypted HTTP on the local network. Its pairing code is short-lived and the paired token stays on the participating devices. Use a trusted network and keep the control port private. The controller operates the active Momiji browser or player window.
