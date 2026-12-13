# Acceptance matrix — scan data and notification

**Date:** 2026-10-27. Criteria only: an integrated source build and unit-test result are recorded in the project context; no G0–G5 device gate has been established by this matrix. Related: [scan-data-notification contract](../contracts/scan-data-notification.md).

Evidence classes: **Pure contract** = deterministic unit/contract tests with explicit inputs and fake clock/storage/transport. **Fixture/UI** = reviewed screenshots/video from actual UI. **Runtime/device** = newly executed build on recorded device with correlated evidence. Pure tests do not establish UI semantics or G0–G5.

| ID | Behavior | Pure contract evidence | UI/device evidence | Acceptance / failure meaning |
|---|---|---|---|---|
| D01 | Versioned records | Round-trip, required-field and unknown policy | Compare extraction to source captures | Malformed record rejected/quarantined |
| D02 | Row association | Multi-row fixture; ambiguity suppresses match | Annotated actual rows with different values | Cross-row mixing fails; ambiguity => recheck |
| D03 | Paired capture | Require two CaptureProvider invocations, distinct capture IDs and capture timestamps before batch seal | Verify capture provider recorded two calls for the viewport; equal content hash is acceptable for stable pixels | Two uploads/copies of one capture are not two capture operations; different hashes are not required |
| D04 | Time basis | Fake clock asserts per-image UTC+elapsed+boot ID | Device timestamp/boot diagnostics | Cross-boot monotonic math forbidden |
| D05 | Configured rule boundary | LT/LTE below, equal and above boundary; integer overflow/rejection | User JSON is explicit per weapon/full variant | Comparator behavior follows only configured `op`; no global threshold or sample rule is active |
| D06 | Price parsing | ASCII integer only by default; nonnegative, zero valid; reject decimal/separators/signs/`k`; test opt-in verified format separately | Actual UI establishes a display format before explicit opt-in | No locale guessing, value repair, or price copied from rule; thresholds remain positive long integers |
| D07 | Identity fields | NFC and whitespace normalization incl. internal whitespace, preserve case; exact full variant incl. C/S; no fuzzy/grade substitution | Reviewed full visible variant | Match only exact normalized weapon and variant; tier is not a substitute |
| D08 | Refresh/cache | Distinguish fresh/cache/unknown | Repeat refresh experiment | Capture timestamp alone insufficient |
| D09 | Sort/pages | Incomplete => PARTIAL; guard early stop | Observe global sort, pins, boundaries | Page-local order cannot justify early stop |
| D10 | Empty/loading/error | Distinct state cases | Actual empty/loading/error examples | Loading/unknown/error != empty |
| D11 | Coverage | Missing viewport/budget => PARTIAL | Correlated traversal and manifest | Partial never yields no-match |
| D12 | Removed auction timer behavior | No timer extraction, calculation, storage, detail click, or timer-unavailable text | Review action trace and Telegram formatter | No listing countdown/deadline/open-time requirements remain |
| D13 | Capture freshness | Fake-clock freshness budget and uncertain clock transitions | Correlated capture-to-send timing and boot/clock evidence | Stale or uncertain capture cannot trigger an alert; 30-minute cadence is not the freshness budget |
| D14 | Clock/reboot | Simulate clock jump and boot change | Safe device clock/reboot run if feasible | Uncertain clock forces freshness recheck; no event-time math |
| D15 | Stable-ID dedupe | Dedupe scoped verified ID | Repeated UI proves stability | Use only after ID verified |
| D16 | No-ID grouping | Row/hash change alone not identity; grouping uses exact weapon/variant/price and retains ambiguity | Repeated observations incl. similar items | Best effort; no perfect identity claim |
| D17 | Partial disappearance | Partial absence leaves unknown | Intentionally incomplete run | Do not mark sold/deleted |
| D18 | Durable outbox | Persist-before-send and crash transitions | Kill around request/response | Uncertain SENDING => DELIVERY_UNKNOWN |
| D19 | Rate limit | Fake 429 honors retry_after and bounds | Controlled transport if safe | No premature/infinite retries |
| D20 | Send rendering | Formatter includes verified weapon, exact variant, price and observation time | Correlated capture/analysis/send times | No timer/deadline or timer-unavailable line |
| D21 | Ambiguous send | Accepted-then-timeout fixture | Safe fault run if feasible | No exactly-once claim/retry unknown |
| D22 | Text/no purchase | Formatter/action interface review | Runtime action trace and Telegram text | Text only; no purchase actions |
| D23 | Secret handling | Sentinel secret/log tests | Redacted log/package inspection | No credentials in logs/artifact |
| G0 | Device inputs | N/A | Device/game profile and UI evidence | Missing remains blocker |
| G3 | Navigation | Unit test cannot pass gate | Repeated verified route and screen checks | Unknown screen stops safely |
| G4 | Cadence | Scheduler arithmetic only | Three consecutive target 30m cycles; actual times/drift/lifecycle | Device-specific only; no overlap/catch-up |
| G5 | Notification | Fake outbox only | Fresh capture, sealed batch, leave DF, then analysis and Telegram with correlated IDs | Verify ordering, content/freshness/dedupe/recovery |
| T020 | Pilot | Build metadata checks | Accepted G4/G5 plus install/start/stop/recovery | Only then label pilot |

## Device evidence record
Record model, Android, game, app revision/build, navigation profile, date/timezone, permissions/network, run/capture/alert IDs, intended/visited viewports, paired capture operation IDs, coverage, extraction validation, match reason, outbox attempts, Telegram message_id if confirmed, and redacted logs. Keep credentials/private captures out of source control and routine logs.

## Non-equivalence
- Unit pass does not verify visible labels, price display format, refresh, sort or listing identity.
- Fixture review does not prove navigation reliability or cadence.
- No matches in partial sample is not a negative result.
- Successful send does not prove exactly-once delivery.
- Device pass is scoped to tested device/build/account and observed coverage.
- These docs do not pass G0–G5 or establish APK, bot, account or runtime setup.
