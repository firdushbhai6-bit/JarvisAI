# Optional local Ollama backend — setup guide

JARVIS AI has **two brain backends**:

| Backend | Where it runs | Tools / phone actions | Needs |
|---|---|---|---|
| **Gemini (default)** | Google cloud | ✅ Full: apps, calls, reminders, Gmail, finance gate, research | Your Gemini API key (Settings) |
| **Ollama (optional)** | Your own computer/server on your home Wi-Fi | ❌ Conversation only (typed + voice replies) | A PC running Ollama with a pulled model |

Switching is done in the app: **Settings → AI BACKEND — GEMINI OR LOCAL OLLAMA**.
Nothing about Gemini changes when you add Ollama: the API key, model, tools,
confirmation gates, floating assistant, voices and encrypted memory all stay
exactly as they were. In Ollama mode the active persona (JARVIS or MAYA) still
uses its own prompt, its own conversation history and its own voice — only the
"thinking" happens on your local model instead of Gemini. Because Ollama mode
executes **no tools**, phone actions, Gmail sending, payments and web research
simply are not available there (the app says so honestly instead of pretending).

No model name or server address is hard-coded in the app. You configure both.

---

## 1. Install Ollama on your computer

1. Download Ollama from <https://ollama.com> (Windows / macOS / Linux) and install it.
2. Pull a model you like (examples — pick any model Ollama offers):

   ```bash
   ollama pull llama3.2
   # or: ollama pull qwen2.5:7b   /   ollama pull gemma3
   ```

   Smaller models (e.g. `llama3.2`, `qwen2.5:3b`) answer faster on a typical
   home PC. Big models can take a minute per reply on CPU — the app waits
   patiently (3-minute read timeout) instead of failing fast.

3. Check it works locally: open <http://localhost:11434> in a browser — it
   should say `Ollama is running`.

## 2. Let the phone reach Ollama (same-Wi-Fi access)

By default Ollama only listens on the computer itself. To let the phone
connect over your home Wi-Fi, bind it to the network interface and restart it:

- **Windows:** Settings → search "Edit environment variables" → add a *user*
  variable `OLLAMA_HOST` = `0.0.0.0:11434`, then quit Ollama from the system
  tray and start it again.
- **macOS:** run in Terminal, then restart Ollama:

  ```bash
  launchctl setenv OLLAMA_HOST "0.0.0.0:11434"
  ```

- **Linux (systemd):**

  ```bash
  sudo systemctl edit ollama.service
  # add under [Service]:
  #   Environment="OLLAMA_HOST=0.0.0.0:11434"
  sudo systemctl restart ollama
  ```

4. If Windows Firewall (or another firewall) asks, allow Ollama on **private**
   networks.
5. Find your computer's Wi-Fi address:
   - Windows: `ipconfig` → IPv4 Address (e.g. `192.168.1.10`)
   - macOS/Linux: `ip addr` / `ifconfig` (e.g. `192.168.1.10`)

   Your phone must be on the **same Wi-Fi network** (not guest Wi-Fi, not
   mobile data).

## 3. Configure the app

1. Open JARVIS AI → **Settings** tab → card **AI BACKEND — GEMINI OR LOCAL OLLAMA**.
2. Tap **Ollama (local)**.
3. **Server URL:** enter `http://192.168.1.10:11434` (use your computer's
   address from step 5). The app also accepts a bare `192.168.1.10:11434`
   and even a pasted `…/api/chat` address (it reduces it to the server base).
4. Tap **Fetch models** — the app calls `GET /api/tags` on your server and
   lists every pulled model. Tap the model you want (or type its exact name
   manually, e.g. `llama3.2:latest`).
5. Tap **Save Ollama settings**, then **Test connection**.
   - ✅ "Connected — N model(s)…" means the server is reachable right now.
   - The HUD **SYSTEM STATUS → SERVER** row shows the backend and the last
     known Ollama state (connected / unreachable / not tested…). It is only
     updated when you test/fetch/chat — the app never polls your server in
     the background.
6. Go back to the HUD and chat (type or speak). Replies come from your local
   model in the active persona's voice.

### Emulator note

If you ever run the app in an Android emulator instead of a phone, use
`http://10.0.2.2:11434` as the server URL — that address reaches the computer
running the emulator.

## 4. Troubleshooting

| What you see | Likely cause | Fix |
|---|---|---|
| `Can't reach Ollama at …` | Ollama not bound to the network, PC off/asleep, different Wi-Fi, firewall | Redo step 2; check `OLLAMA_HOST=0.0.0.0:11434`; allow Ollama through the private-network firewall; same Wi-Fi for phone + PC |
| `Timed out waiting for Ollama…` | Model still loading/thinking on CPU | Wait and retry; use a smaller model; plug the PC in (power saving slows it) |
| `…doesn't have the model '…' pulled yet` | Model name typo, or not pulled on that server | `ollama pull <name>` on the PC, or tap **Fetch models** and pick one |
| `Connected … but no models are pulled yet` | Server up, model list empty | `ollama pull llama3.2` (or any model) on the PC, then Fetch again |
| `returned HTTP 500 …` | Ollama crashed/overloaded | Restart Ollama on the PC; try a smaller model |
| Replies ignore phone-action requests | By design — Ollama mode is conversation-only | Switch backend to **Gemini (default)** for actions, Gmail, payments-gate and research |

## 5. Security notes (read this)

- The local server address uses **plain HTTP** (that's how Ollama serves by
  default), so the app permits cleartext traffic for user-configured local
  servers. **Use Ollama only on your trusted home Wi-Fi — never on public
  café/airport Wi-Fi.** HTTPS traffic (Gemini, Gmail, research) is unaffected
  and still uses TLS.
- Your server URL and model name are stored in the app's encrypted settings
  store alongside the other configuration (fail-closed: if Keystore
  encryption is unavailable on the device, nothing is written to disk and
  the Settings screen warns you, same as for the Gemini key).
- The app only talks to the exact address **you** configure. There is no
  analytics, no auto-discovery, and no background polling of your server.
- Ollama receives the active persona's prompt + that persona's recent
  conversation history (same content Gemini would receive, minus tool
  results — none exist in this mode). The other persona's history/memory is
  never sent.

## 6. What the app calls

- `GET /api/tags` — list pulled models (Fetch / Test connection).
- `POST /api/chat` with `{"model": …, "messages": [...], "stream": false}` —
  one complete reply per turn.

Both go through a single isolated module (`com.jarvis.ai.ollama.OllamaClient`),
separate from the Gemini client. Unit tests exercise it against a local mock
HTTP server (`OllamaClientTest`); real-PC verification still requires your
phone + your Ollama server following this guide.
