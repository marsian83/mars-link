<div align="center">

<img src="https://raw.githubusercontent.com/marsian83/mars/main/mars/.local/share/mars/brand/mars-mark.svg" width="80" alt="The Mars mark: a rust-coloured planet">

# Mars Link

**The Android app that makes a phone or tablet part of a Mars computer.**

[Mars](https://github.com/marsian83/mars) is a Linux desktop. The app works only with a computer running it.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-f47a4d)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3ddc84)

Part of [Mars](https://github.com/marsian83/mars) · Website at [getmars.dev](https://getmars.dev)

[What it does](#what-it-does) · [Privacy](#privacy) · [How it connects](#how-it-connects) · [Getting the app](#getting-the-app) · [How it's built](#how-its-built) · [Building](#building) · [License](#license)

</div>

## What it does

- **Files.** Send files either way, from the phone's share sheet or by dropping them on the phone's icon in Mars's top bar.
- **Clipboard.** Copy text or a picture on the computer and paste it on the phone. The other way takes one tap on **Send clipboard**, because Android lets no app read the clipboard in the background. Copies a password manager marks as secret are never sent.
- **Notifications.** The phone's notifications show on the computer, grouped by app, and you can reply from there.
- **Calls.** Answer the phone's calls on the computer, or place one, with the sound on either. The sound travels over ordinary Bluetooth, so for that the two have to be paired over Bluetooth as well.
- **Music.** Whatever plays on the computer shows on the phone with its controls and album art.
- **Sound.** The phone's speaker becomes one more output of the computer, and its microphone one more input.
- **Camera.** The phone's front or back camera works as a webcam in any app.
- **Second screen.** A phone or tablet becomes one more screen, with touch and pen.
- **Pointer.** Move the pointer past the edge of the screen and the keyboard and mouse carry on onto the tablet.

## Privacy

- **No server in between.** The phone and the computer talk directly to each other.
- **Encrypted every way.** Cable, Wi-Fi and Bluetooth links all use the same encryption, with fresh keys each time.
- **Quiet on the network.** What it broadcasts to find your devices looks like random bytes, and strangers get no answer.
- **You confirm each device.** Pairing takes a code from the computer's screen and a yes on the computer.
- **Secrets stay put.** Copies a password manager marks as secret are never sent.
- **Scanned on the phone.** The pairing code is read by an open source scanner, with no Google services.

Three limits to know about:

- Call sound travels over ordinary Bluetooth, with Bluetooth's own encryption instead of Mars Link's.
- The computer's Bluetooth ID stays the same over time, so a scanner nearby could recognise it again.
- The Wi-Fi Direct network's name includes the computer's hostname, and anyone in range can see it while that network is up.

## How it connects

A phone and a computer in the same room often can't reach each other: guest Wi-Fi, a router that
blocks one direction, or no Wi-Fi at all. So Mars Link has four ways to connect. It finds the ones
that work by itself, and no server is involved in any of them.

| Way | How it works | What it's for |
|---|---|---|
| **USB cable** | Android's accessory mode. No USB debugging needed. | Used first whenever it's plugged in. The first time, the phone has to be linked another way already. |
| **Shared network** | TCP over the Wi-Fi or Ethernet network both can reach | Everyday use |
| **Wi-Fi Direct** | The computer raises its own Wi-Fi group and the phone joins it. Needs Android 13. | No network in common |
| **Bluetooth LE** | An L2CAP channel, with no Bluetooth pairing needed. Needs Android 12. | Keeps messages and files going until a faster way is up. Too slow for sound, camera or a second screen. |

Encryption and messages are the same on all four, because the core only needs a stream of bytes and
doesn't care what carries it. Pairing works over all of them except the cable.

### Finding each other

- **Beacons.** Each side broadcasts a small encrypted UDP packet that only its paired device can
  open. It carries no name or ID, its length varies, and its port changes every day. To anyone else
  on the network it's random bytes, and nothing answers them.
- **Across subnets.** Broadcasts stop at the router, so linked devices tell each other which subnets
  they're on. When one goes missing, the other sends its beacon to every address in the subnets it
  remembers for the network it's on, spread over about a second.
- **Through a one-way router.** Say the phone is on a guest network that can't open connections to
  the computer's. The computer's beacon still gets in, the phone's answer passes back as return
  traffic, and the computer makes the connection. The other way round, the phone makes it.
- **Over Bluetooth.** While a paired phone is missing, the computer advertises an ID made from its
  public key, which paired phones scan for. It names nobody, but it stays the same, so a scanner
  nearby could recognise the computer again. Seeing it, the phone joins the Wi-Fi Direct group, and opens a
  Bluetooth link if it has no other.
- **When something changes.** Joining a network, losing a link or a Bluetooth connection coming up
  starts a new look at once. If nothing is found, the looks get further apart to save battery.

### Staying linked

- The cable and the network stay linked side by side. Pull the cable and the phone is still there.
- A file transfer moves with the link. Every chunk carries its position, so plugging in a cable
  halfway speeds the transfer up, and pulling it out continues over Wi-Fi from the last piece saved.
- Each link has three queues. Live sound and camera frames go first, then messages, then files and
  screen frames, so a large file doesn't hold up copied text or a notification.
- Late sound and screen frames are dropped instead of queued, so a slow moment doesn't turn into lag.

### Pairing and encryption

- The pairing code holds the computer's public key, a one-time secret, its addresses and its Wi-Fi
  Direct details, so a phone with Android 12 or newer can pair even with no network in
  common.
- Pairing and links use the [Noise protocol](https://noiseprotocol.org) with Curve25519,
  ChaCha20-Poly1305 and BLAKE2s. Pairing is `IKpsk1`: a phone without the code's secret can't even
  make the computer ask you to confirm. Links are `KKpsk0`: both sides already hold each other's
  long-term key, so neither is sent.
- Every link has fresh keys, and network links are renewed every hour.

<details>
<summary><b>The numbers</b></summary>
<br>

| | |
|---|---|
| Beacon | 52 to 116 bytes, XChaCha20-Poly1305, accepted once and within 2 minutes of its time |
| Ports | 41000 to 41255, open to private addresses only |
| Beacon port | Derived from the pair's secret and the date, changes at midnight UTC |
| Looking on the local network | Every 2 s, doubling to 30 s on the computer and 5 min on the phone |
| Looking in other subnets | Every 2 s, doubling to 5 min. Only private subnets of up to 1022 addresses, at most 8 per network, forgotten after 60 days |
| Records | Up to 64 KiB each, a message can span several |
| Dead network link | Noticed within about 40 s, or at once when its network goes away |

</details>

The full detail is beside the code: [wire formats and handshakes](https://github.com/marsian83/mars/blob/main/src/mars-link/proto/CONTEXT.md),
[discovery and links](https://github.com/marsian83/mars/blob/main/src/mars-link/core/CONTEXT.md),
and [the cable, Wi-Fi Direct and Bluetooth](https://github.com/marsian83/mars/blob/main/src/mars-link/daemon/CONTEXT.md).

## Getting the app

There's no store listing and nothing to download. Every Mars computer carries the signed app and hands it to the phone.

1. Open **Settings › Phones & Tablets** and choose **Pair a Phone or Tablet**.
2. If the phone doesn't have the app yet, the computer opens a short-lived setup Wi-Fi network. Scan its code, and a page opens on the phone with the app to install.
3. Scan the pairing code with the app, and confirm on the computer.

Codes last five minutes, so an old photo of one can't be used to pair later. The Wi-Fi Direct password in it doesn't change, but that network leads only to the computer. When Mars updates, the computer brings the app on every linked phone up to date too.

## How it's built

The phone and the computer run the same Rust core. This repository is the Android side: the Kotlin app, which loads that core as a native library. The core and the computer's daemon live in Mars, under [`src/mars-link`](https://github.com/marsian83/mars/tree/main/src/mars-link).

- Both sides announce which features they speak when a link opens, so an older app with a newer computer, or the other way round, loses a feature instead of breaking.
- Small messages are JSON. Files, sound, camera and screen frames are binary records beside them.
- Sound is Opus. Each packet for a phone's speaker says when to play it on that phone's clock, so several devices can play in step.
- The camera and the second screen are H.264, encoded and decoded in hardware where the device can.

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
