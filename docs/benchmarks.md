# Community launch benchmarks

The page at [sidespeed.app/results](https://sidespeed.app/results) collects
voluntary comparisons of how long apps take to open before and after
SideSpeed compiles them. There are no published community results yet.

## Contribute a result

1. Open an app's Compile screen on your TV and run **Measure now**, **Time before and after**, or **Try speed** (when the app's compilation state before and after changed).
2. When it finishes, select **Share this result**.
3. Check every field on the confirm view and press **Send**.

Include slower and unchanged results too.

The confirm view shows exactly what is sent: the TV model, Android version,
selected app's package and version code, compile mode, the app's compilation
state before and after, the two launch times, SideSpeed's version, and a random
sharing ID. It contains no serial number, network information, or device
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

SideSpeed resets compiled code, times three cold launches, compiles the
app, then times three more cold launches. Each shared time is the median on
its side of the comparison. This measures cold launch time and does not
measure when streaming content is ready or how fast the app runs later.

Before publishing, run a control on each pilot TV model with two sets of
three cold launches and the same timing procedure, leaving compilation
state alone between the two sets. Record the ordinary variation alongside
the pilot results. Treat changes in that range as inconclusive. Voluntary
submissions describe the participating TVs and apps.
