<div align="center">

<img src="https://raw.githubusercontent.com/marsian83/mars/main/mars/.local/share/mars/brand/mars-mark.svg" width="80" alt="The Mars mark: a rust-coloured planet">

# Mars Link

**The Android app that makes a phone or tablet part of a Mars computer.**

[Mars](https://github.com/marsian83/mars) is a Linux desktop. The app works only with a computer running it.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-f47a4d)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3ddc84)

Part of [Mars](https://github.com/marsian83/mars) · Website at [getmars.dev](https://getmars.dev)

[What it does](#what-it-does) · [Getting the app](#getting-the-app) · [How it's built](#how-its-built) · [Building](#building) · [License](#license)

</div>

## What it does

- **Files.** Send files either way, from the phone's share sheet or by dropping them on the phone's icon in Mars's top bar.
- **Clipboard.** Copy on one, paste on the other. Text and pictures both work, and copies a password manager marks as secret are never sent.
- **Notifications.** The phone's notifications show on the computer, grouped by app.
- **Music.** Whatever plays on the computer shows on the phone with its controls and album art.
- **Sound.** The phone's speaker becomes one more output of the computer, and its microphone one more input.
- **Camera.** The phone's front or back camera works as a webcam in any app.
- **Second screen.** A phone or tablet becomes one more screen, with touch and pen.
- **Pointer.** Move the pointer past the edge of the screen and the keyboard and mouse carry on onto the tablet.

It connects over Wi-Fi, over a USB cable, or with no shared network at all: the computer raises its own Wi-Fi Direct network, and Bluetooth tells paired phones when to join it.

## Getting the app

There's no store listing and nothing to download. Every Mars computer carries the signed app and hands it to the phone.

1. Open **Settings › Phones & Tablets** and choose **Pair a Phone or Tablet**.
2. If the phone doesn't have the app yet, the computer opens a short-lived setup Wi-Fi network. Scan its code, and a page opens on the phone with the app to install.
3. Scan the pairing code with the app, and confirm on the computer.

Codes last five minutes, so an old photo of one can't be used later. When Mars updates, the computer brings the app on every linked phone up to date too.

## How it's built

The phone and the computer run the same Rust core. This repository is the Android side: the Kotlin app, which loads that core as a native library. The core and the computer's daemon live in Mars, under [`src/mars-link`](https://github.com/marsian83/mars/tree/main/src/mars-link).

- Each device is known by its public key. Pairing exchanges keys once, and every link after that is encrypted.
- Both sides announce which features they speak when a link opens, so an older app with a newer computer, or the other way round, loses a feature instead of breaking.
- Files, sound, camera and screen frames travel as binary records beside the JSON messages, not inside them.

## Building

You need:

- the Android SDK, with NDK `30.0.16248370`
- Rust with the Android target and [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk):
  `rustup target add aarch64-linux-android` and `cargo install cargo-ndk`
- a checkout of [Mars](https://github.com/marsian83/mars), whose `src/mars-link` holds the Rust core

Create `local.properties` in this folder:

```
sdk.dir=/path/to/Android/Sdk
marsLink.dir=/path/to/mars/src/mars-link
```

Then:

```sh
./gradlew assembleDebug
```

Every build first compiles the Rust core, then the app. The APK is
`build/outputs/apk/debug/mars-link-debug.apk`. It runs on 64-bit ARM devices with Android 11 or
newer, so an x86 emulator won't start it.

A debug build needs no key. A release build (`assembleRelease`) is signed, and needs
`MARS_LINK_SIGNING` set to the folder that holds the release key.

Before sending a change, run `tools/check`: it runs the unit tests and Android lint, and fails on
any code comment, because the code rules allow none. It finds the SDK through `MARS_LINK_SDK`
(default `~/Android/Sdk`). [AGENTS.md](AGENTS.md) has the code rules and [CONTEXT.md](CONTEXT.md)
the map.

## License

GPL-3.0, see [LICENSE](LICENSE). The Gradle wrapper is Apache-2.0, see [LICENSES](LICENSES).

Mars Link started as a fork of [KDE Connect for Android](https://invent.kde.org/network/kdeconnect-android). The files that still hold its code carry their authors' copyright lines.
