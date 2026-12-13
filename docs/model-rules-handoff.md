# Fixed model and listing-rule handoff

This stage implements two independent boundaries: exact fixed-model resolution for image inference, and strict local rule matching over same-row observations. The sample JSON is illustrative only; it is not installed as a default watchlist.

## Model policy

`ModelRepository.listModels(profileId)` continues to fetch the selected account's live catalog. `resolveFixedModel(profileId)` evaluates that fresh list and returns `FixedModelResolution(model, error)`. It selects only one catalog entry whose display name, after removing ASCII hyphens and whitespace and comparing case-insensitively, is exactly `GPT5.6`. It does not match `GPT-5.6 Pro`, dated names, aliases, or related variants. The server-provided slug is returned unchanged for the Responses request. Zero matches returns `MISSING`, multiple normalized matches returns `AMBIGUOUS`, and missing subscription entitlement returns `NOT_ENTITLED`.

`SingleImageAnalysisClient.analyze(profileId, captureId)` does not accept a model from the caller. It resolves the fixed model itself against the current live catalog and uses only that returned slug. A missing or ambiguous selection throws `FixedModelUnavailable` before inference. Existing account-token acquisition and live catalog entitlement checks remain in this path; there is no hard-coded slug or fallback.

UI integration should replace the model picker with fixed model status: call the same resolver, show “GPT 5.6” when resolved, otherwise show a clear unavailable/ambiguous/entitlement message, disable analysis, and remove caller-supplied model slug from analysis actions. Retain profile-specific live catalog loading. Keep model catalog errors visible. Do not select a nearby model to recover.

## Extraction schema version 2

The prompt requests only observations per listing row, and parser rejects any schema version other than 2 or any unknown/missing key. The exact contract is:

```json
{
  "schemaVersion": 2,
  "rows": [
    {
      "bounds": null,
      "weaponName": null,
      "skinVariant": null,
      "tierLabel": null,
      "priceText": null
    }
  ]
}
```

Each non-null text observation has exactly `rawText` and `interpretationHint`; the latter may be null. The model must preserve visible text, keep fields associated with the same row, and keep the full visible variant including its grade suffix. `tierLabel` is an additional observed field and is never filled from rule configuration. If the UI exposes the base variant and grade separately, an integrating adapter may combine them only from that same row when verified; this parser/matcher does not guess or combine them. Currency, auction timers/countdowns/deadlines, listing IDs, and open-time extraction are removed.

## Rule JSON and matching

`ListingRuleRepository.parseRules(json)` accepts only version 1 with exact object keys. It rejects unknown versions/fields/operators, noninteger or nonpositive bounds, duplicate IDs, and duplicate normalized weapon+variant pairs as a whole. Identity normalization is Unicode NFC, trim, and collapse repeated whitespace to one space; it preserves letter case and all punctuation, including `|` and grade letters. The composite identity is a structured `(weapon, variant)` pair, not a delimiter-concatenated string. Matching is exact and case-sensitive after normalization. No fuzzy alias, grade inference, or `interpretationHint` matching occurs.

`ListingRuleMatcher.evaluate(ruleSet, extractedListing, priceDisplayFormat)` returns `MATCH`, `NO_MATCH`, or `NEEDS_RECHECK`; it never sends Telegram. The format argument defaults to `UNFORMATTED_INTEGER`; only ASCII digits are parsed by default. Callers may explicitly pass `VERIFIED_GROUPED_COMMA` or `VERIFIED_GROUPED_DOT` after validating the actual UI format. These modes accept strictly grouped thousands only (for example `20,500` or `20.500`) and parse the whole number: `20.500` becomes 20500 only in dot mode, never 2050. The modes do not infer locale or currency. Invalid grouping such as `2,50`, decimal notation, signs, abbreviations, mixed separators, and overflow remain `NEEDS_RECHECK`. Thresholds use exact `LT` or `LTE` semantics.

The example uses M7 `Superior | C` `< 2500` and M7 `Superior | S` `<= 10000`. These are examples only; app integration must not treat them as an active watchlist without user-provided rules.

## Merge notes

Owned implementation files are `ModelRepository.kt`, `SingleImageAnalysisClient.kt`, their two data/ai test files, `ListingRules.kt`, `ListingRulesTest.kt`, and the illustrative JSON/handoff docs. UI/composition changes are deliberately outside this stage.

The following call paths need root integration because `analyze` no longer takes a slug and `SelectedModelUnavailable` becomes `FixedModelUnavailable`: `AuthProbeState.kt` must remove `selectedModelSlug` from analysis invocation and resolve/show fixed availability; `MainActivity.kt` must remove the model picker/selection flow and timer display. Keep other profile, capture, and analysis error handling intact. The returned `SingleImageAnalysisResult.modelSlug` is the live catalog slug for diagnostics, not the display-name alias.
