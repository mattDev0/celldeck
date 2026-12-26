# Changelog

Each release on GitHub uses the section for its version as its notes.

## 1.5.0 — 2026-12-26

**Android:** installs over 1.1.0 and later and keeps your saved routers.

### Added
- **Wi-Fi settings can be saved on the ZLT S200 with Inwi firmware 8.x** (Inwi Morocco): turn 2.4 GHz or 5 GHz on or off, rename each network, change its password or hide it. CellDeck reads the settings back after saving to confirm that the router kept them. Separating the bands and turning off 2.4 GHz were tested on a real Inwi S200 by @yyzza5.
- On that firmware, **Same network for both bands** joins or separates 2.4 GHz and 5 GHz. While they share one network, the router doesn't turn off just one of them, so turn this off and save first if you want 5 GHz only.

### Fixed
- **The Wi-Fi sheet could load forever.** When the router's Wi-Fi settings can't be read, it now shows the reason, on every router.

### Thanks
- @yyzza5 tested Wi-Fi control on their Inwi S200.

## 1.4.0 — 2026-12-23

**Android:** installs over 1.1.0 and later and keeps your saved routers.

### Added
- **Band lock, cell lock, SMS and the Mobile Data switch on the ZLT S200 with Inwi firmware 8.x** (Inwi Morocco). Lock 4G and 5G bands or a single cell from Signal, read, send and delete SMS from Tools, and pause mobile data from Home. Tested on a real Inwi S200 by @yyzza5.
- On that firmware, if the router says a cell lock needs a restart, CellDeck restarts it after saving, as its own web page does.

### Fixed
- **"Use current cell" filled in values the cell lock couldn't use** when the router combines several carriers and reports them joined, like `1650+1506+200`. It now fills in the main cell.
- A 5G band typed as `n78` in cell lock is now sent as `78`, the number the router expects.
- When a saved cell lock has no PCI for one cell, the other cells no longer show the wrong PCI.

### Known limitations
- S200 on Inwi firmware 8.x: saving Wi-Fi settings isn't supported yet. Wi-Fi settings can still be viewed.
- CellDeck locks one 4G and one 5G cell at a time. Applying a cell lock replaces any others saved for that network on the router's own page.

### Thanks
- @yyzza5 tested each build on their Inwi S200 and shared the web page scripts behind these features.

## 1.3.0 — 2026-12-20

**Android:** installs over 1.1.0 and later and keeps your saved routers.

### Added
- **ZLT S200 on Inwi firmware 8.x** (Inwi Morocco; the router shows software 8.1.15.1). This firmware names every command by an ID instead of a number, so earlier versions couldn't log in and showed "Router session expired". CellDeck now detects it before login and shows signal and bands, neighbour cells, live speed, session and monthly data use, connected devices, temperature, CPU and uptime. Mobile Data shows whether data is on, and network mode, ping, traceroute and reboot work on it. Tested on a real Inwi S200 by @yyzza5.
- On that firmware, network mode offers Automatic, 5G NSA Only, 4G Only and 3G Only, the modes its own web page offers.

### Changed
- An S200 on firmware 8 saved as a generic "ZLT Router" switches to the new model automatically.
- The SMS tab says when the router's firmware can't read SMS, instead of showing an empty inbox.

### Fixed
- **A router that refused the login could be treated as logged in** when its reply only said the login failed (`success: false` or `NO_AUTH`), so every reading then failed with "Router session expired". CellDeck now shows "Router rejected login" and waits before trying again.

### Known limitations
- S200 on Inwi firmware 8.x: saving Wi-Fi settings, the Mobile Data switch, band and cell lock, and SMS aren't supported yet. CellDeck says so instead of sending the request. Wi-Fi settings can still be viewed.
- S200 on Inwi firmware 8.x: Devices follows the router's own list of connected devices, the same one its web page shows, so a device that joins or leaves can take a while to show up or disappear.

### Thanks
- @yyzza5 tested each build on their Inwi S200 and shared the router's web page scripts, which mapped its commands.

## 1.2.1 — 2026-12-16

### Fixed
- **Live download and upload speed, and Session RX/TX, stayed at zero on the ZLT X17U.** Its firmware rejects the traffic command CellDeck read the counters from (cmd 18). When a router does that, CellDeck now switches to its other WAN byte counter (cmd 133) and stays on it.
- **Live speed no longer flickers between 0 and spikes** on routers that refresh their byte counters only every few seconds (the X17U does, every 7–11 s). CellDeck now measures speed between counter updates and keeps showing it until the next one.

## 1.2.0 — 2026-12-15

**Android:** installs over 1.1.0 and keeps your saved routers. If v1.0.x is installed, uninstall it first.

### Added
- **ZLT S200 support** (Orange Morocco Darbox 5G S200) by @lhaj9 in #4. CellDeck detects it before login and shows 4G, LTE-A and 5G NSA signal, live speeds, connected devices on both Wi-Fi bands and neighbour cells. Network mode, band and cell lock, mobile data, Wi-Fi settings, ping, traceroute, SMS and reboot all work on it.
- On the S200, CellDeck reads Wi-Fi changes back from the router and says whether they were applied. (#4)
- "4G TDD Only" and "4G FDD Only" network mode labels. (#4)

### Changed
- An S200 saved as a generic "ZLT Router" by an earlier version switches to the S200 model automatically. (#4)
- Saving Wi-Fi no longer assumes WPA2 when the router doesn't report its security type: the router keeps its current setting.
- Tapping the network mode that is already active no longer re-applies it. (#4)

### Fixed
- Switching routers during a refresh no longer shows the previous router's data. (#4)

### Known limitations
- S200: 5G SA is untested. On firmware 2.1.13 the router's byte counter can under-report downloads from devices behind a second router connected by Ethernet, so live download speed reads low for them.

### New contributors
- @lhaj9 made their first contribution in #4, adding S200 support and testing it on their own router.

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
