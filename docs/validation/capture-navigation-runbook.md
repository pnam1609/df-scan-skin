# Capture and navigation validation runbook

Status: PREPARED, NOT EXECUTED. Use only on the user-provided target device and with explicit user action/consent. This runbook does not claim G2/G3 success.

## Before the trial

- Confirm the device profile and build record are complete; record device model, Android/API, game version, app build, date/time/timezone, orientation and operator.
- Confirm a user-started session, current game login, route inputs and a non-purchase scenario. Never include account secrets or Telegram tokens in evidence.
- Explain to the user that MediaProjection shows system consent and must be consented for each capture session. A prior grant/token is not assumed reusable.
- Confirm the app declares the appropriate foreground service type/permission for the chosen capture implementation. For target Android 14+, media projection requires the `mediaProjection` FGS type and its permission; request consent before starting the service and follow current official requirements.
- Keep screen-awake behavior scoped to a visible Activity while the user is actively observing/operating it. Do not treat it as an ability to wake or unlock a device.

## Capture trial (G2)

1. Start from an app-owned screen and record run ID/build/device.
2. Start a new MediaProjection flow and show system consent. Record accept or cancel; cancellation is BLOCKED, not a retry with stale state.
3. Use the projection instance for one `createVirtualDisplay()` session only. Android 14+ throws for reusing consent result/token or calling `createVirtualDisplay()` twice on one projection. A new capture session requires a new consent flow.
4. Navigate manually to a harmless listing state only after G0 evidence exists. Capture one or more real frames and record size, orientation, insets, readability and timestamp. Do not capture unrelated private content.
5. Exercise stop callback and resource release. Test user stop/revoke. On Android 15 QPR1 or later, observe the projection status bar chip and test that locking the device stops projection; verify callback/UI state and require fresh consent to resume.
6. Rotate/resize only if supported and record actual behavior. Use projection resize/surface update where applicable; do not silently reuse a consumed consent token.
7. Preserve evidence only with user approval. Record errors, partial frames and whether data was fresh or cached.

Stop conditions: consent denied/revoked, lock, projection stopped, unreadable/protected screen, unexpected sensitive content, device/game state mismatch, unknown screen or user request to stop. Stop capture, release resources, persist truthful status and do not attempt to circumvent the system/game behavior.

## Navigation calibration (G3)

1. Use the supplied UI calibration evidence to identify the starting screen; if the live screen differs, stop.
2. Observe each screen before acting. Perform one user-approved navigation action; obtain a fresh observation after transition.
3. Verify target item, filter, ascending sort and settled results from visible evidence. Distinguish loading from empty and cached from demonstrably refreshed data.
4. Record screenshot/frame reference, action method, before/after state and timing for each step. Never chain unverified coordinates.
5. Verify bounded scroll/pagination coverage. A stop at threshold is valid only after global ascending order/no pinned exceptions are established; otherwise mark coverage partial.
6. Exit via Home or DFScanSkin dashboard when available. Do not force-stop Delta Force. Do not close DFScanSkin while capture handoff, analysis or notification is pending.

## 30-minute recurring session trial (G4; only after T015)

- Treat 30 minutes as a desired start-to-start cadence within a valid user-started session, not a promise under sleep/Doze/OEM restrictions.
- Record `scheduledAt`, `actualStartedAt`, monotonic elapsed time and boot/session identifier for each slot.
- Keep one navigation/capture lock. If previous run remains active, skip the busy slot; do not overlap or execute a catch-up burst. Start Now must not create a second schedule; Stop prevents future work and cancels current work where possible.
- Test leave-game behavior and capture projection lifecycle; consent may be required again. A retained projection or image is not proof the next slot succeeded.
- Ordinary WorkManager periodic work has a 15-minute minimum repeat interval, but actual execution is inexact and affected by constraints/system optimization; it is suitable for deferrable background work, not exact interactive game navigation.
- Record at least three consecutive target slots before claiming pilot cadence. Include drift, duration, skipped/busy slots, lock/reboot/process death, network and battery/thermal conditions. If user action is required, report assisted operation and G4 not passed for unattended full-auto.

## FGS / background rules to verify against target API

- Android 14+ requires foreground service types and corresponding permissions. Media projection has a dedicated type; check current requirements for the actual target SDK and app distribution.
- Background Activity Launch restrictions mean a scheduler/service should not assume it can bring the game/app UI forward automatically. Keep navigation user initiated unless a current documented exception has been proven applicable.
- Do not launch a media projection foreground service from `BOOT_COMPLETED` on Android 15+ targets; do not promise restart capture after reboot.
- A game becoming backgrounded is not permission to force-stop it. Return to Home/dashboard. Do not automatically stop DFScanSkin while its own work remains pending.

## Evidence record

| Field | Value |
|---|---|
| Gate / run ID | TBD |
| Date/time/timezone | TBD |
| Device / Android API / game build / app build | TBD |
| Consent accepted/cancelled and session identifier | TBD |
| Projection dimensions/orientation and screen readability | TBD |
| Stop/revoke/lock behavior and callback observed | TBD |
| Navigation states, actions and evidence frame refs | TBD |
| Scheduled/actual slot times, drift and skip reasons | TBD |
| Outcome and limits | NOT_RUN until executed |
| Reviewer | /root pending |

## Official Android references (accessed 2026-10-27)

- [Media projection](https://developer.android.com/media/grow/media-projection) — consent per session, single-use token/display, callback cleanup, Android 15 QPR1 status chip and lock auto-stop.
- [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) — mediaProjection type, permission and runtime prerequisites; Android 15 boot receiver restriction.
- [Android 14 foreground service type requirements](https://developer.android.com/about/versions/14/changes/fgs-types-required) — declare relevant service type/permission.
- [WorkManager: define work requests](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work) — periodic minimum and inexact execution.
- [Background Activity Launch restrictions](https://developer.android.com/guide/components/activities/secure-bal) — activity start restrictions and documented exceptions.
- [Keep screen on](https://developer.android.com/develop/background-work/background-tasks/awake/screen-on) — screen-on behavior is attached to a visible activity/window, not an unlock/wake guarantee.

Context references: `context.md` §§4–5, 9–10, 14, 17–20. This runbook was prepared from documentation only; no test evidence exists yet. Leader review pending.
