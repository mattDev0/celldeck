# Changelog

Each release on GitHub uses the section for its version as its notes.

## 1.1.0 — 2026-12-08

**Android: uninstall v1.0.x before installing 1.1.0.** Earlier APKs were signed with a development key; 1.1.0 and later use a permanent release key, so Android refuses to update in place. Add your router again after installing.

### Changed
- **Wi-Fi lives on Home.** The Wi-Fi tile opens one sheet where you can turn each band on or off, rename it, change its password, hide it and share a join QR code. The Tools › Wi-Fi & QR tab is gone.
- **Reboot is only on Home** (Quick Access), no longer duplicated in Tools › Router.

### Added
- **4G LTE cell lock** next to the 5G cell lock, with a one-tap "Use current cell".
- **Retry / Edit password** on Home when the router rejects the saved password. CellDeck no longer keeps retrying a rejected password in the background, which could lock the router's login.
- Confirmations before applying a band or cell lock, saving Wi-Fi changes and removing a saved router.
- Input checks for network names, Wi-Fi passwords, band locks and cell locks before anything is sent to the router.
- Failed actions now say why (for example "Couldn't save Wi-Fi: …") instead of failing silently.

### Security
- Android: saved router passwords are encrypted with a hardware-backed Android Keystore key, and app data is excluded from cloud backup and device transfer.
- Copied Wi-Fi passwords are flagged as sensitive on Android; on iOS they stay on the device and clear from the clipboard after two minutes.
- iOS: dropped the blanket `NSAllowsArbitraryLoads` exception (only local-network HTTP is allowed) and removed routers' passwords are deleted from the Keychain.

### Fixed
- iOS: the setup screen could appear at launch even with a saved router.
- iOS: an unexpected error in the shared core no longer crashes the app, and all shared-core work runs on one serial queue.
- Wi-Fi QR codes for hidden networks now include the hidden flag.
- Leaving a screen now cancels its router requests cleanly.

### Under the hood
- Kotlin 2.5, Android Gradle Plugin 9.5, Gradle 9.9, Compose BOM 2026.12, OkHttp 5.5 and current AndroidX libraries.
- One GitHub Actions workflow tests and builds both apps on every push; pushing a `v*` tag signs the APK and publishes the release.

## 1.0.1 — 2026-12-04

### Fixed
- Home now updates live after launch (download/upload and the online timer no longer freeze), and resumes refreshing when you return to the app on Android and iOS.

## 1.0.0 — 2026-12-04

First release: native Android (Jetpack Compose) and iOS (SwiftUI) apps sharing a Kotlin Multiplatform core, with Home, Signal, Devices and Tools for ZLT X17U, X17M and X20 routers.
