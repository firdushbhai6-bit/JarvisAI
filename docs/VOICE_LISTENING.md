# Voice listening architecture (one shared mic pipeline)

JARVIS and MAYA are two **personas** on one assistant. There is exactly
**one microphone pipeline** for both — switching persona never opens a
second microphone session, never restarts the recognizer, and never hands
the microphone to a different listener.

## How it works

```
mic → SpeechRecognizer session (JARVIS or MAYA — whoever is active)
        │  platform VAD: onBeginningOfSpeech / onEndOfSpeech
        │  partial results while you speak
        ▼
JarvisVoiceEngine (single instance, owned by JarvisApplication)
        │  wake-word gate (background standby only, see below)
        │  media-playback guard, emergency-stop phrase
        ▼
JarvisBrain → active persona replies → TTS in that persona's voice
        │
        └─► back to listening (same pipeline, next recognizer session)
```

### The one-session-at-a-time rule

Android's `SpeechRecognizer` is **one-shot**: every session ends by itself
after speech, after a result, or after a silence timeout
(`ERROR_SPEECH_TIMEOUT`). Continuous listening on Android therefore means
the engine rotates short sessions on its single recognizer instance —
that rotation is platform behaviour, not the app toggling the mic for
fun. What the app guarantees:

- There is never more than **one active capture session**
  (`CaptureSessionGuard` generation-checks every recognizer callback;
  late callbacks from an already-destroyed recognizer are ignored).
- A persona switch is a pure state change inside the same engine — the
  outgoing persona speaks its handoff line, the active persona flips,
  the same mic pipeline continues. No new session is opened for Maya vs
  Jarvis; there is no per-persona listener.
- Before the assistant speaks, the recognizer session is torn down; the
  short-lived barge-in level monitor (`BargeInDetector`, an `AudioRecord`
  amplitude watcher) runs **only while TTS is speaking** and is stopped
  before the recognizer restarts. Captures never overlap.
- Silence does **not** stop listening: a speech-timeout just rotates to
  the next session (~350 ms later). The user-facing state stays
  "Listening" across silences, replies and retries.
- Diagnostics: Settings → VOICE card shows sessions-started-this-run and
  the active session id; Logcat tag `JarvisVoice` logs every session
  start/stop.

### States (shown in the HUD LIVE ACTIVITY panel)

| State | Meaning |
|---|---|
| **Listening** | Mic pipeline armed, waiting for your voice (silence included) |
| **User speaking** | Platform VAD heard speech starting; partial transcript shown |
| **Thinking / Executing tool** | Brain is processing / running a tool |
| **Speaking** | Assistant is replying (talk over it to interrupt — barge-in) |
| **Standby** | Listening stopped by you (Stop AI) — mic pipeline off |

### Start / Stop — one control, latched

There is a single **Start AI / Stop AI** control (HUD), mirrored by the
floating popup's Speak/Mute and Stop buttons — all drive the same engine
state; there are no per-persona controls.

- **Start** arms the pipeline (and clears any previous stop).
- **Stop** (button, popup Mute/Stop, or saying "Jarvis stop") latches
  listening **off**: a late restart callback, a TTS-completion callback
  or a silence-timeout retry can no longer resurrect the mic. Only
  pressing Start again (or enabling Background Voice) re-arms it.
- Permission loss behaves like Stop: listening disarms, an error explains
  why, and granting the permission + pressing Start resumes. The app
  never claims to be listening while the pipeline is off.

### Background listening & the foreground service

Continuous listening while the app is backgrounded runs inside
`JarvisFloatingService`, a foreground service (`microphone|specialUse`
types in the manifest) with a persistent notification. On Android 14+
the `microphone` type is only claimed while the RECORD_AUDIO permission
is actually granted; without it the service runs as `specialUse` only and
the voice engine refuses to listen with a visible error instead of
crashing. If the OS kills the service, its destroy path disarms the loop
and the HUD stops claiming listening; restarting the service re-arms only
if you had enabled Background Voice in Settings.

### Wake word

Foreground conversation needs no wake word. In **background standby**
(app backgrounded, conversation window expired), ambient recognitions are
discarded unless they contain "Jarvis" / "Maya" (or Devanagari माया) —
this is a text gate on recognizer results, not a separate always-on
wake-word engine. "Say only the name" while JARVIS is active gets a
spoken "हाँ सर, मैं सुन रहा हूँ।" acknowledgement.

## Android limitations (honest list)

- **Recognition sessions rotate.** Because `SpeechRecognizer` is
  one-shot, the system microphone indicator may flicker briefly between
  sessions even though the app state remains "Listening". The indicator
  is shown by Android whenever a session is live — the app cannot (and
  must not) hide it.
- **No custom wake-word engine.** Real always-on wake-word detection
  would need a dedicated low-power DSP/audio path; the text-gate above is
  the supported approach for this app. Background standby still uses
  recognizer sessions, so battery use is higher with Background Voice on.
- **Foreground-service start rules (Android 12+).** A microphone FGS
  cannot be started from the background at will; user-started flows
  (Start AI, enabling Background Voice, the assistant gesture while the
  app/service is already running) are the supported paths.
- **OEM battery killers** (Xiaomi, Vivo, Oppo, etc.) may still kill the
  service despite the foreground notification. If listening stops
  unexpectedly, exclude JARVIS AI from battery optimisation (Settings
  has a shortcut) and lock it in Recents.
- **Recognizer availability varies by device/language.** On-device
  recognition is typically English-only, so Hindi/Hinglish uses the
  standard recognizer with an English preference fallback; some devices
  lack on-device packs entirely. Language errors are handled by falling
  back once, not by looping.
- **Permission revocation** mid-session ends listening immediately
  (system-enforced) and the app surfaces it instead of retrying blindly.
