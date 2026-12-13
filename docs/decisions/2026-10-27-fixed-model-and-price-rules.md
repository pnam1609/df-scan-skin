# Fixed GPT-5.6 model and per-item price rules

**Date:** 2026-10-27  
**Status:** accepted user requirements; implementation and device verification remain incomplete.

## Model policy

The app always uses GPT-5.6. It has no model picker and no alternate-model or API-billing fallback. The selected account's live model catalog is consulted only to resolve the GPT-5.6 display designation to exactly one server-issued slug. If no unique resolution exists, inference is disabled. The user's report of successful ChatGPT app login and one image analysis returning six skins is user-reported evidence; it does not verify the server slug or the extracted names, variants, or prices.

## Price rules

The user will provide the active watchlist as JSON v1:

```json
{"version":1,"rules":[{"id":"m7-c","weapon":"M7","variant":"Superior | C","price":{"op":"LT","value":2500}},{"id":"m7-s","weapon":"M7","variant":"Superior | S","price":{"op":"LTE","value":10000}}]}
```

These entries are illustrative, not the active watchlist. There is no global `<5000` default. `LT` is strict and `LTE` includes equality. Weapon and full variant matching uses NFC and whitespace normalization (including internal whitespace), preserves case, and remains exact; no fuzzy match, grade substitution, or OCR-to-rule autofill. Observed price input defaults to nonnegative ASCII integers; zero is valid. Rule thresholds are positive long integers. Other price display formats require an explicitly enabled and verified format; do not guess locale or interpret `k` automatically.

## Removed auction-time behavior

Do not open listing details to seek timers. Do not extract, calculate, store, or display listing countdowns, auction deadlines, or opening times. Telegram does not include a timer-unavailable line. Capture timestamps and freshness checks remain required; the desired 30-minute cadence is neither freshness duration nor exact scheduling guarantee.

## Superseded requirements

This decision supersedes earlier draft requirements for a selectable model catalog, a global `<5000` rule, and listing timer/deadline extraction. The no-billing-fallback and no-locale-guessing constraints remain in force. Historical source text is preserved at [context-before-2026-10-27-requirement-update.md](../history/context-before-2026-10-27-requirement-update.md).
