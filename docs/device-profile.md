# Device profile — wave 02

Current development target, 2026-10-28: BlueStacks Rvc64, Android 11/API30, ADB localhost port 5556. DFScanSkin 0.3.9/code13 is installed. Real OAuth, encrypted profile restore after process restart, account-catalog GPT 5.6 resolution and one synthetic-image request passed. The user confirms Delta Force Garena is installed and signed in on this Android 11 instance; this is user-reported and has not been independently inspected. No market calibration or game capture is claimed. The old Pie64 Android9/API28 instance fails Keystore decrypt purpose authorization. This is independent of the POCO F3 evidence. See [auth/model/image review](reviews/2026-10-28-auth-model-image.md) and [batch checkpoint](reviews/2026-10-28-batch-coordinator.md). The wave02 facts below are historical; later checkpoints supersede their pending-state statements.

**Status: PARTIAL (G0).** This records the device/game facts available on 2026-10-27, Asia/Ho_Chi_Minh. It is not evidence that DFScanSkin installed, launched, logged in, or operated the game.

## Device and installed game

The user reported on 2026-10-28 that Delta Force Garena is installed and logged in on the BlueStacks Android 11 instance. This is not an independently observed UI state. The active ADB endpoint reports API 30; no game package/activity/screen data was queried, and no game runtime interaction was performed.

| Field | Observed value | Evidence/source |
|---|---|---|
| Device name | POCO F3 | ADB read-only probe by /root |
| Manufacturer / model | Xiaomi; `M2012K11AG` | ADB read-only probe by /root |
| Product | `alioth_global` | ADB read-only probe by /root |
| Android / API | Android 13 / API 33 | ADB read-only probe by /root |
| Security patch | 2024-03-01 | ADB read-only probe by /root |
| Physical display | 1080 × 2400 px; density 440 dpi | ADB read-only probe by /root |
| Locale | `en-US` | ADB read-only probe by /root |
| Game | Delta Force, Garena | Installed package identity; this does not establish in-game behavior |
| Package | `com.garena.game.df` | ADB read-only probe by /root |
| Version | `1.203.37117.6401`, version code `2226` | ADB read-only probe by /root |
| Observation date/time | 2026-10-27; Asia/Ho_Chi_Minh. Exact clock time not recorded. | Wave 02 device session |
| Operator | `/root` for the device session; user reported the SIM prompt | Leader handoff |

## Installation and interaction boundary

USB was connected to ADB. An app install attempt returned `USER_RESTRICTED`. The user reported that the system's “Install via USB” flow asks for a SIM. The APK was copied to the device Downloads folder so the user can install it manually. It is **not installed or launched** as of this record. Delta Force was **not opened or navigated**. No purchase, market inspection, screenshot capture, or account authorization occurred.

## Unknowns

| Field | State |
|---|---|
| Current orientation, rotation behavior, navigation mode and inset measurements | NOT_OBSERVED |
| DFScanSkin installation/launch and UI layout on this device | NOT_RUN |
| Game market route, tab/filter/sort labels, loading/empty behavior, pagination and return path | NOT_OBSERVED |
| Price/currency presentation, timer meaning, listing identity/repetition, refresh/freshness behavior | NOT_OBSERVED |
| User watchlist and reviewed marketplace screenshot/video | NOT_PROVIDED |
| Screen capture support/readability and manual capture provenance | NOT_RUN |
| ChatGPT plan/workspace, model entitlement and account session | NOT_TESTED |
| Telegram bot/chat configuration | NOT_PROVIDED |
| OEM background/battery behavior | NOT_OBSERVED |

Do not infer game labels, timer semantics, sort order, or listing identity from package/version data.

## Gate state

- **G0: PARTIAL.** Device/display/game package profile recorded; UI and market inputs absent.
- **G1: NOT_RUN.** No app launch, browser sign-in, model catalog, imported image, or inference.
- **G2: NOT_RUN.** No game capture trial.
- **G3: NOT_RUN.** No navigation calibration.
- **G4: NOT_RUN.** No recurring session.
- **G5: NOT_RUN.** No Telegram configuration or delivery.

## Evidence handling

No screenshot or video is attached or claimed. Installation restriction is recorded as observed (`USER_RESTRICTED`) and user-reported SIM prompt; do not bypass it with ADB/game control. Keep any later account, notification and unrelated screen content redacted before adding approved evidence.

Latest copied APK SHA-256: `B3B1C46981B38F0DA506FC88146364921AF54183400F4E30E2BAB0148D222F16`. App installation/launch remains NOT_RUN at this checkpoint.

## User report update — 2026-10-27

The user now confirms ChatGPT login and image analysis returning 6 weapon skins in DFScanSkin. This supersedes earlier NOT_RUN statements for the reported G1 round trip: current G1 is PARTIAL / USER_REPORTED, pending model/field comparison and evidence review. Automatic capture/navigation and G2–G5 are still NOT_RUN. See docs/evidence/2026-10-27-wave-02/g1-user-report.md (path from project root). T009 implementation prerequisites are now being developed; no device capture result is claimed.

## Device failure and hotfix checkpoint — 2026-10-27

The user installed 0.2.0/code2 and accepted Android's Start now prompt; the app crashed before any capture. Root independently found DFScanSkin-only AndroidRuntime records and package exit info: CaptureProjectionService's field initializer called ContextWrapper.getMainLooper() before Android attached its service context (line 66), causing NullPointerException. This is an actual device FAIL for the own-app capture start, not a successful G2 result. The 92 JVM tests did not cover Android service attachment.

Root changed construction to Handler(Looper.getMainLooper()), which does not dereference the unattached service Context. Other instance initializers were inspected for early Context access. Build 0.2.1/code3 passed clean assemble and all 92 JVM tests (0 failures/errors/skips) in both the integration tree and F project. Runtime correction is awaiting the user's retest; it is not yet a native PASS. No game navigation/capture or Telegram action has occurred.

Current APK: `artifacts/DFScanSkin-0.2.1-debug.apk`, 11,335,863 bytes, SHA-256 `33CD392CBF3E5EA56C4CBAE1023DDC3D33B0BAE1816ACE1D4783D4C3520FF66A`. It was copied to phone Download as `DFScanSkin-0.2.1.apk`; device-side SHA-256 matched. This supersedes 0.2.0 as the version to test. Tests: `docs/evidence/2026-10-27-wave-03/junit-0.2.1/`; current app source hashes: `source-sha256.txt` beside it. G1 remains PARTIAL / USER_REPORTED; the own-app capture trial failed on 0.2.0, hotfix retest is pending, and game G2 plus G3–G5 remain NOT_RUN.

## Own-app capture retest accepted — 2026-10-27

The user confirms 0.2.1 saved two images after Android consent. Root verified installed version3, two COMPLETE paired manifests (1080x2320), distinct capture timestamps, matching on-device image SHA-256 values and no remaining capture ServiceRecord. The 0.2.0 startup crash did not recur in this trial. Outcome: own-app capture startup/pair metadata PASS; pixel readability and stop/revoke/lock/rotation/repeat lifecycle remain unverified. G2 is PARTIAL for own-app capture; game capture and G3–G5 remain NOT_RUN. This supersedes earlier “0.2.1 retest pending” notes without rewriting their history. Evidence from project root: `docs/evidence/2026-10-27-wave-03/capture-0.2.1-retest.md`.

The next isolated Luna implementation prepares a local game-capture diagnostic with user-enabled foreground observation. It has no game capture/device proof yet; package identity alone does not establish a marketplace screen. The final automatic scan/analysis/Telegram workflow remains incomplete.

## Wave04 checkpoint — 2026-10-27

0.3.0/code4 is published as a user-started local game-capture diagnostic with an observe-only, user-enabled foreground-window service. Initial portrait-to-landscape handoff is handled before creating the single display; all images remain unclassified/private with no automatic AI/Telegram action. The fixed GPT5.6 policy is retained while bounded nonsecret catalog diagnostics resolve the current name mismatch. Both final builds passed110/110 tests including an API33 Robolectric service-lifecycle regression; new game-mode permissions/runtime are awaiting the user's trial. G2 stays PARTIAL for own-app capture, game NOT_RUN; G3–G5 NOT_RUN. T011 storage component is DONE with scoped native OAuth restore evidence, not a reboot/power-loss promise. See `docs/reviews/2026-10-27-wave-04.md` and `docs/validation/game-capture-0.3.0-guide.md` from project root. APK SHA-256: `937E569C984720864B1B5A33D768A827BCF00D3CC555F408712D12EBE65765CE`.

## Play Protect installation blocker and reduced build — 2026-10-27

The user reports0.3.0 installation blocked by Play Protect's sensitive-data warning; the installed phone package was independently confirmed still0.2.1. Root published0.3.1/code5 with the Android Accessibility observer/service/config and game-handoff UI removed, restoring the verified own-app capture implementation. AI/catalog diagnostics and JSON rules remain; game capture/control is not available in0.3.1. All110tests pass and the packaged manifest has no Accessibility binding/service. The new install/catalog refresh are pending; no protection was disabled and no alternate model or external upload was used. The full automatic game/AI/Telegram goal stays open. See `docs/reviews/2026-10-27-wave-05.md` and the distribution decision from project root. Game G2 remains NOT_RUN; the0.3.0 build result is not installation/runtime success.
