# Telegram outbox implementation checkpoint — 2026-10-28

## Scope reviewed

Leader implemented the Telegram credential/configuration store, fixed-text test sender, HTTPS text transport, atomic outbox snapshot store, and delivery state machine in `app/src/main/java/vn/dfscanskin/app/data/telegram/`. Unit coverage is in `app/src/test/java/vn/dfscanskin/app/data/telegram/`.

The current retry follow-up retained Telegram `retry_after` values above `Int.MAX_VALUE` as `Long`. The clock used for scheduling is read after the transport returns, so request latency does not count against Telegram's wait. When `Instant.plusSeconds` cannot represent the resulting due time, the outbox persists the exact delay with no due timestamp. Its due check keeps the entry in `NotDue`, and configuration updates cannot bypass that wait. Cancellation remains available.

## Review and verification

GPT-6 Luna reviewed the retry transport/outbox path and found no blocking defect in the retry behavior. It confirmed the behavior above and noted that delays outside `Instant` range remain not due until canceled. The review also identified integration gaps: there is no production caller/composition for the repository, sender or transport; no app startup path invokes uncertain-send recovery; and no UI proves explicit user action for a test send. The evidence source's contract says it resolves the current rule, but no implementation currently re-evaluates observations against the current JSON rule. These gaps keep T014 in progress.

Leader ran:

```text
gradlew.bat testDebugUnitTest --console=plain
BUILD SUCCESSFUL
175 tests, 0 failures, 0 errors, 0 skipped
```

The XML report directory is `app/build/test-results/testDebugUnitTest/`.

## Limits

- No production composition root, monitoring-session UI, or Telegram settings UI currently calls these components.
- The app does not yet produce verified `GAME_MARKET_CAPTURE` evidence, so no current game scan can create a deliverable opportunity.
- No real bot token/destination was configured and no Telegram message was sent.
- HTTP 5xx or network ambiguity is classified as `DELIVERY_UNKNOWN`; no automatic retry is attempted because the remote send may already have been accepted. No other definite transient response is currently classified for bounded backoff.
- A separate partial Telegram settings slice was added under T017. APK 0.4.0/code14 was rebuilt and opened on BlueStacks API 30; this was only an app-startup check. See [Telegram settings UI review](2026-10-28-telegram-settings-ui.md).
- T014 stays **IN_PROGRESS** pending integration with T015/T017 and the upstream capture/evidence dependencies.
