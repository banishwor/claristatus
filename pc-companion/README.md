# ClariStatus Desktop Companion (WhatsApp 1080p Engine) 🎬💻

A modern desktop application built with Electron and [Baileys](https://github.com/WhiskeySockets/Baileys) (WhatsApp Web Multi-Device protocol).

It allows the **ClariStatus Android App** to upload compressed videos in **true 1080p Full HD (1152 × 1920 @ 3.2 Mbps)** over your local Wi-Fi network, completely bypassing Android's mobile compression limits. The video is delivered to your WhatsApp chat; forward it to **My Status** from there to post it at full quality.

---

## ✨ Features

* **🖥️ Modern Obsidian GUI**: Sleek, frameless dark-themed desktop interface.
* **📱 Visual QR Code Pairing**: Scan the dynamic QR code cleanly on screen—no messy terminal windows.
* **📡 Zero-Config Wi-Fi Auto-Discovery**: Built-in UDP beacon automatically announces the companion to your phone. **Zero IP typing required!**
* **🔔 Windows System Tray**: Minimizes quietly to the system tray and runs in the background.
* **📍 Correct IP display**: Link-local (`169.254.x.x`) addresses are excluded and private LAN/hotspot ranges are preferred (192.168 → 10 → 172.16/12); `GET /status` returns the ranked `localIps` list as well as the chosen `localIp`.
* **✅ Recipient verification**: The target number is checked with WhatsApp before sending, with a plain-language error if it does not appear to be on WhatsApp. The Android app also validates the number (country code + number) before it reaches the companion.
* **⚡ Native Notifications**: Pops up a Windows notification whenever a 1080p video is received from your phone.

---

## ⚡ Quick Start

### Option A: Portable Standalone Executable (No Node.js Required!)
1. Download **`ClariStatus-Companion-v1.0.exe`** from the [GitHub Releases](https://github.com/banishwor/claristatus/releases).
2. Double-click to launch (no installation wizard, runs portably).
3. Scan the on-screen QR code with WhatsApp (**Linked Devices $\rightarrow$ Link a Device**).
4. That's it! The app minimizes to your system tray and is ready to receive statuses.

---

### Option B: Run from Source (Developers)

Prerequisites: Node.js 18+ ([Download Node.js](https://nodejs.org/)).

> **Baileys version matters:** the companion requires `@whiskeysockets/baileys` **7.x** (pinned in `package.json`). Older 6.x releases fail every send with a raw `bad-request` error since WhatsApp's LID identity migration — if you see that error, run `npm install` to pick up the pinned version.

```bash
cd pc-companion

# Install dependencies
npm install

# Launch Desktop GUI App
npm start

# (Optional) Build standalone Windows .exe
npm run dist
```

---

## 📱 How Phone Pairing Works

Thanks to **UDP Auto-Discovery**:
1. Keep the Desktop Companion running on your PC (both phone and PC on the same Wi-Fi).
2. On your phone, compress any video under 30 seconds and tap **1080p**.
3. ClariStatus Android immediately finds your PC:
   > **🟢 Connected to: Your-PC-Name (192.168.1.5)**
4. Tap **Send via PC Companion**. The app waits for confirmed delivery; the 1080p video then appears in your WhatsApp chat — forward it to **My Status** to post it.

---

## ☁️ Hosted Mode (companion on a server, no PC needed)

The same companion can run headless on a server you control, so the phone can
reach it from anywhere (own-PC mode above keeps working unchanged):

```bash
HOSTED=1 PAIRING_TOKEN=<long-random-token> BIND=127.0.0.1 PORT=3000 npm run server
```

* **Pairing token required.** In hosted mode the server refuses to start
  without `PAIRING_TOKEN`. Every endpoint except `GET /health` then requires
  the token, sent as `x-pairing-token: <token>` or `Authorization: Bearer
  <token>` — `/status` reveals the linked number and `/qr` serves the
  WhatsApp pairing QR, so neither may be open. Setting `PAIRING_TOKEN` on
  own-PC mode turns the same auth on there.
* **Loopback bind.** Hosted mode should bind `127.0.0.1` and be reached only
  through a private tunnel/reverse proxy (e.g. Tailscale on a host that
  accepts inbound tailnet connections, or an HTTPS tunnel) — never expose
  the port directly to the internet.
* **No LAN discovery** in hosted mode; the phone uses the fixed hosted
  address + token.
* WhatsApp pairing is the same one-time QR scan (`GET /qr` with the token).

---

## 📡 HTTP API (for the Android app)

* `GET /health` — minimal liveness, the only unauthenticated endpoint.

* `GET /status` — companion + WhatsApp connection state.
* `GET /qr` — current pairing QR (if any).
* `POST /set-phone` — `{ "phone": "<digits with country code>" }`.
* `POST /send-hd` — raw MP4 body, `x-target-phone` header. Answers **202 Accepted** with `{ accepted, jobId, status: "uploading" }` as soon as the video is fully received — the WhatsApp upload continues in the background, so the phone's 60 s timeout can never fire on a healthy upload.
* `GET /send-status/:jobId` — poll for the outcome: `status` is `uploading` | `delivered` | `failed` (`delivered` carries the user-facing `message`; `failed` carries `error`). The phone **must** poll this after a 202: the 202 only means "received by the PC", not "delivered to WhatsApp".

**Job store semantics:** jobs live only in the companion's memory (max 50 kept, older than 1 h dropped) — a companion restart wipes all jobs, so a `jobId` from before a restart is unknown afterwards. An unknown or expired `jobId` returns **404 `{ "error": "Unknown send job" }`** — the phone must treat 404 as `failed` (stop polling immediately, show the send as failed), never poll to the end of its window. A stream error after the 202, or a WhatsApp send that never settles, marks the job `failed` (settle timeout 10 min — longer than the phone's ~5 min poll window, so a genuinely slow upload can still land as `delivered`).

---

## 🔒 Privacy & Security

* **100% Local**: Runs strictly on your Local Area Network (LAN). No cloud servers, proxies, or analytics.
* **Direct Socket**: Videos travel directly from your phone to your PC over Wi-Fi, and from your PC to WhatsApp servers via official encrypted WebSockets.
* **Credentials Protected**: Session keys never leave your computer and are excluded from git. The desktop companion stores them in `%APPDATA%/ClariStatusCompanion/auth_info` on Windows (or `pc-companion/.claristatus_data/auth_info` elsewhere); the standalone `send-hd.js` CLI instead uses an `auth_info/` folder in the current working directory.
