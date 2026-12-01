# DC2Droid

DC2Droid turns an Android gaming handheld (AYN Odin 3, Retroid Pocket and
similar) into a Dreamcast controller and VMU, the way
[PSP2DC](https://github.com/pleft/PSP2DC) does with a PSP-1000. You play a real
Dreamcast with the handheld's controls, the VMU's screen is shown full size,
and the memory cards are files on the handheld.

```text
Android handheld (DC2Droid)  --USB (AOA)-->  RP2040-Zero (joypad-os + PSP2DC)  --Maple-->  Dreamcast
```

It uses PSP2DC's adapter and protocol unchanged. The only change on the adapter
is one firmware patch that lets it switch an Android device into **Android Open
Accessory** mode, because an Android app can't be a custom USB device the way the
PSP's kernel driver is. See [firmware/README.md](firmware/README.md), including
the **power warning**.

## Status

Phase 1 is written and the protocol logic is tested on the computer. Nothing
has run on hardware yet.

| Phase | What | State |
|---|---|---|
| 1 | AOA firmware patch, controller input, live VMU screen, one memory card | Written, untested on hardware |
| 2 | Several cards, card manager, a card per game (openMenu Game ID) | Not started |
| 3 | Dreamcast keyboard, the companion second screen | Not started |
| 4 | Standalone VMU (PSP2DC's `vmu_core.c` through the NDK), buzzer | Not started |

## Controls

| Handheld | Dreamcast |
|---|---|
| A / B / X / Y | A / B / X / Y (swap in the menu for Nintendo-style labels) |
| D-pad | D-pad |
| Left stick | Analog stick |
| L2 / R2 (analog) | L / R triggers |
| L1 / R1 | L / R triggers, fully pressed |
| Start | Start |
| Select | Opens the DC2Droid menu |

## Layout

- `protocol/`: the PSP2DC protocol, card sync rules and pad mapping in plain
  Kotlin, with tests that run without Android (`DC2DROID_NO_APP=1 ./gradlew :protocol:test`).
- `app/`: the Android app (Kotlin, Jetpack Compose).
- `firmware/`: the AOA patch for the adapter.

## Building

```sh
./gradlew :protocol:test :app:assembleDebug
```

This needs the Android SDK (API 35). CI builds the debug APK on every push and
keeps it as a build artifact.

Memory cards are kept in `Android/data/com.dc2droid.app/files/cards/` as plain
128 KB `.bin` VMU images, the same format PSP2DC uses, so cards can be copied
between the PSP and the handheld.

## Credits

DC2Droid is a port of [PSP2DC](https://github.com/pleft/PSP2DC) by pleft and
the PSP2DC contributors. The protocol, the card sync rules and the adapter
firmware are theirs.

## License

DC2Droid is licensed under the GNU GPL v3, see [LICENSE](LICENSE). It includes
work from PSP2DC, which is MIT-licensed; its notice is kept in
[licenses/PSP2DC-LICENSE.txt](licenses/PSP2DC-LICENSE.txt). The firmware patch
changes joypad-os, which is Apache-2.0.
