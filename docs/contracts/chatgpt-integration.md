# ChatGPT plan usage contract for DFScanSkin

Date: 2026-10-27. Status: implementation contract; not evidence of a working integration.

## Purpose and boundary

DFScanSkin is a personal Android app that imports or captures marketplace screenshots and analyzes them after the game interaction. This contract covers a local Sign in with ChatGPT connection for eligible ChatGPT plan usage. Current official documentation describes plan usage for open-source projects and personal projects that run locally, so an eligible local project need not make the user buy or configure a separate API key. This does not establish Android support, eligibility of every account/workspace, or success on this device. See the [OpenAI cookbook](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt) and [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations).

Identity and plan-use permission are distinct. A verified identity does not mean `chatgpt.tokens.use.direct` was granted. Do not run inference without that scope in the token response. A plan connection does not expose existing ChatGPT conversations; DFScanSkin owns and supplies its own request context.

## OAuth registration and callback

1. Persist a random, stable `ext_agent_host_id` for this app installation. For first registration, use `client_id=dynamic_agent_client` only as the entry point and provide the app's actual `agent_name_hint`. Save the newly issued `client_id` from the successful callback with that account registration; never save/use `dynamic_agent_client` as the issued ID.
2. Start a loopback callback listener and generate fresh random `state`, OIDC `nonce`, and PKCE verifier for each attempt. Bind them and the exact redirect URI to that attempt. Open the system browser at the documented authorization endpoint using `response_type=code`, `code_challenge_method=S256`, the base64url SHA-256 challenge, `resource=https://api.openai.com/v1`, and scopes `openid profile email offline_access resource.invoke chatgpt.tokens.use.direct` when plan use is requested.
3. Use the documented `http://127.0.0.1:<port>/auth/callback` loopback shape, starting the listener first. Keep scheme, host and path consistent across registration and later sign-ins; only port may vary. Do not replace `127.0.0.1` with `localhost`. The docs do not establish an Android custom-scheme redirect for this flow. Android browser handoff and loopback return are a device-spike requirement, not an assumed capability.
4. On callback, validate `state`; handle OAuth errors before code exchange. For new registration, require the issued client ID. Exchange the code using a form-encoded `authorization_code` grant, issued `client_id`, code, verifier, exact same redirect URI and resource. The documented public-client flow requires no client secret.
5. Validate ID-token signature against OpenAI JWKS and verify issuer, audience equals issued client ID, expiration and nonce. Use validated `sub` plus issuer and issued client ID as profile identity; email alone is not a workspace or registration identifier. On reconnect, ensure returned identity matches the selected profile before replacing credentials.
6. Track identity scopes separately from plan-use scopes. If identity succeeds but `chatgpt.tokens.use.direct` is absent, preserve identity as plan-use-disabled and do not call inference.

See OpenAI's [registration and sign-in guide](https://developers.openai.com/siwc/token-sharing-open-source/sign-in). It documents HTTP loopback at `127.0.0.1`; it does not document a custom Android URI scheme for this flow.

## Per-profile credential lifecycle

A saved profile binds issued `client_id`, verified issuer/subject, granted scopes, expiry, ID/access/refresh tokens and stable host ID. Keep account/workspace registrations isolated even if emails match. Store secrets only in app-private storage encrypted with an Android Keystore-protected key; do not log or export credentials. Stage replacement credentials and commit refreshed access token, expiry, scopes and rotating refresh token atomically so a crash cannot leave a mixed set.

Serialize refresh per profile. Refresh near expiry using the saved issued `client_id` (never the dynamic entrypoint), refresh token and `resource=https://api.openai.com/v1`; omit scope to retain the grant. Commit the complete replacement set together. On terminal refresh errors such as invalid/expired/reused refresh token, stop use and require OAuth sign-in with the saved issued ID. Temporary network/infrastructure errors must not erase a profile. On sign-out, stop requests, attempt documented revocation, clear local credentials, and tell the user if remote revocation was not confirmed. OpenAI currently does not notify apps immediately when a user disconnects in ChatGPT settings; detect it on request/refresh and ask them to sign in again.

See [accounts and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions) and [errors and recovery](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery).

## Model discovery and image capability

For the selected profile, fetch `GET https://api.openai.com/v1/models` with that profile's bearer token and parse the documented top-level `models` array. Resolve the fixed GPT-5.6 display designation only when exactly one eligible, list-visible catalog entry matches; submit its server-issued `slug`. Refresh after account/profile changes. This catalog lookup resolves the fixed policy and is not user model selection. Do not hard-code a slug or treat identity sign-in as proof the model is available. If resolution is absent or ambiguous, disable inference and explain why.

The catalog indicates availability, not DFScanSkin-specific image quality. GPT-5.6 is fixed: no model picker, alternate model, or billing fallback. Confirm the unique live catalog resolution and current official image-input support before inference. If the designation cannot be resolved uniquely or image support is not established, disable inference.

## Responses request and completion contract

Send HTTPS `POST https://api.openai.com/v1/responses` with `Authorization: Bearer <profile access token>`. This is the documented public endpoint for this flow. Do not use ChatGPT `backend-api`, browser cookies, or UI scraping. Each request must use `store: false`, `stream: true`, and an `input` array containing the full context needed for that call. Send the imported screenshot as supported image input only when the selected account model accepts it. Avoid unsupported fields in current [preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations), including `previous_response_id`; maintain only DFScanSkin's minimal context and include it in `input`. For this direct plan-use route, do not send explicit `system` role messages; place policy/instructions in the supported `instructions` field or developer messages.

The route does not support native computer use, hosted MCP/connectors, Responses `tool_search`, or the Files upload API. The current preview documentation also lists file search, Code Interpreter and image generation among unsupported tools. Keep the first analysis request direct: no model-invoked app tools or external actions. Android UI behavior (browser handoff, import picker, app navigation and any future device interaction) belongs to the local Android app and platform APIs; a model response does not grant Android automation permissions or perform UI actions.

Consume through a terminal event. Only `response.completed` is success. A text delta is provisional and must not be parsed, persisted as extraction, or used for alerts before completion. `response.failed`, `response.incomplete`, malformed/missing terminal event, transport interruption, or invalid JSON produce no candidate extraction. Preserve sanitized diagnostics and mark the attempt failed/retryable according to the error; never promote partial output into a marketplace observation.

After completion, parse the expected extraction and validate required fields and image/manifest association. Unknown, missing, ambiguous or contradictory values remain unknown/invalid; do not guess. A completed response does not establish extraction accuracy; G1 must compare it with a reviewed screenshot.

## Quota, revoke, network and diagnostics

- Missing plan-use scope: remain signed in but disable inference; show how to enable permission. No automatic API-key/billing fallback.
- 401/confirmed invalid session: stop requests for that profile, preserve request ID/code without secrets, and ask for sign-in after checking scope/profile.
- 403/policy or region restriction: report the restriction and stop repeated identical attempts.
- 429 usage limit: pause plan requests and point to ChatGPT Settings → Usage. Do not infer a reset time.
- 503/temporary availability or network failure: bounded retry/backoff; preserve valid credentials.
- Unsupported capability/request fields: correct the request; do not resend the same invalid body.
- Explicit disconnect/revoke: stop new inference, remove local credentials as appropriate, and show whether remote revocation was confirmed.

Diagnostics may retain timestamp, sanitized HTTP status, stable error code where available, request ID, pseudonymous profile ID, model slug, image/capture IDs and retry decision. Redact access/refresh/ID tokens, authorization codes, PKCE values, callback query strings and image contents. Preserve raw error shape only in a sanitized, size-bounded record.

## G1 acceptance boundary

A connection badge or valid ID token alone does not pass G1. G1 requires on target Android: system-browser sign-in and loopback return; explicit plan-use grant; valid persisted profile; account-specific catalog with exactly one server slug resolved for fixed GPT-5.6; supported image input; and one marketplace image whose Responses stream ends in `response.completed` and whose validated weapon, exact variant and price match a human-reviewed expected result. No model picker or fallback is permitted. Record account/plan only as user-confirmed; never include credentials. The user reports successful ChatGPT app login and a six-skin GPT-5.6 result, but this does not independently verify catalog slug or field accuracy. Keep G1 `PARTIAL / USER_REPORTED` until the required evidence is reviewed.

## Source review

Reviewed 2026-10-27 against current official OpenAI pages: [Sign in with ChatGPT cookbook](https://developers.openai.com/cookbook/articles/sign-in-with-chatgpt), [Registration and sign-in](https://developers.openai.com/siwc/token-sharing-open-source/sign-in), [Models and inference](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference), [Accounts and sessions](https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions), [Errors and recovery](https://developers.openai.com/siwc/token-sharing-open-source/errors-and-recovery), and [Preview limitations](https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations). Recheck during implementation because plan sharing is documented as preview behavior.
