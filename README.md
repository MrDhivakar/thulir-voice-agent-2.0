# THULIR AI

A local-first Android voice assistant for Tamil, Tanglish and English. Developed by **Dhiva 404**.
Package `online.dhiva404.thulirai`, Android 9+ (API 28), arm64.

## Verification status

| Part | Status |
|---|---|
| `core` (parsing, safety rules, prompts, dialogue helpers) | Compiled; 14 unit tests pass |
| Native engine | Compiled on Linux x86_64 against pinned llama.cpp; tool grammar accepted with the Qwen2 vocabulary |
| JNI glue | Syntax-checked on host |
| Android app (Kotlin, Compose, Room, manifest, resources) | **Not yet compiled.** The first GitHub Actions run is its first build |
| Behaviour on a phone, real model inference | **Not yet tested** |

## Build

Push to GitHub; download `thulir-ai-apk` from the Actions run. Locally (JDK 17, SDK 35, NDK 27.2.12479018, CMake 3.22.1):

    ./gradlew :core:test :app:assembleDebug

The first native build downloads llama.cpp. Without an Android SDK, `./test-core.sh` runs the core tests.

## First run

1. Install the APK, open **Control > Permissions** and grant what you need.
2. Download `qwen2.5-1.5b-instruct-q4_k_m.gguf` from the official Qwen GGUF page, then **Control > AI model > Import**.
3. Install Tamil and English (India) speech and voice packs in Android settings.

Common commands work without a model.

## Things to say

- `Thulir, enakku amma kita WhatsApp message anuppu. Naan office-ku poren nu sollu.`
- `Flashlight on pannu` / `டார்ச் ஆன் பண்ணு`
- `Enakku vandha messages read pannu`
- `amma ku call pannu`
- `remind me in 10 minutes to drink water`
- `kaalaila 6 mani alarm vei`

## What Android limits

| Request | What actually happens |
|---|---|
| AI talking with a cellular caller | **Not possible** for a normal app. Alternative: screening, silencing, announcement, disclosed AI text message you send, callback reminder |
| Call transcription or caller message collection | Not possible on calls. Callers can reply by SMS. The on-phone message taker is for visitors and is not connected to calls |
| Sending WhatsApp | Uses the notification's reply action; otherwise opens the chat. Send is pressed only with accessibility enabled and the box matching the approved text; otherwise you press it |
| Sending SMS | Opens your SMS app prefilled; you press send |
| Turning Wi-Fi or Bluetooth on/off | Apps may not; THULIR reports status and opens settings |
| Opening apps from the background | May require tapping a notification |
| Reminders | Can be a few minutes late in battery saving |
| Wake word | Built on repeated speech recognition, not a low-power hotword engine; may beep, drain battery or be stopped by the phone maker's battery manager |
| Interrupting speech | Tap the microphone. Voice barge-in is not supported |
| Background mode | Typing, quick actions and on-screen Yes/Cancel end it; spoken announcements pause while it listens |
| Offline speech | Depends on the installed recogniser and language packs |

## Safety design

- The model can only pick from a fixed tool list, enforced by a grammar and re-validated. No shell or code execution.
- Messages, calls, replies, taps and hang-ups need a fresh, unambiguous yes (expires in 60 s).
- Notification text is treated as untrusted; its model output is never run as a command.
- One-time codes are masked. No call or audio recording.
- Data is in app-private storage with backups disabled. The database relies on Android's file encryption and is not separately encrypted. The online API key is encrypted with Android Keystore.

## Layout

    core/                 pure Kotlin logic and tests
    app/src/main/cpp/     llama.cpp engine and JNI
    app/src/main/kotlin/  ai, automation, voice, phone, notify, call, a11y, data, service, ui

## Release signing

    keytool -genkeypair -v -keystore release.jks -keyalg RSA -keysize 4096 -validity 10000 -alias thulir
    base64 -w0 release.jks

Add repository secrets `THULIR_KEYSTORE_BASE64`, `THULIR_KEYSTORE_PASSWORD`, `THULIR_KEY_ALIAS`, `THULIR_KEY_PASSWORD`, then:

    git tag v1.0.0 && git push origin v1.0.0

Never commit the keystore. Debug APKs from different CI runs are signed with different keys, so uninstall before updating.

## Distribution note

Google Play restricts accessibility and call permissions; this project targets direct GitHub APK distribution.

## License

MIT. llama.cpp is MIT; Qwen2.5-1.5B-Instruct is Apache-2.0.
