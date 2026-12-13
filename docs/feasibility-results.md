# Feasibility results

Last updated: 2026-10-27. This records known facts and gates. No gate is reported passed solely because a plan or runbook exists.

## Initial environment baseline (historical)

The leader checked the project as context-only: `F:\Workspace\DFScanSkin` contained `context.md` (55,299 bytes). `java`, `javac`, `gradle`, and `adb` were not on PATH; `JAVA_HOME`, `ANDROID_HOME`, and `ANDROID_SDK_ROOT` were unset; `%LOCALAPPDATA%\Android\Sdk` did not exist. Node and Git paths are recorded in `development-baseline.md`. No whole-disk scan was done, so tool absence is limited to those checks. No JDK/SDK installation, build, device connection, game interaction, account authorization or Telegram send occurred.

## Gate register

| Gate | State | Evidence at this update | Exit evidence required |
|---|---|---|---|
| G0 — inputs | PARTIAL / WAITING_INPUT | Device and game package facts observed; market UI/watchlist/account evidence absent | Completed device profile, supplied screenshots/video, observed market path/labels/format/timer/pagination |
| G1 — AI by plan | PARTIAL / USER_REPORTED | User reports successful login and image analysis returning 6 skins; model and field accuracy pending | Android entitlement, selected model and completed image-analysis proof with validated data |
| G2 — capture | PARTIAL | 0.2.1 own-app pair metadata verified; game and remaining lifecycle tests not run | User-consented capture readable; revoke/stop/lock lifecycle evidence; no bypass |
| G3 — navigation | NOT_RUN | No real UI calibration or game route trial | Verified repeatable route, correct filter/sort, unknown-screen stop, no purchase |
| G4 — recurring session | NOT_RUN | No recurring schedule/session run | At least defined repeated slot evidence and honest lifecycle/precision result; only then assess 30-minute objective |
| G5 — notification | NOT_RUN | No Telegram configuration or message | Correct fresh text, persistence/dedup/error evidence from actual scan output |

Document review status: T001 DONE after /root acceptance. This status is not a gate state.

## Open decisions and next evidence

1. Collect device, game build and market screen media (G0/T004).
2. Review the independent auth/data specifications T002/T003 and conduct G1 using an image chosen by the user.
3. Prepare actual Android toolchain after T001 review (T005), then minimal shell (T006).
4. Validate capture separately (T009), then calibrate route only when G0/G1/G2 inputs exist (T010).
5. G4 waits for the E2E work T015; no WorkManager-based exact UI claim.

## Evidence update template

For each trial add: gate, run ID, date/time/timezone, device/API, game/app build, account entitlement category (no secrets), model identifier if applicable, preconditions, exact steps, observed output, attached evidence path/hash, errors, coverage limits, outcome (PASS/PARTIAL/FAIL/BLOCKED), reviewer. Preserve raw observations; distinguish an actual observed failure from missing prerequisites.

Context references: `context.md` §§5, 17–21. Source-derived Android lifecycle constraints are summarized in `validation/capture-navigation-runbook.md`. Documentation reviewed by /root on 2026-10-27; all device gate results remain as recorded above.

## Leader checkpoint — 2026-10-27

Root reviewed the frozen implementation and copied 42 source/build files with SHA-256 verification into the F project. From that directory, `. .\scripts\use-toolchain.ps1` followed by `gradlew.bat clean assembleDebug testDebugUnitTest --console=plain` completed with exit 0. The Gradle cache used for this run was the staging cache; the SDK/JDK were the final project-local `.devtools` copies. All 55 unit tests passed, with no failures, errors or skips. XML evidence is in `docs/evidence/2026-10-27-wave-02/junit/`; source hashes are in `source-sha256.txt` beside it. The APK is `artifacts/DFScanSkin-probe-debug.apk`, 11,253,604 bytes, SHA-256 `B3B1C46981B38F0DA506FC88146364921AF54183400F4E30E2BAB0148D222F16`.

This is build/JVM evidence only. Device installation, launch, browser OAuth, live account/model access and image analysis remain NOT_RUN. The latest APK was copied to `/sdcard/Download/DFScanSkin-probe.apk` for manual installation because MIUI rejected USB installation. G0 is PARTIAL; G1–G5 remain NOT_RUN. See `docs/reviews/2026-10-27-wave-02.md` for the remaining limits.
Current next step: user manually installs the APK and starts consented sign-in; validate G1 against a reviewed marketplace screenshot. T005/T006 are complete; remaining initial next-step instructions above are historical where superseded.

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
