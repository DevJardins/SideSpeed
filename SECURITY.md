# Security

SideSpeed changes how a TV runs, so mistakes here matter.
This page says how to report a problem, what protects what,
and what SideSpeed does not protect against.

## Reporting a problem

Please report security problems privately through GitHub:
[Report a vulnerability](https://github.com/DevJardins/SideSpeed/security/advisories/new).

- Do not open a public issue for a security problem.
- Say what you found, how to reproduce it, and which version you used.
- Only the latest release gets fixes. Please check it is still a problem there.

This covers the code in this repository:
the TV app, its helper, the Companion apps (Android and desktop),
and the release files on GitHub.

## What SideSpeed sends and keeps

- No accounts and no ads. Launch times are shared only if you say yes; see below.
- One exception you choose each time: **Share this result** sends one launch result to sidespeed.app only after you see every field and press Send. It sends the TV model, Android version, app package and version, compile mode, the app's compilation state before and after, the two launch times, SideSpeed's version and a random sharing ID. The server keeps an IP address. **Remove my shared results** in About deletes everything that ID sent.
- The TV app downloads release info and updates from GitHub,
  and one update list from `sidespeed.app/updates.json`.
  An app update downloads from the address that list gives.
  Your app list never leaves the TV.
- The Companion uses your local network to find and check your TVs.
  It contacts GitHub for its own updates. When you install from an update source,
  it downloads the app from the address that source gives. Sources include GitHub,
  GitLab, Codeberg, F-Droid repositories, and direct file links you add.
- **Send from a phone** on the TV's Sources page uses SideSpeed's server at `api.sidespeed.app`.
  The TV asks it for a one-time code. That request carries no data, but like any web request it shows the server the TV's IP address.
  The phone sends one address to that code, and the TV reads it back with a secret only the TV has.
  The whole address passes through the server, including anything after `?` or `#`.
  The server deletes it when the TV reads it, or after 10 minutes.
  The TV accepts only an `https` address, and only while the code is still valid.
- The TV app can read app sizes for the Storage screen. Data and cache sizes need usage access
  (`PACKAGE_USAGE_STATS`), which is optional and only you can grant, in the TV's own settings.
  SideSpeed never grants it to itself and the helper is not involved. SideSpeed reads only storage
  sizes with it, keeps nothing, and sends nothing.
- The Companion never asks for location.
  The Trusted Network is recognised by its router, not by the Wi-Fi name.
- The TV app asks for location only when you turn on "Auto-start helper",
  to see which Wi-Fi network it is on. It never reads or keeps your position,
  and it sends nothing. It keeps only SHA-256 hashes of the networks Android
  trusts, on the TV. Each successful refresh replaces that list. If a refresh
  fails, SideSpeed keeps the last list it read. Turning the switch off takes the
  permission back.

### Launch times

SideSpeed notes how long your apps take to open. Once a day it sends those
times to `api.sidespeed.app/launches` to pick better compile settings for each
TV model. Each row sends exactly: `removal_id`, `tv_model`, `api`, `package`,
`version_code`, `filter`, `cold_count`, `median_ms`, `q1_ms`, `q3_ms` and
`app_version`. It never sends your name, accounts or what you watch. Your IP
address reaches the server to deliver this and is not kept. Sharing is off
until you answer. The first screen asks **Share launch times?** with
**Share** and **Don't share**, and nothing is sent before you answer
**Share**. **Share launch times** in About turns it on or off at any time.
This data is never sold; it is used to tune automatic compile settings. From
SideSpeed 0.9.7, combined times for each TV model are also shown at
sidespeed.app/results, without the random ID; when few TVs share an app, a row
can come from one TV. People who were already sharing are asked
again before anything more is sent. SideSpeed apps only ever download combined
per-model times; one TV on SideSpeed 0.9.7 or later can set its model's pick,
while data from older versions needs five TVs. **Remove my shared results**
in About deletes
everything this TV sent, launch times included. Once a day SideSpeed also
downloads the pooled launch-time summary from `api.sidespeed.app/launches/summary`.
That request sends nothing about your TV; SideSpeed keeps only the rows for its
own TV model.

## What protects what

### The helper on the TV

The helper runs as the shell user (uid 2000), so it can do more than a normal app.
It is kept small on purpose.

- It listens on 127.0.0.1 only, never on the network
  (`bind` in `app/.../helper/HelperMain.kt`).
- It trusts only the package on its launch line (`--pkg`, release when absent),
  only if it is SideSpeed's release or debug package and `pm path` names the APK
  the helper runs from (`HelperIdentity.kt`).
- It starts only when it can find SideSpeed's own uid. Otherwise it exits.
- It answers only SideSpeed's uid. It checks the caller's socket owner in
  `/proc/net/tcp` before it reads a single byte, and closes anything else
  (`HelperServer.kt`, `ProcNetTcp.kt`).
- It runs only the fixed commands in `CommandAllowlist.kt`,
  as a fixed list of arguments. It never runs a shell command line.
  Anything else is refused and logged.
- It proves itself on every request. SideSpeed sends a fresh random value,
  and the helper writes it where apps cannot write (`AckProofs.kt`).
  SideSpeed sends nothing more until it sees that proof (`HelperClient.kt`).
  This stops another app from pretending to be the helper.
- Its log is readable only by the shell user (`HelperLog.kt`).
- It never uninstalls anything. Turning an app off is `pm disable-user`,
  and turning it back on is `pm enable`.
- `pm compile --reset <pkg>` / `cmd package compile --reset <pkg>` drops one
  app's compiled code. The package must be valid and cannot be SideSpeed itself.
- For "Auto-start helper" on Google TV, the helper accepts four token-free commands
  targeting only SideSpeed's own trusted package (`grant-reboot-recovery`,
  `revoke-secure-settings`, `revoke-reboot-recovery`, and `adb-trusted-networks`).
  `adb-trusted-networks` runs `/system/bin/dumpsys adb` inside the helper and
  returns only validated lowercase Wi-Fi network addresses (BSSIDs); no keys or
  user names leave the helper.
- `launch-log <since>` runs a fixed `logcat` read of the two launch-time tags inside
  the helper and emits only validated `<epoch-ms> <package> <ms> <cold>` lines;
  no other log text leaves the helper.
- When the helper is down the TV app can read the same two tags itself
  (`AppLogReader.kt`, same 1 MiB / 5 s caps): only after the helper grants it
  `android.permission.READ_LOGS` (`grant-read-logs` / `revoke-read-logs`, each one
  fixed `pm` command targeting only SideSpeed's own trusted package), only while
  the person has not stopped reading from the About row (stopping drops the
  permission, pending when the helper is down). Android restarts SideSpeed when the
  grant lands, so the app asks for it only while none of its screens shows and no
  launch timing runs. Android showed no log-access
  prompt for these reads on API 28 or 34.

### Updates

- SideSpeed on the TV installs updates of apps already installed, and, from a source the person added, apps they don't have yet. A new install never uses the helper: Android's own installer asks the person to confirm.
  Companion can also install a single `.apk` or a split bundle (`.apks`, `.xapk`, `.apkm`, `.zip`) onto any saved TV over ADB.
- The TV checks the checksum for SideSpeed's own updates and updates from its built-in list.
  For updates from a source you added, the TV checks the checksum when the source supplies one.
  It then checks the package name, the version and the exact set of signing keys
  (`app/.../update/UpdateVerify.kt`). A source update must match the installed app's keys
  and any keys saved for that source. A mismatch stops the update.
  The version code must be higher than the installed one. An app update (never SideSpeed's own)
  may keep the same version code only when its version name is newer by numbers alone, with no
  pre-release marker; some apps ship releases that way. A lower version code always stops the update.
- When you start a source update on the TV, SideSpeed uses the helper's `install-update` command
  if the helper is available. If the helper is down before any APK bytes are sent,
  SideSpeed hands the verified APK to Android's installer for you to confirm.
  If Android requires permission to install apps, SideSpeed opens the permission settings
  so you can grant it and retry. SideSpeed checks the installed version before reporting success.
  When the update kept the version code, only the installed version name changing to the new one counts.
- Before a new install, `verifyNewInstall` checks the checksum when the source gives one, the package (when the source names it), that the app isn't installed yet and isn't SideSpeed, and the signer against the F-Droid repo's listed signer. Sources without a listed signer are trusted on first use. After a confirmed install the source pins the app's signer set, and every later update must match it. This holds even if the person closes SideSpeed's install card after Android's installer appears.
- App updates accept declared sizes from 1 byte through 200 MiB. Downloads are capped at 200 MiB even when the size is unknown and time out after 15 minutes. The deadline aborts the connection before closing the stream, and SideSpeed discards late downloads. Each request and redirect uses HTTPS. SideSpeed's own updater can use the emulator host over HTTP in debug builds.
- Source metadata requests use HTTPS and strip conditional request headers when a redirect changes origin. Each source request, redirects and body included, is cut off after 60 seconds the same abortive way. F-Droid indexes are limited to 64 archive entries, 1 MiB expanded per metadata entry, 128 MiB for the index itself, and 136 MiB expanded in total. The index streams to a temporary file in the app's cache dir, deleted afterwards, instead of sitting in memory twice; SideSpeed checks the pinned signer before reading the tracked package's entries from that file. An F-Droid APK must have a valid SHA-256 in the index to be offered.
- Companion installs inspect the file on the Companion device before anything is sent
  (`companion/.../install/ApkInspector.kt`): ZIP magic `PK\x03\x04`, an archive opened for seeking is checked from its end records first (`ZipLimits.kt`: at most 100,000 entries and a 32 MiB central directory, ZIP64 records included) so it is refused before it is indexed, outer bundle max 1,024 entries and 512 `.apk` entries, `AndroidManifest.xml` max 4 MiB, total selected splits max 2 GiB, reject `Android/obb/` bundles, ignore `standalones/` when `splits/` exists, and validate the package name with `PackageNames.isValid`. Each inner APK's binary manifest is parsed locally. A string pool that decodes to more bytes than it holds is refused, and so is a pool with more than 100,000 strings, a string over 256 KiB, more than 8,192 attributes on one element, or a resource-id map over 8,192 entries. A length that runs past the bytes still in its chunk is refused. Decompression is budgeted: a single APK may expand to at most 2 GiB while it is scanned, directory entries included, and one budget of 4 GiB covers everything read from all of a bundle's inner APKs together. Each entry's uncompressed size is capped at 2 GiB, and an APK is refused once 100,000 entries have been seen before its manifest and resource table are both found.
- Companion picks only the splits that match the TV's ABI, density and locale (`SplitSelector.kt`), assigns synthetic names `base.apk`, `split_1.apk`, …, and never uses names from the file.
- Companion streams the chosen splits over a dedicated verified ADB session (`TvSessions.openForInstall`) with a 120 s command timeout and a 30 minute transfer deadline.
  The same Trusted Network, identity proof and TLS gates apply.
  Companion uses fixed arguments for `package install-create -r -S <size> --pkg <package>`,
  `package install-write -S <size> <sessionId> <synthetic> -`, and `package install-commit <sessionId>`.
  The create command binds the session to the validated name from inspection, so the TV refuses a different package.
  For a source install, Companion reads the Android version on that same connection.
  On Android 9 and later it sends `-R` as the first option to refuse replacement.
  Older versions keep using `-r`. If Companion cannot read the version, the install stops.
  Companion copies each reviewed APK into a private temporary file and checks its size and SHA-256 against the inspection before it opens an install session: the whole file for a single APK, and each inner APK for a bundle. The copy stays open on the same file handle, and that handle is what gets streamed. The digest is checked again before committing. A mismatch refuses the install. If a session was already opened, it is abandoned.
  Companion re-checks the current Trusted Network before opening a new session to abandon an interrupted install.
  There is no `-d` downgrade flag, no `-t`, `-g` or `--user`. The TV package manager still refuses incompatible signatures or version downgrades.
- If the app on the TV came from Google Play or Amazon Appstore, that store can still replace the version Companion installed later. Companion shows that before you confirm.
- Source installs download over HTTPS. Companion checks any checksum, version code and signing keys the source supplies.
  After a successful install, Companion asks the TV to link the app to the source and save its signing keys.
  The download's ten-minute deadline covers the whole request, from the first connection through the last read.
  A timeout or cancellation disconnects the live connection before closing the stream.
  The signer check reads the block Android verifies. It tries v3.1 on SDK 33 and later, then v3 on SDK 28 and later, then v2.
  The v3.1 or v3 signer must cover the TV's SDK.
  It refuses duplicate block IDs and stops if it cannot read the TV's SDK or the signing keys.
  The install session checks again that the app is absent and stops if it cannot confirm that.
  A retry downloads a fresh file.
- Companion can import a source list file of up to 256 KiB. It reads locally and stops after one byte beyond that limit to detect an oversized file. Imports apply only to the TV selected when the picker opened, while that TV is still shown. Parsing caps nesting and preserves only the pre-release choice from each app's settings. Companion sends each usable entry through the same `source_add`, `source_add_new` and `source_set` calls as its add form, so the TV applies every rule above. Store apps are never followed and auto-update is never turned on by an import. Export writes only each source's package, address (an F-Droid address keeps its fingerprint), app name, owner and pre-release choice.
- No unattended install unless the person turned it on for that source, and only for a verified update. Auto-update runs in the daily background check, only through the helper's `install-update`, never for a new install or for SideSpeed, and never through the system installer. The TV records each helper handoff against a limit of three attempts in any 24-hour period, across job runs and restarts.
  Before handing an update to the helper, the TV confirms that the same source and file still match the installed app, device ABIs and current source settings. Stopping the daily job cancels an attempt before handoff. After handoff, the updater waits for the install outcome and records it even if the daily job has stopped.
- The helper caps installs at 64 MiB for SideSpeed itself and 200 MiB for other apps.
  It updates only installed sideloaded apps, never store or system apps.

### The Companion

The Companion keeps the helper running over ADB. ADB is powerful,
so the Companion is careful about where it connects and to what.

It can also install apps and trigger compiles over the same ADB link:

- A fresh install or an update is inspected locally first, capped and validated as described in "Updates" above, then streamed with synthetic split names. The TV's package manager still enforces signatures and version ordering.
- The TV is compiled next over `CompileStatusProvider.call()` (`app/.../status/CompileStatusProvider.kt`), which throws `SecurityException` unless `Binder.getCallingUid() == 2000` (the ADB shell user). That check is the very first statement of both `call()` and `dispatchCall()`, before any argument is read or state is touched. The shell command is the fixed `content call --uri content://io.github.devjardins.sidespeed.status/now --method compile_package --arg <pkg> --extra keep:b:<true|false>` or `--method optimize_now`, built by `TvCommands.kt`. Resetting an app is the fixed `--method reset_package --arg <pkg>`, also built by `TvCommands.kt` and run in a normal verified session, and it refuses SideSpeed's own package. An older TV without the provider reports `Unsupported` and the install still succeeds with a note to update SideSpeed on the TV. The provider stays exported so `adb shell content` can reach it. Its manifest requires `android.permission.DUMP` for both read and write. The shell holds DUMP and a normal app does not; a signature permission would block the shell. The `/now` query is gated by that read permission. `insert`, `delete`, and `update` require the write permission and throw.
- `CompileStatusProvider.query()` serves `/checkup`, `/health`, `/jobs`, `/space`, `/animations`, `/home`, `/extras`, `/recovery`, `/apps`, `/history`, `/app`, `/about`, `/sources`, `/ops`, and `/storage` from read-only in-memory snapshots. The first check requires shell uid 2000 on these paths and all unknown paths. Other callers, including root, receive `SecurityException`. An unknown path returns no cursor for shell. Only `/extras` accepts an optional query parameter, a single `variant=<id>` that must match the TV's current list. Only `/app` and `/ops` each accept a required query parameter, a single `pkg=<id>` that must name an installed app in the TV's list. `/ops` serves that app's History, newest first, at most 10 rows; unknown values are empty, never 0. `/storage` takes no query parameter: a head row (`free_bytes`, `total_bytes`, `state`, `tier`, `usage_page`) then one row per installed app. Before the first read the head `state` is `loading` and there are no items; a failed read serves `state` `failed`. Unknown sizes are empty, never 0. `/sources` takes no query parameter. Only `/source_offer` accepts a required query parameter, a single `id=<id>` that must name an existing source; it serves one row only when the source's app is not installed and the install offer names one file, else zero rows. Unknown parameters, duplicate parameters, and invalid values are refused.
- All Tools, Apps, Sources and Check-up calls require shell uid 2000. Only `extras_off` and `extras_on` accept the string extra `variant`, only `keep_set` accepts the boolean extra `keep`, only `launch_compile_timed` and `app_mode` accept the string extra `mode`, only `source_add` accepts the string extra `url`, only `source_add_new` accepts the string extra `url` and the optional string extra `pkg`, only `source_link` accepts the string extra `pkg` and the long extra `version_code`, and only `source_set` accepts the boolean extras `prerelease` and `auto` and the string extra `filter`. The legacy `compile_package` call accepts the boolean extra `keep`. Other extras are refused, as is a present extra with the wrong type, including an explicit null for `filter`, `prerelease`, `auto` or `pkg`.
- `checkup_refresh` (no argument) starts a forced check-up refresh using the same code as the TV's Check-up card.
- `checkup_fix <clean_up|optimize_now|retry_failed|restore_app>` runs that fix using the same code as the TV's Check-up card, refused unless the current check-up shows a finding with that fix.
- `checkup_fix_all` (no argument) runs the TV's Check-up card's Fix all sequence (refreshing first on a cold process).
- `cleanup_now` (no argument) starts the TV's manual cleanup. It shares the cleanup lock with automatic cleanup and with Check-up fixes that can clean up.
- `cleanup_threshold <off|mb_500|gb_1|gb_2>` saves the automatic cleanup threshold through the same setter as Tools.
- `animations_set <normal|faster|off>` applies a supported animation level through the TV's animation controller and records the original values.
- `animations_restore` (no argument) restores the saved animation values.
- `home_make <package>/<class>` accepts only an eligible Home component currently listed by the TV. Fire OS refuses it.
- `home_back` (no argument) restores only the recorded original Home. Fire OS refuses it.
- `extras_off <packages>` requires the `variant` string extra and a semicolon-separated batch of at most 100 unique package names. The TV validates the selected variant against the current list and refuses the full batch if any app is ineligible.
- `extras_on <packages>` uses the same variant and batch validation to turn eligible apps back on.
- `extras_restore_all` (no argument) restores apps from SideSpeed's recorded disabled list.
- `extras_suggestion <accept|dismiss>:<folder>` acts only on the exact list suggestion the TV currently shows.
- `recovery_on` (no argument) starts the TV's Auto-start helper setup with the existing pairing and permission checks. Fire OS refuses it.
- `recovery_off` (no argument) acknowledges the persisted Off choice synchronously. The TV clears trusted network hashes and cancels recovery work before revoking permissions. Fire OS refuses it.
- `keep_set <pkg>` takes the `keep` boolean extra and ticks or unticks that app's keep box through the same setter as My Apps, refusing SideSpeed's own package and unknown packages.
- `auto_mode <selected|sideloaded|all>` sets the Auto-optimize mode through the same setter as the TV's screen.
- `compile_floor <mb_500|gb_1|gb_2>` sets how much free space Auto-optimize keeps before a speed compile, through the same setter as the TV's screen.
- `auto_learned <on|off>` turns learned compile picks on or off.
- `app_mode <pkg>` takes the `mode` string extra (`auto`, `speed`, or `speed_profile`) to pin or clear a per-app compile override, refusing SideSpeed's own package and unknown packages.
- `launch_measure <pkg>` measures one app's launch time using the same runner as the Compile screen's Measure now, refusing SideSpeed's own package, unknown packages, and apps SideSpeed cannot open.
- `launch_compile_timed <pkg>` takes the `mode` string extra (`speed` or `speed_profile`) and times the launch before and after a compile, with the same refusals as `launch_measure`.
- `try_speed <pkg>` runs the measured speed experiment for the current Home holder through the same runner as the Compile screen, refused unless the package is the current Home. Fire OS refuses it.
- `share_launch <pkg>` sends the stored launch result for one app through the same sender as the Compile screen (payload v2, filters included), refused with `not_showing` when nothing is ready. The `app` row carries the stored `before_filter`/`after_filter` (known ART filter names only, empty otherwise) and reads `none` unless the TV's own share check passes.
- `launch_reading <on|off>` starts or stops reading launch times like the TV's About toggle.
- `share_launches <on|off>` turns the daily launch-time sharing on or off like the TV's About switch.
- `remove_shared` (no argument) removes every result this TV shared.
- `source_add <pkg>` takes the `url` string extra and adds an update source for that app through the same actions as the TV's Sources screen, refusing SideSpeed's own package, unknown or store-bought packages, bad URLs, and F-Droid addresses whose `pkg`, when given, names another app. The raw `url` extra is at most 2048 printable ASCII chars with no trimming leniency. A duplicate or a full store reads as `invalid_arg`.
- `source_remove <id>` removes the update source with that 12-lowercase-hex-char id, refused unless it exists.
- `source_set <id>` takes the `prerelease` boolean extra, the `filter` string extra (empty clears the asset filter), and/or the `auto` boolean extra, and changes that source in one store write, refused unless it exists and the filter is a valid glob. Turning `auto` on is refused for a direct file link and unless the source's app is installed, sideloaded and not SideSpeed. A row removed after the existence check still reads as `invalid_arg`.
- `source_check` (no argument) checks every due source; `source_check <id>` checks one source by id. Either runs as a job holding the `sources` effect lock until the check really finishes and reports `busy` while it is held. A check within 60 s of the source's last completed check, judged under the check lock, makes no network call; the check after an add is a fire-and-forget job, one pending per id, cancelled once the source is removed. A request already sent is allowed to finish, so a GitHub rate-limit answer still sets the shared back-off; a cancelled check starts no new request, and every source request, redirects and body included, is cut off after 60 seconds. The job's `count` is the number of sources whose result was stored: for `source_check <id>` it is 1 or 0, and for the no-argument form it skips any source removed mid-check. An unknown id fails inside the job as `invalid_arg`; a skipped single check (removed mid-flight, still within the 60 s cooldown, no resolver, or a spent rate-limit budget) still completes `ok` with a `count` of 0.
- `/sources` (no argument) lists every update source in store order with the standard `v` and `kind` columns plus the source columns `id`, `source_kind`, `url`, `pkg`, `state` (`unchecked`, `ok` or `error`), `latest` (the picked release's version name, empty for none), `prerelease`, `filter`, `last_check`, `error` (the check failure code, empty when none), `install` (`ready` when the source's app is not installed and the install offer names one file, `pick_file` when the offer needs a file filter first, else empty), and `auto` (`1` when the source installs verified updates without asking). For `direct_url` sources the `url` omits the query string and fragment; other kinds send the stored URL unchanged. URLs and version names travel percent-encoded.
- `source_add_new` (no argument) takes the `url` string extra and the optional `pkg` string extra and adds an update source for an app the TV doesn't have yet, through the same `addNew` action as the TV's Sources screen: an F-Droid address must name its app, SideSpeed's own packages are refused, and an installed package reads as `invalid_arg` (the person adds it from that app instead). A present `pkg` must be a valid package name that is not SideSpeed's and is not installed, and must name the same app as an F-Droid address when that names one; otherwise it reads as `invalid_arg`. A valid `pkg` is stored as the new source's expected package, so the offer `pkg` column, the wrong-app check and `source_link` enforce it. The raw `url` extra has the same 2048 printable ASCII char limit as `source_add`, with no trimming leniency. A duplicate or a full store reads as `invalid_arg`.
- `source_link <id>` takes the `pkg` string extra and the `version_code` long extra and links that source to the installed app: the source must exist with no pinned signers, its package must be null or name that app, the app must be installed, sideloaded and not SideSpeed, the installed version code must equal `version_code`, its signer set must be non-empty, and the current install offer's signers, when given, must equal it. The TV then sets the source's package and pins the installed signer set it read itself; nothing is installed and no signer crosses the wire. Anything else reads as `invalid_arg`.
- `state_refresh <pkg>` reads that package's compile state through the same `StatusChecker.state` the Compile screen uses, including SideSpeed's own package. It is a job, one pending per package, with a 10 second timeout. A timeout stores `unknown`. The job `count` is 1 when the read returns. Any extra is refused.
- `ops_clear <pkg>` clears that listed app's History and acknowledges without a job. Any extra is refused. It does not clear another app's records.
- `/source_offer?id=<id>` serves one row with the source's install offer: the standard `v` and `kind` columns plus `id`, `version_name`, `version_code` (empty when unknown), `download_url` (the full asset URL, percent-encoded, so the Companion can download it), `sha256`, `size`, `signers` (the candidate's pinned signers, `;`-joined lowercase hex, empty when none), `pkg` (the source's F-Droid package or empty), and `state` (empty on an offer row). The shell user only sees it when the source exists, its app is not installed, and the offer names one file; otherwise zero rows. Before the TV has read its sources once, it serves a single `head` row with `state` `loading` and no source data; the Companion reads again.
- The TV reports remote-control API level 7. `WIRE_VERSION` stays `1`.
- When the TV's helper is down, the Companion backs up launch times over the same verified ADB session that feeds the status card: the fixed two-tag `logcat` (`TvCommands.launchLog`), parsed locally with `LaunchLog.parse`, cold launches only, newest 50, sent through the shell-only `add_launches` provider method as `;`-joined `<epoch-ms> <package> <ms> <cold>` lines. At most 50 lines per call and one bad line refuses the whole call; at most one pull per TV per 15 minutes; failures are silent and there is no new UI. The TV stores them through the same locked, filtered and tagged path as its own polls, so launches it already has are dropped. The TV reports helper state in the status row's `helper` column (`up` or `down`, refreshed by the maintenance loop; missing on older TVs reads as up, so older TVs are never pulled).
- The `content call` path wakes a cold TV process via `RemoteCompileJob` (`JOB_ID_REMOTE_COMPILE = 4103`, `setOverrideDeadline(0)`). `MaintenanceEngine` reuses the app's last recorded compile mode and defaults to `speed`.
- Companion installs use the dedicated connector (`TvSessions.openForInstall`). **Optimize now** uses the normal connector (`TvSessions.open`). Both use the Trusted Network check, the `TvIdentity.prepare` proof and the TV's TLS requirements. `TlsBoundSession.openPackageCmd` refuses to open an install stream when TLS has not been negotiated.

- It contacts TVs only at private addresses, or at overlay addresses
  (such as Tailscale) that are listed or typed in.
  Never at a public address (`AddressPolicy` in `net/Cidr.kt`).
- It checks TVs only on the Trusted Network you saved them on.
  It re-checks the network before every TV call and stops a search
  when the network changes (`upkeep/Upkeep.kt`, `ui/CompanionViewModel.kt`).
  A TV's page re-checks it too (`remote/TvRemoteController.kt`): before every action,
  and before a read when the last check is more than 2 seconds old.
  When the check fails, the page closes its session before sending anything and stops.
- A Trusted Network is matched by its router's address, subnet and DNS servers.
  Once the router's hardware address is known, it must match too,
  or the network is not trusted.
  Until then, the DNS servers must be exactly the same ones you saved.
  Tailscale's own DNS addresses and IPv6 DNS servers are left out of that comparison
  (`TrustMatcher` in `net/TrustedNetworks.kt`).
- TVs that support it are paired and reached over an encrypted link (TLS).
  A session for an encrypted TV is used only after TLS is confirmed.
  If the other side answers without encryption, the session is closed
  before any command is sent.
- Every session proves the TV before any other command.
  When you add a TV, the Companion leaves a random secret on it,
  in a folder only the shell user can read.
  Each later session asks the TV to prove it holds that secret,
  without sending the secret again (`tv/TvIdentity.kt`, `tv/TvSessions.kt`).
  The proof is the SHA-256 of the secret and a fresh random value, or SHA-1 on
  Android 7, which has no `sha256sum`. SHA-1's known weakness is collisions, which
  do not help here: a right answer still needs the secret.
  A TV saved before this check gets its secret only when you confirm it
  in the Companion, after its serial still matches.
  The Companion doesn't contact that TV before then.
  A TV that fails is stopped and shown as "Stopped: check failed".
  The only choice offered is to remove it.
- The Companion's ADB key and saved TVs are readable only by your user account
  (`store/OwnerOnly.kt`, `tv/CompanionKeys.kt`).
- Network replies during a search are capped in count and size
  (`discovery/ReplyBudget.kt`).

## What SideSpeed does not protect against

These are known limits. Each one is a choice, and the reason is given.

- **ADB access is full access.** Anyone your TV has allowed to use ADB
  can do everything the helper can, and more.
  SideSpeed cannot protect a TV from a device it has already allowed.
  Setup says that ADB debugging must stay on,
  and that anyone on the network could ask the TV for access.
  The TV still asks you before it allows a new device.
- **"Auto-start helper" holds a broad system permission while it is on.**
  While the switch is on, SideSpeed holds `WRITE_SECURE_SETTINGS` (granted only
  after you confirm the warning in Tools) so it can turn wireless debugging back
  on after a reboot on a network you allowed. That permission can change other
  system settings on Android. SideSpeed uses it strictly for
  `adb_wifi_enabled = 1` (enforced by a static test). SideSpeed records that
  cleanup is pending before requesting the permissions. If setup is interrupted
  or you turn the switch off, SideSpeed retries cleanup on app startup and
  while waiting for the helper to return. Android may close SideSpeed when
  its location permissions are revoked.
- **The older connection is not encrypted.** Some TVs cannot use an encrypted link.
  The Companion can still reach them the older way, but only after you tick
  "I understand. Connect the older way." for that TV.
  On that link, anyone on your network could see or change the commands,
  and could send their own while it is connected.
  That includes the TV's secret, once, when the TV is first added.
  If the TV later offers an encrypted link, the Companion stops and asks you to pair it.
- **A look-alike network can be searched.** On Windows and Linux, once the router's
  hardware address is known, a copy needs your router's address, subnet, a DNS server
  and that hardware address.
  On Android the hardware address is not read, and on a Mac, macOS can hide it
  from the app. Without it, a copy needs the router's address, subnet
  and exactly the same DNS servers.
  Many routers hand out their own address as the DNS server, and many use the same
  factory address. On those networks, another router left on its factory settings
  can look the same. The Companion may then search that network.
  It still sends no commands to a TV that cannot prove it holds its secret.
- **A reset TV must be added again.** The secret lives in `/data/local/tmp` on the TV.
  A factory reset, or anything that clears that folder, removes it.
  The TV then fails its check. Remove it and add it again.
- **Windows file permissions are best effort.** On macOS and Linux the Companion's
  files are owner-only. On Windows the Companion asks for the same,
  but Windows may not enforce it the same way.
- **Desktop encryption uses BouncyCastle.** ADB's encrypted pairing needs a feature
  Conscrypt does not ship for Apple Silicon or Linux on ARM.
  The desktop app uses BouncyCastle instead, through two small classes named
  `org.conscrypt.*` that the ADB library looks for
  (`companion/src/desktopMain/kotlin/org/conscrypt/`).
  They are used only for ADB, never for the app's other connections.
- **The Linux tray uses a small native library.** Java's own tray does not work on
  current Linux desktops, so on Linux the Companion uses ComposeNativeTray, which shows
  the icon and menu over D-Bus. On first use it copies its library into
  `~/.cache/nucleus/native/` and loads it from there. Anything that can write to your home
  folder can change that file, but it could already run programs as you.
  Linux notifications are sent with `notify-send`, as a fixed command.

## Rules for contributors

The full list is in [AGENTS.md](AGENTS.md), section 5. In short:

- Never widen the helper's powers (new commands, looser checks, weaker install checks)
  without the owner's decision.
  New commands are exact entries in `CommandAllowlist.kt`, with tests.
- Never run `sh -c`, and never pass unchecked input to a shell.
- Refusals fail closed. A test that expects a refusal must keep expecting one.
- Never send a TV a command before its proof (`TvIdentity.prepare` in `TvSessions.open`).
- Never contact a TV from a network that is not its Trusted Network.
- Never commit key material: keystores, `keystore.properties` or passwords.
