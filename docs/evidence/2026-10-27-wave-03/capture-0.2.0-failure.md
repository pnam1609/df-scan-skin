# Own-app capture startup failure, 0.2.0

Evidence date: 2026-10-27, Asia/Saigon. Device: user's POCO F3, Android 13/API33. Installed APK confirmed by package metadata: versionName 0.2.0, versionCode 2. The user tapped capture and Android Start now, then the app exited.

Root filtered crash logs to records for vn.dfscanskin.app only. AndroidRuntime records at device-reported 22:05:14, 22:05:24 and 22:06:08 consistently showed `Unable to create service ...CaptureProjectionService`, caused by `NullPointerException` in `ContextWrapper.getMainLooper`, called from `CaptureProjectionService.<init>` line 66. Package exit info independently reported APP CRASH(EXCEPTION). No tokens, images or unrelated app logs were retained.

Cause: `Handler(mainLooper)` in a Service instance field initializer dereferenced the Context wrapper before framework attachment. Correction: `Handler(Looper.getMainLooper())`. Version 0.2.1/code3 was built, tested and copied to Download; native retest pending. No capture or game gate is reported passed by this fix.
