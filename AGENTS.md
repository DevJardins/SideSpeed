# AGENTS.md

Read this before any change. Every rule below is true of the current code;
each cites the file or class that proves it. If a rule and the code disagree,
say which in your PR description and keep going; don't silently change either.

## Delegation and routing

The orchestrator is the Claude session the owner is talking to
(`Muse Wonder`, `reasoning_effort: high`, escalate to `max` only for deep debugging).
It plans, writes briefs, reviews and merges. Workers build.
Route for the lowest cost that gets the same result.

### Execution tiers and agent routing

Route work across three execution tiers in T3 Code based on task scope:

| Tier | Executor | Assign to | Rules |
| --- | --- | --- | --- |
| Tier 1 — Local Fast Worker | `OpenCode` → RTX 5090 `Qwen4 35B A3B` (`lmstudio/qwen4-35b-a3b`, local Tailscale endpoint, `131K` context, `temperature: 0.1`) | Single-file edits, unit tests, boilerplate, type fixes, docstrings, and isolated utility functions | Keep prompts strictly scoped to exact file paths and acceptance criteria. |
| Tier 2 — Multi-File Implementation & Diff Review (primary) | `Cursor` → Grok / Composer models | Multi-file feature execution from an approved plan and PR/diff audits | Uses included X Subscription weekly pool — do not select third-party Claude/GPT models in Cursor. Execute against the orchestrator's written plan in `docs/notes/plans/` (the private notes repo, §7); escalate architectural changes to Tier 3. |
| Tier 2 — Multi-File Implementation & Diff Review (secondary) | `Muse Code` → `muse-spark-1.3` Standard, `reasoning_effort: high` | 1M-context sweeps, multimodal UI/screenshot fixes, or overflow when Cursor's weekly pool is low | Same plan and escalation rules as the Tier 2 primary. |
| Tier 3 — Lead Orchestrator | `Claude Opus`, `Antigravity`, or `Muse Wonder` (`reasoning_effort: high`, escalate to `max` only for deep debugging) | System architecture, cross-module refactors, ambiguous debugging, and breaking features into Tier 1 / Tier 2 tasks. Wonder also takes long-running multi-step agent runs, 1M-context whole-repo sweeps, and computer-use/UI verification. | See the Tier 3 rules below. |

A few lines, a typo, or a config value stays with the orchestrator: a brief costs more than the fix.

Tier 3 rules:

1. For tasks touching 3+ files, write a concise markdown plan with checkboxes in `docs/notes/plans/<feature>.md` (the private notes repo, §7) before editing code.
2. Delegate scoped sub-tasks to Tier 1 and Tier 2 workers, then verify diffs and tests before closing.
3. Update the architecture notes in `docs/notes/` (the private notes repo, §7) whenever core design decisions or invariants change.

Escalation: Qwen failed it twice → Muse, from the same brief. Muse failed it too, or it needs open-ended investigation (a race, a root cause nobody has found, a design with no settled answer yet) → Codex or Antigravity. Qwen is unavailable and Muse is out of quota → Copilot, from the same brief.

Sensitive code (the helper, `CommandAllowlist`, installs and updates,
`TvIdentity`/`TvSessions`/`TrustedNetworks`, signing, CI) follows the same
routing. The orchestrator does a security review of every such diff against §5
before merging.

### A brief a worker can build from

Qwen and Muse build what the brief says and guesses at whatever it leaves open,
so leave nothing open. Every brief has:

- The goal in two sentences, and what is out of scope.
- Every file to create or change, with the types, function signatures and
  data shapes to add.
- Exact string keys and English copy, in the right `strings.xml`.
- The tests to write first, with their names and what each asserts.
- The AGENTS.md rules that apply, quoted.
- The test command (§7), "no `Co-authored-by` line", and "stop at opening the PR".

If you can't write it at that level yet, the design isn't done: finish it
(or give the open part to Codex or Antigravity) before a builder starts.

### Workers

Delegate with T3's `delegate_task`, each in its own worktree
(`isolation: "worktree"`; for site work, a worktree of `/Users/mdez/Developer/sidespeed-site`).

| Worker | Provider and model | Notes |
| --- | --- | --- |
| Qwen (Tier 1) | `opencode`, RTX 5090 `Qwen4 35B A3B` (`lmstudio/qwen4-35b-a3b`, local Tailscale endpoint, `131K` context, `temperature: 0.1`) | Default builder for app and site. Runs locally, so it has no quota. Give it the emulator path (§7). |
| Muse (Tier 2 secondary) | `muse`, `muse-spark-1.3` Standard, `reasoningEffort` high | Fallback builder. Not Wonder: it drains the quota. Give it the emulator path (§7). |
| Cursor (Tier 2 primary) | `cursor`, Grok / Composer models | Multi-file features from an approved plan and PR/diff audits. Included X Subscription weekly pool; do not select third-party Claude/GPT models in Cursor. |
| Codex | `codex`, `gpt-6.2-sol` | Hard work and second reviews. `high` for most tasks; `xhigh` only when needed. |
| Antigravity | `antigravity`, `gemini-4-neon`, `thought_level` high | Hard work, site builds, second reviews. |
| Copilot | `acpRegistry_github_copilot` | When Qwen is unavailable and Muse is out of quota. Set `allow_all` to on. |
| Muse Wonder (Tier 3 orchestrator) | `muse`, `muse-wonder-1.0`, `reasoning_effort` high (`max` only for deep debugging) | The orchestrator itself: long-running multi-step agent runs, 1M-context whole-repo sweeps, and computer-use/UI verification. Plans, briefs, reviews and merges; does not count as a Tier 2 Muse builder. |

The orchestrator reviews every worker PR and runs the tests before merging (§7).
A release the owner approved in this session is run by the orchestrator:
tag, check the draft, publish, update the site.

## 1. Project map

- `app/` is the Android TV app.
  Entry points: `app/src/main/java/io/github/devjardins/sidespeed/MainActivity.kt`
  (navigation and screens) and `SideSpeedApp.kt` (own DI graph in `AppContainer.kt`).
- `app/.../remote/` serves the Companion's remote-control reads and actions through
  `CompileStatusProvider` (`RemoteWire` in `shared/.../remote/`).
- `shared/` is toolkit-free Kotlin shared by all targets:
  theme tokens in `shared/.../theme/SsTokens.kt`,
  helper wire protocol in `shared/.../helper/HelperProtocol.kt`.
- `companion/` is the shared Compose Multiplatform companion UI
  (`companion/src/commonMain/.../ui/`):
  `Navigation.kt` routes, `CompanionViewModel.kt` state, `Components.kt` widgets.
- `companion-android/` is the thin Android wrapper (same version as the TV app).
  `companion-desktop/` is the desktop app (`MainKt`, jpackage installers).
- `bench-lab/` is the Mac-side benchmark lab (not shipped): drives TVs over `adb` with fixed, validated commands; spec `2026-11-30-benchmark-lab-design.md`.
- The helper is a shell-uid (`uid 2000`) process started from ADB via `app_process`
  (`app/.../helper/HelperMain.kt`).
  It listens on 127.0.0.1 only, first free port of
  `HELPER_PORT_FIRST..HELPER_PORT_LAST`, published in a port file.
- The helper runs one fixed request set, defined by `helper/CommandAllowlist.kt`.
  Client side: `helper/HelperClient.kt`.
  Connection handling: `helper/HelperServer.kt`.

## 2. UI copy

- Every TV control that acts on the TV or changes SideSpeed's behaviour there
  ships its Companion control in the same release, through `CompileStatusProvider`'s
  remote paths and methods. Exceptions: setup and pairing, the TV app's language,
  and the Home placeholder's revert button.
- Write plain, honest English with no jargon.
- Use short sentences.
- Use sentence case.
- Say what is true and nothing more.
- Never name third-party home screen apps (launchers) anywhere:
  UI copy, README, site or notes. Downloader (code 3503400),
  the app used to get SideSpeed onto the TV, is not a launcher and may be named.
- When no other home screen app is installed, the whole message is
  `ui/tools/HomeCard.kt`'s line (string `tools_home_no_other`):
  "Install another home screen app first, then come back here."
- On Fire OS the Home card shows only its own line
  (`ui/tools/HomeCard.kt`, string `tools_home_fire_os`):
  "Fire TV doesn't allow other home screens."
  No switching is offered there.
- Never tell people what to install.
  No recommendations, no browse lists of apps they do not have.
- SideSpeed installs the apps the person picks. An update must be signed
  with the same key as the installed app. The TV's helper path installs only updates (`install-update`); a new install from a source on the TV goes through Android's installer, which asks the person to confirm. Companion installs send a single `.apk` or split bundle (`.apks`/`.xapk`/`.apkm`/`.zip`) over a dedicated verified ADB session with local inspection and synthetic split names, and `README.md` and `SECURITY.md` say so.
- The feature is "Trusted Network", never "home network".
  In UI labels and titles it is "Trusted Network";
  in running prose "trusted network" is fine.
  See `first_run_title`, `home_trust_banner`, `settings_trusted_networks` in `companion/src/commonMain/composeResources/values/strings.xml`.
- State caveats plainly, next to the choice they qualify.
- Setup warns that ADB debugging must stay on and that anyone
  on the network could ask the TV for access
  (`ui/setup/SetupScreen.kt`, string `setup_adb_warning`).
- The animation speed card says "It does not make apps load faster"
  (`ui/tools/AnimationsCard.kt`, string `tools_animations_body`).
- Companion UI copy lives in `companion/src/commonMain/composeResources/values/strings.xml`
  (accessed via `stringResource` / `pluralStringResource` or `UiText` resource references).
  `companion-android/src/main/res/values/strings.xml` holds only `app_name`, `channel_restarts` and `channel_installs`.
  Never hard-code user-visible text in Companion Kotlin (`NoHardCodedTextTest` fails the build).
- TV copy lives in `app/src/main/res/values/strings.xml`, grouped by screen,
  with a translator note where the meaning isn't obvious.
  Never hard-code user-visible text in Kotlin (`NoHardCodedTextTest` fails).
- When the meaning of an English string changes, rename its key so every translation starts again; typo or punctuation fixes keep the key. `EnglishSnapshotTest` enforces this with `l10n/english-snapshot.tsv` in each module.
- A language ships only when at least 70% of its strings are translated
  (`LANGUAGE_BAR` in `app/build.gradle.kts`, the same bar in `companion/build.gradle.kts`,
  checked by `build-logic/.../LanguageGate.kt`). The build generates `ShippedLanguages`
  and `locales_config.xml` from that check; never edit either by hand.
- The language picker copy is fixed: "Language", "Same as device",
  "Not complete in this version. Showing English for now."
  (TV `about_language*` in `app/src/main/res/values/strings.xml`,
  Companion `settings_language*` in the Compose resources).
- Numbers inside sentences use `UiText.Decimal` / `UiText.Integer` (TV) or plain
  `Int`/`Long` and `UiText.Decimal` (Companion) so they follow the chosen language;
  addresses, ports, versions, hosts and package names stay `UiText.Ltr`.
- Translated copy follows the same rules.
  The glossary in `docs/TRANSLATING.md` is the source for product terms.
- Translations come from contributors in Weblate (`docs/TRANSLATING.md`);
  never supply a language's bulk translation. Small direct edits are fine:
  finishing the last few strings of a language that is mostly done, and removing
  keys English no longer has. `checkTranslations` guards them in CI
  (`build-logic/.../TranslationCheck.kt`, `.github/workflows/build.yml`).

## 3. TV focus and D-pad

- Every control is focusable with a visible focus ring.
- Every control is reachable by D-pad or keyboard.
- The ring is `SsDimens.FocusRing` (2dp, sage), applied in `ui/theme/Components.kt`.
- `SsButton` and `SsRow` use `ui/theme/ReplayingInteractionSource.kt`, so a control
  that gets focus while it is still attaching still draws its ring.
- Never regress remote navigation: no pointer-only gestures, no click-only rows.
- Returning from a screen restores focus where you were.
- `ui/apps/AppsScreen.kt` scrolls to the opened row and focuses it
  when coming back from Compile; first open focuses the active filter.
  (See commit "Put All first in My Apps and return focus where you were (#42)".)
- OK (center press) on an app row opens the Compile screen
  (`AppsScreen.kt` `onSelect` into `CompileScreen` in `MainActivity.kt`).
- Checkboxes never take first focus: the My Apps keep-boxes (`KeepBoxButton`)
  carry no `FocusRequester`, so initial focus lands on the filter or the row.
- D-pad right from a row reaches its checkbox by layout order (`AppsScreen.kt`).
- Number pads stay hidden unless asked for.
- The D-pad grid `ui/setup/PairingCodeGrid.kt` takes initial focus
  only when `focusFirst = true`.
- The pairing code passes `focusFirst = true`; the port field does not
  (`ui/setup/SetupScreen.kt`).

## 4. Visual rules

- All colours come from `SsTokens` (`shared/.../theme/SsTokens.kt`).
- The TV mirrors them in `ui/theme/Theme.kt` (`SsColors`).
- The companion mirrors them in `companion/.../ui/Theme.kt` (`Ss`).
- Revision 5 palette uses an obsidian canvas (`BACKGROUND #080C11`) with subtle emerald/cyan ambient washes, layered surfaces (`SURFACE #10161F`, `SURFACE_ALT #161F2B`, `RAISED #1E2A3A`), emerald primary accent (`ACCENT #34D399`), cyan live/Tailnet accent (`CYAN #38BDF8`), amber caution (`WARN_PILL_TEXT #F5B74F`), orange trust (`GLOW_TRUST #FB923C`), and coral danger (`GLOW_UNREACHABLE #F87171`).
- `textPrimary` is `#EEF2F7`. Pure white is never used. No bright neon fills and no lime.
- Headings and copy use bundled **Plus Jakarta Sans** (`Regular`/`Medium`/`SemiBold`/`Bold`) with tabular figures (`tabular()`) on numerical readouts and clean system fallback for non-Latin scripts.
- Branding and iconography use the obsidian-emerald lightning bolt mark (`SsLogoMark`) and resolution-independent `SsIcon` vector glyphs (`SsIcons.kt`).
- Pills and cards use the muted `*_PILL_BG` / `*_CARD_BG` tokens and soft signal washes. Semantic status and toggle tiles use **uniform perimeter signal borders** (`1.5dp`) with inline status or warning icons inside the tile (never an extra-thick side border).
- Focus uses a lighter surface (`FOCUS_BUTTON #243346` over `BUTTON #161F2B`) and adds the 2dp emerald ring (`ACCENT #34D399`); `SsButtonStyle.PRIMARY` uses `ACCENT #34D399` fill with dark `ACCENT_INK #052E1F` text.
- Reuse the `Ss*` components (`SsButton`, `SsCard`, `SsSignalCard`, `SsSignalRow`, `SsSignalBadge`, `SsRow`, `SsPill`, `SsSwitchRow`, `SsSegmented`, `SsMeterBar`, `SsSpeedComparison`, `SsCheckBox`, `SsModalSheet` in `companion/.../ui/Components.kt` and their TV twins in `app/.../ui/theme/Components.kt`).
- The companion app uses no Material libraries
  (plain `BasicText` and custom widgets); do not add any.

## 5. Helper and security

`SECURITY.md` explains these rules and their known limits for readers.
Keep it true when you change anything below.

- The helper trusts only the package on its launch line (`--pkg`, release when absent),
  only if it is SideSpeed's release or debug package and `pm path` names the APK
  the helper runs from (`HelperIdentity.kt`).
- The helper answers only SideSpeed's uid.
- `HelperServer.kt` checks the caller against the allowed uid
  (via `/proc/net/tcp{,6}` in `HelperMain.kt`) before reading any request byte,
  and closes anything else.
- It starts only when SideSpeed's uid resolves; with no uid it exits.
- The helper runs only `CommandAllowlist.kt` commands
  as a fixed argv via `ProcessBuilder`.
- It never runs `sh -c` and never passes unvalidated input to a shell.
- Unknown requests are refused with `EXIT_REFUSED` and logged
  (`"REFUSED ..."` in `HelperServer.kt`).
- Refusals are the contract: uid mismatch, non-loopback peer,
  overlong or non-ASCII request, wrong tokens, unvalidated package
  or class names, and short install bodies all fail closed.
- `install-self` accepts at most `MAX_INSTALL_BYTES` (64 MiB).
- `install-self` installs only the package the helper trusts (`selfPkg` in `SideSpeedPackages.ALL`).
- `install-update <pkg> <size>` updates one installed app: the helper first checks `<pkg>`
  is an installed third-party sideloaded app (never a store or system app) and refuses
  otherwise before reading any body byte; then it runs only
  `cmd package install -r --pkg <pkg> -S <size>` (no `-d`, `-t`, `-g` or `--user`).
  Cap is `MAX_UPDATE_BYTES` (200 MiB); SideSpeed's own package is refused here
  (self-updates keep `install-self`).
- SideSpeed self-updates check the APK against the release's `SHA256SUMS.txt`.
  Updates from a source check the checksum only when the source supplies one,
  such as an F-Droid hash or a GitHub asset digest.
  Both paths then check the package name and version (`app/.../update/UpdateVerify.kt`).
  The signing keys must exactly match the installed app's keys.
  A mismatch stops the update.
- `SourceUpdatesRunner` reuses the same opted-in update selection for
  `AppUpdater`'s unattended recheck before helper handoff, with a fresh
  installed-app list and current source settings. Stopping the daily job cancels
  its attempt before handoff. After handoff the updater owns result recording.
- Both Companion source-list pickers read at most `SourceListFile.MAX_FILE_BYTES + 1`
  bytes before rejecting an oversized file. `TvRemoteController` applies an
  import or picker result only while its original TV is shown.
- Tools writes are conservative too: disable is only
  `pm disable-user --user 0 <pkg>` and restore is only `pm enable <pkg>`;
  there is no uninstall form in `CommandAllowlist.kt`.
- Back to stock only ever touches the recorded original Home
  (`app/.../tools/HomeScreen.kt`).
- Reboot recovery adds four token-free helper forms (`grant-reboot-recovery`,
  `revoke-secure-settings`, `revoke-reboot-recovery`, `adb-trusted-networks`)
  that target only `selfPkg`. `CommandAllowlist.toArgv` stays `null` for
  `grant-reboot-recovery`, `revoke-reboot-recovery`, and `adb-trusted-networks`.
- Launch-time backup adds two token-free helper forms (`grant-read-logs`,
  `revoke-read-logs`) that target only `selfPkg`. `CommandAllowlist.toArgv`
  stays `null` for both.
- `adb-trusted-networks` runs `/system/bin/dumpsys adb` inside the helper and
  emits only validated lowercase BSSIDs (`TrustedBssids.parse`), never raw keys
  or user names.
- `launch-log <since>` runs a fixed `logcat` read of the two launch-time tags inside the helper and
  emits only validated `<epoch-ms> <package> <ms> <cold>` lines; no other log text leaves the helper.
- `WRITE_SECURE_SETTINGS` is used strictly for `adb_wifi_enabled = 1` inside
  parameterless `SecureSettingsWriter.enableAdbWifi()`, enforced by
  `SecureSettingsGuardTest`. Turning "Auto-start helper" off persists OFF +
  `pendingRevokes = true`, clears allowed BSSID hashes, and cancels jobs before
  invoking helper revokes (`enabled == false && !pendingRevokes` implies zero
  recovery permissions remain granted).
- Helper powers may grow when a feature needs them. Each new form is an
  exact-token `CommandAllowlist.kt` entry with a fixed argv, tests for
  allowed and refused cases, and a `SECURITY.md` line, all in the same PR.
- Loosening an existing form's validation needs the owner's decision.
- The TV app's own ADB session and the Companion's ADB session run only
  commands built by fixed builders (`HelperLaunch`, `ConnectionStrategy`,
  `TvCommands`), never text from outside input.
- Every Companion session proves the TV before any other command
  (`TvIdentity.prepare` in `TvSessions.open`). A TV saved before this check
  existed gets a secret only after its serial still matches, and only from
  an action the person started (`mayEnroll`); a wrong serial
  closes the session (`TvWrongDevice`). A failed proof
  closes the session and is not retried in the background.
- A Trusted Network matches on router address and subnet, then
  (`TrustMatcher` in `companion/.../net/TrustedNetworks.kt`): with a recorded
  router hardware address, one shared DNS server (or none on both sides) and
  that address; without one,
  exactly the same IPv4 DNS servers, ignoring IPv6 and Tailscale's
  100.64.0.0/10. A recorded hardware address is never changed.
- `bench-lab` validates every value it passes to `adb shell` (`requireSafe`) and refuses devices not in its git-ignored `lab-devices.json`.
- `CompileStatusProvider` stays exported so `adb shell content` can reach it;
  `exported="false"` would hide it from the shell user. The manifest sets both
  `readPermission` and `writePermission` to `android.permission.DUMP`, which the
  shell holds and a normal app does not. A signature permission would block the
  shell. It requires shell uid 2000 as the first check of
  `call()`, `dispatchCall()`, `query()`, and `dispatchQuery()` before reading
  arguments, query parameters, or state. Only the status query `/now` (or the
  empty path) relies on the DUMP read permission instead of that uid check.
  `insert`, `delete`, and `update` throw. Root (uid 0) is refused
  on all shell-only paths.
- `RemoteReads` serves sixteen shell-only topics from in-memory snapshots:
  `/checkup`, `/health`, `/jobs`, `/space`, `/animations`, `/home`, `/extras`,
  `/recovery`, `/apps`, `/history`, `/app`, `/about`, `/sources`, `/source_offer`,
  `/ops`, and `/storage`.
  Only `/extras` permits
  a single optional `?variant=<id>`, with exact ID syntax and membership in the
  TV's effective list, only `/app` and `/ops` each permit a single required `?pkg=<pkg>`
  naming an installed app in the TV's list, only `/storage` takes no parameter, and only `/source_offer` permits a single
  required `?id=<id>` naming an existing source. Unknown paths and malformed
  parameters return no cursor. Read failures and job outcomes use codes.
  The TV reports API level 7.
- `RemoteCalls` accepts thirty-five methods: `checkup_refresh`, `checkup_fix`,
  `checkup_fix_all`, `cleanup_now`, `cleanup_threshold`, `animations_set`,
  `animations_restore`, `home_make`, `home_back`, `extras_off`, `extras_on`,
  `extras_restore_all`, `extras_suggestion`, `recovery_on`, `recovery_off`,
  `keep_set`, `auto_mode`, `auto_learned`, `app_mode`, `compile_floor`, `launch_measure`,
  `launch_compile_timed`, `try_speed`,
  `share_launch`, `launch_reading`, `share_launches`, `remove_shared`,
  `source_add`, `source_remove`, `source_set`, `source_check`,
  `source_add_new`, `source_link`, `state_refresh`, and `ops_clear`.
  `checkup_fix` accepts only a runnable fix currently shown on the TV. Home
  changes require an eligible installed component or the recorded original, and
  Fire OS refuses Home, Try speed and recovery changes. Extras changes check the
  current list, eligibility, and a batch of at most 100 distinct valid package
  names. App calls require a listed installed package, and SideSpeed's own
  package is refused for keep, `app_mode`, measure, timed compile and Try speed.
  `state_refresh` reads one listed package's compile state (SideSpeed's own package is allowed)
  as one job per package, with a 10 s timeout that stores `unknown`. `ops_clear` clears one
  listed package's History and acknowledges without a job. Both refuse any extra. Source
  calls go through `SourceActions`: `source_add` requires a listed installed sideloaded
  app (SideSpeed's own package refused, an F-Droid address's `pkg`, when given, must name that app, the raw
  `url` extra is at most 2048 printable ASCII chars with no trimming leniency), and
  `source_remove`, `source_set` and the single-source `source_check` require an
  existing source id (an unknown check id fails inside the job as `invalid_arg`).
  A check within 60 s of the source's last completed check (judged under the check
  lock) runs no network call; the check after an add is a fire-and-forget job, one
  pending per id until it completes, cancelled once the source is removed; a
  request already sent finishes so a GitHub rate limit still sets the back-off.
  A `source_check` job's `count` is the number of results stored. The `app`
  row carries the stored filters (`before_filter`/`after_filter`, known names
  only) and `share` follows the TV's own share check, with `not_showing` when
  nothing is ready. The `/sources` rows carry one source each in store order with
  the standard `v` and `kind` columns plus the source columns `id`, `source_kind`, `url`, `pkg`, `state`, `latest` (the picked release's
  version name), `prerelease`, `filter`, `last_check`, `error`, `install`, `auto`; `direct_url` rows omit
  the URL's query string and fragment. Before the TV has read its sources once, `/sources` returns a single `head` row
  with `state` `loading`; the Companion keeps its previous rows and reads again. `/source_offer` answers the same way before that first read, and the Companion reads it again. Only `extras_off` and `extras_on` accept the typed `variant`
  string extra,
  `keep_set` the typed `keep` boolean extra, `launch_compile_timed` and `app_mode` the
  typed `mode` string extra, `source_add` the typed `url` string extra, `source_add_new`
  the `url` string extra plus an optional typed `pkg` string extra,
  `source_link` the typed `pkg` string and `version_code` long extras, and `source_set`
  the typed `prerelease` and `auto` booleans and `filter` string extras; a present extra with the
  wrong type, including an explicit null for `filter`, `prerelease`, `auto` or `pkg`, is refused.
  Jobs share effect locks,
  including the space lock
  for manual cleanup, Check-up's clean-up fix, and Fix all, the launch and
  home locks for launch timing and Try speed, and the sources lock
  for source checks, held until the check really finishes. `recovery_off` acknowledges
  persisted Off without creating a job. `SECURITY.md` lists each method's
  argument and effects.
- The provider also accepts the legacy methods `compile_package`, `optimize_now`,
  `reset_package`, and `add_launches`. `TvCommands.kt` builds their fixed
  `content call` forms at `content://io.github.devjardins.sidespeed.status/now`.
  Only `compile_package` accepts the optional boolean `keep` extra. It runs
  in the verified install session from `TvSessions.openForInstall` with a
  120 s install timeout. `optimize_now` and `reset_package` run in normal
  verified sessions from `TvSessions.open`. `reset_package` refuses SideSpeed's
  own package. `add_launches` accepts up to 50 semicolon-joined
  `LaunchLog.format` tuples and refuses the whole batch on a bad line. Companion
  sends it in the same verified session as the status card at most every
  15 minutes per TV, only when the status row's `helper` column reads `down`.
  A missing helper column reads as up.

## 6. Versions and releases

- Bump only `sidespeed.versionName` in `gradle.properties`.
- The Android `versionCode`s (TV and companion,
  `major*10000 + minor*100 + patch`) derive from it in the root `build.gradle.kts`.
- The desktop package version (`(major+1).minor.patch`) derives from it
  in `companion-desktop/build.gradle.kts`.
- User-facing text (release notes, site, README) always shows the app
  version, never the desktop package number.
- The app itself reports the plain version via generated `CompanionVersion`.
- Write release notes in `.github/release-notes/vX.Y.Z.md`.
- Pushing a `v*` tag makes CI (`.github/workflows/build.yml`) build everything
  and create a draft release.
- The draft carries versioned files, `SHA256SUMS.txt`, and fixed-name copies
  (`SideSpeed.apk`, `SideSpeed-Companion.apk`, `.dmg`, `.msi`, `.deb`, `.rpm`, `.AppImage`)
  for the Downloader code and sidespeed.app links.
- Publishing the draft is manual and needs the owner's go-ahead.
- Before tagging, merge the open Weblate translation PRs whose checks pass.
- Merge Weblate PRs (branch `weblate-sidespeed-tv-app`) with a merge commit,
  never squash or rebase. Weblate needs its own commits on `main`; otherwise
  it fails to merge and locks its components (`docs/TRANSLATING.md`).
- The release notes list the included languages and any with English mixed in,
  taken from the gate's output (`build-logic/.../LanguageGate.kt`).
- Every release also updates sidespeed.app (separate repo:
  `/tv`, `/companion.apk`, `/mac`, `/windows`, `/linux` links and changelog).
- Every release also updates the `README.md` feature and release sections.

## 7. Workflow

- Agents may use every installed plugin, skill and tool in full
  The rules in this file (copy, focus, visuals, security, releases) still apply
  to whatever those tools produce.
- Specs and plans go in `docs/notes/` (`specs/`, `plans/`).
  In every checkout that path is a link to the private notes repo's
  `app/notes`; they are saved there, never in this repo.
  In a new worktree, make the link before writing to it.
- Read the linked spec or plan file first; plans name their spec at the top.
- Then test-driven development: write the failing test, watch it fail,
  implement, watch it pass.
- Run one Gradle build at a time per checkout (parallel agents use separate
  worktrees), with the SDK exported first:
  `export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools`
  (it may be unset in a fresh shell).
- Test tasks (also what CI runs):
  `./gradlew :shared:allTests :companion:allTests :app:testDebugUnitTest :companion-desktop:test :bench-lab:test && ./gradlew -p build-logic test && ./gradlew checkTranslations`
- CI runs `checkTranslations` with `-Pl10nBase` on pull requests
  (`.github/workflows/build.yml`); pass the same flag locally to compare with a base.
- Release builds per module (see "Building" in `README.md`):
  `./gradlew :app:assembleRelease`
  `./gradlew :companion-android:assembleRelease`
  `./gradlew :companion-desktop:packageDmg :companion-desktop:packageMsi :companion-desktop:packageDeb :companion-desktop:packageRpm :companion-desktop:packageAppImage`
- The emulator binary is
  `/opt/homebrew/share/android-commandlinetools/emulator/emulator`
  (not on PATH).
- AVDs: `sidespeed-tv` (Android 34, TV) and `sidespeed-api28` (Android 28).
- Animation and trim-caches runs go on the emulator, never on real hardware.
- Commit messages are plain sentences
  with no `Co-authored-by` or other trailers.
- Never commit planning notes (`HANDOFF.md`, `SPEC.md`, `MUSE_TASK.md`,
  `docs/notes/`, `tools/`).
- Never commit key material (`*.jks`, `*.keystore`, `keystore.properties`,
  passwords); keystores are gitignored and only the owner handles signing.
- One PR per task, against `main`.
- When work has been scoped by the owner, agents may merge a PR without separate
  merge approval once the full test set passes, CI is green, and they know of no
  bugs in it. If scope is ambiguous, a check fails, or a known bug remains, ask
  the owner before merging. Weblate PRs still use a merge commit.
- Never tag or publish unless the owner asked for it in this session.
- Delegated workers (Qwen, Muse, Codex, Antigravity, Copilot) stop at opening the PR;
  the agent that delegated reviews it and decides whether to merge.
