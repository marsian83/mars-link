<div align="center">

<img src="https://raw.githubusercontent.com/marsian83/mars/main/mars/.local/share/mars/brand/mars-mark.svg" width="80" alt="The Mars mark: a rust-coloured planet">

# Mars Link

**The Android app that connects your phone or tablet to a Mars computer.**

[Mars](https://github.com/marsian83/mars) is a Linux desktop, and you need a computer running it to use this app.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-f47a4d)](LICENSE)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3ddc84)

Part of [Mars](https://github.com/marsian83/mars) · Website at [getmars.dev](https://getmars.dev)

[What it does](#what-it-does) · [Privacy](#privacy) · [How it connects](#how-it-connects) · [Getting the app](#getting-the-app) · [How it's built](#how-its-built) · [Building](#building) · [License](#license)

</div>

## What it does

- **Files.** Share a file to the computer from any app, or drop one on the phone's icon in Mars's top bar to send it the other way.
- **Clipboard.** Whatever you copy on the computer, text or a picture, is ready to paste on the phone. Going the other way you have to tap **Send clipboard**, since Android doesn't let apps read the clipboard in the background.
- **Notifications.** Your phone's notifications show up on the computer, and you can reply to them there.
- **Calls.** Answer the phone or call someone from the computer. To answer there, or to hear the call there, the two also have to be paired over normal Bluetooth, because that's how the sound gets across.
- **Music.** See what's playing on the computer from your phone, and control it.
- **Sound.** Use the phone as a speaker or a microphone for the computer.
- **Camera.** Use the phone's front or back camera as a webcam in any app.
- **Second screen.** Use a phone or tablet as an extra screen, with touch and pen.
- **Pointer.** Push the pointer past the edge of your screen and it lands on the tablet, and the keyboard follows it.

## Privacy

Your phone and computer talk to each other directly. There's no server involved, and everything
sent over the link is encrypted, whether it goes over a cable, Wi-Fi or Bluetooth.

To find each other they do have to send something out, but it looks like random bytes to everyone
else on the network, and anyone who pokes at it gets no reply. A new phone can only pair by
scanning a code on the computer's screen, and then you still have to say yes on the computer. The
app reads that code with an open source scanner, so Google services aren't involved either.

If a password manager marks something you copied as secret, it stays where it is.

Two things to be aware of, though. Call sound goes over normal Bluetooth, so it has Bluetooth's
encryption instead of ours. And while the computer's Bluetooth ID and Wi-Fi Direct name don't say
anything about it, they also don't change, so someone scanning nearby could tell it's the same
computer as yesterday.

## How it connects

You'd think two devices in the same room could just talk to each other. Often they can't: the phone
is on the guest Wi-Fi, the router only lets connections through one way, or there's no Wi-Fi at all.
So there are four ways to connect, and Mars Link works out which ones it can use.

| | How it works | When it's used |
|---|---|---|
| **USB cable** | Android's accessory mode, so you don't need USB debugging | Whenever it's plugged in. The first time, the phone has to be linked some other way already. |
| **Shared network** | TCP over any Wi-Fi or Ethernet both can reach | Most of the time |
| **Wi-Fi Direct** | The computer starts its own Wi-Fi network and the phone joins it (Android 13 and up) | When they share no network |
| **Bluetooth LE** | An L2CAP channel, which doesn't need Bluetooth pairing (Android 12 and up) | Until something faster is up. It's fine for messages and files but too slow for sound, camera or a second screen. |

The core just needs a stream of bytes, so everything above that is the same code whichever way
they're connected. The one exception is pairing, which doesn't work over the cable.

### Finding each other

<img src="docs/images/finding-each-other.svg" width="896" alt="Four ways to find each other. On the same network both sides broadcast a beacon. In another subnet the computer tries every address in the subnets it remembers. Through a one-way router the computer's beacon gets in, the phone's answer comes back as a reply, and the computer connects. With no network in common the phone sees the computer's Bluetooth ID and joins its Wi-Fi Direct network.">

Both sides broadcast a small encrypted UDP packet, a beacon, that only the paired device can open.
There's no name or ID in it, the length varies, and the port changes every day.

Broadcasts don't make it past the router, though. So while they're linked, the phone and computer
tell each other which subnets they're on. If one goes missing, the other sends its beacon to every
address in the subnets it remembers, which takes about a second.

The fun case is a router that only lets traffic through one way. Say the phone is on a guest network
that isn't allowed to connect to the computer. The computer's beacon still reaches the phone, and
the router lets the phone's answer back in because it looks like a reply. Now the computer knows
where the phone is, and it makes the connection. If it's the computer that's blocked, the phone
does the same.

If none of that works, there's Bluetooth. The computer advertises an ID that its paired phones know
to look for. When a phone sees it, it joins the computer's Wi-Fi Direct network, and links over
Bluetooth if it has nothing else.

All of this starts over right away when you join a network, a link drops or the two connect over
Bluetooth. Otherwise the tries get further and further apart, to go easy on the battery.

### Staying linked

If you plug in a cable, the Wi-Fi link stays up next to it, so pulling the cable doesn't disconnect
anything. File transfers switch over too. Plug in halfway through and the rest goes over the cable,
unplug it and the transfer picks up over Wi-Fi from the last part that was saved.

Live sound and the camera always go first, then messages, then files and screen frames. That way
sending a huge file doesn't hold up a notification. If sound or a screen frame is running late it
gets thrown away, because playing it anyway would only put everything after it behind.

### Pairing and encryption

<img src="docs/images/pairing-and-encryption.svg" width="896" alt="Pairing happens once: the phone scans the code, sends its own key sealed with the code's secret, you say yes on the computer, and both end up with each other's public key and a shared secret. Every link after that starts with a handshake, gets new keys, and encrypts everything over cable, Wi-Fi or Bluetooth.">

The pairing code has the computer's public key, a one-time secret, its addresses, and the name and
password of its Wi-Fi Direct network. That last part is how a phone can pair with no shared network
at all, as long as it runs Android 12 or newer.

Both pairing and links use the [Noise protocol](https://noiseprotocol.org) with Curve25519,
ChaCha20-Poly1305 and BLAKE2s:

- Pairing is `IKpsk1`. Without the secret from the code, a phone can't even get the computer to ask you about it.
- Links are `KKpsk0`. Each side already has the other's long-term key from pairing, so those are never sent again.
- Every link gets new session keys, and links over a network are redone every hour.

<details>
<summary><b>The exact numbers</b></summary>
<br>

| | |
|---|---|
| Beacon | 52 to 116 bytes, XChaCha20-Poly1305. Accepted once, and only within 2 minutes of when it was sent |
| Ports | 41000 to 41255, open to private addresses only |
| Beacon port | Worked out from the pair's secret and the date, changes at midnight UTC |
| Tries on the local network | After 2 s, then doubling up to 30 s on the computer and 5 min on the phone |
| Tries in other subnets | After 2 s, then doubling up to 5 min. Private subnets of up to 1022 addresses, at most 8 per network, forgotten after 60 days |
| Records | Up to 64 KiB each. A message can take several |
| Noticing a dead network link | About 40 s, or right away if the network itself goes |

</details>

If you want all the details, they're next to the code:
[wire formats and handshakes](https://github.com/marsian83/mars/blob/main/src/mars-link/proto/CONTEXT.md),
[discovery and links](https://github.com/marsian83/mars/blob/main/src/mars-link/core/CONTEXT.md),
and [the cable, Wi-Fi Direct and Bluetooth](https://github.com/marsian83/mars/blob/main/src/mars-link/daemon/CONTEXT.md).

## Getting the app

It isn't in any app store, and you don't have to download it. Your Mars computer already has it and
gives it to the phone.

1. On the computer, open **Settings › Phones & Tablets** and pick **Pair a Phone or Tablet**.
2. If the phone doesn't have the app yet, the computer starts a temporary Wi-Fi network for it. Scan the code to join, and a page opens where you can install the app.
3. Scan the pairing code with the app, then confirm on the computer.

A code works for five minutes, so nobody can pair with an old photo of it. The Wi-Fi Direct password
in it stays the same, but all that network leads to is the computer.

After that the app updates itself: when Mars gets a new version, the computer passes it on to your
linked phones.

## How it's built

The phone and the computer run the same Rust core. This repo is the Android half, a Kotlin app that
loads the core as a native library. The core itself and the computer's side are in the Mars repo,
under [`src/mars-link`](https://github.com/marsian83/mars/tree/main/src/mars-link).

When they link, each side says which features it knows. An old app with a new computer just misses
the new features, and nothing breaks.

Small messages are JSON, and files, sound, camera and screen frames are binary. Sound is Opus, and
every packet for a phone's speaker says when to play it by that phone's clock, which is how several
devices can play in sync. Camera and screen are H.264, done in hardware where possible.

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

This builds the Rust core first and then the app, and puts the APK at
`build/outputs/apk/debug/mars-link-debug.apk`. You need a 64-bit ARM device with Android 11 or
newer to run it. An x86 emulator won't work.

Debug builds don't need a key. Release builds (`assembleRelease`) are signed, so point
`MARS_LINK_SIGNING` at the folder with the release key.

Run `tools/check` before you send a change. It runs the unit tests and Android lint, and it also
fails if it finds a code comment, since we don't use them here. It looks for the SDK in
`~/Android/Sdk` unless you set `MARS_LINK_SDK`. The code rules are in [AGENTS.md](AGENTS.md), and
[CONTEXT.md](CONTEXT.md) shows where everything is.

## License

GPL-3.0, see [LICENSE](LICENSE). The Gradle wrapper is Apache-2.0, see [LICENSES](LICENSES).

Mars Link started as a fork of [KDE Connect for Android](https://invent.kde.org/network/kdeconnect-android). Files that still have its code keep their authors' copyright lines.
