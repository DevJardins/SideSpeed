# Community launch benchmarks

The page at [sidespeed.app/results](https://sidespeed.app/results) collects
voluntary comparisons of how long apps take to open before and after
SideSpeed compiles them.

## Contribute a result

1. Open an app's Compile screen on your TV and run **Measure now**, **Time before and after**, or **Try speed** (when the app's compilation state before and after changed).
2. When it finishes, select **Share this result**.
3. Check every field on the confirm view and press **Send**.

Include slower and unchanged results too.

The confirm view shows exactly what is sent: the TV model, Android version,
chip model and rounded memory (when reported by Android), the selected app's
package and version code, compile mode, the app's compilation state before and
after, the median launch times and each individual cold-launch time (in ms),
warm-up count, compile duration, coarse thermal level and low-memory state,
measurement method version, SideSpeed's version, and a random sharing ID.
It contains no serial number, build fingerprint, network information, or device
identifier. Nothing is sent until you press **Send**, and nothing is ever sent
in the background. The server keeps no IP address.

**Remove my shared results** in About deletes everything your TV's sharing
ID sent, including published rows. The results page can take up to 5 minutes to drop them.

## Review and publish

Each shared result is reviewed before it appears. A newer row for the same
sharing ID, app, app version, compile mode, and start/end compilation states
replaces the older one. Groups appear after 5 reviewed submissions for the same
TV model, app, compile mode, and start/end compilation states. Positive
milliseconds mean faster launches; negative rows stay in, and the table shows
the median paired difference and its range.

SideSpeed resets compiled code, runs one discarded warm-up launch and seven
timed cold launches (verifying `LaunchState: COLD` when reported by Android),
compiles the app, then runs one warm-up launch and seven more timed cold
launches. If the app updates or its compiler state changes mid-test, SideSpeed
discards the test instead of saving it. Each shared summary time is the median
on its side of the comparison, accompanied by every individual run so reviewers
and readers can check consistency. This measures cold launch time and does not
measure when streaming content is ready or how fast the app runs later.

Voluntary submissions describe the participating TVs and apps.
