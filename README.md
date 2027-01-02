# JARVIS AI — Android Personal AI Operator

Complete Kotlin + Jetpack Compose Android project powered by Google Gemini API with structured tool calling, real-time voice interruption (barge-in), continuous & on-demand screen awareness, universal Accessibility app control, universal voice typing, direct calling, Termux `RUN_COMMAND` automation, multi-step web research, and encrypted local storage.

---

## 0. JARVIS + MAYA Dual Persona (Stage 1)

One app, one Gemini key/model, one shared tool engine (`JarvisActionEngine`) — two independent identities:

- **JARVIS** — completely unchanged: same system prompt, saved voice, speech rate/pitch, and the original `applyTtsSettings()` TTS path.
- **MAYA** — a separate warm, caring, intelligent female persona speaking natural Hindi/English/Hinglish (Devanagari or Roman as you write/speak). She has her **own system prompt** (Settings → MAYA Voice & Identity → custom prompt; blank = default persona), **own chat history**, **own memories**, identity name, speech rate/pitch, and her **own installed female TTS voice** (English + Hindi, auditioned and picked by you in Settings — Android exposes no reliable gender label, so nothing is guessed and pitch is never used to fake a female voice).

**Switching** (works by voice, text, or the HUD chips):
- "माया", "माया, मेरी बात सुनो", "Maya, listen to me"
- "जार्विस को भेजो", "Switch to Maya", "माया से जार्विस पर आओ", "Back to Jarvis"
- Anchored patterns only — merely mentioning a name mid-sentence never switches. Tap-switching is silent; voice-switching plays a short greeting.

**Memories are persona-private.** JARVIS cannot read MAYA's private memories and vice versa. Only memories explicitly marked **Shared (COMMON)** are visible to both (Memory tab → "Shared (COMMON)", or ask the assistant to save to common memory explicitly).

**Database (Room v2):** existing v1 data migrates non-destructively (`MIGRATION_1_2`) — all old chats/memories become JARVIS's. MAYA starts empty. The old destructive-upgrade fallback was removed; a downgrade without a migration path now fails loudly instead of erasing data — **back up the `jarvis_ai_db` database file before downgrading app versions.**

> **MAYA voice note:** If no suitable installed female voice exists on your phone yet, install an English/Hindi voice pack (Android Settings → Accessibility → Text-to-speech output), then pick + audition it in Settings → MAYA Voice. Until then MAYA replies in text with a visible warning — she never silently borrows JARVIS's voice. A natural neural voice provider (Google Cloud TTS / Gemini TTS / Sarvam / Azure) is planned as an optional Phase 2 after on-device audition; it is **not** activated in Stage 1 and no paid service or extra API key is used.

---

## 1. Android-Only APK Build Workflow (No PC Required)

Since you only have an Android smartphone, the easiest and most reliable way to compile both `JarvisAI-debug.apk` and `JarvisAI-release.apk` is **GitHub Actions** (already configured in `.github/workflows/build-apk.yml`):

1. Create a free GitHub repository from your phone's browser (`github.com`).
2. Upload/push the `JarvisAI` project files to `main`.
3. Open the **Actions** tab on GitHub in your phone browser -> select **Build JARVIS AI APK (Android-Only Cloud Build)** -> tap **Run workflow** (or it runs automatically on push).
4. After ~3 minutes, download the **JarvisAI-APKs** artifact ZIP directly to your phone, extract it, and install `app-release.apk` (already signed with `app/keystore/jarvis-release.jks`).

*(Alternative local Android build: Termux + `openjdk-17` + Android SDK command-line tools, though GitHub Actions is faster and needs zero local storage.)*

---

## 2. Permission Setup After Installing APK

Open **JARVIS AI -> Settings** and grant:
1. **Microphone (`RECORD_AUDIO`)**: Required for Hindi/English/Hinglish voice recognition and real-time voice interruption (barge-in).
2. **Contacts (`READ_CONTACTS`) & Phone (`CALL_PHONE`)**: Required for resolving spoken names (e.g., "Call Rahul", "Call Papa") and initiating direct one-step calls without repeated confirmation dialogs.
3. **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`)**: Required for the always-available floating JARVIS bubble over your home screen and other apps.
4. **Accessibility Service (`JARVIS AI Screen & App Operator`)**: Enable in **Android Settings -> Accessibility -> JARVIS AI** to allow screen reading, tapping buttons, scrolling, and universal voice typing.
5. **Notifications (`POST_NOTIFICATIONS`)**: Required on Android 13+ for foreground service status notifications.
6. **Screen Capture (`MediaProjection`)**: Requested only when you enable **On-Demand** or **Continuous** Screen Awareness ("Jarvis, start watching my screen").
7. **Termux (`com.termux.permission.RUN_COMMAND`)**: In Termux, run:
   ```bash
   mkdir -p ~/.termux && echo "allow-external-apps=true" >> ~/.termux/termux.properties
   termux-reload-settings
   ```

---

## 3. Gemini API Key & Security Notes

- Your API key is stored locally in Android `EncryptedSharedPreferences` (AES-256-GCM) and **never** hardcoded or committed to source.
- **Security Trade-off**: Storing a Gemini API key on a client Android device is convenient for personal use, but for any public/commercial distribution, route requests through a backend proxy so the key cannot be extracted from device memory.

---

## 4. Honest Android OS Limitations

- **System Radio Toggles**: Android 10+ restricts third-party apps from silently toggling Wi-Fi, Bluetooth, Mobile Data, or Airplane Mode. JARVIS opens the official Android Settings Panel so you can toggle them in one tap.
- **Always-On Background Mic**: Android 14+ restricts background microphone access when an app has no active Foreground Service notification. JARVIS uses a compliant Foreground Service (`microphone|specialUse`) while the floating assistant is active.
- **Protected Screens**: Password fields (`isPassword`) and `FLAG_SECURE` banking/DRM apps are intentionally skipped by Accessibility and Screen Capture for your privacy and security.

## 5. Optional local Ollama backend

**Settings → AI BACKEND** can switch the brain from Gemini (default, full
tools) to a **local Ollama server** on your own computer (conversation only —
no phone actions / Gmail / payments in that mode). Server URL and model are
user-configured (nothing hard-coded): enter the PC address, tap **Fetch
models**, pick one, Save, then **Test connection**. Full setup and
troubleshooting: [`docs/OLLAMA_SETUP.md`](docs/OLLAMA_SETUP.md).

## 6. Voice phone control + optional Shizuku (official SDK)

JARVIS/MAYA control the phone hands-free: apps, radios and display
toggles, battery/storage/network/diagnostics reads, camera/gallery/
contacts/dialer/messaging, SMS, and file operations — in Hindi,
English or Hinglish, through the existing Gemini brain and the shared
confirmation gate. Routine safe actions run immediately; destructive
ones (delete, uninstall, clear-data, sending) pause for spoken
approval. Full matrix: [`docs/PHONE_CONTROL.md`](docs/PHONE_CONTROL.md).

The official Shizuku SDK (`dev.rikka.shizuku:api/provider` **13.1.5**, the
latest published to Maven Central) is integrated via `ShizukuProvider` +
`com.jarvis.ai.shizuku.ShizukuManager` (**Settings → SHIZUKU** card):
live connection status, the official permission flow, and a typed
privileged user service executing only allowlisted, validated
`ShizukuAction` operations with fixed command templates — there is
intentionally **no arbitrary-command path**. JARVIS is fully functional
without Shizuku (radio toggles then open their settings panels honestly).
Setup + safety: [`docs/SHIZUKU_SETUP.md`](docs/SHIZUKU_SETUP.md).
