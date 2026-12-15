# DFScanSkin (`fbot-bridge`)

Autonomous Android automation app for **Garena Delta Force** (`com.garena.game.df`):
- **Black Site Multi-Account Crafting:** wakes on exact per-account / per-facility timers, groups nearby furnaces (`groupWindow`, default 15 min), collects finished crafts, performs Quick Refill when materials are missing, produces the **top pinned blueprint**, reads real timers via on-device OCR, reuses sessions by UID matching, and stops the game between cycles.
- **Optional Armor Auto-Sell:** sorts Main Stash before collecting armor, matches the newly collected icon, verifies the preview, and lists 1 unit on Auction (`auto_sell=on|off`).
- **Optional Skin Market Scanner & Telegram Alerts:** scans configured Tier V & Tier IV skins on a single designated account (`skin_account`), checks thresholds in `skin_limits.json`, sends Telegram alerts + a 21:00 daily report (both share the `skin_on` / `skin_off` switch).
- **Optional Cloud Web Control Panel (`web-api/` + `web-ui/`):** Rust API compiled to WebAssembly on **Cloudflare Workers Free Tier + D1** with a Dark Tactical React dashboard supporting multi-user RBAC (**Member** toggles only their own account & self-edits Web credentials; **Admin** views/toggles all accounts across devices, controls global switches, manages users & device tokens, and views audit logs).

> **Note on repository layout:**
> - `fbot-bridge/` — **Production standalone Android app** (`com.dfscan.fbotbridge`). Runs on the phone without a PC once configured, and optionally syncs two-way over HTTPS with `web-api/`.
> - `web-api/` — **Rust Cloudflare Workers API (`worker-rs` + D1)** + `migrations/0001_init.sql`. Serves `/api/*` and the compiled `web-ui/dist/` SPA on the same origin (zero CORS, `HttpOnly` cookies).
> - `web-ui/` — **React + TypeScript + Vite + Tailwind CSS** role-based control panel matching the Dark Tactical design.
> - `forge-bot/` — PC CLI (`bridge_cli.py`) and account config template (`accounts.example.json`) used for setup, sync, and debugging over ADB.
> - `scripts/` — PowerShell helpers (`Sync-Accounts.ps1`, `Sync-Telegram.ps1`, `Sync-Cloud.ps1`, `Sync-SkinLimits.ps1`, `use-toolchain.ps1`).
> - `telegram.example.json` — Template for per-device Telegram bot/group reporting config (copy to gitignored `telegram.json`).
> - `cloud.example.json` — Template for per-device Cloud Sync config (copy to gitignored `cloud.json`).
> - `skin_limits.json` — Skin alert & daily-report price thresholds (bundled into APK assets and hot-syncable via ADB).

---

## AI Agent Onboarding Protocol (Read This First)

If you are an **AI coding agent** asked to set up and start this app for a user on a new machine/phone:

### Security Rules
- **NEVER** commit, echo, or log passwords, Garena IDs, Telegram tokens, Cloud Device Tokens, or `shared_prefs/fbot_accounts.xml` raw secrets.
- **Zero-trust split:** Garena game credentials and Telegram bot tokens stay **strictly on the Android phone** and are NEVER sent to Cloudflare D1 / `web-api/`. Web login passwords are completely separate and stored only as 1-way WebCrypto `PBKDF2-SHA256` (100,000 iterations) hashes.
- Real private files are gitignored: `.env`, `forge-bot/accounts.json`, `telegram.json` (`telegram.*.json`), `cloud.json` (`cloud.*.json`), `fbot-bridge/local.properties`. Always start from their `*.example*` templates.

### Required Inputs to Collect Before Running
Check if `.env`, `forge-bot/accounts.json`, and `telegram.json` already exist. If missing, ask the user for:

| Input | Where it goes | Example / Notes |
| --- | --- | --- |
| Android device serial | `.env` → `ADB_SERIAL` | Run `adb devices` (e.g. `abc12345`) |
| Local bridge forward port | `.env` → `FBOT_PORT` | `64749` (forwarded to device port `61083`) |
| JDK 17 & Android SDK paths | `.env` & `fbot-bridge/local.properties` | `sdk.dir=C:/Users/<user>/AppData/Local/Android/Sdk` |
| Garena accounts list | `forge-bot/accounts.json` | `label` (unique, no `\|`), `name`, `garena_id`, `password`, `enabled` |
| Feature switches | `.env` / bridge CLI | `AUTOMATION_ENABLED`, `AUTO_SELL_ARMOR` (`on`/`off`), `SKIN_SCAN_ENABLED` (`on`/`off`), `SKIN_ACCOUNT` (e.g. `acc2`) |
| Telegram bot & target group *(optional)* | `telegram.json` → `Sync-Telegram.ps1` | `bot_token`, `chat_id` (unique per group, e.g. `-100...`), optional `message_thread_id` (for Forum Topics) |

### Execution Order for Agent
1. Inspect the connected device via ADB to detect OEM, Android API level, and screen size:
   ```powershell
   adb -s <SERIAL> shell getprop ro.product.manufacturer
   adb -s <SERIAL> shell getprop ro.product.model
   adb -s <SERIAL> shell getprop ro.build.version.sdk
   adb -s <SERIAL> shell wm size
   ```
   *(The app auto-scales via `DisplayScaler` for 720p/1080p/1440p screens and 19:9–21:9 aspect ratios; `2400x1080` is the native zero-copy baseline.)*
2. Ensure `fbot-bridge/local.properties` points to Android SDK, then build `:app:assembleDebug` under `fbot-bridge/`.
3. Install APK (`adb -s <SERIAL> install -r -t fbot-bridge/app/build/outputs/apk/debug/app-debug.apk`).
4. Apply the **Universal ADB permissions** + the **OEM-specific checklist** in Section 4 based on `ro.product.manufacturer` (**Xiaomi / MIUI / HyperOS**, **Samsung / One UI**, **OPPO / Realme / OnePlus**, or **Pixel / Stock Android**). Guide the user through the exact phone menu steps for their brand.
5. Verify `dumpsys accessibility` shows `Bound services: {Fbot Bridge}` and `Crashed services: {}`, forward TCP port (`adb -s <SERIAL> forward tcp:<FBOT_PORT> tcp:61083`), and assert `bridge_cli.py ping` returns `"service": true` (and check `"display"` scaling output).
6. Sync `forge-bot/accounts.json`, `telegram.json` (via `scripts/Sync-Telegram.ps1 -Serial <SERIAL> -SendTest`, if configured), `skin_limits.json`, and feature switches (`skin_account`, `skin_on`/`skin_off`, `auto_sell`, `schedule`).
7. Verify `bridge_cli.py plan` and `bridge_cli.py fstatus`, then run an initial pass (`bridge_cli.py run_all force=false`) only after confirming the user pinned their blueprints in Black Site.

---

## 1. Prerequisites & Device Requirements

### PC (for build & initial setup only)
- **JDK 17** (`JAVA_HOME`)
- **Android SDK** with Compile SDK **36** and `platform-tools` (`adb`)
- **Python 3.10+** (standard library only — used for `forge-bot/bridge_cli.py`)
- Windows PowerShell (for `scripts/*.ps1`; on macOS/Linux you can call `gradlew`, `adb`, and `bridge_cli.py` directly)

### Android Phone
- **Screen resolution:** **Auto-scaled** via `DisplayScaler` (uniform height-1080 virtual space + physical gesture mapping). Supports 720p / 1080p / 1440p displays across standard phone aspect ratios (**19:9 – 21:9**, e.g. `1600×720`, `2340×1080`, `2400×1080`, `2412×1080`, `2460×1080`, `3120×1440`, `3200×1440`). Native `2400×1080` is zero-copy. Hide navigation bars in fullscreen; verify with a live run if a phone has an unusually wide camera cutout.
- **Android version:** **Android 11–13 (API 30–33)** recommended (`takeScreenshot` requires API 30+; `killBackgroundProcesses` for clean game exit is restricted on Android 14+).
- **Game installed:** Garena Delta Force (`com.garena.game.df`).
- **Phone settings:**
  - USB Debugging enabled during setup.
  - Disable PIN/pattern screen lock (use None or Swipe) while automation runs so wake alarms can unlock the display.
  - Keep plugged in / battery optimization set to **Unrestricted** for `Fbot Bridge`.

---

## 2. Create Local Private Config Files

Copy the checked-in template files (their targets are already in `.gitignore`):

```powershell
Copy-Item .env.example .env
Copy-Item forge-bot\accounts.example.json forge-bot\accounts.json
Copy-Item telegram.example.json telegram.json
Copy-Item fbot-bridge\local.properties.example fbot-bridge\local.properties
```

Then edit each private file:

1. **`forge-bot/accounts.json`** — add 1 or more Garena accounts:
   - `label`: short unique key without `|` (e.g. `acc1`, `acc2`). Used internally for timers and `skin_account`.
   - `name`: display name shown in the app UI and schedule plan.
   - `garena_id` & `password`: Garena login credentials (hidden on the app's main screen; editable only inside the per-account sheet).
   - `enabled`: `true` to include in automation, `false` to pause without deleting.
2. **`telegram.json`** *(separate per user / per group)* — Telegram settings are **not** hardcoded in the APK; each phone stores its own target bot & group in app-private storage:
   - `bot_token`: token from `@BotFather` (without the `bot` prefix).
   - `chat_id`: target user or group ID (Telegram groups start with `-`, supergroups with `-100...`).
   - `message_thread_id`: `null` for regular groups, or the integer Topic ID if the group uses Telegram Forum Topics.
   - `group_name`: optional local note to tell groups apart (not sent to Telegram).
   - **Reporting to multiple groups (e.g., you + colleague):** each person keeps their own local gitignored `telegram.json` with their own `chat_id` (you may share one bot added to both groups, or create 2 separate bots). If managing 2 phones from one PC, create `telegram.me.json` and `telegram.colleague.json` (also gitignored via `telegram.*.json`) and pass `-ConfigPath` to `Sync-Telegram.ps1`.
   - **How to find a Group `chat_id`:**
     1. Create a bot via `@BotFather` (or reuse an existing bot), then add the bot to your target Telegram group (make sure it has permission to send messages & photos).
     2. Send any message in the group (e.g. `/start` or `hello`), then open `https://api.telegram.org/bot<BOT_TOKEN>/getUpdates` in a browser (or forward a group message to `@RawDataBot`).
     3. Copy `message.chat.id` (e.g. `-1001234567890`) into `telegram.json` → `chat_id`. If posting to a Forum Topic, also copy `message.message_thread_id`.
3. **`fbot-bridge/local.properties`** — set `sdk.dir` to your Android SDK path (use forward slashes on Windows).
4. **`.env`** — fill in `ADB_SERIAL` (from `adb devices`), `FBOT_PORT`, and feature flags.

---

## 3. Build the Android App (`fbot-bridge`)

If you use a local `.devtools/` toolchain directory:
```powershell
. .\scripts\use-toolchain.ps1
.\gradlew.bat -p fbot-bridge :app:assembleDebug --console=plain
```

If you use system-installed JDK 17 + Android SDK (`JAVA_HOME` and `ANDROID_HOME` set, plus `fbot-bridge/local.properties`):
```powershell
.\gradlew.bat -p fbot-bridge :app:assembleDebug --console=plain
```

Output APK: `fbot-bridge/app/build/outputs/apk/debug/app-debug.apk`.

---

## 4. Install APK & Grant Required Permissions (By Phone Brand)

Replace `<SERIAL>` with your phone's ADB serial (from `adb devices`):

```powershell
adb -s <SERIAL> install -r -t fbot-bridge\app\build\outputs\apk\debug\app-debug.apk
```

### 4.1 Universal Permissions (ALL Android Phones)

Run these ADB commands first (safe on every Android 11+ device — Xiaomi, Samsung, Pixel, OPPO, etc.):

```powershell
# Overlay ("Display over other apps") — required to launch the game from background
adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge SYSTEM_ALERT_WINDOW allow

# Exact wake alarms (Android 12+ / API 31+)
adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge SCHEDULE_EXACT_ALARM allow

# Exempt from Android Doze / battery optimization
adb -s <SERIAL> shell dumpsys deviceidle whitelist +com.dfscan.fbotbridge

# Notification permission (Android 13+ / API 33+, ignore error on Android 11-12)
adb -s <SERIAL> shell pm grant com.dfscan.fbotbridge android.permission.POST_NOTIFICATIONS

# Android 13+ sideloaded APK Restricted Settings (unlocks Accessibility toggle if supported)
adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge ACCESS_RESTRICTED_SETTINGS allow
```

Universal manual requirements on **every** phone:
- **Screen lock:** set to **None** or **Swipe** (no PIN / pattern / fingerprint) while bot runs.
- **Android 13+ Restricted Settings (if Accessibility toggle is greyed out):** open **Settings → Apps → Fbot Bridge → `⋮` (top-right) → Allow restricted settings**, then enable Accessibility.
- **Android 14+ (API 34+) limitation:** crafting, login, armor sell, and skin scan all work, but Android 14+ blocks `killBackgroundProcesses()`, so after finishing a cycle the bot returns to HOME and leaves the game running in background.

---

### 4.2 OEM-Specific Permissions (Choose by `ro.product.manufacturer`)

An AI agent should read `adb -s <SERIAL> shell getprop ro.product.manufacturer` and guide the user through the matching section below:

#### A. Xiaomi / Redmi / POCO (`Xiaomi`, `Redmi`, `POCO` — MIUI / HyperOS)
> **CRITICAL:** MIUI resets op `10021` ("Start in background") on **every APK reinstall** (`adb install -r`). Re-run `10021` after every update!

1. **ADB (Xiaomi-specific background launch & Autostart permissions):**
   ```powershell
   adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge 10021 allow
   adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge 10008 allow
   ```
2. **Accessibility (manual on phone):**
   - Open **Fbot Bridge** → **Cài đặt** → **Quyền & Chống tắt ngầm → Accessibility Service** (or **Settings → Additional settings → Accessibility → Downloaded apps → Fbot Bridge**).
   - Enable **`Use Fbot Bridge`** *(wait out MIUI's 10s warning countdown if shown; leave `Fbot Bridge shortcut` OFF and ignore Accessibility button/menu options)*.
3. **Background & anti-kill (CRITICAL on MIUI):**
   - **App info (`Fbot Bridge`) → Autostart = ON**.
   - **App info → Other permissions → Display pop-up windows while running in the background = Allow** *(same as op `10021`)*.
   - **App info → Battery saver → No restrictions**.
   - Open **Recents (Recent apps)** → long-press **Fbot Bridge** → tap the **Lock icon 🔒**. Without this lock, MIUI `SwipeUpClean` / `OneKeyClean` kills the process and leaves `BridgeService` in `Crashed services`.

#### B. Samsung Galaxy (`samsung` — One UI 4 / 5 / 6 / 7)
> Do **not** run MIUI op `10021` on Samsung; Samsung uses standard `SYSTEM_ALERT_WINDOW` + One UI battery/Game Booster controls instead.

1. **Restricted Settings (One UI 5+ / Android 13+, if Accessibility is blocked):**
   - **Settings → Apps → Fbot Bridge → `⋮` (top-right menu) → Allow restricted settings** (verify PIN/biometric).
2. **Accessibility (manual on phone):**
   - **Settings → Accessibility → Installed apps → Fbot Bridge → toggle ON** *(leave `Fbot Bridge shortcut` OFF)*.
3. **Appear on top & Exact Alarms:**
   - **Settings → Apps → Fbot Bridge → Appear on top = ON**, **Alarms & reminders = Allow**.
4. **Battery & Sleeping Apps (CRITICAL on One UI):**
   - **Settings → Apps → Fbot Bridge → Battery → Unrestricted**.
   - **Settings → Battery → Background usage limits → Never auto sleeping apps → `+` → add `Fbot Bridge`** *(prevents Samsung Device Care from putting the bot into Deep Sleep and killing alarms/Accessibility)*.
   - **Recents anti-kill:** Open **Recents** → tap the **Fbot Bridge icon** at the top of its card → **Keep open**.
5. **Samsung Game Booster & Display (CRITICAL during runs):**
   - Open **Game Booster settings** (inside Gaming Hub or in-game swipe bar) → set **Auto touch protection = Never** *(otherwise Samsung locks/dims touch input after a few minutes of gameplay and blocks the bot!)*.
   - Turn off **Edge panels** if its handle overlaps right-side controls.
   - If the punch-hole shifts the game horizontally, check **Settings → Display → Camera cutout → Delta Force** (`Auto` vs `Show camera cutout`) and verify with one supervised run.

#### C. OPPO / Realme / OnePlus (`OPPO`, `realme`, `OnePlus` — ColorOS / Realme UI / OxygenOS)
1. **Restricted Settings (Android 13+):** **App info → `⋮` → Allow restricted settings**.
2. **Accessibility:** **Settings → System / Additional settings → Accessibility → Downloaded apps → Fbot Bridge → ON**.
3. **Background & Battery:** **App info → Battery usage → Allow foreground activity = ON, Allow background activity = ON, Allow auto-launch = ON**; **Display over other apps = Allow**; lock **Fbot Bridge** in **Recents** (`⋮` → Lock).

#### D. Google Pixel / Motorola / Stock Android (`Google`, `motorola`, etc.)
1. **Restricted Settings (Android 13+):** **App info → `⋮` → Allow restricted settings**.
2. **Accessibility:** **Settings → Accessibility → Downloaded apps → Fbot Bridge → Use Fbot Bridge = ON**.
3. **Battery & Permissions:** **App info → App battery usage → Unrestricted**, **Display over other apps = Allow**, **Alarms & reminders = Allow**.

---

### 4.3 Verify Permissions & Service Health via ADB (All Brands)

```powershell
# 1. AccessibilityService MUST be Bound and NOT Crashed
adb -s <SERIAL> shell dumpsys accessibility | Select-String 'Bound services:|Crashed services:'

# 2. Check universal appops + Doze whitelist
adb -s <SERIAL> shell cmd appops get com.dfscan.fbotbridge SYSTEM_ALERT_WINDOW
adb -s <SERIAL> shell cmd appops get com.dfscan.fbotbridge SCHEDULE_EXACT_ALARM
adb -s <SERIAL> shell dumpsys deviceidle whitelist | Select-String 'fbotbridge'

# 3. Xiaomi / Redmi / POCO only:
adb -s <SERIAL> shell cmd appops get com.dfscan.fbotbridge 10021
```

---

## 5. Connect Bridge & Sync Configuration

Forward the loopback bridge port (`61083` on device → `$env:FBOT_PORT` on PC) and verify the AccessibilityService is live:

```powershell
$SERIAL = "<SERIAL>"
$env:FBOT_PORT = "64749"

adb -s $SERIAL forward tcp:$env:FBOT_PORT tcp:61083
python forge-bot\bridge_cli.py ping
# Expected: { "id": 1, "ok": true, "service": true, "pkg": "...", "display": "2400x1080 (gốc)" }
```

### Sync accounts, Telegram group & price limits
```powershell
# 1. Sync Garena accounts from forge-bot/accounts.json to the phone
#    (Sync-Accounts.ps1 forwards local port 61083 -> device port 61083 by default)
.\scripts\Sync-Accounts.ps1 -Serial $SERIAL -AdbPath (Get-Command adb).Source
#    If Windows excludes port 61083 locally, use Python via $env:FBOT_PORT instead:
#    python -c "import json,sys; sys.path.insert(0,'forge-bot'); from bridge_cli import call; print(call('set_accounts', accounts=json.load(open('forge-bot/accounts.json',encoding='utf-8-sig'))['accounts']))"

# 2. Validate, sync & test Telegram bot/group from telegram.json
.\scripts\Sync-Telegram.ps1 -ValidateOnly
.\scripts\Sync-Telegram.ps1 -Serial $SERIAL -Port $env:FBOT_PORT -SendTest
#    Managing 2 phones / 2 groups from one PC:
#    .\scripts\Sync-Telegram.ps1 -ConfigPath .\telegram.colleague.json -Serial <COLLEAGUE_SERIAL> -SendTest
#    (You can also edit Bot Token / Chat ID / Topic ID directly on the phone: Tab "Báo cáo" -> "Bot & Group Telegram".)

# 3. Validate and sync skin_limits.json (optional if skin scan is off)
.\scripts\Sync-SkinLimits.ps1 -ValidateOnly
.\scripts\Sync-SkinLimits.ps1 -Serial $SERIAL
```

### Configure feature switches via Bridge CLI
```powershell
# Designate which account label runs skin scans
python forge-bot\bridge_cli.py skin_account label=acc2

# Check Telegram config status (chat ID is masked, token is never printed)
python forge-bot\bridge_cli.py tg_status
python forge-bot\bridge_cli.py tg_test

# Turn skin market scan (+ 21:00 daily report) on or off
python forge-bot\bridge_cli.py skin_off
# or: python forge-bot\bridge_cli.py skin_on

# Turn automatic Auction listing of freshly crafted armor on or off (default: off / dry-run)
python forge-bot\bridge_cli.py auto_sell value=off
# or: python forge-bot\bridge_cli.py auto_sell value=on

# Enable automatic wake schedule and inspect planned timers
python forge-bot\bridge_cli.py schedule
python forge-bot\bridge_cli.py plan
```

---

## 6. In-Game Preparation & First Start

1. Log into each enabled Garena account once in Delta Force, open **Black Site**, and **pin (⇈) the item you want to craft to the top of the blueprint list** in each of the 4 facilities (`Cyber Warfare`, `Workbench`, `Pharmacy`, `Armor Bench`). The bot always selects the top pinned blueprint.
2. Start the first pass either from the phone UI (**Tổng quan → Chạy ngay**, and ensure the **Tự động đúc đồ** toggle is ON) or from PC:
   ```powershell
   python forge-bot\bridge_cli.py run_all force=false
   ```
3. Monitor status:
   ```powershell
   python forge-bot\bridge_cli.py fstatus
   ```
4. Once running smoothly, you can disconnect the USB cable — the app operates standalone on the phone. Logs are stored on-device under `/sdcard/Android/data/com.dfscan.fbotbridge/files/craft_events/YYYY-MM-DD.jsonl` (84-day retention).

---

## 7. Common Bridge CLI Commands (`forge-bot/bridge_cli.py`)

Always ensure `adb -s <SERIAL> forward tcp:$env:FBOT_PORT tcp:61083` is active first.

| Command | Purpose |
| --- | --- |
| `ping` | Verify `BridgeService` is bound and listening (`"service": true`) |
| `fstatus` | Check if a flow is currently running + recent in-memory log tail |
| `plan` | Show per-account furnace timers and next scheduled wake |
| `run_all force=false` | Run due facilities across all enabled accounts (same as alarm wake) |
| `run_all force=true` | Inspect all 4 facilities on all enabled accounts |
| `stop_run` | Stop an active automation flow |
| `schedule` / `alarm_off` | Enable/re-arm or disable automatic wake alarms |
| `auto_sell value=on\|off` | Enable real Auction listing or dry-run for armor |
| `skin_on` / `skin_off` | Toggle automatic skin scanning AND 21:00 daily Telegram report together |
| `skin_account label=acc2` | Set or query which account performs skin scans |
| `tg_set token=... chat=... [message_thread_id=...]` | Save Telegram bot token, group chat ID & optional Topic ID in app-private prefs |
| `tg_status` | Show whether Telegram is configured (with masked chat ID & Topic ID) |
| `tg_test` | Send a test message to Telegram |
| `cloud_set url=... token=... enabled=true [sync=true]` | Save Cloudflare Worker URL + Device Token and optionally run an immediate sync |
| `cloud_status` | Show Cloud Sync connection status, masked token, applied version, and last error |
| `cloud_sync [local_override=false]` | Trigger an immediate two-way Cloud Sync pass |
| `game_close` | Return to lobby/HOME and stop the background game process |

---

## 7B. Cloud Web Control Panel (Rust + Cloudflare Workers Free + D1)

Control one or more Android phones remotely from any browser with role-based permissions (`Member` vs `Admin`) on **Cloudflare Free Tier ($0/month)**.

### Security Architecture
- **Garena ID & Password** stay 100% local in Android `SharedPreferences` (editable in the app's **Section 1: Tài khoản Game Garena — Chỉ lưu máy này**). They are **never** sent to Cloudflare.
- **Web Login Username & Password** are separate (configured in **Section 2: Tài khoản đăng nhập Web — Sync Cloudflare D1** or in the Admin Web panel), hashed on Cloudflare via native **WebCrypto PBKDF2-SHA256 (100,000 iterations)**, and authenticated using **`HttpOnly; Secure; SameSite=Lax`** sessions stored in D1.
- **Phone ↔ Cloud Sync** uses a per-device **`X-Device-Token`** (only its SHA-256 hash is stored in D1). The phone syncs every 60 seconds, immediately before each wake pass, immediately after each pass / 4h conflict pause, and whenever a local toggle changes. If Cloudflare is unreachable, the phone keeps running offline normally.

### Deploy to Cloudflare Free Tier
Prerequisites on PC: **Rust** (`rustup target add wasm32-unknown-unknown` + `cargo install worker-build`), **Node.js 20+**, and a free Cloudflare account (`npx wrangler login`).

```powershell
# 1. Build the React SPA (served directly by the Worker via [assets])
Push-Location web-ui
npm install
npm run build
Pop-Location

# 2. Install Wrangler & create a Cloudflare D1 database
Push-Location web-api
npm install
npx wrangler login
npx wrangler d1 create fbot-bridge-db
# Copy the printed database_id UUID into web-api/wrangler.toml -> [[d1_databases]] database_id

# 3. Apply D1 schema migration (remote production DB) & deploy Rust WASM + Web UI
npm run db:migrate:remote
npm run deploy
Pop-Location
```

#### Automatic Deploy via GitHub Actions (Public Repo Safe)
A workflow is included at `.github/workflows/deploy-cloud.yml` that automatically builds `web-ui/`, compiles Rust `web-api/` to WASM, applies D1 remote migrations, and deploys to Cloudflare Workers on pushes to `master`/`main`/`develop` (or manual **Run workflow**). To activate it in your GitHub repository:
1. Create a scoped Cloudflare API Token (**My Profile → API Tokens → Create Token**) with permissions: **Account → Workers Scripts: Edit**, **Account → D1: Edit**, **Account → Account Settings: Read**.
2. In GitHub (**Settings → Secrets and variables → Actions → New repository secret**), add:
   - `CLOUDFLARE_API_TOKEN` = the scoped API token above (never commit it to code!)
   - `CLOUDFLARE_ACCOUNT_ID` = your Cloudflare Account ID

For **local testing** without touching Cloudflare production:
```powershell
Push-Location web-api
npm run db:migrate:local
npm run dev
# Opens http://127.0.0.1:8787 (serves both Web UI and /api/* backed by local D1 SQLite)
Pop-Location
```

### First-Time Setup & Linking Your Phone
1. Open your deployed Worker URL (`https://fbot-bridge-panel.<subdomain>.workers.dev`). On a fresh database, the Login page automatically shows **Khởi tạo tài khoản Admin đầu tiên** — create your Admin username & password (≥ 8 characters, different from Garena!).
2. Sign in as Admin → open **Thiết bị & Cài đặt** → **Thêm thiết bị** (e.g. `Xiaomi 2400x1080`) → copy the generated **`X-Device-Token`** (shown once).
3. Link the Android phone in either of two ways:
   - **Directly on phone:** Open **Fbot Bridge → Cài đặt → Đồng bộ Website (Cloud) → Kết nối**, paste `Cloud API URL` + `Device Token`, enable the toggle, and tap **`Lưu & Sync ngay`**.
   - **Via PC script (`cloud.json`):**
     ```powershell
     Copy-Item cloud.example.json cloud.json
     # Fill in cloud_url and device_token in cloud.json (gitignored)
     .\scripts\Sync-Cloud.ps1 -ValidateOnly
     .\scripts\Sync-Cloud.ps1 -Serial <SERIAL> -Port 64749 -SyncNow
     ```
4. **Adding / Editing Accounts with Web Access:** On the phone, tap **`+ Thêm`** or the edit icon on any account:
   - **Section 1 (Chỉ lưu máy này):** Edit Label, Display Name, Garena ID, and Garena Password directly on the phone.
   - **Section 2 (Sync Cloudflare D1):** Turn on **`Đồng bộ lên Server để đăng nhập Web`**, enter a separate `Username Web`, `Mật khẩu Web` (≥ 8 chars), choose **`Member (chỉ acc này)`** or **`Admin (tất cả)`**, and tap **`Lưu & Sync`**.
   - Colleagues assigned `Member` can sign into the Website to view/toggle **only their own account**, clear their own 4h auto-pause, and update their own Web username / display name / Web password. Admins can view/toggle all accounts, edit global toggles, trigger remote `Chạy ngay` / `Dừng`, rotate device tokens, manage Web users, and review audit logs.

---

## 8. Price Thresholds (`skin_limits.json`)

- Rules use a strict **`<` (less-than)** comparison (`price < limit`). To alert on prices `≤ 250`, set the threshold to `251`.
- After editing `skin_limits.json`, validate and push without rebuilding the APK:
  ```powershell
  .\scripts\Sync-SkinLimits.ps1 -ValidateOnly
  .\scripts\Sync-SkinLimits.ps1 -Serial <SERIAL>
  ```
- Daily Telegram reports (21:00 local time) share the `skin_on` / `skin_off` toggle.

---

## 9. Troubleshooting

- **Game does not open / `wake: service OFF` notification or Telegram alert:**
  - MIUI killed `BridgeService` (often via `SwipeUpClean` when clearing Recents), leaving it in Android `Crashed services`.
  - Fix: toggle **Accessibility → Fbot Bridge** OFF then ON (or reinstall APK), lock **Fbot Bridge** in MIUI Recents 🔒, and verify `adb -s <SERIAL> shell dumpsys accessibility` shows `Bound services: {Fbot Bridge}` and `Crashed services: {}`.
- **Game does not launch from background after an APK update:**
  - MIUI resets op `10021` on install. Re-run `adb -s <SERIAL> shell cmd appops set com.dfscan.fbotbridge 10021 allow`.
- **`ConnectionRefusedError` on `bridge_cli.py`:**
  - Re-run `adb -s <SERIAL> forward tcp:$env:FBOT_PORT tcp:61083`. On Windows, ports like `62083` can fall inside Hyper-V excluded port ranges — pick another local port such as `64749` via `$env:FBOT_PORT`.
- **Armor fails to collect (`no_obtained_armor`):**
  - Usually means the account's Stash has no free 3×4 space to receive the crafted armor. Clear stash space; the bot backs off 45 minutes and retries automatically.
