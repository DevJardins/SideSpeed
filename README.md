<div align="center">

<img src="docs/brand/sidespeed-logo-2026.png" alt="SideSpeed logo" width="96" />

# SideSpeed

**Native speed for sideloaded apps on Android TV, Google TV, and Fire TV — free, open source, no root.**

[![Latest release](https://img.shields.io/github/v/release/DevJardins/SideSpeed?style=flat-square&color=34D399&labelColor=10161F)](https://github.com/DevJardins/SideSpeed/releases)
[![CI](https://img.shields.io/github/actions/workflow/status/DevJardins/SideSpeed/build.yml?style=flat-square&label=CI&color=34D399&labelColor=10161F)](https://github.com/DevJardins/SideSpeed/actions)
[![License](https://img.shields.io/github/license/DevJardins/SideSpeed?style=flat-square&color=38BDF8&labelColor=10161F)](LICENSE)
![TV Platforms](https://img.shields.io/badge/TV-Android%20TV%20%C2%B7%20Google%20TV%20%C2%B7%20Fire%20TV-161F2B?style=flat-square&labelColor=10161F)
![Companion Platforms](https://img.shields.io/badge/Companion-Android%20%C2%B7%20macOS%20%C2%B7%20Windows%20%C2%B7%20Linux-161F2B?style=flat-square&labelColor=10161F)
[![Translate on Weblate](https://img.shields.io/badge/Translate-Weblate-38BDF8?style=flat-square&labelColor=10161F)](https://sidespeed.app/translate/)
[![Telegram](https://img.shields.io/badge/Telegram-Community-2CA5E0?style=flat-square&labelColor=10161F)](https://t.me/SideSpeed)
[![GitHub Sponsors](https://img.shields.io/badge/-GitHub_Sponsors-EA4AAA?style=flat-square&logo=githubsponsors&logoColor=EA4AAA&labelColor=10161F)](https://github.com/sponsors/DevJardins)
[![Buy Me a Coffee](https://img.shields.io/badge/-Buy_Me_a_Coffee-F5B74F?style=flat-square&logo=buymeacoffee&logoColor=F5B74F&labelColor=10161F)](https://buymeacoffee.com/devjardins)
[![Ko-fi](https://img.shields.io/badge/-Ko--fi-38BDF8?style=flat-square&logo=kofi&logoColor=38BDF8&labelColor=10161F)](https://ko-fi.com/devjardins)

**[sidespeed.app](https://sidespeed.app)** · **[Setup Guide](https://sidespeed.app/setup/)** · **[Community Results](https://sidespeed.app/results/)** · **[Security](SECURITY.md)** · **[Telegram](https://t.me/SideSpeed)**

</div>

<!-- discord-guide:start -->

## Overview

Store-installed TV apps are compiled to native machine code ahead of time; sideloaded APKs skip that step, so they start and run slower. SideSpeed compiles the apps you pick on the TV, times how fast they launch before and after, and keeps them optimized whenever they update.

- **Latest release:** SideSpeed 0.10.3 makes compile state, storage use and the compile History inspectable on the TV and in the Companion, and Auto-optimize now keeps a configurable free-space floor — see the [v0.10.3 release notes](https://github.com/DevJardins/SideSpeed/releases/tag/v0.10.3).

### Quick install

| App | How to install | Platforms |
|---|---|---|
| **SideSpeed TV** | Open **Downloader** on TV and enter **`3503400`**, or open **[sidespeed.app/tv](https://sidespeed.app/tv)** | Android TV · Google TV · Android-based Fire TV |
| **SideSpeed Companion** | Download from **[sidespeed.app/phone](https://sidespeed.app/phone)** (Android) or **[sidespeed.app](https://sidespeed.app)** (desktop) | Android · macOS (Apple Silicon) · Windows · Linux |

> [!WARNING]
> **Before you start:** ADB debugging must stay on while SideSpeed runs, so anyone on your network could ask the TV for access — only set this up on a **Trusted Network** (a network you trust). Fire TV Sticks running **Vega OS** cannot run Android apps and are not supported.

### Quick setup

- **Google TV & Android TV:** Enable **Wireless debugging** under **Settings → System → Developer options**, open SideSpeed, accept the ADB prompt (**Always allow** → **Allow**), or choose **Pair with a code instead** if it does not connect automatically.
- **Fire TV:** Enable **ADB debugging** under **Settings → My Fire TV → Developer options**, open SideSpeed, then use **SideSpeed Companion** on Android or desktop to press **Trust this network** → **Add a TV** → accept **I understand. Connect the older way.** (unencrypted legacy ADB) and approve **Always allow** on the TV.

<!-- discord-guide:end -->

## What SideSpeed includes

| Area | What it does |
|---|---|
| **Compile & Keep Optimized** | Runs ART `speed` (default) or `speed-profile` compilation per app, supports explicit **Auto**, `speed`, or `speed-profile` per-app overrides, and automatically switches or recompiles kept apps via **Auto-optimize** (`All apps`, `Sideloaded only`, `Selected apps`, or **Smart Mode** model picks and combined recommendations + 20-run History), keeping a configurable free-space floor. Each app's page reads its exact compile state from Android's own records, with a local History of every compile and reset. |
| **Launch Timing & Benchmarks** | Measures cold launch speed before and after compiling (`Measure`, `Try speed` for eligible home screens), checks each run was a true cold launch when Android reports it, discards a test if the app updates or its compile state changes mid-test, resets apps automatically when a measured run isn't faster, and offers opt-in sharing to `api.sidespeed.app` / [sidespeed.app/results](https://sidespeed.app/results). |
| **Sideloaded App Updates & Bundles** | Checks `sidespeed.app/updates.json` daily on-device (your app list stays private), verifies checksum, package, version, and exact signer equality for same-key TV **Update now** installs, and lets Companion push single `.apk` or split bundles (`.apks`, `.xapk`, `.apkm`, `.zip`) with local inspection and synthetic split names. |
| **Update sources** | Follow an app at its own releases: GitHub, GitLab, Codeberg, an F-Droid repo (signed index checked against its fingerprint), or a direct `.apk` link. Add sources in **Tools → Update sources** on the TV or from Companion, or send an address from your phone with **Send from a phone** (it passes through SideSpeed's server and is deleted when the TV reads it, or after 10 minutes), with an opt-in for pre-releases and a file filter per source. A source can also follow an app you don't have yet: the TV installs it after Android's installer asks you to confirm, or Companion installs it over ADB. The TV checks each source once a day straight from the TV, so those sites can see which apps you follow, and can notify you when an update is ready. Updates show the same badge and **Update now**, and install only when the package matches, the version is newer, and the signer set equals the installed app's. Auto-update is off unless you turn it on for one source; then verified updates install without asking, at most three a day. Companion can import and export your sources as a source list file. |
| **Box Tools** | **Check-up** one-press fixes, **Box health** (Android/memory/storage/helper), **Storage screen** listing every app's size, **Auto-start helper** auto-recovery (Google TV 11+ on Wi-Fi), **Free up space** manual/scheduled cache cleanup, **Animations** (*menus feel faster; it does not make apps load faster*), **Turn off extras** (disables maker bloat via MIT-licensed [CleanYourTV](https://github.com/Gathin23/cleanyourtv)), and **Home screen** switcher (Google TV / Android TV). |
| **SideSpeed Companion** | Remote control across Android, macOS, Windows, and Linux over **Trusted Networks** or desktop **Tailscale** tailnets, displaying uniform green (LAN), blue (Tailnet), orange (attention needed), or red (unreachable) card borders with live compile progress and per-TV Tool/App control, plus compile state, History and Storage views matching the TV app. |

## Reference guides

<details>
<summary><b>Setup &amp; when the helper stops</b></summary>

Restarting the TV, turning ADB off, or updating SideSpeed stops the helper process.

- **Google TV / Android TV:** Open SideSpeed again, or enable **Auto-start helper** in **Tools** (Android 11+ on Wi-Fi) so the helper restarts itself after reboots.
- **onn devices:** Rebooting turns Wireless debugging off; re-enable it or turn on **Auto-start helper** in **Tools**.
- **Fire TV:** Open **SideSpeed Companion** on a Trusted Network to restart the helper without needing a PC.

</details>

<details>
<summary><b>Keeping apps optimized, launch timing &amp; privacy</b></summary>

- **My Apps:** Filter by **All** or **Sideloaded**, toggle keep boxes per app, or open an app to pick **Auto**, `speed`, or `speed-profile`, measure launches, compile timed runs, or **Reset** Android back to its baseline state.
- **Home screen (`Try speed`):** On Android 14+ (excluding Fire TV), `Try speed` temporarily switches to a plain SideSpeed screen, compiles and times your home screen app, keeps `speed` only when it launches faster, and switches right back.
- **Opt-in launch sharing:** Nothing is sent unless you explicitly accept. When enabled, SideSpeed sends TV model, coarse device context, Android version, package name/version, compile setting, and timings (including every individual cold-launch run) with a random sharing ID to `api.sidespeed.app`. Toggle **Share launch times** or press **Remove my shared results** in **About** at any time. **Share this result** lets you preview every field before submitting a single benchmark card.
- **Background safety:** Pending compile jobs pause while the helper is down and resume once it restarts. SideSpeed also self-compiles on leaving the app while the helper is running. Work requires `speed` storage overhead (tens of MB per app; large apps can take ~3 minutes on a Fire TV Cube). **Keep free space** in Auto-optimize (500 MB, 1 GB or 2 GB) skips `speed` compiles while free space is below it, and Auto-optimize's history says so.
- **Compile state & History:** Each app's Compile screen shows Android's own compile state (Full, Profile-guided, Verified only, Mixed, Not compiled, Interpreted or Unknown) with the time it was read and **Refresh**, plus a History of compiles and resets kept only on the TV: result, time taken, state before and after, and the approximate change in free space. **Clear history** removes it.

</details>

<details>
<summary><b>SideSpeed Companion, Trusted Networks &amp; Tailscale</b></summary>

- **Installers:** Get `SideSpeed-Companion.apk` (Android), Apple Silicon `.dmg` (macOS), `.msi` (Windows), or `.deb`/`.rpm`/`.AppImage` (Linux) from [sidespeed.app](https://sidespeed.app) or [Releases](https://github.com/DevJardins/SideSpeed/releases).
- **Unsigned desktop notice:** On macOS right-click → **Open** twice; on Windows SmartScreen click **More info** → **Run anyway**.
- **Trusted Networks:** Companion never transmits on untrusted networks and needs no location permission. Networks match by router IP/subnet, DNS servers, and recorded router hardware address where available; IPv6-only networks are never trusted. TVs prove identity on connect (`Confirm` on Home for legacy entries). See [SECURITY.md](SECURITY.md) for boundaries and limits.
- **Tailscale (desktop):** Adding a TV by its Tailscale address trusts your own tailnet (other tailnets are refused). Manage trusted tailnets under **Settings → Tailnets**.
- **Discovery & card borders:** **Find TVs** scans the Trusted Network subnet (up to `/16`, or custom `/16`–`/30`). Card borders show green (Trusted Network), blue (Tailscale), red (unreachable), orange (needs confirmation/pairing/older-connection acknowledgment), or neutral grey (not checked here yet).
- **Remote installs:** **Install an app** verifies a dedicated ADB session with local archive inspection and synthetic split names for `.apk`, `.apks`, `.xapk`, `.apkm`, and `.zip`, then queues compilation afterward.

</details>

<details>
<summary><b>Tools details &amp; updating SideSpeed</b></summary>

- **Auto-start helper (Google TV / Android TV 11+ on Wi-Fi):** Off by default. Grants system-settings and Wi-Fi SSID read permission strictly to re-enable Wireless debugging on your allowed networks — revoking both permissions when switched off.
- **Free up space:** **Clean up now** clears app caches while preserving app data (apps may reload artwork); **Automatic cleanup** maintains 500 MB, 1 GB, or 2 GB free.
- **Storage:** **See what uses space** lists every app's size, largest first, with **All**, **Sideloaded** and **Kept optimized** filters. App sizes count the APK files. Data and cache sizes show only if you allow SideSpeed usage access in the TV's settings (**Enable storage insights**, Android 8+). This permission is optional, SideSpeed never grants it to itself, and the sizes never leave the TV. Without it those columns show —.
- **Turn off extras:** Disables (never uninstalls) manufacturer extras using device-matched [CleanYourTV](https://github.com/Gathin23/cleanyourtv) lists, never selecting anything automatically and protecting Settings, keyboard, WebView, and setup apps. **Turn on selected** and **Restore everything** reverse any change.
- **Home screen:** Google TV / Android TV lets you pick an installed alternative home screen or **Back to stock** (note Google TV's own home screen must be disabled in **Turn off extras** first; Fire TV displays its restriction notice and makes no changes).
- **Updating SideSpeed:** Checks GitHub releases every 6 hours (or manually in **About → Check for updates**), verifies SHA-256 checksum, package name, signer key, and version before **Update now** applies. Alternate direct install: `SideSpeed.apk` from [Releases](https://github.com/DevJardins/SideSpeed/releases) via Downloader, LocalSend, or `adb install`. Self-update requires 0.5.0+ (0.5.4+ on Fire TV / Android 9).

</details>

<details>
<summary><b>Languages, tested devices &amp; building from source</b></summary>

### Languages

- **TV app:** English shipped. Arabic is at 56%, below the 70% needed to ship.
- **Companion:** English shipped. A language ships automatically once at least 70% of it is translated.
- Help translate via [sidespeed.app/translate](https://sidespeed.app/translate/) — details in [docs/TRANSLATING.md](docs/TRANSLATING.md).

### Tested hardware

| Target | Verified scope |
|---|---|
| Fire TV Cube Gen 3 (Fire OS 7.7.1.7) | Helper started via Companion / PC, app compiles verified |
| onn 4K Pro (Android 14) | On-device Wireless debugging helper, pairing code with macOS Companion, LAN & Tailscale card states |
| Android Companion + Fire TV Cube Gen 3 | First run, Trusted Network matching, helper restart, remote tools |
| `.msi`, `.deb`, `.rpm`, `.AppImage` installers | Built in CI |

### Building & tests (JDK 21 + Android SDK)

```bash
./gradlew :shared:allTests :companion:allTests :app:testDebugUnitTest :companion-desktop:test :bench-lab:test
./gradlew -p build-logic test
./gradlew checkTranslations
```

Release builds:

```bash
./gradlew :app:assembleRelease
./gradlew :companion-android:assembleRelease
./gradlew :companion-desktop:packageDmg :companion-desktop:packageMsi :companion-desktop:packageDeb :companion-desktop:packageRpm :companion-desktop:packageAppImage
```

Linux `.AppImage` builds require `appimagetool` on `PATH` (or `-Pappimage.tool=/path/to/appimagetool`). Run desktop Companion from source with `./gradlew :companion-desktop:run`. For release signing, copy `keystore.properties.example` to `keystore.properties` (or set `SIDESPEED_*` env vars). See [docs/RELEASING.md](docs/RELEASING.md).

</details>

## Badges for app developers

<a href="https://sidespeed.app/results/#badges"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/static.svg"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/static.svg?theme=light"><img alt="Faster with SideSpeed" src="https://api.sidespeed.app/badge/static.svg"></picture></a>

Has SideSpeed made your app faster? Pick an app, style, theme, and snippet in the interactive badge builder at **[sidespeed.app/results/#badges](https://sidespeed.app/results/#badges)**.

For an Android TV or Fire TV app already on [sidespeed.app/results](https://sidespeed.app/results/), use your package name in Markdown:

```markdown
[![Faster with SideSpeed](https://api.sidespeed.app/badge/<package>.svg)](https://sidespeed.app/results/?q=<package>)
```

Live badges show the measured change from [sidespeed.app/results](https://sidespeed.app/results/) and drop the "Faster" claim when an app measures unchanged, slower, or has no tests yet.

<details>
<summary><b>Preview static styles &amp; copy snippets</b></summary>

**Pill (28px)**

<a href="https://sidespeed.app/results/"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/static.svg"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/static.svg?theme=light"><img alt="Faster with SideSpeed" src="https://api.sidespeed.app/badge/static.svg"></picture></a>

```html
<a href="https://sidespeed.app/results/"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/static.svg"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/static.svg?theme=light"><img alt="Faster with SideSpeed" src="https://api.sidespeed.app/badge/static.svg"></picture></a>
```

```markdown
[![Faster with SideSpeed](https://api.sidespeed.app/badge/static.svg)](https://sidespeed.app/results/)
```

**Compact (20px)**

<a href="https://sidespeed.app/results/"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/static.svg?style=compact"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/static.svg?style=compact&theme=light"><img alt="Faster with SideSpeed" src="https://api.sidespeed.app/badge/static.svg?style=compact"></picture></a>

```html
<a href="https://sidespeed.app/results/"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/static.svg?style=compact"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/static.svg?style=compact&theme=light"><img alt="Faster with SideSpeed" src="https://api.sidespeed.app/badge/static.svg?style=compact"></picture></a>
```

```markdown
[![Faster with SideSpeed](https://api.sidespeed.app/badge/static.svg?style=compact)](https://sidespeed.app/results/)
```

**Live per-app options**

- **Styles:** `style=pill` (default), `style=compact`, or `style=card` (Benchmark card)
- **Themes:** `theme=dark` (default) or `theme=light`
- **Compile mode filter:** `mode=speed` or `mode=speed-profile`
- **Shields.io JSON endpoint:** `https://api.sidespeed.app/badge/<package>.json`

Auto light/dark HTML template for a live app badge:

```html
<a href="https://sidespeed.app/results/?q=<package>"><picture><source media="(prefers-color-scheme: dark)" srcset="https://api.sidespeed.app/badge/<package>.svg"><source media="(prefers-color-scheme: light)" srcset="https://api.sidespeed.app/badge/<package>.svg?theme=light"><img alt="SideSpeed launch results for <package>" src="https://api.sidespeed.app/badge/<package>.svg"></picture></a>
```

</details>

## Support & License

SideSpeed is free and open-source software licensed under the **GPLv3** ([LICENSE](LICENSE); third-party notices in [NOTICE](NOTICE)).

- Questions or feedback: [SideSpeed Telegram group](https://t.me/SideSpeed) · bug reports: [GitHub issues](https://github.com/DevJardins/SideSpeed/issues)
- Support development: [GitHub Sponsors](https://github.com/sponsors/DevJardins) · [Buy Me a Coffee](https://buymeacoffee.com/devjardins) · [Ko-fi](https://ko-fi.com/devjardins)

## Logo & Typography

SideSpeed's obsidian-and-emerald lightning bolt mark and assets are generated from `docs/brand/make-icons.py` (`docs/brand/ATTRIBUTION.md`). In-app and brand typography uses **Plus Jakarta Sans** under the SIL Open Font License 1.1 (`docs/brand/fonts/OFL.txt`).
