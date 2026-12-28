# UV-K5 CW

An Android app that has a Quansheng UV-K5 send CW from text, over a USB cable.
The radio does the keying, so the phone's timing does not matter. It also copies
the CW the radio receives, live, from its sound.

**It transmits**, when the radio is in CW or CWF: you need a license. In CWN the
radio sounds the text in its own speaker only (not with a cable in the socket).

## What it needs

- A UV-K5, UV-K5(8) or UV-K6 with the CEC firmware and the CW text patch
  (`CEC_0.3V-CW4` or later): the branch
  [`cw-shaping-serial`](https://github.com/EnigmaCurry/uvk5cec/tree/cw-shaping-serial)
  of a fork of [phdlee/uvk5cec](https://github.com/phdlee/uvk5cec). In its menu,
  CW KEY must be `K-PD` or `K-ST` and DIG.M off: else the cable does not work.
  To build it, with an ARM GCC (the result, `firmware.bin`, must be at most 61440 bytes):

      make ENABLE_CEC_CWTX_EXPERT=0 VERSION_STRING=CEC_0.3V-CW4

  Back up the radio's EEPROM before flashing: it holds the calibration.
- To send, a cable with a serial port: a Digirig Mobile (logic levels) with its green K1
  cable, an AIOC, or a K1 programming cable. A Digirig Lite
  has no serial port: with it the app only receives.
- To receive, any USB sound adapter wired to the radio (a Digirig Lite or Mobile, an
  AIOC), or none: then the phone listens with its microphone. Any radio will do.
- An Android phone, 8.0 or later, 64 bit (arm64), with USB host (OTG).

## Using it

Enter your callsign once. Type a message or tap a saved one, then SEND.
`{CALL}`, `{DX}` and `{RST}` are filled in from the fields at the top. `<AR>`,
`<AS>`, `<BT>`, `<KN>` and `<SK>` are sent as prosigns. A long message goes in parts.

STOP ends it within a fraction of a second. So does leaving the app, or any key
on the radio. PTT may not, with a cable in. If the cable comes out while sending,
the radio goes on to the end of the part (a minute at the most): press EXIT on it.

The app counts the 10 minutes to your next callsign; giving it is up to you.

## Receiving

Press LISTEN. Text appears as it is copied, a line for each transmission; what is
grey at the end is a guess that may still change. It stops when you leave the app.
On the radio: CW, SQL 0, and the volume up until the level bar moves well
without staying full.

**Turn on Do Not Disturb.** A Digirig Lite can key the radio when sound is sent to
it, and Android sends it the phone's sounds. The app itself plays none.

A UV-K5 does not receive while its CW keyer is open: after PTT, press EXIT.

## Building

    ./gradlew testDebugUnitTest assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Needs a JDK (17 or later), the Android SDK (`ANDROID_HOME`), platform 37, and for the
decoder the NDK (`ANDROID_NDK_HOME`), Rust, `cargo-ndk` and
`rustup target add aarch64-linux-android`.

`native/` is the decoder: that of [code-smore](https://github.com/EnigmaCurry/code-smore),
at a fixed commit, with a gate against static (`gate.rs`). On a PC (with ALSA's headers),
`cargo test --release` tests it, and `cargo run --release --example decode FILE.wav`
shows what the app would copy. `Listener.kt` records, `Decoder.kt` calls it.

`Protocol.kt` is what goes over the cable, `Sender.kt` sends a message and stops
it, `Morse.kt` prepares the text, `UsbRadio.kt` is the cable, `MainActivity.kt`
the screen. The tests run the sending code against a pretend radio.

## License

MIT: see [LICENSE.txt](LICENSE.txt). It uses
[usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android), also MIT.
