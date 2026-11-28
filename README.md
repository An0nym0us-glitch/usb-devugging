# Scrcpy Mobile

An Android app that mirrors and controls **another Android phone** from your phone,
using the official [scrcpy](https://github.com/Genymobile/scrcpy) server (v5.0.1).
It's like running scrcpy, but your phone takes the place of the computer. No PC and no root needed.

**Download:** the latest APK on the [Releases page](../../releases/latest) (also in [`apk/`](apk/)).

## How to use

1. On the **target** phone, open *Settings → About phone*, tap *Build number* 7 times, then
   enable *Developer options → USB debugging*.
2. Connect the target to the phone running this app with a **USB OTG** cable or adapter.
   The phone running the app must be the USB host.
3. Open **Scrcpy Mobile** and tap *Mirror <device&gt;*. Allow USB access.
4. On the target, accept **"Allow USB debugging?"** (tick *Always allow*).

The target's screen appears with touch, multi-touch, and keyboard control.

Bottom bar: Back · Home · Recents · Vol− · Vol+ · Power · Keyboard · Notifications · Rotate · Disconnect.
The host phone's Back button sends Back to the target.

### Wi-Fi

If the target already listens for ADB over TCP (`adb tcpip 5555`, run once from a computer),
enter `IP:5555` and tap *Connect*. Android 11+ "Wireless debugging" with pairing codes uses TLS,
which this app doesn't support yet.

## Features

- Built-in ADB client (USB host API or TCP) with RSA authentication. The device isn't rooted.
- Pushes and runs the unmodified `scrcpy-server` 5.0.1.
- Hardware video decoding with H.264, H.265 or AV1 (`MediaCodec`).
- Audio forwarding (target must run Android 11+).
- Multi-touch, mouse scroll wheel, hardware keyboard and on-screen keyboard text input.
- Settings: max size, bit rate, max FPS, codec, keep awake, screen off, show touches,
  lock on disconnect.

## Build

```bash
./gradlew assembleRelease      # needs the Android SDK (platform 35)
# -> app/build/outputs/apk/release/app-release.apk
```

GitHub Actions (`.github/workflows/build.yml`) also builds the APK on every push.

## Project layout

```
app/src/main/java/com/usbdebugging/scrcpy/
  adb/     ADB protocol: AdbConnection, AdbStream, AdbSync (push), AdbKey (RSA auth),
           UsbTransport (OTG bulk endpoints), TcpTransport
  client/  scrcpy protocol: ScrcpySession (start server, open sockets), VideoDecoder,
           AudioPlayer, Controller (input injection)
  ui/      MainActivity (device list + settings), MirrorActivity (fullscreen mirror)
app/src/main/assets/scrcpy-server.jar   official scrcpy-server-v5.0.1 release binary
```

## License

The embedded `scrcpy-server` is © Genymobile / Romain Vimont, licensed under Apache 2.0
(see `LICENSE-scrcpy`).
