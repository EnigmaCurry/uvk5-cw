# UV-K5 CW

An Android app that has a Quansheng UV-K5 send CW from text, over a USB cable.
The radio does the keying, so the phone's timing does not matter.

**It transmits**, when the radio is in CW or CWF: you need a license. In CWN the
radio sounds the text in its own speaker only (not with a cable in the socket).

## What it needs

- A UV-K5, UV-K5(8) or UV-K6 with the CEC firmware and the CW text patch
  (`cec_0.3V-CW4` or later: branch `cw-shaping-serial` of uvk5cec). In its menu,
  CW KEY must be `K-PD` or `K-ST` and DIG.M off: else the cable does not work.
- A cable with a serial port: a Digirig Mobile (logic levels) with its green K1
  cable, an AIOC, or a K1 programming cable. **Not a Digirig Lite**: it has no
  serial port.
- An Android phone, 8.0 or later, with USB host (OTG).

## Using it

Enter your callsign once. Type a message or tap a saved one, then SEND.
`{CALL}`, `{DX}` and `{RST}` are filled in from the fields at the top. `<AR>`,
`<AS>`, `<BT>`, `<KN>` and `<SK>` are sent as prosigns. A long message goes in parts.

STOP ends it within a fraction of a second. So does leaving the app, or any key
on the radio. PTT may not, with a cable in. If the cable comes out while sending,
the radio goes on to the end of the part (a minute at the most): press EXIT on it.

The app counts the 10 minutes to your next callsign; giving it is up to you.

## Building

    ./gradlew testDebugUnitTest assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

Needs a JDK (17 or later) and the Android SDK (`ANDROID_HOME`), platform 37.

`Protocol.kt` is what goes over the cable, `Sender.kt` sends a message and stops
it, `Morse.kt` prepares the text, `UsbRadio.kt` is the cable, `MainActivity.kt`
the screen. The tests run the sending code against a pretend radio.
