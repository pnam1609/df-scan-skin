# Own-app capture retest — 0.2.1

Date: 2026-10-27, Asia/Saigon. Device: POCO F3, Android13/API33. Package metadata independently confirms DFScanSkin versionName0.2.1/versionCode3. The user reports accepting the Android capture prompt and seeing “Đã lưu đủ hai ảnh”. Root then read only the two capture manifests and image checksums from DFScanSkin's private debug storage; no image contents, credentials, unrelated app content or game runtime were read.

| Field | First frame | Second frame |
|---|---|---|
| Capture ID | 0b03d40c-54fc-4d78-97a5-5ea81fff8f89 | 923b0fb8-3662-45e0-907d-3264d2c579f8 |
| State | COMPLETE | COMPLETE |
| Source/page | media_projection / app_owned_capture_proof | media_projection / app_owned_capture_proof |
| Dimensions | 1080x2320 | 1080x2320 |
| Orientation | 0 degrees | 0 degrees |
| Captured UTC | 2026-10-27T15:10:21.659302Z | 2026-10-27T15:10:21.667484Z |
| Elapsed realtime ms | 8958782 | 8958789 |
| Image bytes | 370785 | 390905 |
| SHA-256 | 351bdc1f4e7e11b3c6d30597c85c69ae10c1158e3d07ac09ad1e1996fa76a66b | 3e7023d44db57afe212dbcb2c68fcc3f4534eab5152965f03af7f825bf32d7ba |

Both manifests reference the other capture ID and the same run/viewport `c24be218-8ed0-4655-82a7-066f01eb01a3`. The two image SHA-256 values computed on-device matched the manifests. The 7ms elapsed difference establishes separate acquisitions in this run; different hashes are not a requirement for a stable scene. A post-run activity-service query showed no DFScanSkin capture ServiceRecord.

Outcome: own-app startup and committed-pair metadata/integrity retest PASS. This closes the observed 0.2.0 constructor crash for this trial. Pixel readability, game capture, rotation, lock, revoke, cancellation, repeated-session resource behavior and Android14+/15 lifecycle behavior were not verified. No game G2 or navigation G3 pass is inferred. Current G2 is PARTIAL for own-app capture; game capture remains NOT_RUN.

Next: user-started local game-capture diagnostic with a verified foreground observer, fresh projection consent and explicit local-only calibration scope. No AI upload from unclassified game screens; no navigation/purchase action, ADB game runtime or hidden permission changes.

## Visual inspection of the first own-app frame

Root copied the first app-owned capture to a local temporary file using the app's debug identity and verified its SHA-256 before viewing it. The PNG is visibly readable, upright and free of row-stride corruption/blank-frame failure; it shows DFScanSkin's own status/capture UI. The image remains outside repository/Telegram artifacts. Only the first frame was visually inspected; both frames' metadata and checksums were checked. This is not game-screen quality evidence.

The visible UI also reports that the fixed GPT5.6 resolver found no exact catalog match. The user reiterates that the earlier successful picker displayed GPT5.6. Actual live slug/display spelling has not been independently collected; no alternate model is selected. A new best-effort bounded catalog diagnostic records only returned visible slug/display labels and UTC time, never tokens, account identity, headers or request bodies, for the next app update. The resolver will stay fixed until that evidence is reviewed.
