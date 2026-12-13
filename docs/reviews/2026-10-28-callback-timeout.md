# OAuth callback wait expired during browser login

## Observed on Android 11

The 0.3.7/code11 app's private diagnostic tag recorded:

```text
00:30:04.861 listener_started
00:30:04.887 browser_opened
00:33:04.992 Sign-in failed: SocketTimeoutException
```

The app process remained alive, but no callback port was listening after the failure. The three-minute interval matches the configured 180-second authorization wait. The user then saw Chrome's `site can't be reached` when returning to the loopback URL. The trace establishes wait expiry; it is separate from the old Android 9 Keystore issue. No callback URL, authorization code, state, or token was inspected.

## 0.3.8 / code 12

- A shared 600-second policy is used by the repository default and the production state caller.
- `AuthorizationCallbackTimeout` distinguishes an expired browser wait from a network timeout during a later token/server request.
- While signing in, the app explains the ten-minute wait and explicit cancellation. After expiry it directs the user to start a new sign-in or pending-registration attempt rather than reload an obsolete loopback URL.
- A TCP client that stalls before sending a request line or complete headers is discarded after its bounded read timeout; it no longer ends the entire authorization wait. The overall accept deadline remains bounded.
- Existing state, nonce, PKCE and identity validation remain enforced.

Root reviewed Luna's call-path and cancellation audit, and corrected the timeout wording for the pending-registration UI, whose normal connect button is disabled.

## Verification and handoff

Build and all 116 unit tests pass, with no failures, errors or skips. The new tests verify the 600-second argument and retryable UI after expiry, plus valid callback acceptance after a stalled request-line client and after stalled headers. They do not wait ten real minutes.

Installed on the Android 11/API30 instance at `127.0.0.1:5556`; package reports 0.3.8/code12. The app is open for a new user-initiated browser authorization. The previous loopback URL is expired and cannot complete the new attempt.

APK: `artifacts/DFScanSkin-0.3.8-debug.apk`, 11,434,210 bytes, SHA-256 `FB16FBF09CA10A43066E01BF57C94B6489B08097B0E4F63ED6DAF2005DEB9F05`.

Real-account completion, process-restart restore and GPT 5.6 catalog resolution remain pending. Synthetic native secure storage passed on this Android 11 instance in the preceding checkpoint. Full game capture/navigation, Telegram delivery and scheduling remain incomplete.
