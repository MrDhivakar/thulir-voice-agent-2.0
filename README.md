# THULIR AI

A local-first Android voice assistant for Tamil, Tanglish and English. Developed by **Dhiva 404**.
Package `online.dhiva404.thulirai`, Android 10+ (API 29; 12-16 targeted), arm64.

Version 1.1 adds an **AI telephony agent**: THULIR can answer calls and place calls and speak on them. Read *AI calling* below before relying on it.

## Verification status

| Part | Status |
|---|---|
| `core` (parsing, safety rules, prompts, call engines, VAD, codecs, resampling, mode selection, capability report) | Compiled; **37 unit tests pass** (including call engines with fake audio/sockets) |
| Native engine | Compiled on Linux x86_64 against pinned llama.cpp; tool grammar **and call-turn grammar** accepted with the Qwen2 vocabulary |
| JNI glue | Syntax-checked on host |
| Android app (Kotlin, Compose, Room, manifest, resources) | **Not yet compiled.** The first GitHub Actions run is its first build |
| Behaviour on a phone, real model inference | **Not yet tested** |
| Call audio helper, InCallService, background audio processing | **Not compiled, not run on any phone by me.** Adapted from OpenLine, whose author verified it on one Vivo V40 (Android 16) |
| Gemini Live and OpenAI Realtime clients | Written from the public docs; **never run against the live services** (OpenAI event names and Gemini key header unverified) |
| Root route | Written, **untested** |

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

## AI connection and no-AI control (v1.2)

- **No model download needed.** *Control > AI connection*: choose OpenAI, Gemini (OpenAI-compatible URL), OpenRouter, Groq or any OpenAI-compatible URL, paste the key (stored encrypted) and a model name, Save, Test. The AI only *suggests* an action; it is validated against the fixed tool list and sensitive actions still ask for your yes. The offline model screen is kept under *Advanced*.
- **Without any AI** these work offline: flashlight, volume, alarms, reminders, calls, messages, open apps, back/home/recents, notifications panel, quick settings, scroll, **lock screen** and **screenshot** (both need the Accessibility service), **web search**, read notifications.
- **Unlock:** Android does not let any app unlock the phone. "Thulir, unlock" wakes the screen and shows Android's own PIN/fingerprint prompt; you still authenticate. For hands-free use set up Android's Smart Lock / Extend Unlock.
- **Calls without AI:** write a message in *AI call settings > No AI*. After the spoken AI disclosure it plays your message; with Android 13+ offline speech it also notes one reply. It is used when you switch AI off or when no AI is reachable. "Call X and say ..." speaks your words as text-to-speech when no AI is connected.
- **Voices:** phone voice picker with preview; Gemini and OpenAI voice pickers. No vendor labels voices male/female, so listen and choose.
- **Restricted settings:** Android blocks phone-app/notification/accessibility permissions for apps installed from a file until you open App info > three dots > *Allow restricted settings*. The compatibility screen explains it.

## AI calling

What it does: answers incoming calls after a delay you set (unknown callers, trusted contacts, or both, with the rules in *AI call settings*), speaks a disclosure first, talks to the caller, collects a message and summarises it for you. With your confirmation it can also phone someone and say something for you. Voice commands: "Thulir, answer my calls automatically", "Thulir, call Arun and ask ...", "Thulir, speak to the caller and collect their message", "Thulir, tell the caller I'll call back later", "Thulir, summarize my last AI call".

How the real call audio works. Android gives ordinary apps no access to cellular call audio. The only legitimate route used here (adapted from the MIT-licensed OpenLine project) needs all of:

1. THULIR is the **default phone app** (Android role), so it can answer calls and put them into *background audio processing*.
2. A one-time **Wireless debugging pairing** on this phone (Developer options). THULIR then starts a small helper process with shell permissions, which holds the `CAPTURE_AUDIO_OUTPUT` permission and moves audio between the call and the app over a loopback socket. After a reboot the helper must be restarted; that needs Wi-Fi once.
3. Alternatively, **root** (experimental, untested), as an optional adapter.

If any step is missing, the AI does not answer and the phone keeps ringing. Nothing is simulated: no microphone pickup, no Accessibility tricks.

Engines. Online: Gemini Live, OpenAI Realtime, or a custom STT + LLM + TTS cascade (OpenAI-compatible URLs; separate keys), with streaming, voice-activity detection, interruption handling and reconnection. Offline: llama.cpp with Qwen, on-device speech recognition (Android 13+ only) and Android TTS. Modes: Online, Offline, Hybrid. Only Hybrid switches to offline mid-call. API keys are stored encrypted in the Keystore; none is in the code.

Safety. The AI's disclosure is spoken first by the local voice, never by a model. If it cannot be spoken, the call is ended. The caller can only make the AI speak, take a message or end the call; callers cannot trigger phone tools. The AI never calls or answers emergency numbers. Owner controls: Stop AI (immediate), Take over, tell-the-caller, hang up. Audio is never stored. Summaries are kept encrypted; transcripts are kept only if you switch on the consent toggle and the transcript toggle. Calls end at the maximum length. Outgoing AI calls always ask you first.

Limits and honest gaps.

| Item | Status |
|---|---|
| Works on any phone | **No.** Needs Android 10+, the default-phone-app role, Wireless debugging and a maker that allows it. Xiaomi, Oppo, Vivo, Realme, Samsung and others restrict background apps and may block parts. Run *Call compatibility* to see your phone's real state |
| Verified hardware | One Vivo V40 on Android 16, by OpenLine's author. None by me |
| Offline speech on Android 10-12 | Not available. Use Online mode there |
| Offline model speed | Slow on phones; a "one moment" phrase covers the gap. Offline Tamil recognition depends on the installed recogniser |
| Voicemail | An AI-placed call can reach voicemail; the AI would speak to it |
| Samsung "Text Call" automation (AICallAgent) | Not integrated (device specific, not verifiable here) |
| Token or billing usage | Not visible to the app; the dashboard shows calls and minutes only |
| Call recording laws | Your responsibility; transcripts stay off until you consent |

Licences: see `THIRD_PARTY_NOTICES.md` (OpenLine MIT adapted; PocketDaemon and AICallAgent reviewed, not reused; MYRA has no licence, so no code used).

## What Android limits

| Request | What actually happens |
|---|---|
| AI talking with a cellular caller | Not possible for a *normal* app. v1.1 does it only through the default-phone-app + paired helper route above. Without that: screening, silencing, announcement, callback reminder |
| Call transcription or caller message collection | Only on AI-handled calls via the helper route; never on ordinary calls |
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
- One-time codes are masked. No audio is ever recorded or stored.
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
