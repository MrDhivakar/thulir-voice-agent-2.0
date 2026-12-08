# Third-party notices

## OpenLine (MIT)
Copyright (c) 2026 Manohar-k-Reddy and OpenLine contributors. https://github.com/Manohar-k-Reddy/openline

The call-audio helper design is adapted from OpenLine: wireless-ADB self pairing, a shell-uid helper started
with `app_process`, VOICE_DOWNLINK capture, playback into the TELEPHONY output, background audio processing
by the default phone app, and the `getDevicesStatic` lookup. Adapted files: `helper/HelperRuntime.kt`,
`HelperAudio.kt`, `HelperMain.kt`, `HelperClient.kt`, `AdbManager.kt`, `HelperLauncher.kt`, `PairingService.kt`,
and the in-call service pattern in `call/AgentInCallService.kt`. The Gemini Live session flow was checked against
OpenLine's server implementation. MIT licence text: https://github.com/Manohar-k-Reddy/openline/blob/main/LICENSE

## Reviewed, not reused
- **PocketDaemon** (MIT): needs a rooted device with a Magisk system-app module. Only the idea of a root route is
  used (`HelperLauncher.startWithRoot`, written independently).
- **AICallAgent** (Apache-2.0): Samsung Galaxy "Text Call" automation by Accessibility gestures on Korean/English
  Samsung screens. Not integrated; it is device specific and cannot be verified without that hardware.
- **MYRA**: the repository has no licence file, so none of its code is used.

## Libraries
libadb-android (Apache-2.0 / GPL-3.0 dual, used under Apache-2.0), Conscrypt (Apache-2.0), HiddenApiBypass (Apache-2.0),
Bouncy Castle (MIT), OkHttp (Apache-2.0), llama.cpp (MIT).
