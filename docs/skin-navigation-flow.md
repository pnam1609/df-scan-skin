# Skin scan and verification

Both modes use `skinScanManual()` -> `scanSkins()` in `FlowEngine.kt`.
There is no separate `verifyPass` or `scanPass` navigation algorithm.

## Modes

- `skin_scan`: normal scan; apply Elite/Displayed Only/Price ascending once for every newly opened skin, read prices and send each new eligible alert immediately while still on that skin's listing, before BACK or opening the next skin. Record report-eligible observations independently. Price order alone never bypasses the filters.
- `skin_scan verify_only=true`: use the same navigation and listing identity checks, skip filters/prices/ledger, and send the first-cell proof captured before filtering.
- `verify_skins`: compatibility alias for `skin_scan verify_only=true`.
- `review=true`: diagnostic capture only; suppress Telegram and ledger writes. This mode cannot validate the production requirement to send price alerts immediately.
- `verify_skips=true`: diagnostic comparison mode. Open would-be skipped rows and compare the predicted code to the listing code. These intentional duplicate openings validate the skip decisions; this flag is false in normal operation.

Example commands (using the project's Python runtime):

```text
python forge-bot/bridge_cli.py skin_scan
python forge-bot/bridge_cli.py skin_scan verify_only=true
python forge-bot/bridge_cli.py verify_skins review=true
python forge-bot/bridge_cli.py skin_scan verify_only=true review=true verify_skips=true
python forge-bot/bridge_cli.py verify_send run_id=<reviewed-run-id>
```

`verify_send` sends retained images only. It never drives the game or scans again.
It requires a complete verify-only review run and rejects runs already marked as sent.

Price alerts have no deferred batch-send command. The former `skin_alerts_send`/`sendReviewedRun` diagnostic path was removed after the user clarified that alerts must be delivered during the scan. `verify_send` remains only for archived verify proof images, not price alerts.

Normal scans record each candidate's send start, send finish, result and skin progress in `alert_events.jsonl` and the final run summary. `skin ALERT_RESULT ... result=SENT progress=N/14` must occur before `skin DONE` and before opening the next skin. Existing account/code/price deduplication is retained; an already delivered price produces `ALREADY_SENT` and no extra Telegram request.

## Navigation

1. Open Collection, apply FILTER -> only tier V -> OK, then drag toward the top until a completed drag no longer changes the list. Read the checkbox state before changing it so an already selected tier is retained.
2. Wait for the gesture callback and two settled list observations. Ignore animation in the large weapon preview.
3. Read real title rows and their text images, without deriving names from row indices or swipe counts.
4. Skip a row only when its code was carried from a completed row in the preceding window through confirmed image motion. Both the predicted Y position and the row text must agree; a global text match alone cannot skip a row.
5. For a new row, tap once and confirm its white selection border before pressing PURCHASE.
6. Confirm the actual code from the opened listing. Add the row image to the completed cache after the selected mode finishes successfully.
7. Drag a short distance and match at least two unique, ordered shared title rows to measure the actual movement. Carry completed identities only to rows at that measured offset.

Partially clipped rows are deferred until visible. Unknown or inconsistent navigation stops the run and retains a failure image; it does not infer a skin from the expected catalog order.

Text matching preserves antialias intensity so fractional scroll positions do not erase text pixels. The white selection border and changing weapon preview are excluded from the title signature. Settled/focus checks use a 0.965 similarity threshold. Motion matching uses 0.94 together with a 0.025 separation from alternatives, multiple consistent anchors and a maximum 4 px offset disagreement; this accommodates observed rasterization changes without using loose global identity matching.

## Evidence

Each run writes `files/skin_scan/<run-id>/summary.json` in the bridge app's external files directory. It contains the mode, completed codes, listing openings, duplicate openings, skipped rows, duration and outcome.

Review/verify runs additionally retain list windows, focused rows, full listings and first-cell proof images. Full scan reviews also retain the frames used for reading prices. Normal scheduled scans do not retain all diagnostic screenshots.

Keep skin and forge alarms disabled during manual verification. Installing an APK re-arms alarms through BootReceiver, so disable them again after installation.

## Device validation — 2026-11-09

Device: `bd0f2bac`, 2400 x 1080 landscape. Both complete runs below use the same navigation in `scanSkins`, with actual skipping enabled (`verify_skips=false`).

| Mode | Run ID | Completed | Listing opens | Duplicate opens | Skipped repeated rows | Duration |
| --- | --- | --- | --- | --- | --- | --- |
| Verify only, local review | 1794166887755 | 14/14 | 14 | 0 | 20 | 276,898 ms (4.6 min) |
| Scan with filters, local review | 1794167574569 | 14/14 | 14 | 0 | 20 | 445,996 ms (7.4 min) |

Local evidence is in `.recon/skin-navigation/verify-skip-pass/` and `.recon/skin-navigation/full-scan-pass/`. Each contains `summary.json` and the exact proof images. `proof_sheet.png` was visually checked against all fourteen code labels. The full scan also has fourteen post-filter screenshots and `filtered_toolbar_sheet.png`; all show `1 ITEMS FILTERED`, `Displayed Only`, and `Price ↑`.

The full scan's post-filter views had no listings, so this does not validate recognition or delivery of a real cheap-price alert. Review runs deliberately suppress ledger writes and Telegram requests.

During validation, a preserved shortcut skipped filters for M7 when two OCR prices happened to increase. That shortcut was removed; normal mode now applies filters for every new skin and verify-only mode skips the whole filter/price section. Interrupted filters check stop state between individual controls.

The final APK was built successfully and installed. Skin scanning and forge alarms were left off, with `running=false`. Automatic approval review initially blocked sending the photos. After the user explicitly approved the fourteen reviewed images of run `1794166887755` to Telegram chat `-5398536045`, their SHA-256 hashes and the configured destination were checked locally and one send request was issued. The app confirmed all fourteen sends, with fourteen individual delivery markers and the completed-run marker. No second send request was issued.

Later price-alert validation exposed the missing Collection tier filter. The corrected Tier-V run `1794172679611` completed all fourteen codes with fourteen openings, zero duplicates and twenty-one skipped rows in 7.3 minutes. The old successful runs above do not establish that Collection was filtered; the corrected run explicitly verifies and records tier V. See `docs/skin-price-alert-test-2026-11-09.md` for the actual alert and report evidence.

## Subsequent Tier-V timing correction

A later run reported by the user failed before any listing opened. Collection checkbox changes now wait for gesture completion and two consecutive observations of the requested state instead of one final screenshot after 250ms. Each checkbox is still tapped at most once; timeout does not retry a toggle. Narrow scheduling fixes also allow a configured skin account to be scheduled without forge timers, arm the schedule on `skin_on`, and record the scan timestamp only after 14/14. Kotlin compilation passed; these new corrections have not been installed or validated on the phone. See `docs/skin-tier-v-timing-and-autonomy.md` for the evidence limits and the on-device execution path.
