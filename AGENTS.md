# Mars Link, the Android app

The Kotlin app that links a phone or tablet to a computer running Mars. The link itself (pairing,
encryption, discovery, file transfer) is the Rust core, which lives in the Mars repository under
`src/mars-link` and is loaded here as `libmarslink.so`. `local.properties` names that folder as
`marsLink.dir`.

## Before changing code

- Read `CONTEXT.md` here first: it maps the app and says which parts are inherited.
- How each feature behaves on the wire and on the phone is written next to the core, not here:
  `<marsLink.dir>/app/CONTEXT.md` (the app, feature by feature) and
  `<marsLink.dir>/android/CONTEXT.md` (every `LinkCore` call and notice). Read the part for the
  feature before touching it, and update it in the same change when the behaviour changes.
- The project's words (`<marsLink.dir>/GLOSSARY.md`) are the words used in names and strings here.
- A change that needs both sides (a new packet, a new `Core.ask` verb) lands in both
  repositories, and each side keeps working against the other's older build: both announce what
  they speak when a link opens, and a side that doesn't hear a feature announced doesn't use it.

## Code comments and context files

- Write no code comments. If code needs a comment to be understood, rename, split or restructure
  it until it doesn't. `tools/check` fails on any comment in Kotlin, Java, Gradle, XML,
  properties and ProGuard files.
- The one exception is the licence header at the top of a file that still holds code from the
  fork this app started as: the block with `SPDX-License-Identifier`. Leave those exactly as they
  are, and never add one to a file written here.
- A lint finding that is wrong for a line is silenced on that line's declaration with
  `@SuppressLint("Name")` or `@Suppress("NAME")`, never in a comment and never by a baseline file.
  A check that is wrong for the whole app is disabled in `build.gradle.kts`, and its reason goes
  in `CONTEXT.md` ("Lint").
- `CONTEXT.md` explains what the code can't show: a fact about Android or a vendor's build, a
  boundary that spans several files, a decision and what it beat. It never narrates the code. At
  most 400 lines; `tools/check` fails above 500.
- Plans, progress logs and scratch notes are `NAME.plan.md` (ignored by git), never committed.

## No telltale signs of generated code

- No comments that restate code, no section dividers, no `TODO`, no commented-out code.
- No defensive code for states that cannot happen, no fallbacks nobody asked for, no sleeps that
  hide a race, no swallowed errors: a `runCatching` either logs the failure or its result is used.
- No parameters, interfaces or generics for variation that doesn't exist.
- No wrappers that only pass through, no helpers used once that don't name a real idea.
- No `Manager`, `Helper`, `Util`, `handleData`, `process`, `doXImpl` in new names.
- No leftover debug logging, unused imports, unused resources or unused strings.
- No names of products or companies the design was inspired by, anywhere.

## Readable code

- Names carry the meaning comments would have, in whole words and the glossary's terms
  (`laptop`, `link`, `notice`, `packet`), not Android's (`device`, `connection`, `event`).
- Numbers with meaning are named constants with the unit in the name (`ANSWER_WAIT_MS`).
- One idea per function, early returns over nesting, files under 400 lines.
- A feature lives in its own folder under `backends/mars/`: its packets (`XPackets.kt`), its
  logic and its Android plumbing together, with its tests mirrored under `src/test`.
- Look before writing a helper: `Core`, `PacketText`, `Shared`, `ShortHash` and
  `ui/link/LinkTheme.kt` already hold the shared pieces.

## Kotlin and Android rules

- New features talk to the laptop through `Core` and are wired in `MarsLinkProvider`. Nothing new
  goes through `Device`, `Plugin` or `PluginFactory` (see `CONTEXT.md`, "The inherited stack").
- An `object` that needs a `Context` keeps the application context only, never an activity or
  a service.
- Anything that calls `Core.ask`, reads a file or touches MediaStore is off the main thread and
  marked `@WorkerThread`.
- An API newer than `minSdk` is called behind a `Build.VERSION.SDK_INT` check in the same
  function, with what older Android gets written beside it.
- Every permission the app uses is asked for at the moment the feature needs it, and the feature
  works out what to do when it is refused. Nothing may depend on developer options, adb or
  accessibility services.
- Strings people read are in `res/values/strings.xml`; a count in a sentence is a `<plurals>`.
- UI is Compose, built from `ui/link/LinkTheme.kt`'s pieces and colours. No XML layouts.

## Checking a change

`tools/check` runs the context-size check, the comment check, the unit tests and Android lint.
Lint fails on any warning. It needs the Android SDK (`MARS_LINK_SDK`, default `~/Android/Sdk`),
the NDK and `cargo-ndk`, because every Gradle build first builds the core for arm64.

- A change in behaviour gets a unit test under `src/test`, named as a sentence about what
  happens. Logic that needs no Android class is kept in a plain object so it can be tested
  without Robolectric (`NotifyRules`, `JoinBackoff`, `FrameGate` are the pattern).
- What only a real device shows (Bluetooth, Wi-Fi Direct, the camera, the listener service) is
  tried on a device before it is called done; say so plainly when it hasn't been.

## Builds people install

Phones run the release build only, and they get it from a laptop, never from a file built on the
side. `<marsLink.dir>/app/build.sh` builds it and writes the APK and its version file into the
Mars repository; `<marsLink.dir>/app/CONTEXT.md` has the signing, versioning and update rules.
Never hand a device a one-off APK: which build a device runs must be answerable from the two
repositories' histories.
