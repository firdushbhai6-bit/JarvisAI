# Shizuku connection — setup & scope

This build integrates the **official Shizuku SDK**
(`dev.rikka.shizuku:api` + `dev.rikka.shizuku:provider`, version **13.1.5** —
the latest release published to Maven Central at integration time, verified
against Maven metadata and the official [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)
README/changelog). Docs: <https://shizuku.rikka.app/> ·
<https://github.com/RikkaApps/Shizuku>.

## What this phase does (and does not do)

- **Does:** declares the official `ShizukuProvider` (authority
  `${applicationId}.shizuku`, protected by
  `android.permission.INTERACT_ACROSS_USERS_FULL`), adds the Shizuku
  package to `<queries>` visibility, and ships `ShizukuManager` — binder
  received/dead listeners, the official permission-request flow, live
  status, and a permission-gated execution entry point for explicitly
  defined actions only.
- **Does not:** add any Android system-control feature. No shell command
  is ever executed in this phase, there is no arbitrary-command API
  anywhere, and no AI/model output can become a Shizuku action. Future
  actions will each be added as a named, validated entry in the sealed
  `ShizukuAction` type (plus the app's confirmation gates where
  sensitive).
- **Degradation:** if Shizuku is not installed or not running, JARVIS
  behaves exactly as before. The Settings card says so honestly.

## Setup (only needed if you want the connection)

1. Install the **Shizuku** app yourself (official build:
   <https://shizuku.rikka.app/download/> — package
   `moe.shizuku.privileged.api`). JARVIS never installs it for you.
2. Start the Shizuku service **manually in the Shizuku app** (root, or
   wireless debugging on Android 11+, or the `start.sh` adb method on
   older versions). On non-rooted devices this must be repeated after
   every reboot — that is Shizuku's own model, not a JARVIS limitation
   we can remove.
3. In JARVIS AI → **Settings → SHIZUKU (OPTIONAL, ADVANCED)**:
   - **Refresh status** — shows the live state (not installed / service
     not running / permission not granted / connected, plus the
     privilege uid 0=root or 2000=ADB when connected).
   - **Grant permission** — only sends the request while the service is
     actually running; the system Shizuku dialog decides. Denial
     (including "don't ask again") is reported, never bypassed or
     retried silently.
4. Revoke any time: Shizuku's own app can revoke JARVIS's permission;
   JARVIS then drops back to "permission not granted" on its next status
   refresh / binder event.

## Permissions added by this integration

- **No new `uses-permission` entries.** The provider is protected by the
  signature-level `INTERACT_ACROSS_USERS_FULL` permission (as in the
  official sample), which other apps cannot hold.
- **Package visibility:** `<queries>` gains
  `moe.shizuku.privileged.api` so JARVIS can tell whether the Shizuku app
  is installed on Android 11+.
- No root is requested or assumed. Shizuku itself may run with ADB or
  root identity depending on how *you* started it — JARVIS only ever
  talks to Shizuku through the official binder API.

## Safety model

- Works only after **you** start Shizuku's service and grant permission.
- Permission denial, binder death, and service stop are all surfaced as
  honest states; nothing silently grants, retries, or pretends.
- `ShizukuManager.execute(...)` refuses every call unless status is
  READY *and* the binder still answers, and it only accepts the sealed
  `ShizukuAction` type — there is intentionally no string-command API.
- The manager is wired in `JarvisApplication` and handed to the
  existing action engine (via `AndroidActionEngine`) for the
  allowlisted actions above. All pre-existing actions are unchanged,
  and the microphone/voice system is completely separate from Shizuku.

## Privileged actions (allowlist since the phone-control upgrade)

`ShizukuManager.execute(...)` now also serves validated, sealed
`ShizukuAction` entries beyond the health probe: force-stop and
clear-data for a validated package name, and Wi-Fi / Bluetooth /
airplane-mode / mobile-data / location / dark-mode / battery-saver /
screen-timeout toggles. They execute through a typed Shizuku **user
service** (`IJarvisPrivilegedService` +
`JarvisPrivilegedService`, bound lazily only when an action runs) whose
methods contain **fixed command templates only** — there is still no
string-command API anywhere, arguments are re-validated inside the
privileged process, and callers verify the resulting Android state by
reading it back. When Shizuku is not READY, toggles fall back to their
official settings panels and force-stop/clear-data fail honestly.
See [`PHONE_CONTROL.md`](PHONE_CONTROL.md) for the full matrix.

## Limitations

- Direct radio toggles depend on OEM `cmd`/`svc` availability and are
  verified by read-back; unverifiable changes fall back to settings
  panels instead of pretending.
- Verification here is build/CI + unit tests of the pure logic
  (status derivation, action validation, gate policy). A real binder
  round-trip needs a physical device with Shizuku installed and
  started (steps above); that is not claimable from CI.
- Sui (RikkaApps' Magisk module) also works through the same provider
  path; its package isn't used for the installed-check — a live binder
  wins over package visibility in the status derivation.
