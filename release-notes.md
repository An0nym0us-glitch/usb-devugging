## Scrcpy Mobile v1.1

**Fix:** mirroring stopped immediately with
`NullPointerException ... CaptureControl.reset` / "Server stopped" (seen on Xiaomi/Redmi, Android 13).
The app sent a "reset video" command before the server had started capturing; it now attaches the
display surface before video starts and only resets after returning from the background.

### Install
Download `ScrcpyMobile-1.1.apk` below and open it on the phone you will control from (Android 6+).
If v1.0 is installed and the update fails, uninstall v1.0 first.

### Use
1. On the other phone, enable Developer options → USB debugging.
2. Connect both phones with an OTG cable/adapter.
3. Open Scrcpy Mobile → "Mirror <device>", then accept "Allow USB debugging" on the other phone.

Features: multi-touch, keyboard, audio (target Android 11+), H.264/H.265/AV1, navigation buttons,
screen-off mode. Uses the official scrcpy server 5.0.1. Wi-Fi works only with `adb tcpip 5555`.
