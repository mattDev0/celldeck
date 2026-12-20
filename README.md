<p align="center">
  <img src="assets/celldeck-icon.png" width="96" alt="CellDeck" />
</p>

<h1 align="center">CellDeck</h1>

<p align="center">
  Minimal, native Android &amp; iOS companion app for ZLT 5G/LTE routers, sharing a Kotlin Multiplatform core.
</p>

<p align="center">
  <a href="https://github.com/mattDev0/celldeck/releases/latest"><strong>Latest Release (v1.3.0)</strong></a>
</p>

## Screenshots

### Android (Jetpack Compose · Material You)

| Home & Quick Access | Radio & Signal | Tools — Ping & Trace |
| :---: | :---: | :---: |
| <img src="assets/screenshots/android-home.png" width="240" alt="Android Home" /> | <img src="assets/screenshots/android-signal.png" width="240" alt="Android Signal" /> | <img src="assets/screenshots/android-tools.png" width="240" alt="Android Tools" /> |

### iOS (SwiftUI)

| Home & Quick Access | Radio & Signal |
| :---: | :---: |
| <img src="assets/screenshots/ios-home.png" width="240" alt="iOS Home" /> | <img src="assets/screenshots/ios-signal.png" width="240" alt="iOS Signal" /> |

## Features

- **Home & Quick Access:** Live 5G/4G signal summary, throughput and session/monthly data usage, Mobile Data toggle, Network Mode switcher (`Automatic`, `5G NSA Only`, `5G SA Only`, `4G Only`, `3G/4G Only` depending on hardware), Wi-Fi (turn each band on or off, rename it, change its password, hide it, share a join QR code), Quick Ping (`8.8.8.8`), Reboot, and a Band / Cell Lock shortcut. If the router rejects the saved password, Home offers **Retry** and **Edit password** instead of retrying in the background.
- **Signal:** Full 5G NR & 4G LTE anchor radio metrics (RSRP, SINR, RSRQ, RSSI, PCI, frequency, CQI, Rank, MCS, QAM, BLER, MIMO, eNodeB, Cell ID), Neighbour Cells, Network Mode, 4G/5G band lock, and 5G/4G physical cell lock (hidden automatically on restricted accounts).
- **Devices:** Connected client list grouped by `5 GHz`, `2.4 GHz`, and `LAN`.
- **Tools:** `Ping & Trace` diagnostics, `SMS` inbox, and `Router` profiles (auto-detected or added manually).
- **Safe by default:** confirmations before anything that drops the connection, input checks before values reach the router, and saved passwords kept in the iOS Keychain or encrypted with an Android Keystore key.

## Supported Routers

Auto-detects ZLT CGI routers on the local gateway (`192.168.0.1` or current Wi-Fi gateway):

- **ZLT X17U + W154R PLUS** (MTN 5G ODU)
- **ZLT X17M / W304VA PRO** (Airtel 5G Router)
- **ZLT S200 / Darbox 5G S200** (Orange Morocco 5G router)
- **ZLT S200 on Inwi firmware 8.x** (Inwi Morocco): monitoring, network mode, ping, traceroute and reboot. Saving Wi-Fi, the Mobile Data switch, band and cell lock and SMS aren't supported yet.
- **ZLT X20** and compatible ZLT CGI routers

## Download & Install

Grab the binaries from the [latest release](https://github.com/mattDev0/celldeck/releases/latest):

- **Android (`CellDeck-1.3.0.apk`):** Requires Android 8.0+ (API 26+). Updates 1.1.0 and later in place. If v1.0.x is installed, uninstall it first: 1.1.0 was the first build signed with the permanent release key.
- **iOS (`CellDeck-1.3.0.ipa`):** Requires iOS 17.0+. Unsigned Release IPA — sideload with AltStore, SideStore, Sideloadly, or TrollStore.

## Project Structure & Build

- `:shared` — Kotlin Multiplatform shared core (`jvm()`, `iosArm64()`, `iosSimulatorArm64()`), producing `CellDeckShared.xcframework`
- `:androidApp` — Native Android UI in Jetpack Compose + Material You (`dev.mattdev0.celldeck`)
- `iosApp/` — Native iOS UI in SwiftUI (`XcodeGen` project at `iosApp/project.yml`)

```bash
# Shared tests & Android release build
./gradlew :shared:jvmTest :androidApp:testDebugUnitTest :androidApp:assembleRelease

# Build iOS XCFramework & generate Xcode project (macOS)
./gradlew :shared:assembleCellDeckSharedReleaseXCFramework
xcodegen generate --spec iosApp/project.yml
```

## Releasing

The version lives in `gradle.properties` (`celldeck.versionName` / `celldeck.versionCode`) and must match `MARKETING_VERSION` / `CURRENT_PROJECT_VERSION` in `iosApp/project.yml`; CI fails if they differ.

1. Bump both files and add a section for the version to `CHANGELOG.md`.
2. Push a tag: `git tag -a v1.2.0 -m "CellDeck 1.2.0" && git push origin v1.2.0`.
3. The **Build & Release** workflow tests both apps, signs the APK, builds the IPA and publishes a GitHub release with `SHA256SUMS.txt`, using the changelog section as release notes.

Signing uses these repository secrets: `CELLDECK_KEYSTORE_BASE64` (the keystore, base64-encoded), `CELLDECK_KEYSTORE_PASSWORD`, `CELLDECK_KEY_ALIAS` and `CELLDECK_KEY_PASSWORD`. For a signed local build, put the same values in an untracked `keystore.properties` at the repository root (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`); without it, `assembleRelease` produces an unsigned APK.

## Contributors

- [@mattDev0](https://github.com/mattDev0): author and maintainer.
- [@lhaj9](https://github.com/lhaj9): ZLT S200 support, mapped from the router's API and tested on real hardware ([#4](https://github.com/mattDev0/celldeck/pull/4)).
- [@yyzza5](https://github.com/yyzza5): tested ZLT S200 support on Inwi firmware 8.x on their own router and shared its web page scripts, which mapped the router's commands.

Support for another router is welcome: open an issue with its model and its masked API responses, as in [#3](https://github.com/mattDev0/celldeck/issues/3).
