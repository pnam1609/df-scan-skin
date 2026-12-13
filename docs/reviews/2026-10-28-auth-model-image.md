# Android 11: real OAuth, profile restore and GPT 5.6 image smoke

## Accepted observations

On BlueStacks Android 11/API30, 0.3.8/code12 completed callback receipt, code exchange, identity verification, encrypted credential commit, active-index write and credential readback. The user confirmed `Đã xác thực`. Root then force-stopped and restarted only DFScanSkin; its process changed and UI independently restored verified identity and plan-use permission without browser login.

The bounded catalog diagnostic contained `GPT-5.6-Sol` / `gpt-5.6-sol`, together with 5.6 Terra/Luna and 6.x models. The prior policy matched only bare GPT-5.6. OpenAI's [GPT-5.6 Sol documentation](https://developers.openai.com/api/docs/models/gpt-5.6-sol) identifies `gpt-5.6` as the Sol alias. The [plan-use catalog contract](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference) requires using the account catalog's server slug for inference.

0.3.9/code13 accepts exact normalized display designations `GPT5.6` and `GPT5.6SOL`, requires exactly one match and preserves the original server slug. It still rejects Terra, Luna, Pro, dated and 6.x variants. Multiple accepted entries remain ambiguous. Root reviewed Luna's equivalence-policy audit.

After installing 0.3.9, the real app restored its profile and showed `GPT 5.6 đã sẵn sàng`. All 118 unit tests passed, with no failures, errors or skips. The new tests cover the documented Sol designation, tier exclusion, duplicate equivalence and preserved catalog slug.

## One synthetic image request

A test-only instrumentation mode generated a 1280x720 PNG labeled `TEST FIXTURE - NOT A LIVE MARKET`, containing two known rows. It used the production `SingleImageAnalysisClient`, manifest repository, native credential store, OAuth token provider and fixed model repository. Credentials stayed inside the app process; there was one image request, no automatic retry, and no API-key billing path.

| Field | Row 1 observed | Row 2 observed |
| --- | --- | --- |
| Weapon | M7 | M7 |
| Full variant | Superior \| C | Superior \| S |
| Raw price | 2400 | 10000 |

The observed tuples exactly matched the fixture. Native result: `image_probe=PASS`, `fields_match=true`, `row_count=2`, `model_slug=gpt-5.6-sol`, `INSTRUMENTATION_CODE=-1`. The request-ID header was absent (`null`); no request ID is fabricated. The production client only returns results after a completed stream and strict schema-v2 validation. These fixture prices were never activated as watch rules or sent to Telegram.

The temporary fixture images/manifests were removed after the test. Its source remains reproducible in `app/src/androidTest/`. A separate read-only instrumentation mode reads only the bounded model-label/slug diagnostic snapshot because BlueStacks `run-as` fails with a group-setting error. Neither mode exports credentials, account identifiers, authorization codes, callback URLs or tokens.

## Artifacts and limits

- Main APK: `artifacts/DFScanSkin-0.3.9-debug.apk`, 11,352,339 bytes, SHA-256 `9356661DEC84EBE6DA6929F095F341AEFB2510B124CEB39AB6FD05FBC1ABCD8C`.
- Test-only APK SHA-256: `8468F2AB3C4B489D5A5465C22E682BFA676DE91A4AC03311F671442050B6D5D4`.
- JUnit/native evidence: `docs/evidence/2026-10-28-auth-model/`.

This accepts the observed browser/account continuity, live model resolution and a basic synthetic-image request. T008/G1 remains PARTIAL: real marketplace screenshot accuracy, expiry refresh, failure/recovery and remaining runbook gates are not all verified. The game, capture/navigation, batch matching, Telegram and 30-minute scheduler are not complete. The current APK still omits automatic game control/capture.

The Windows native UI bridge was checked again and still reports `native pipe is unavailable`. No game actions, game ADB inspection or protection changes were performed. The next real-market setup requires the game logged in on the Android 11 instance; that user input is pending.
