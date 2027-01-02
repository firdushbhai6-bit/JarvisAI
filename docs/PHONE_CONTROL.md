# Phone Control — capability matrix

JARVIS/MAYA control the phone by voice through one pipeline:

```
Voice (original mic system, unchanged)
  → Gemini brain (Hindi / English / Hinglish, no rigid syntax)
  → ConfirmationGate (execution-layer safety, shared by both personas)
  → JarvisActionEngine → AndroidActionEngine (phone-control router)
  → official Android API | Shizuku allowlisted action | Accessibility
  → result read-back where Android allows it → spoken report
```

Nothing is ever claimed done without a verifying read-back where the
platform permits one. When Android forbids direct control, the tool
opens the exact settings panel and says plainly that nothing changed
automatically.

## Routes

- **Official API** — used whenever Android exposes the operation
  (torch, volume, brightness with *Modify system settings*, DND with
  policy access, intents for camera/gallery/contacts/dialer/settings,
  `SmsManager` with SEND_SMS, MediaStore for file search).
- **Shizuku allowlist** — sealed `ShizukuAction` types mapped 1:1 to
  typed methods of a Shizuku user service that runs **fixed command
  templates only** (no arbitrary shell, no AI-generated commands).
  Used for: Wi-Fi, Bluetooth, airplane mode, mobile data, location,
  dark mode, battery saver, screen timeout, force-stop, clear-data.
  Each toggle is verified by reading the resulting state back.
  Without Shizuku ready, these honestly fall back to settings panels
  (or honest failure for force-stop/clear-data, which have no public API).
- **Accessibility** — tap/type/scroll/swipe/read-screen/navigation
  (existing service + new `swipe_screen` gesture).

## Confirmation behaviour (minimum interruption)

| Behaviour | Tools |
|---|---|
| Runs immediately on your spoken command | opening/switching apps, flashlight, brightness/volume, screen timeout, battery/storage/network/diagnostics reads, camera/gallery/contacts/dialer/messaging, file search/list/create/copy/rename/open, navigation, screen gestures, provenanced calls/messages |
| Sensitive, direct only when *you* named target + content in the same utterance, else one spoken question | `make_call`, `send_whatsapp_message`, `send_sms_message`, `force_stop_app`, `move_file`, submitted typing/clicks |
| **Always** one spoken approval naming the exact target first | `uninstall_app`, `clear_app_data`, `delete_file`, `gmail_send_reply` |
| Two spoken confirmations (financial) | UPI/payment actions (unchanged) |

## Permissions

`PermissionStatusManager` checks live state for: microphone, contacts,
phone, SMS, camera, fine location, Bluetooth-connect, notifications,
notification access, accessibility, overlay, modify-system-settings,
DND policy access, media read, all-files access, usage access,
battery-optimization exemption, and Shizuku. Voice: *"permission
status"* reports all of it; *"open permission settings for X"* opens
the exact Android screen. The same snapshot lives in
**Settings → PHONE CONTROL & PERMISSIONS**. Nothing is granted
silently.

## Files & scoped storage

- JARVIS always reads/writes its own storage (internal +
  app-specific external, e.g. `Documents/JARVIS`).
- Public folders become writable only with **All-files access**
  granted by you in Android settings; without it, operations there
  are refused honestly (search via MediaStore still lists names).
- Every mutating path is canonical-checked inside the writable zone;
  traversal outside is refused; deleting a storage root is refused.
- Move = verified copy + delete source. Delete is always-confirmed.

## Hard platform limits (even with Shizuku)

- Wi-Fi/Bluetooth/airplane/data toggles depend on OEM `cmd`/`svc`
  availability; unverified results fall back to settings panels.
- Force-stop/clear-data need Shizuku READY (no public API exists).
- Uninstall always ends at Android's own confirmation dialog.
- Per-app storage sizes need the Usage-access special grant.
- Reading the Wi-Fi network name needs Location permission (Android rule).
- Background-binder behaviour, OEM task killers and Android 16
  restrictions apply; a Shizuku-started-via-ADB service dies on reboot
  until Shizuku is started again (see `SHIZUKU_SETUP.md`).

## Verification status

CI proves compilation, manifest merge (incl. the AIDL user service),
and the full unit suite (gate policy, Shizuku argument validation,
permission reporting, file-zone containment). Binder round-trips and
on-device radio toggles require the physical phone test — see the PR
description for the device checklist.
