# Adapter firmware: the AOA patch

DC2Droid uses PSP2DC's RP2040-Zero adapter as it is, plus one firmware patch,
`0020-*.patch`, on top of PSP2DC's own patches to joypad-os.

What the patch does:

- When a USB device that no driver claimed is plugged in, the adapter asks it
  Android Open Accessory's `GET_PROTOCOL`. Anything that is not Android stalls
  that request and is left alone.
- An Android device that answers gets the strings `PSP2DC` / `DC2Droid` (which
  the app's accessory filter matches) and is told to start. It drops off the bus
  and comes back as `18d1:2d00`, or `2d01` when ADB is on.
- The accessory's interface 0 is then driven exactly like a PSP: the same 16-byte
  sync, the same PSP2DC protocol (version 8). A PSP still works as before.
- If an accessory goes quiet for 2 seconds, the adapter starts the link over,
  because the app can be closed and reopened while the cable stays in.

## Building

1. Set up PSP2DC's firmware as its `firmware/README.md` says: clone joypad-os
   into `PSP2DC/firmware/joypad-os`, check out `9fa79f45`, and `git am` PSP2DC's
   patches 0001 to 0019.
2. Apply this one on top:

   ```sh
   cd PSP2DC/firmware/joypad-os
   git am /path/to/DC2Droid/firmware/0020-*.patch
   ```

3. Build with PSP2DC's `scripts/build-firmware.sh` and flash the `.uf2` (hold
   BOOT while plugging the board in, then copy the file onto the drive).

The patch was written against PSP2DC's patches as of 1 December 2026. It
compiles cleanly (`gcc -fsyntax-only -Wall -Wextra`) but has **not yet been
run on hardware**.

## Power: read this before plugging in a handheld

On the RP2040-Zero, the Dreamcast's 5 V goes straight to the USB-C port's VBUS.
A PSP draws almost nothing from it, but an Android handheld sees 5 V and tries
to **charge** from it. That can pull far more current than a Dreamcast
controller port is meant to supply. Until this is sorted out, use a cable or
adapter that does not pass VBUS to the handheld (a "data only" or power-blocking
USB adapter), or cut VBUS on the handheld side. Whether the handheld still
enumerates without VBUS has to be checked per device.
