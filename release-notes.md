## Scrcpy Mobile v1.2

- The USB device list now explains what it sees instead of just "no device":
  - nothing connected at all → this phone isn't USB host (OTG adapter / OTG setting / cable direction)
  - a device without ADB → enable USB debugging / File transfer mode on the other phone
- Includes the v1.1 fix for the `CaptureControl.reset` server crash.

### Install
Download `ScrcpyMobile-1.2.apk` below. If the update fails, uninstall the old version first.

### Use
1. On the other phone, enable Developer options → USB debugging
   (Xiaomi/Redmi: also enable **USB debugging (Security settings)** so touches work).
2. Connect it to this phone with an OTG adapter/cable; this phone must be the USB host.
3. Open Scrcpy Mobile → "Mirror <device>", then accept "Allow USB debugging" on the other phone.
