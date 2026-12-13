# Temporary 25k price alert test

User requested one real market test with the default alert threshold increased from 4k (briefly 10k) to 25k. Keep default daily-report threshold at 8k, independently, and retain the special thresholds. Do not restore the temporary setting until requested.

| Codes | Alert, strict less than | Report, strict less than |
| --- | ---: | ---: |
| VECTOR | 3,000 | 6,000 |
| M7 | 8,000 | 15,000 |
| CI19 | 6,000 | 12,000 |
| Other eleven codes | 25,000 | 8,000 |

All fourteen stable-code limits were queried on the deployed Android app and matched this table. Evidence: `.recon/skin-limit-test/effective-limits.json`.

## Corrections required for this test

- Collection must first apply only tier V before scanning rows. The user identified that `openCrateList` had omitted this step despite its old comment. The live filter dialog confirmed all tier boxes were unchecked. The corrected flow opens Collection FILTER, selects the orange tier-V checkbox, clears other selected tiers if any, confirms the checkbox state, then presses OK once. A retained tier-V selection is preserved instead of toggled off. Evidence: `.recon/skin-limit-test/collection_filter.png`, `tier_v_selected.png`, and `tier_v_list.png`. Earlier 14/14 results establish visited codes but do not certify that this collection filter was applied.
- Resolve stable weapon codes directly in SkinLimits. The old numeric-template name map did not contain those keys and silently lost special limits. Numeric legacy keys still resolve through their existing names; configured per-name overrides retain priority.
- Read candidates below `max(alertLimit, reportLimit)` and evaluate report/alert separately. A normal skin priced at 19,999 is eligible for the 25k alert and excluded from the 8k report.
- MarketPriceOCR isolates and tightly normalizes every digit. The selected-card white border used to overwhelm the price text band, and the second-column right bound cropped the end of the number. Unknown digit classifications reject the price instead of deleting digits. TimerOCR is unchanged.
- MarketGradeOCR reads only the final letter in the grade badge, using four labelled real-image assets. The legacy learned template labels misreported a visible S as B. Source crops for the four assets are recorded by `.recon/prepare_grade_samples.py`.
- Listing identity ignores weapon artwork below the name. ASVAL's white weapon model entered the old lower strip region and reduced the name match; limiting the signature to the text row fixes the captured failure without lowering the acceptance threshold. After one PURCHASE tap, the scanner waits up to ten seconds for a recognizable loaded listing instead of taking one fixed-delay frame.
- A focus redraw changed VECTOR's text raster from 18 to 19 px and produced similarity 0.9567, while all three neighbouring rows stayed unchanged. The focus confirmation now requires a matching white border, expected row geometry, similarity at least 0.94 and at least two unchanged neighbouring row anchors; strict stable-frame matching remains 0.965. The selected row alone is insufficient to accept a moved window.

## Validation

On-device OCR checks use the exact retained failing screenshots. Confirmed price arrays include MK4 `22,222 / 69,696 / blank / 33,333 / blank / blank`, AKM `19,999`, and ASVAL `13,999`, with empty listings left unreadable. Grade checks confirm selected A and S plus right-column B. Evidence: `.recon/skin-limit-test/android-price-regression.json`.

Three attempts were stopped when review exposed price omission, a wrong grade, and the ASVAL name-strip issue; no Telegram alerts were sent from those attempts. Android regression subsequently recognized all 28 listing images from both prior successful full passes, five newer listings, and the captured ASVAL failure image. Price and grade regressions also passed again. Evidence: `.recon/skin-limit-test/android-listing-identity-regression.json`. Subsequent complete-run and delivery results are recorded below after observation.

## Reviewing and sending

The earlier test below used review mode, retained candidate images, and released the reviewed batch after the scan. The user correctly pointed out that this did not validate the immediate-delivery requirement. That deferred price-alert command and implementation have now been removed.

Production `skin_scan` runs with `review=false` by default. On each listing, it checks candidate identity against that same filtered image, evaluates strict thresholds, and calls `SkinAlertDelivery.send` synchronously before report I/O, BACK or selecting the next skin. Each result includes start/end timestamps and progress N/14 in `alert_events.jsonl`. Report-only candidates must not send, and alert-only candidates must not enter the report. Diagnostic `review=true` does not send or record the report and is not a production-delivery test.

The user explicitly authorized testing Telegram alerts. Check each candidate image and compare its title, rarity, grade and price before releasing the retained run to the existing configured Telegram destination.

## Completed Tier-V run and delivery

Run `1794172679611` applied Collection FILTER -> only tier V -> OK automatically before scanning. The retained checkbox evidence is `.recon/skin-limit-test/automatic_collection_tier_v.png`; the run summary explicitly records `collectionTierVApplied=true`.

- Completed 14 distinct target codes, opened 14 listings, zero duplicate openings, skipped 21 repeated visible rows, elapsed 435,534 ms (7.3 minutes).
- Actual Tier-V list order differed from the unfiltered list (AUG before CI19, QBZ95 before K416). Names came from opened listings; ordinal positions were not used as identities.
- One eligible candidate: MK4 / Elite C / 6,500. The exact retained image was visually checked, and its hash was checked against the on-device image before release.
- Telegram delivery to the existing configured chat `-5398536045` confirmed one successful send, zero prior-send skips, and zero ineligible sends. Evidence: `.recon/skin-limit-test/tier-v-complete/alert_delivery.json`.
- Report storage gained exactly one matching entry `acc2 / MK4 / 6500 / C`, because 6,500 < 8,000. The rendered report shows `MK4 — Elite C: 6.5k`. Stable code keys now display directly instead of the legacy `Skin #MK4` placeholder.
- No second game scan was performed to send the reviewed candidate. The local review run captures and evaluates; the shared sender releases its reviewed result and writes only report-eligible entries.

The complete evidence folder is `.recon/skin-limit-test/tier-v-complete/`, including summary, per-cell observations, candidate image, visual-review hash, delivery receipt and report before/after snapshots. No new listing in the final complete run fell between 8k and 25k; that interval's alert-only decision was observed earlier for AKM 19,999 and the price reader was checked on actual 13,999/19,999/22,222 images, but it is not claimed as an additional Telegram delivery from this final run.

The final APK built and installed successfully. Default alert remains temporarily 25k, default report 8k, with special thresholds unchanged. Engine is stopped, and skin/forge automatic schedules remain off. Do not restore the temporary alert threshold until the user requests it.
