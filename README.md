# Earshot

An Android app and a small server that together capture audio all day from an
[Omi](https://github.com/BasedHardware/omi) wearable pendant, and deliver it
reliably to a self-hosted server for later transcription. It replaces the
vendor's app and cloud, so the recordings stay on infrastructure I control.

```
Omi pendant --Bluetooth LE--> Earshot (Android) --HTTPS--> receiver (Docker) --> inbox/YYYY-MM-DD/*.ogg
              phone mic as fallback      chunks wait on the phone until the server confirms them
```

> **About consent.** Recording people is regulated. Many places, including
> Washington State (RCW 9.73), require everyone in a private conversation to
> consent. This is a personal tool, built to be used within those rules.

## Highlights

- **Almost no third-party code.** The app is plain Java on the Android SDK
  (minSdk 33, targetSdk 35) with one library, ONNX Runtime, for the wake phrase.
  The receiver is Python standard library only.
- **Hears "Hey Jarvis" on the phone.** An optional detector listens to the
  pendant's audio, cuts the request out as its own small clip, and uploads it
  ahead of everything else. The **Ask Jarvis** button does the same without the
  phrase. What happens to a request is up to your server.
- **Talks to the pendant over BLE.** I worked out its protocol from the
  open-source Omi firmware and app. Earshot negotiates a 512-byte MTU, sets
  the pendant's clock, reads its codec, and reassembles audio frames from
  fragmented notifications. It handles the 16-bit packet counter wrapping
  around and fragments that go missing.
- **Stores Opus without re-encoding.** The pendant sends raw Opus packets.
  Earshot wraps them into standard Ogg Opus files with a hand-written Ogg
  muxer, working out each packet's duration from its TOC byte. PCM and
  mu-law codecs go to WAV.
- **Survives the real world.** A foreground service with a 1-second
  supervisor picks the source: the pendant when it's streaming, the phone mic
  after 10 s without it. It reconnects when the link stays up but goes silent,
  restarts the BLE connection every 2 minutes while disconnected, and raises
  an alert after 10 minutes with no audio. It also handles Android's rule that
  an app can't start the microphone at boot.
- **Uploads lose nothing.** Chunks are rotated on length, on audio gaps and on
  disconnect, then uploaded oldest first. A chunk is deleted from the phone
  only when the server's reply echoes its SHA-256. Re-uploads are idempotent,
  retries back off exponentially, and an optional setting uploads on Wi-Fi only.
  If recordings can't upload for 30 minutes, a notification says why.
- **Hardened receiver.** Bearer-token auth and a strict filename whitelist.
  The container runs with a read-only root filesystem, as a non-root user,
  with all capabilities dropped, and listens on loopback only behind a TLS
  reverse proxy.

## Layout

| Path | What |
|---|---|
| `app/src/main/java/.../PendantLink.java` | BLE connection, reconnect strategy, pendant setup |
| `.../OmiFrameAssembler.java` | Rebuilds audio frames from BLE packets |
| `.../OggOpusWriter.java`, `OpusToc.java` | Ogg Opus muxer, packet durations from the TOC byte |
| `.../PendantRecorder.java`, `PhoneMic.java` | The two audio sources, written to chunk files |
| `.../RecorderService.java` | Foreground service and source-selection supervisor |
| `.../Uploader.java`, `ChunkStore.java` | Durable outbox, upload confirmed by hash |
| `.../WakeDetector.java`, `WakeStream.java`, `CommandCapture.java` | Scores audio for the phrase; rests when quiet; where a request starts and ends |
| `.../WakeListener.java`, `OpusPcm.java`, `PhoneAsk.java`, `WakeModel.java` | Connects that to the pendant, the phone mic and the model files |
| `.../UploadWatch.java`, `ServerAddress.java` | When waiting uploads deserve an alert; tidying the server settings |
| `.../MainActivity.java`, `SettingsActivity.java` | The two screens, on the shared `Screen.java` |
| `server/receiver.py` | Upload receiver (stdlib HTTP server) |
| `server/INSTALL.md` | Setting up the server behind Caddy |
| `tools/` | Tests (see below) |
| `.github/workflows/build.yml` | CI: runs the audio tests and builds the APK |

## Testing

- **`tools/pure-java-tests/run.sh`** runs the audio pipeline on real Opus
  packets made with ffmpeg/libopus. It feeds them through the BLE fragmenter,
  including the counter wrap and dropped fragments, then the Ogg muxer. It
  checks that the resulting files decode **bit-for-bit identical** to the
  source.
- **`tools/upload-test/run.sh`** runs the app's real `Uploader` against
  `receiver.py`: a normal upload, a safe re-upload, a wrong token and a
  malformed filename.
- **`tools/android-stubs/compile-check.sh`** compiles the app against
  hand-written stand-ins for the Android classes it uses, as a quick check
  that doesn't need the Android SDK.
- **`tools/wake-test/run.sh`** runs the app's detector over recordings on a
  computer; its scores match openWakeWord's Python code to four decimals.
  `app/src/androidTest` does the same on a phone or emulator.
- CI runs the audio tests and builds the debug APK on every push.

The scripts are bash; on Windows, run them from Git Bash or WSL.

**Status:** the audio and upload code is tested as described above. The app
has not yet had its first full day on a real phone and pendant.

## Building

- **Android Studio:** open this folder, let Gradle sync, then *Build > Build
  APK(s)*. The output is `app/build/outputs/apk/debug/app-debug.apk`.
- **No install:** download the `earshot-apk` artifact from the latest
  GitHub Actions run.

## Using it

1. Install the APK. Then disconnect the official Omi app from the pendant
   (force-stop or uninstall it): a pendant talks to only one app at a time.
2. Allow Nearby devices, Microphone and Notifications.
3. Open **Settings**. Tap **Find pendant** and choose your pendant.
4. Enter your server address and the token from the server's `.env`, then tap
   **Test and save**. It saves only after the server answers (or if you choose
   *Save anyway*).
5. Let Earshot run without battery restrictions. On Samsung phones, also add
   it to *Never sleeping apps*.
6. Tap **Done**, then **Start recording**. The notification shows the current source.

## The wake phrase

The app fetches its model files from your server: put these from
[openWakeWord](https://github.com/dscripka/openWakeWord/releases/tag/v0.5.1) in
the receiver's `data/wake/`: `melspectrogram.onnx`, `embedding_model.onnx`, and
`hey_jarvis_v0.1.onnx` renamed to `hey_jarvis.onnx`. Add a file `list` with
`threshold 0.5` and a line per file, `<sha256> <size> <name>`. The phrase model is
licensed CC BY-NC-SA 4.0, for non-commercial use, so it isn't included here.

## Roadmap

- Pull audio the pendant recorded on its own while out of range. The firmware
  uses three storage protocols, depending on version.
- Transcription with WhisperX and pyannote speaker diarization, plus a library
  of voiceprints to name speakers across conversations.
- A monitor that alerts when no audio has arrived for an hour.
