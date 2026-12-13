# Android toolchain handoff (wave 02)

Date: 2026-10-27 (Asia/Saigon)

## Selected stack

- JDK: Eclipse Temurin 17.0.20.1+1, Windows x64, HotSpot.
- Android Gradle Plugin: 8.13.2 (selected for the scaffold).
- Gradle distribution and wrapper: 8.13.
- Android compile SDK: API 36; Build Tools: 35.0.0; Platform Tools: 37.0.1.
- Kotlin Gradle plugin: 2.2.20 if the scaffold uses Kotlin.
- Command-line tools package revision: 15859902; `sdkmanager` reports 22.0.

AGP 8.13 release notes specify Gradle 8.13, JDK 17, Build Tools 35.0.0 and support through API 36.1. Gradle's compatibility matrix supports Java 17. This stack is selected for the build scaffold; no device compatibility is claimed.

## Local installation and process setup

Extract tool directories into the project-local ignored `.devtools` directory:

- `.devtools/jdk17/` (contains the extracted JDK directory)
- `.devtools/sdk/` (contains `cmdline-tools/latest/`, `platforms/android-36/`, `build-tools/35.0.0/`, and `platform-tools/`)
- `.devtools/gradle/gradle-8.13/`

From PowerShell at the repository root, dot-source `scripts/use-toolchain.ps1`. It sets `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, and `PATH` in the current PowerShell process only. It does not alter user or machine environment variables. The user explicitly authorized accepting the Android SDK license; the requested SDK packages have been installed in the staged SDK.

## Runtime verification

Commands ran against the extracted toolchain. Each command below exited 0.

`java -version`:

```text
openjdk version "17.0.20.1" 2026-08-18
OpenJDK Runtime Environment Temurin-17.0.20.1+1 (build 17.0.20.1+1)
OpenJDK 64-Bit Server VM Temurin-17.0.20.1+1 (build 17.0.20.1+1, mixed mode, sharing)
```

`javac -version`:

```text
javac 17.0.20.1
```

`gradle --version` reported:

```text
Gradle 8.13
Kotlin:        2.0.21
Groovy:        3.0.22
Launcher JVM:  17.0.20.1 (Eclipse Adoptium 17.0.20.1+1)
OS:            Windows 11 10.0 amd64
```

`sdkmanager --version` reported `22.0` (exit code 0). `sdkmanager --list_installed` exited 0 and reported:

```text
build-tools;35.0.0   | 35.0.0  | Android SDK Build-Tools 35
platform-tools       | 37.0.1  | Android SDK Platform-Tools
platforms;android-36 | 2       | Android SDK Platform 36
```

`adb version` exited 0 and reported:

```text
Android Debug Bridge version 1.0.41
Version 37.0.1-15733141
Running on Windows 10.0.26200
```

No ADB device-list or device commands were run. No emulator was installed or launched.

## SDK license and install record

The user explicitly authorized accepting the Android SDK license. The install command requested only `platforms;android-36`, `build-tools;35.0.0`, and `platform-tools`. The license prompt was answered `y`; install exit code was 0. A subsequent package inventory confirmed all three requested packages and their versions above. The local toolchain is installed and discoverable. Project sync/build remains unrun; T006 owns those checks. Earlier baseline PATH and default-SDK checks did not scan the whole disk.

## Archive integrity

Downloaded archives were checked against their official checksum metadata before extraction:

| Archive | SHA-256 | Verification |
|---|---|---|
| Eclipse Temurin JDK 17 Windows x64 ZIP | `e53a79c3c3d86865bd7e787903884331068e71321714ffd44f145785affc7cb0` | Matches Adoptium API metadata |
| Android command-line tools ZIP revision 15859902 | `90ae805d20434428bffcb699c290860f19bb5f66a67e6b330067e3de801fb04a` | Matches Android Developers download page |
| Gradle 8.13 binary ZIP | `20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78` | Matches services.gradle.org `.sha256` |

## Official references checked 2026-10-27

- [AGP 8.13 release notes](https://developer.android.com/build/releases/agp-8-13-0-release-notes)
- [AGP compatibility table](https://developer.android.com/build/releases/about-agp)
- [Gradle compatibility matrix](https://docs.gradle.org/current/userguide/compatibility.html)
- [Android SDK Manager](https://developer.android.com/tools/sdkmanager)
- [Android Studio downloads and command-line tools checksum](https://developer.android.com/studio)
- [Adoptium JDK 17 asset metadata](https://api.adoptium.net/v3/assets/latest/17/hotspot?architecture=x64&image_type=jdk&os=windows&vendor=eclipse)
- [Gradle 8.13 distribution checksum](https://services.gradle.org/distributions/gradle-8.13-bin.zip.sha256)

## Leader checkpoint — 2026-10-27

Root reviewed the frozen implementation and copied 42 source/build files with SHA-256 verification into the F project. From that directory, `. .\scripts\use-toolchain.ps1` followed by `gradlew.bat clean assembleDebug testDebugUnitTest --console=plain` completed with exit 0. The Gradle cache used for this run was the staging cache; the SDK/JDK were the final project-local `.devtools` copies. All 55 unit tests passed, with no failures, errors or skips. XML evidence is in `docs/evidence/2026-10-27-wave-02/junit/`; source hashes are in `source-sha256.txt` beside it. The APK is `artifacts/DFScanSkin-probe-debug.apk`, 11,253,604 bytes, SHA-256 `B3B1C46981B38F0DA506FC88146364921AF54183400F4E30E2BAB0148D222F16`.

This is build/JVM evidence only. Device installation, launch, browser OAuth, live account/model access and image analysis remain NOT_RUN. The latest APK was copied to `/sdcard/Download/DFScanSkin-probe.apk` for manual installation because MIUI rejected USB installation. G0 is PARTIAL; G1–G5 remain NOT_RUN. See `docs/reviews/2026-10-27-wave-02.md` for the remaining limits.
