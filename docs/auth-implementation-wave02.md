# T007 auth and model adapter implementation

Date: 2026-10-27. Status: source staged; clean debug APK build and JVM unit suite passed. Android callback and inference remain unverified.

## Source boundaries

- `app/src/main/java/vn/dfscanskin/app/data/auth/` owns the OAuth attempt, callback validation, token exchange, ID-token verification, profile replacement, refresh and revocation logic.
- `app/src/main/java/vn/dfscanskin/app/platform/auth/AndroidAuthAdapters.kt` opens the system browser and persists stable host and pending-issued-client IDs atomically in Android's no-backup app-private directory.
- `app/src/main/java/vn/dfscanskin/app/platform/auth/LoopbackCallbackListener.kt` is a JVM-only, one-request listener bound to `127.0.0.1`; its loopback test exercises real HTTP request and reply sockets.
- `app/src/main/java/vn/dfscanskin/app/data/ai/ModelRepository.kt` requests the selected profile's live model list and preserves only entries with `visibility == "list"`.
- Contract tests are under the matching `app/src/test/java/vn/dfscanskin/app/data/{auth,ai}/` paths.

`SecretStore`, `CredentialSet`, and `ProfileRefreshLock` are consumed from T011. This adapter does not add a second token store. Complete credential replacements are written through `SecretStore.replace`; refresh holds the profile lock and reloads the set after acquiring it. Terminal `invalid_grant`/refresh-token errors raise `ReauthenticationRequired` while retaining the profile record. Network and infrastructure failures propagate without deleting credentials. Missing `chatgpt.tokens.use.direct` produces `PlanUseNotAuthorized`, before a model request.

Identity-only grants are persisted using T011's nullable plan credential fields: verified ID token and identity metadata are retained while absent access, refresh, and expiry values remain null. The model token provider checks the direct-use scope before reading credentials or making a request. A response that claims direct-use scope but lacks a usable access token or expiry is rejected as `InvalidPlanGrant` before profile replacement or pending-registration clear; an existing profile remains unchanged, and a new issued-client registration remains resumable. A direct-use profile that later expires without a refresh token requires sign-in again and retains its identity record.

Auth commits a verified credential replacement while holding T011's shared `ProfileRefreshLock`, only around the final store replacement and pending-registration clear. This prevents an in-flight refresh based on older credentials from overwriting a newer reauthentication commit; the browser handoff, token exchange, and ID-token verification do not hold the lock. Token response parsing requires actual JSON strings for ID/access/refresh tokens and scope, and a positive JSON integer for `expires_in`; explicit JSON null is treated as absent only for optional fields.

## Security and flow behavior

Each attempt creates independent random state, nonce, and PKCE verifier values. The callback parser rejects duplicate parameters; the repository checks state before processing OAuth errors or exchanging a code. New registration requires an issued ID and never exchanges `dynamic_agent_client`; it persists the issued ID before code exchange. If the exchange fails, an explicit `resumePendingRegistration` attempt reuses that ID; ordinary new-account sign-in does not silently reuse pending state. The pending ID is cleared only after the verified profile commits. Reauthorization uses the selected profile's issued ID and rejects a mismatched callback ID or verified identity. The system browser receives only the documented authorization URL. Callback query values and token response bodies are not included in protocol error messages or string representations of credential-bearing data.

ID tokens are verified with Nimbus JOSE+JWT using an asymmetric signature algorithm allowlist and OpenAI's pinned issuer metadata. The metadata issuer and HTTPS JWKS hostname are checked before fetching keys; the HTTP transport disables redirects. Metadata and JWKS are re-fetched for each ID-token validation so this spike does not retain stale signing keys. Claims require the expected issuer, issued-client audience, unexpired `exp`, nonblank `sub`, and the attempt nonce on authorization. Refresh is serialized with T011's profile lock, includes no scope parameter, and commits access/expiry/scope/refresh-token replacement atomically. Sign-out attempts OIDC-discovered revocation, clears the local profile either way, and reports whether remote revocation returned HTTP 200.

Model discovery performs a fresh GET with the selected profile's bearer token; there is no global or hard-coded model cache. UI callers must refresh after profile switches and must separately decide whether a model accepts image input. This task does not send Responses requests.

## Tests and validation state

Auth and catalog tests cover attempt freshness, PKCE S256, new and returning registration parameters, callback duplicate rejection, real-socket loopback success/invalid target/timeout, invalid-grant registration retry with its persisted issued ID, signed JWT acceptance, signature tampering, wrong nonce/issuer/audience/expiry/subject/iat/nbf/azp, identity-only persistence with null plan credentials and no model request, invalid direct grants preserving an existing record and leaving new registrations resumable, wrong JSON types in token response fields, issued-client refresh and rotating-token commit, expired-token recovery without a refresh token, network-failure retention, terminal refresh recovery, and visible model order/filtering.

Final aggregate validation is pending the current scaffold integration run. The debug APK has not been launched on a device. No OAuth request, browser sign-in, token collection, model API request, or account billing action was attempted.

## Root wiring needed

- Add the Android `INTERNET` permission for OpenID metadata, token exchange, revocation, and model HTTPS.
- Wire `AndroidStableHostIdStore`, `AndroidPendingRegistrationStore`, `LoopbackCallbackListenerFactory`, `AndroidSystemBrowser`, `ChatGptAuthRepository`, and `ProfileTokenProvider` from an app-owned composition root. The app should surface a separate retry action when `hasPendingRegistration()` is true.
- The root build stages `com.nimbusds:nimbus-jose-jwt:9.47`, `kotlinx-serialization-json:1.9.0`, and the Kotlin serialization plugin; the clean compile and test run passed.
- Keep real browser handoff, loopback behavior on target Android, and any image inference validation with T008/G1.

## Official contract references reviewed

- [OpenAI registration and sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in)
- [OpenAI accounts and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions)
- [OpenAI models and inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference)
- [OpenAI errors and recovery](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery)
- [OpenAI preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations)

## Leader checkpoint — 2026-10-27

Root reviewed the frozen implementation and copied 42 source/build files with SHA-256 verification into the F project. From that directory, `. .\scripts\use-toolchain.ps1` followed by `gradlew.bat clean assembleDebug testDebugUnitTest --console=plain` completed with exit 0. The Gradle cache used for this run was the staging cache; the SDK/JDK were the final project-local `.devtools` copies. All 55 unit tests passed, with no failures, errors or skips. XML evidence is in `docs/evidence/2026-10-27-wave-02/junit/`; source hashes are in `source-sha256.txt` beside it. The APK is `artifacts/DFScanSkin-probe-debug.apk`, 11,253,604 bytes, SHA-256 `B3B1C46981B38F0DA506FC88146364921AF54183400F4E30E2BAB0148D222F16`.

This is build/JVM evidence only. Device installation, launch, browser OAuth, live account/model access and image analysis remain NOT_RUN. The latest APK was copied to `/sdcard/Download/DFScanSkin-probe.apk` for manual installation because MIUI rejected USB installation. G0 is PARTIAL; G1–G5 remain NOT_RUN. See `docs/reviews/2026-10-27-wave-02.md` for the remaining limits.
