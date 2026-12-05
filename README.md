# Solis Remote

A native Android remote for the **Airtel Xstream** set-top box (`XstreamIPTV1-VT`, Android TV 14) that works
directly over your home Wi-Fi using Google's **Android TV Remote v2** protocol — the same protocol the official
Google TV remote uses.

No cloud, account, ads, analytics, root, ADB, Bluetooth, IR, or app on the box. After pairing once, it works
without internet.

Kotlin · Jetpack Compose · Material 3 · AMOLED black with teal accent · minSdk 26, target 34.

## Install

1. Download the APK from the latest **Actions** run of this repository (artifact `solis-remote-release-apk` —
   recommended, small and optimized — or `solis-remote-debug-apk`).
2. On the Redmi 10, open the APK and allow "Install unknown apps" for your file manager or browser when asked.
   MIUI may show a security scan; this app needs only network state and (optionally) microphone permission.
3. Both APKs are signed with the same fixed development key, so newer builds install as updates and keep your pairing.

## Pair (once per box)

1. Turn on the TV and the Xstream box. Phone and box must be on the same Wi-Fi (not a guest network).
2. Open Solis Remote → **Devices**. Your box appears under *On this network* (tagged *Airtel Xstream* when its name
   says so). Tap **Pair**. If it doesn't appear, type its IP (box: Settings → Network & Internet → your Wi-Fi) and
   use **Test connection**, then **Pair**.
3. The TV shows a 6-character code (0–9, A–F). Type it in the app within 3 minutes.
4. Done. Solis reconnects automatically from now on.

If no code appears: on the box, Settings → Apps → See all apps → Show system apps → *Android TV Remote Service* →
Clear data, then pair again.

## Features

| Area | What works |
|---|---|
| Navigation | Up/Down/Left/Right (auto-repeat while held), OK, Back, Home, Menu; long press (START_LONG/END_LONG) on OK, Back, Home, Menu and other keys |
| Playback | Play, Pause, Play/Pause, Rewind, Fast forward, Stop |
| Channel keypad | 0–9 pad beside the D-pad: number display, Backspace, Clear, Enter; digits sent as KEYCODE_0–9 (one SHORT press each = key-down + key-up on the box) then Enter/OK/nothing (configurable); optional auto-send after 1.5–3 s; optional send-as-pressed mode; keeps the number if the connection fails |
| Volume / channel | Volume up/down (repeat), Mute, Channel up/down (repeat); live volume level when the box reports it |
| Other keys | Power, Input, Settings, Guide, Info, Search, Subtitles, Live TV |
| Keyboard | Phone keyboard → TV text field (insert at cursor), Backspace, Clear, Send (Enter); Unicode incl. Indian scripts sent as typed; shows the TV field's label/text when reported |
| Touchpad | Swipe → D-pad steps, tap → OK, hold → long OK; adjustable sensitivity |
| Voice | Hold to talk: 16-bit PCM 8 kHz audio streamed to the box's voice search — shown only if the box enables the voice feature |
| Apps | YouTube, Netflix, Prime Video via public app links; JioHotstar by its TV package (`in.startv.hotstar`); any app the box has reported on screen (e.g. Airtel Xstream Play) can be pinned and launched by package; launches are confirmed by watching the box's foreground app |
| Devices | mDNS discovery, manual IP, connection test, pairing with progress/timeout/cancel, rename, forget, multiple boxes, automatic re-discovery when the box's IP changes |
| Reliability | Bounded reconnect (5 tries, 1→15 s backoff with jitter), waits for Wi-Fi, reconnects on Wi-Fi change, 16 s keep-alive watchdog, pauses 30 s after the app goes to background, stops and asks to re-pair when the box refuses the phone or its key changes |

## Limitations (honest list)

- **Installed-app list**: the protocol can't enumerate apps. Solis learns apps only when the box reports them on
  screen; Airtel apps have no published app link, so open them once on the TV, then pin them.
- **Power on from deep standby**: the remote service must be running on the box. If the box is in deep standby with
  Wi-Fi off, nothing on the network can wake it — use the original remote or HDMI-CEC.
- **Input switching**: `Input` sends KEYCODE_TV_INPUT; a set-top box usually has no inputs to switch, so it may do nothing.
- **Channel numbers**: the box never reports the current channel, so Solis can confirm the digits reached the box but not that the channel changed. If the Airtel screen ignores digits or Enter, change the keypad options in Settings.
- **Channel keys / Guide / Live TV** do what the box's current app maps them to; some apps ignore them.
- **Text input** needs a focused text field on the TV. Whether Indian-language characters display depends on the app on the TV.
- **Voice** depends on the box enabling the voice feature and its voice assistant accepting 8 kHz audio.
- **Not tested on the physical box by the developer** — see the checklist below.

## Security

- TLS 1.2/1.3 with mutual authentication (RSA-2048 client certificate generated on the phone).
- During pairing the box's self-signed certificate is captured and authenticated by the code on the TV: the code is a
  hash over both public keys, so a different key on the path makes pairing fail. Afterwards the box's key (SHA-256 of
  its public key) is **pinned**; any other key is rejected and the app asks you to pair again.
- Private key and device list are encrypted with AES-256-GCM using a non-exportable Android Keystore key, stored in
  `no_backup/` and excluded from cloud backup and device transfer.
- Only local IP addresses (RFC1918, link-local, IPv6 ULA) are accepted; sockets are bound to the Wi-Fi network.
- No HTTP, no cleartext, no user CAs, no logging of secrets.

## Build

No Android Studio needed: every push builds on GitHub Actions (`.github/workflows/android.yml`), runs all tests,
lints, and uploads the debug and release APKs.

Locally (with JDK 17 and the Android SDK): `./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease`.

## Architecture

```
core/   Pure Kotlin/JVM — no Android dependency, fully unit-tested
  Proto.kt, Frames.kt          minimal protobuf + varint-length framing
  PoloMessages.kt, PairingClient.kt   pairing protocol (port 6467)
  RemoteMessages.kt, RemoteSession.kt command channel (port 6466), keep-alive, IME, voice, app links
  Identity.kt, Tls.kt          self-signed client cert, pairing secret, pinned TLS
  ConnectionController.kt      state machine: retries, network, background, re-pair
  Storage.kt                   AES-GCM sealed credentials and device list format
app/    Android
  SolisApp.kt                  wiring (Keystore, discovery, network monitor, controller)
  data/, net/                  Keystore key, files, settings, NSD discovery, Wi-Fi monitor, mic capture
  ui/                          ViewModels and Compose screens (Remote, Keyboard, Touchpad, Apps, Devices, Settings)
```

## Tests

`core` has 76 JVM tests (plus 4 app unit tests), including real TLS with mutual authentication against a simulated set-top box
(`MockTv`): full pairing, wrong/rejected codes, timeouts, cancellation, unauthorized phone, changed box key,
key press/release, text, app links, voice, keep-alive loss, dropped connections and reconnection. Message bytes are
checked against output of the official protobuf runtime for the protocol's `.proto` files, and the pairing secret
against the reference Python implementation.

## Real-device checklist — XstreamIPTV1-VT, Android TV OS 14

- [ ] Box appears under *On this network* (note the advertised name) — or pairs via manual IP
- [ ] Code appears on TV; correct code pairs; wrong code shows an error and allows retry
- [ ] App restart reconnects without a code
- [ ] D-pad, OK, Back, Home, Menu; hold arrow auto-repeats; long-press OK opens context menus where apps support it
- [ ] Play/Pause, Play, Pause, Stop, Rewind, Fast forward in YouTube and Airtel Xstream Play
- [ ] Volume up/down/mute (with TV via CEC or box volume), volume bar updates
- [ ] Channel up/down and Guide in Airtel live TV
- [ ] Number pad: type a 3-digit channel in Airtel live TV, try Enter / OK / None and auto-send; note which works
- [ ] Power: puts box/TV in standby; note whether it wakes again over Wi-Fi
- [ ] Keyboard: English and Tamil/Hindi text in YouTube search; Backspace; Send
- [ ] Touchpad swipes and tap; sensitivity slider
- [ ] Hold-to-talk voice search (only if the Voice button appears)
- [ ] YouTube / Netflix / Prime Video shortcuts; open Airtel app on TV, pin it from *Seen on this box*, launch it
- [ ] Turn Wi-Fi off/on on the phone: app shows *Waiting for Wi-Fi* and reconnects
- [ ] Reboot the box: app retries and reconnects (or shows *Can't connect* → Retry)
- [ ] Clear data of *Android TV Remote Service* on the box: app shows *Pair again*
- [ ] Leave app for > 30 s and return: reconnects within a few seconds
