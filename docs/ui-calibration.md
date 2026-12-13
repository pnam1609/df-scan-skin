# UI calibration record

Status: NOT_RUN / WAITING_INPUT. There is no device capture, game screenshot or video in the project baseline. No coordinates, selectors, package identifier or screen anchors are inferred here.

## Inputs required

- Device model, Android/API, resolution/density, orientation and game build.
- User-provided, privacy-reviewed video/screenshots showing the route from game entry to market, selected item, filter/type, ascending sort, loaded list, scrolling/pagination, empty/loading states, and exit/return.
- Watchlist and verified labels, price/currency format and timer semantics.

## Route evidence ledger

| Step | Preconditions | Observed screen/label | Action observed | Expected verification | Evidence frame/time | Repeat result |
|---|---|---|---|---|---|---|
| 1 | Unknown | Not supplied | Not run | Identify game/home state | — | — |
| 2 | Unknown | Not supplied | Not run | Identify market entry | — | — |
| 3 | Unknown | Not supplied | Not run | Verify target item and filter | — | — |
| 4 | Unknown | Not supplied | Not run | Verify sort and loaded listing rows | — | — |
| 5 | Unknown | Not supplied | Not run | Record scroll/end-of-list evidence | — | — |
| 6 | Unknown | Not supplied | Not run | Exit game to DFScanSkin/Home without force-stop | — | — |

## Calibration rules

1. Establish screen identity and visible state before each action; verify state after it. Unknown screen, popup, login, mismatch, loading or stale state stops the route and requests recovery.
2. Do not use blind coordinate chains. Any device-specific anchor/coordinate must be measured from supplied/live evidence and versioned with device, display and game build.
3. Distinguish loading from a genuinely empty result; verify filter/sort application, not just the tap.
4. Record scroll count and observed pagination/end-of-list cue. A viewport is not proof of whole-market coverage.
5. Keep route strictly read-only with respect to purchasing; no buy/confirm action.
6. AccessibilityService use requires separate suitability/policy evaluation and must not be described as game-approved.
7. Leaving game means Home or DFScanSkin dashboard where available; it does not mean force-stopping Delta Force. Keep DFScanSkin alive until capture/analysis/notification work is safely handed off.

## Calibration outcome

G3: NOT_RUN. No UI has been observed. Update only from actual evidence. Context: `context.md` §§4–5, 10, 17–18. Leader review pending.
