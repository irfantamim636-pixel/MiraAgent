# Mira Agent (Android)

A Bengali / Hindi / English voice assistant. Kotlin + Jetpack Compose, `minSdk 28`, `targetSdk 35`, package `com.example.mira`.

The repository also contains a small web page (`index.html`, `src/`) that describes the app. It is not part of the APK.

## Build

Requirements: JDK 17 and the Android SDK (platform 35, build-tools 35). Set `ANDROID_HOME`, or open the folder in Android Studio.

```bash
bash gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
bash gradlew testDebugUnitTest    # unit and Robolectric tests
bash gradlew lintDebug
```

The first build downloads dependencies (Google, Maven Central and JitPack).

## First run on a phone

1. Install the APK and allow the microphone.
2. **Android 13+ with a sideloaded APK:** Accessibility and Notification access are greyed out at first.
   Open *Settings > Apps > Mira Agent > ⋮ > Allow restricted settings*, then enable them.
3. In Mira, open **Settings > Self check** and fix each warning.
4. Add your Gemini API key under **Settings > Connectors & AI**. No keys are built in.
5. For offline use, install the Bengali, Hindi and English packs in your phone's speech and text-to-speech settings.

## Project layout

| Path (`app/src/main/java/com/example/mira`) | Contents |
|---|---|
| `core/` | Assistant coordinator, command parser, payment shield, settings, self check |
| `ai/` | Gemini text/TTS, Live, connector failover, Metricool, Supabase, updater |
| `speech/` | Recognizer, text-to-speech, voice recorder |
| `phone/` | Accessibility service, notification listener, phone actions |
| `security/` | Keystore encryption, voice lock, app lock, lock screen |
| `services/` | Wake word, floating logo, tiles, widget, scan, share receiver |
| `files/`, `data/` | OCR and document extraction, offline store |
| `ui/` | Compose screens |

## Behaviour worth knowing

- **Chat history** holds Live conversations only. Typed and one-off voice questions are never saved.
- **Voice lock** asks for your passphrase before running a command, and a success is trusted for 60 seconds
  (always re-checked from the lock screen; reset when the screen turns off). A PIN is the fallback.
- **App lock** unlocks with biometrics, Mira voice or your PIN, and stays unlocked for 30 seconds.
- **AI context:** in Chat and Companion modes only earlier AI questions and answers are sent along.
  Messages, screen text, notes and files are not.
- **Data that leaves the phone:** AI questions, Live audio, text-to-voice scripts, shared audio/video sent for
  transcription, and cloud uploads. Speech recognition may also be online, depending on your phone's service.

## Limitations

- Not yet tested on a physical device. Microphone, speech, Accessibility, calls, notifications, Live, TTS, OCR,
  Metricool and Supabase need on-device testing with your own accounts.
- The wake word uses the phone's speech recognizer in a loop, not a dedicated hotword engine. Some phones beep,
  battery use is higher, and aggressive battery savers may stop it. Restart it by opening Mira after a reboot.
- Voice lock is a lightweight MFCC comparison. It does not detect recordings or imitation. Treat it as a convenience.
- Android does not report voice gender. Mira recognises common Google voice names, otherwise shifts pitch.
  *Exact system voice* lets you choose one yourself.
- Opening apps while Mira is in the background needs the Accessibility service or the overlay permission.
- The payment shield matches known package names and finance keywords. It cannot detect banking inside a browser.
  Add missing apps under *Payment shield*.
- Audio/video text extraction needs internet, a Gemini key and a file of 15 MB or less.
- "My Files" answers are the best matching passages, not generated text.
- Metricool API access requires a paid Metricool plan.
- Accessibility-based assistants face strict Google Play policy review.

## Not available

Direct upload to YouTube, Facebook, Instagram or TikTok; GitHub and Pixalera connectors; phone control inside
Gemini Live; Translate and Favorites tabs; offline `sherpa-onnx` STT/TTS.

## Updates

Publish a signed APK (same signing key as the installed app) and edit [`update/version.json`](update/version.json):
raise `versionCode`, set `apkUrl`, and optionally `sha256`. Enter `owner/repo` in **Settings > Help > Check for updates**,
or build with `-PMIRA_UPDATE_REPO=owner/repo`. Debug keys differ between computers, so use your own release keystore
for distribution.

## Cloud

See [docs/SUPABASE.md](docs/SUPABASE.md).
