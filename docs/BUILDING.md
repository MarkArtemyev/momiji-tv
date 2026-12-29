# Building Momiji TV

## Requirements

- JDK 17 or newer; the local Android builds were verified with the Android Studio JBR.
- Android SDK Platform 35 and Build Tools 35.
- Internet access for the first Gradle dependency resolution.

The wrapper pins Gradle 8.11.1. Both Android projects use AGP 8.7.3 and Kotlin 2.0.21, target API 35 and support API 26+. Keep `momiji-home`, `momiji-browser`, `momiji-network-core` and `momiji-updates` as siblings. Both apps compile the shared sources directly.

## Android Studio

Open `momiji-browser` or `momiji-home` as a project. Set the Gradle JDK to 17+ and let Studio write a local SDK path. `local.properties` is intentionally ignored. Open the other app separately when needed.

## Command line

Set `ANDROID_HOME` to your SDK directory, or create each app's untracked `local.properties` with its `sdk.dir`.

From the repository root on Linux/macOS:

```sh
./momiji-browser/gradlew -p momiji-browser :app:assembleDebug :app:assembleRelease :app:lintDebug --max-workers=1
./momiji-home/gradlew -p momiji-home :app:assembleDebug :app:assembleRelease :app:lintDebug --max-workers=1
./momiji-browser/gradlew -p tests/network-core networkCheck --max-workers=1
```

From PowerShell:

```powershell
.\momiji-browser\gradlew.bat -p momiji-browser :app:assembleDebug :app:assembleRelease :app:lintDebug --max-workers=1
.\momiji-home\gradlew.bat -p momiji-home :app:assembleDebug :app:assembleRelease :app:lintDebug --max-workers=1
.\momiji-browser\gradlew.bat -p tests/network-core networkCheck --max-workers=1
```

On a memory-constrained development machine, build the apps sequentially. Add `"-Dorg.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8"` and `"-Pkotlin.compiler.execution.strategy=in-process"` as whole quoted arguments. Running R8 and an emulator together can significantly increase memory use.

Outputs are under each project's `app/build/outputs/apk/`. Release builds enable R8 and resource shrinking. Lint reports are under `app/build/reports/`.

## Signing

Debug builds use the local Android debug key. Release builds are unsigned unless the same four environment variables are set for both apps:

- MOMIJI_KEYSTORE_PATH points to the persistent release keystore (use an absolute path).
- MOMIJI_KEYSTORE_PASSWORD unlocks the keystore.
- MOMIJI_KEY_ALIAS selects the key.
- MOMIJI_KEY_PASSWORD unlocks the key.

Keep the keystore and passwords outside the repository and back them up securely. Both APKs need the same certificate to exchange history and network settings. Android also requires the signing certificate for an app update to match the installed version. The existing preview uses a development certificate. Back up your Home layout and plan for a reinstall when moving to a distribution signed with a different key.

For the tag-triggered Signed release workflow, configure MOMIJI_KEYSTORE_B64 as the base64-encoded keystore and set the three password and alias variables above as GitHub Actions repository secrets. A version tag on main runs the checks, builds the pair, verifies both signatures and publishes the APKs, signer digest and SHA-256 checksums. Tags with a prerelease suffix publish as prereleases.

## Shared data

Filter snapshots and precompiled data are bundled for offline startup. Their source URLs and hashes are recorded in `app/src/main/assets/protection/manifest.json`. Android packaging removes the `.gz` suffix and exposes decompressed asset bytes; runtime asset names intentionally omit `.gz`. Do not rename them without updating the loaders.
