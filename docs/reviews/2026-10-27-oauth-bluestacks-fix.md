# OAuth runtime fix on BlueStacks — 2026-10-27

## Observed failure

On BlueStacks, tapping **Tiếp tục với ChatGPT** crashed `vn.dfscanskin.app` with:

`java.lang.NoSuchMethodError: No static method encode(String, Charset) in java.net.URLEncoder`

The failure occurred in `OAuthRequestFactory.encode`, before the authorization URI could be opened reliably. The later blank screen was the force-finished `MainActivity`, not a model or account error.

## Fix

The production encoder now calls the Android-compatible `URLEncoder.encode(value, "UTF-8")` overload. A UTF-8 authorization-parameter test was added. No credentials, tokens, redirect values, or model policy were changed.

## Verification

- Gradle `assembleDebug testDebugUnitTest`: 111 tests, 0 failures, 0 errors, 0 skipped.
- APK version `0.3.2`, code `6`.
- APK SHA-256: `481CCFA7136E57BB391CAE20707576215CA59C561CE2D676B1D92DEA8CD50703`.
- Installed on BlueStacks `emulator-5554` successfully.
- App launched and reached a drawn/resumed state without a fatal exception.
- OAuth button launch was reproduced: Android ActivityManager showed Chrome receiving the intent from `vn.dfscanskin.app`; no `NoSuchMethodError` occurred.

## Remaining user step

The user must complete ChatGPT login/OTP in Chrome if prompted. This was not automated. Model-catalog and callback acceptance remain pending that user action.

## Callback diagnostic patch

Version `0.3.3` / code `7` adds a safe Android log entry containing only the exception class name when sign-in fails, plus clearer messages for callback timeout and network/TLS failures. It does not log callback URLs, authorization codes, state, tokens, or account identifiers. The build and unit tests pass before the next user retry.

Version `0.3.5` / code `9` adds nonsecret stage markers after the authorization result and before/after active-profile index persistence. It is installed on BlueStacks and awaits one manually completed browser authorization to localize the remaining post-commit `IllegalStateException`.

