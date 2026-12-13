# T013 opportunity assessment checkpoint — 2026-10-28

## Implemented

- Each observation keeps the exact extraction row, capture ID, image hash, row index, viewport, run/watch IDs and original capture timestamps together.
- A candidate is suppressed as `NEEDS_RECHECK` when rules are absent, market results are unverified, refresh evidence is cached/unknown, capture source is unknown/imported, or freshness is stale/uncertain.
- Freshness uses elapsed realtime only for the same boot. Across boots it uses UTC only when the caller supplies a trusted-clock result. The maximum age is explicit input; no 30-minute or auction-timer assumption is introduced.
- Approximate groups use normalized weapon, exact full variant and strict parsed price. They keep every observation ID/time, preserve C/S, mark repeated matching rows in one capture ambiguous, and do not claim stable listing identity or infer that a missing row sold.

The accepted future market-capture source is the app-owned value `GAME_MARKET_CAPTURE`. The current capture implementation does not emit that source and cannot set verified market-screen/refresh evidence. Own-app MediaProjection and imported screenshots therefore cannot become live-market opportunities through this assessment path.

## Review and tests

GPT-6 Luna reviewed the code and the follow-up hardening; no blocking issue was found. The review noted that if observations are later persisted/reconstructed, capture-source provenance must also be retained and validated rather than trusting restored decision flags.

Leader ran the complete `gradlew.bat testDebugUnitTest --console=plain` suite: **146 passed, 0 failed, 0 errors, 0 skipped**. The new T013 test class contributes 15 cases. No APK assembly or real-market analysis was performed after these changes.

## Acceptance still open

- T004 still lacks the user's JSON rules and reviewed market UI captures; user only confirmed that Delta Force Garena is installed and signed in on BlueStacks Android 11.
- No actual price display format, refresh behavior, pagination, or capture-time provenance has been verified.
- T012 remains in progress; the batch coordinator is not wired to opportunity persistence or notification delivery.
- The native computer-use bridge cannot inspect or operate the BlueStacks game UI in this session.

T013 remains **IN_PROGRESS**. The pure assessment/grouping core is implemented and tested; device-backed inputs and end-to-end persistence are not.
