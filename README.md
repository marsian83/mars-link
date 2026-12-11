# mars-link

The Android app that links a phone or tablet to a laptop running
[Mars](https://github.com/marsian83/mars): files, clipboard, notifications, music controls,
speaker, microphone, camera and a second display, over Wi-Fi, Bluetooth or a cable.

## Building

Needs the Android SDK and NDK, Rust with `cargo-ndk`, and a checkout of Mars. Put the path of its
`src/mars-link` in `local.properties`:

```
marsLink.dir=/path/to/mars/src/mars-link
```

Then `./gradlew assembleDebug`.

## Licence

GPL-3.0-only; see [LICENSE](LICENSE). mars-link started as a fork of
[KDE Connect for Android](https://invent.kde.org/network/kdeconnect-android). The files that
still hold its code carry their authors' copyright lines.
