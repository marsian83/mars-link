# The app, as a map

What each feature does on the wire and on the phone is not here: it is beside the Rust core, in
`<marsLink.dir>/app/CONTEXT.md` (by feature) and `<marsLink.dir>/android/CONTEXT.md` (the
`LinkCore` calls and notices). This file is the map of the Kotlin side and the facts that span it.

## Layout

```
src/main/java/com/marslinux/link/
  LinkCore.kt            the six native calls into libmarslink.so, nothing else
  LinkApp.kt             the Application: starts the helpers, owns the Device list
  BackgroundService.kt   the foreground service that keeps the link alive; network callbacks
  StartReceiver.kt       boot, app replaced, screen on -> start or refresh the service
  backends/mars/         everything Mars: one file or folder per feature
    Core.kt              the only caller of LinkCore: ask(), tell(), notices, laptops()
    Reach.kt             starts every feature once per process; "look again"
    MarsLinkProvider.kt  a notice or packet arrives -> the feature that owns it
    Laptop.kt            a paired laptop as the core reports it
    camera/ clipboard/ display/ info/ notify/ sound/    one feature each
  ui/link/               Compose screens, LinkTheme.kt (colours, buttons, rows), the tile
  ui/PairWithLaptopActivity.kt   scan the code, then the permission asks, in order
  helpers/               shared Android plumbing (notification channels, preferences, threads)
  Device.kt, DeviceInfo.kt, NetworkPacket.kt, backends/Base*.kt, plugins/    the inherited stack
src/test/java/           unit tests, mirrored by package; android/ holds stand-ins for Log and
                         SystemClock so plain JVM tests can load classes that log
tools/                   check, nocomments.py, contextsize.sh
```

## How a message travels

- In: `LinkCore.nextNotice()` blocks on one thread (`Core.start`). Each notice is JSON with a
  `kind`. `Core` hands it to every listener; `FileTransfers` takes the file kinds,
  `MarsLinkProvider` takes `devicesChanged`, `linkReplaced` and `message`. A `message` is a packet
  (`{id, type, body}`); `MarsLinkProvider.onPacket` gives it to the feature whose `XPackets.INCOMING`
  holds its type. Only a type no feature claims falls through to the inherited stack.
- Out: a feature builds a packet and calls `Core.tell(laptop, packet)`, or `Core.ask(verb, ...)`
  for anything that is not a packet (join, forget, files, cable, Bluetooth). `ask` blocks and
  throws `LinkRefused` with the core's reason.
- Frames, audio and camera records never pass through notices or packets: they are binary
  records on `LinkCore.nextFrame`, `nextAudio` and `sendRecord`.
- When a link opens, `MarsLinkProvider.followLink` sends `mars.capabilities` (every type this
  build takes and sends, and its version code) and then lets each feature say its piece. A new
  packet type must be added to that list or the laptop will never send it.

## Who is paired

The core decides. `Core.laptops()` is the truth. The app's own copy (`trusted_devices` and one
preferences file per laptop, named by its key) exists only so the inherited stack can load its
`Device`s before the core has answered. Pairing happens by `Core.ask("join")`
with the scanned code, and unpairing by `Core.ask("forget")`. The laptop never sends or reads a
pairing packet, so there is no handshake on the Kotlin side.

The code is read by `ui/link/Scanner.kt`: CameraX straight into zxing-cpp (open source, no Play
services, nothing sent anywhere; ML Kit reads as well but is closed and reports usage to Google).
- It starts at 2x zoom. Filling the scan corners at 1x puts the phone about 10 cm from the
  screen, closer than many main lenses focus (large-sensor ones, as on Ultra phones, worst); at
  2x the same fill is twice as far, where they focus. Pinch and tap-to-focus are PreviewView's
  own. The zoom is set again after every stop, so coming back to the app scans the same way.
- Frames are 1080p (the default 640x480 leaves too few pixels per module for a 57-module code),
  and `tryInvert` is on: the laptop draws the code in theme colours, light on dark in a light
  theme.
- Only arm64 is packaged (`abiFilters`): `libmarslink.so` is built for nothing else, so a
  device on another ABI could never run the app, and zxing-cpp's other three copies would only
  add size.

## The inherited stack

`Device`, `DeviceInfo`, `NetworkPacket`, `BaseLink`, `BaseLinkProvider`, `Plugin`,
`PluginFactory`, the two plugins (`mpris`, `ping`) and a few helpers come from the fork this app
started as; they are the files with a licence header. They are kept for one job: carrying media
control (`mars.mpris`, `mars.mpris.request`) and `mars.ping`.

- `MarsLinkProvider.refresh` mirrors the core's laptops into `LinkApp.devices`
  (`addPairedDevice`) before it opens a `MarsLink` for one, so a `Device` is always paired by the
  time its link exists. `Device(context, link)`, the unpaired constructor, is reached only if that
  order is ever broken, and a packet for an unpaired `Device` unpairs it again, which asks the
  core to forget it.
- `Device.unpair()` is how Settings forgets a laptop: it drops the saved name, unloads the
  plugins and tells `LinkApp`, which asks the core to forget. `MarsLinkProvider.refresh` calls it
  too when the core no longer lists a laptop.
- Plugins are found at build time by the class index KSP writes for `@LoadablePlugin`, and
  ProGuard keeps their constructors (`proguard-rules.pro`). A plugin's on/off switch is a boolean
  under its class name in the laptop's own preferences file (`Laptops.can` / `Laptops.allow`), so
  renaming a plugin class resets that switch.
- `NetworkPacket` still carries a payload (size and transfer info). Nothing sends one over a
  Mars link (`MarsLink.sendPacket` refuses); the only payload left is album art that arrives
  inline as base64 in an `mpris` packet.
- Nothing new is built on these. When media control and ping move to `backends/mars/` like the
  other features, the whole stack goes.

## Threads

`ThreadHelper.runOnNewThread` (a cached pool) is the usual way off the main thread for one-shot
work, and UI code uses coroutines. Three threads live for the whole process, one per blocking
`LinkCore.next*` call. `Core.ask` may block for minutes (a join waits for the laptop's confirm).

## Lint

`tools/check` fails on any lint warning. Checks switched off for the whole app, and why:

- `StaticFieldLeak`: lint can't tell an application context from an activity. Every `object` here
  holds the application context only (a rule in `AGENTS.md`).
- `InlinedApi`: constants from newer Android (permission names, colour ids, audio device types)
  are compiled in as values and are harmless on Android 11, where the code that uses them is
  either behind a version check or gets "not granted" / "no such device".
- `ChromeOsAbiSupport`: the core (`libmarslink.so`) is built for arm64 only, so an x86_64 build
  could never run; only arm64 is packaged (see the scanner above).
- `NewerVersionAvailable`, `GradleDependency`, `AndroidGradlePluginVersion`: they turn every
  upstream release into a failed check. Versions are raised on purpose, in
  `gradle/libs.versions.toml`.

Silenced at one place each: the camera's wake lock has no timeout because it is held for as long
as the laptop uses the camera and released when the stream ends (`WakelockTimeout`); the
battery-optimisation ask is a store policy matter and the app is not on a store (`BatteryLife`);
clear-text traffic stays allowed because album art comes from whatever address the laptop's
player gives (`InsecureBaseConfiguration`).

## Android 11

`minSdk` is 30. What Android 11 doesn't have and what it gets instead: no
`Ranking.lockscreenVisibilityOverride`, so only a notification's own `VISIBILITY_SECRET` keeps its
words off the laptop; no `BLUETOOTH_CONNECT` / `BLUETOOTH_SCAN` / `NEARBY_WIFI_DEVICES`
permissions, so the old `BLUETOOTH` pair is declared up to 30. Joining a laptop's Wi-Fi Direct
group needs Android 13 (`DirectGroup.mayJoin`); older phones link over the shared network, the
cable or Bluetooth.
