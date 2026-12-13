# G1 runbook: ChatGPT plan usage with one imported image

Date: 2026-10-27. Status: **PARTIAL / USER_REPORTED**. The user reports successful ChatGPT login and image analysis with GPT-5.6 returning six skins. Independent validation of the account catalog slug and each extracted field remains NOT_RUN.

## Goal and boundary

Prove or disprove the narrow G1 gate from [context.md](../../context.md): an Android-local Sign in with ChatGPT flow can obtain plan-use permission, uniquely resolve fixed GPT-5.6 from the account catalog, and complete one image inference for a manually imported screenshot. This is independent of launching Delta Force or navigating the game. A pass does not prove G2 capture, game automation, 30-minute scheduling, or general accuracy.

Use [chatgpt-integration.md](../contracts/chatgpt-integration.md). Current official OpenAI documentation describes local personal/open-source plan use for eligible users; it does not promise Android callback viability or eligibility for this account/device. Do not configure API-key billing as an automatic fallback.

## Required inputs

- Android device model, Android version, region and date/time; a development build installed locally.
- User-confirmed ChatGPT account/workspace and plan context sufficient to attempt the documented flow. The user completes browser authentication/consent; do not collect passwords, OTPs or tokens.
- One manually imported marketplace screenshot approved for this test; human-reviewed expected weapon, exact full variant including C/S, visible price and unknown fields. Do not collect timer, currency or listing ID.
- Build revision, package ID and uniquely resolved GPT-5.6 slug. Keep run metadata secret-free.

Missing device/account/image input means stop at `WAITING_INPUT`; do not infer pass/fail from docs or a desktop example.

## Procedure

1. **Record baseline.** Create a run ID and record device/build/time, image fixture ID and redacted expected values. Note whether a separate test profile is used.
2. **Start consented sign-in.** Invoke system-browser OAuth from app settings. Confirm fresh state, nonce and PKCE per attempt; use documented `127.0.0.1` loopback; return to app. User selects intended account/workspace and explicitly grants plan-use permission. Record outcomes and sanitized errors only.
3. **Validate callback/profile.** Confirm state check, token exchange, ID-token issuer/audience/nonce/time/signature checks and profile association. Confirm granted scopes include `chatgpt.tokens.use.direct`. If absent, mark identity-only / `BLOCKED_PERMISSION`; do not infer.
4. **Resolve fixed model.** Request account-specific `GET /v1/models` using the selected profile. Record status, catalog evidence, the unique GPT-5.6 display-designation match and server-issued slug. Verify image input from current official model documentation. There is no model picker or fallback; absent or ambiguous resolution disables inference.
5. **Import one image.** Select the prepared screenshot through the normal import path. Confirm dimensions, orientation and stable image/manifest ID; do not upload unrelated screens or personal data.
6. **Send one smoke request.** Use public `POST /v1/responses` with profile bearer token, `store:false`, `stream:true`, and `input` array containing concise extraction instructions and image. Omit unsupported fields and ChatGPT thread history. Record request ID, event sequence, terminal event, duration and sanitized error.
7. **Validate result.** Accept only a stream ending with `response.completed`; then compare weapon, exact variant and price against human-reviewed values. Partial, failed, incomplete or interrupted streams are not extractions. Record field-level expected/actual; do not infer correctness from a row count.
8. **Restart and refresh.** Force-stop/reopen the app (not the game) and confirm the selected profile identity remains correct and a normal request can reuse the session. Use T011's atomic serialized-refresh tests as required supporting evidence. On the device, exercise an access-token-expiry refresh smoke and confirm the refreshed credential set remains usable; if a real expiry cannot be reached or safely simulated, record this criterion incomplete and do not report G1 PASS.
9. **Controlled failures.** Exercise a controlled permission-denied or quota-classified response without deliberately exhausting the user's real quota; also exercise a network failure and recovery. Confirm errors remain distinct, retries are bounded, and there is no silent alternate billing route. Record exact simulation method and outcomes.
10. **Clean up.** Sign out if appropriate, confirm local credentials cleared and record whether remote revocation was confirmed. Retain only the approved test image and redacted evidence.

## Evidence record

Create a dated evidence note in the agreed project evidence location. Include status (`PASS`, `FAIL`, `INCOMPLETE_REFRESH`, `BLOCKED_PERMISSION`, `BLOCKED_CALLBACK`, `BLOCKED_MODEL`, `BLOCKED_NETWORK`, or `NOT_RUN`); run ID; device/Android; build; timestamp/timezone; region if known; fixed GPT-5.6 catalog resolution; fixture ID/hash; OAuth milestone outcomes and granted-scope presence; model request status/catalog summary; Responses request ID/status/event names/terminal completion/duration; field-by-field expected vs actual and human reviewer; restart/profile continuity; T011 atomic/serialized-refresh test evidence; actual expiry-refresh smoke result; controlled denial/quota and network failure/recovery observations; revoke/cleanup; unresolved issue and next action.

Do not include token storage, callback URLs with query parameters, Authorization headers, auth codes, or unredacted unrelated personal information. Avoid account email unless necessary and user-approved.

## Pass criteria

All must hold: (1) target Android system-browser flow returns using documented loopback; (2) code exchange and ID-token validation pass; (3) plan-use scope is granted; (4) account catalog uniquely resolves fixed GPT-5.6 to one server-issued slug and image input support is established; (5) one imported image reaches Responses using `store:false`, `stream:true`, supported fields only; (6) stream ends in `response.completed`; (7) weapon, exact variant and price agree with reviewed values; (8) app restart preserves intended profile/session continuity; (9) T011 atomic serialized-refresh tests pass and an actual expiry-triggered refresh smoke succeeds on device; (10) controlled denial/quota-classified and network failure/recovery are recorded without exhausting real quota or changing billing route; and (11) evidence/logs contain no secrets.

Missing prerequisites are `BLOCKED_*` or `NOT_RUN`, not PASS. Missing expiry-refresh evidence is `INCOMPLETE_REFRESH`, not PASS. Authentication without plan-use scope is not G1. A completed but incorrect extraction fails the extraction criterion. Any pass applies only to the tested account, model, build, Android device and image.

## Current evidence

| Evidence | Current value |
|---|---|
| Android device / build | Not independently recorded for the user-reported result |
| Account session / consent | User reports app login; plan-use grant not independently confirmed |
| Screenshot fixture / labels | Not independently reviewed |
| Model catalog / image model | GPT-5.6 reported; unique server slug/image support not independently confirmed |
| Inference stream / terminal event | User reports six returned skins; request/terminal event not independently reviewed |
| Extraction comparison | Names, variants and prices not independently verified |
| Restart/profile continuity and expiry refresh | NOT RUN |
| Controlled denial/quota and network recovery | NOT RUN |
| Overall G1 | **PARTIAL / USER_REPORTED** |

Related tasks: [T002](../../tasks/T002-chatgpt-integration-contract.md), [T007](../../tasks/T007-chatgpt-auth-model-spike.md), [T008](../../tasks/T008-g1-image-inference-on-device.md).
