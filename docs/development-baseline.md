# Development baseline

Last updated: 2026-10-27. Source: project context and leader-checked environment observations. This is a planning/evidence record, not a build or feasibility pass.

## Project state

- Intended project: `F:\Workspace\DFScanSkin`.
- Observed project contents at baseline: `context.md` only, 55,299 bytes. No app scaffold, APK, device session, game login, Telegram bot or schedule is evidenced.
- The context is read-only in this task wave; these documents are staged separately for review.

## Checked development environment

| Check | Observed result | Meaning |
|---|---|---|
| `java`, `javac`, `gradle`, `adb` on PATH | Not found | Not available through current PATH; does not prove absent from every disk location |
| `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT` | Unset | No configured paths observed |
| `%LOCALAPPDATA%\Android\Sdk` | Does not exist | Default SDK directory absent at check time |
| Node | `C:\nvm4w\nodejs\node.exe` | Present; not Android toolchain evidence |
| Git | `C:\Program Files\Git\cmd\git.exe` | Present; not Android toolchain evidence |
| Whole-disk scan | Not performed | Do not claim no JDK/SDK exists anywhere |

No JDK, Android SDK or Gradle installation was attempted in this documentation task. No ADB command was run against a phone or game.

## Toolchain selection record (future)

After T001 review, T005 should select and install a basic compatible toolchain using current official Android/Gradle compatibility guidance; a target device is not required for this setup. Refine SDK compatibility after the device profile arrives. Record:

| Field | Value |
|---|---|
| Android Studio version / source | TBD |
| JDK vendor/version/path | TBD |
| Gradle wrapper version | TBD |
| Android Gradle Plugin version | TBD |
| compileSdk / targetSdk / minSdk and rationale | TBD |
| Installed SDK platforms/build tools | TBD |
| Device model / Android API | TBD |
| Clean sync/build command, timestamp, exit code | TBD |
| Build artifact hash/path | TBD |

T005 must capture the following evidence after intentional setup; these commands are not executed in this baseline task: `java -version`, `javac -version`, `gradlew --version`, `adb version`, and an SDK package inventory via Android SDK Manager. Store exact output and timestamp, redact usernames/secrets where appropriate. These are future validation instructions, not commands executed now.

The setup record should include a clean debug assemble command, exit code, build artifact path/hash and tool versions so T006 can verify a reproducible compile-only shell. Device launch is a separate later check.

## Build and app status

- Android build: NOT_RUN (no scaffold/toolchain).
- App launch: NOT_RUN (no APK/device evidence).
- G0–G5: see `feasibility-results.md`; none are passed by this document.

## Handoff

Leader review pending. T005 is blocked until T001 review; its setup has not been executed in this task wave.

## Wave 02 actual update — 2026-10-27

The preceding initial baseline is historical. The user subsequently explicitly accepted the Google Android SDK license. Project-local `.devtools` now contains Temurin JDK/javac 17.0.20.1, Gradle 8.13, CLI sdkmanager 22.0, API 36 revision 2, Build Tools 35.0.0 and Platform Tools 37.0.1. The wrapper pins Gradle 8.13 with the official distribution checksum. AGP is 8.13.2; Kotlin is 2.2.20; Compose BOM is 2025.08.00 (compatible with SDK 36). Version/package checks exited 0. `. .\scripts\use-toolchain.ps1` changes only process-local environment variables. See `toolchain-wave02.md` for downloads, compatibility sources and checksum evidence.

Root verified tools from final F paths, then built the copied project in F using the staged Gradle dependency cache. The original context SHA-256 remains `A932F5557F1384EA3D121E4ABCDBF69EAC7DB873B9281F3951A5974C17BCAD2E`; the pre-wave baseline SHA was `CE26B28E7DB77B8834AF307262081D87083534A570A26723A5F8A62ABE8AFA8E`. Initial observations above are preserved, not reclassified as a whole-disk tool scan.

## Leader checkpoint — 2026-10-27

Root reviewed the frozen implementation and copied 42 source/build files with SHA-256 verification into the F project. From that directory, `. .\scripts\use-toolchain.ps1` followed by `gradlew.bat clean assembleDebug testDebugUnitTest --console=plain` completed with exit 0. The Gradle cache used for this run was the staging cache; the SDK/JDK were the final project-local `.devtools` copies. All 55 unit tests passed, with no failures, errors or skips. XML evidence is in `docs/evidence/2026-10-27-wave-02/junit/`; source hashes are in `source-sha256.txt` beside it. The APK is `artifacts/DFScanSkin-probe-debug.apk`, 11,253,604 bytes, SHA-256 `B3B1C46981B38F0DA506FC88146364921AF54183400F4E30E2BAB0148D222F16`.

This is build/JVM evidence only. Device installation, launch, browser OAuth, live account/model access and image analysis remain NOT_RUN. The latest APK was copied to `/sdcard/Download/DFScanSkin-probe.apk` for manual installation because MIUI rejected USB installation. G0 is PARTIAL; G1–G5 remain NOT_RUN. See `docs/reviews/2026-10-27-wave-02.md` for the remaining limits.

## Device failure and hotfix checkpoint — 2026-10-27

The user installed 0.2.0/code2 and accepted Android's Start now prompt; the app crashed before any capture. Root independently found DFScanSkin-only AndroidRuntime records and package exit info: CaptureProjectionService's field initializer called ContextWrapper.getMainLooper() before Android attached its service context (line 66), causing NullPointerException. This is an actual device FAIL for the own-app capture start, not a successful G2 result. The 92 JVM tests did not cover Android service attachment.

Root changed construction to Handler(Looper.getMainLooper()), which does not dereference the unattached service Context. Other instance initializers were inspected for early Context access. Build 0.2.1/code3 passed clean assemble and all 92 JVM tests (0 failures/errors/skips) in both the integration tree and F project. Runtime correction is awaiting the user's retest; it is not yet a native PASS. No game navigation/capture or Telegram action has occurred.

Current APK: `artifacts/DFScanSkin-0.2.1-debug.apk`, 11,335,863 bytes, SHA-256 `33CD392CBF3E5EA56C4CBAE1023DDC3D33B0BAE1816ACE1D4783D4C3520FF66A`. It was copied to phone Download as `DFScanSkin-0.2.1.apk`; device-side SHA-256 matched. This supersedes 0.2.0 as the version to test. Tests: `docs/evidence/2026-10-27-wave-03/junit-0.2.1/`; current app source hashes: `source-sha256.txt` beside it. G1 remains PARTIAL / USER_REPORTED; the own-app capture trial failed on 0.2.0, hotfix retest is pending, and game G2 plus G3–G5 remain NOT_RUN.

## Wave04 checkpoint — 2026-10-27

0.3.0/code4 is published as a user-started local game-capture diagnostic with an observe-only, user-enabled foreground-window service. Initial portrait-to-landscape handoff is handled before creating the single display; all images remain unclassified/private with no automatic AI/Telegram action. The fixed GPT5.6 policy is retained while bounded nonsecret catalog diagnostics resolve the current name mismatch. Both final builds passed110/110 tests including an API33 Robolectric service-lifecycle regression; new game-mode permissions/runtime are awaiting the user's trial. G2 stays PARTIAL for own-app capture, game NOT_RUN; G3–G5 NOT_RUN. T011 storage component is DONE with scoped native OAuth restore evidence, not a reboot/power-loss promise. See `docs/reviews/2026-10-27-wave-04.md` and `docs/validation/game-capture-0.3.0-guide.md` from project root. APK SHA-256: `937E569C984720864B1B5A33D768A827BCF00D3CC555F408712D12EBE65765CE`.

## Play Protect installation blocker and reduced build — 2026-10-27

The user reports0.3.0 installation blocked by Play Protect's sensitive-data warning; the installed phone package was independently confirmed still0.2.1. Root published0.3.1/code5 with the Android Accessibility observer/service/config and game-handoff UI removed, restoring the verified own-app capture implementation. AI/catalog diagnostics and JSON rules remain; game capture/control is not available in0.3.1. All110tests pass and the packaged manifest has no Accessibility binding/service. The new install/catalog refresh are pending; no protection was disabled and no alternate model or external upload was used. The full automatic game/AI/Telegram goal stays open. See `docs/reviews/2026-10-27-wave-05.md` and the distribution decision from project root. Game G2 remains NOT_RUN; the0.3.0 build result is not installation/runtime success.
