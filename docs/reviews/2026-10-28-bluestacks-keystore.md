# BlueStacks OAuth readback failure and Android 11 validation

## Root cause established

The 0.3.6/code10 package on the existing BlueStacks instance reproduced the post-callback failure. The prior `active_profile_index_write_started` marker enclosed both index persistence and the following `SecretStore.read()`, so the earlier claim that `AtomicFile` caused this failure was not supported. Changing index persistence alone did not fix it.

A native instrumentation probe uses only a synthetic credential, UUID-named test directory and a separate UUID-named Android Keystore alias. It does not access production OAuth records, open a browser, or make network requests. The same probe produced:

| Instance | Android / SDK | KeyInfo purposes | Result |
| --- | --- | --- | --- |
| Existing Pie64 | 9 / 28 | 1 (encrypt only) | FAIL at decrypt initialization: `InvalidKeyException` caused by `KeyStoreException`, `Incompatible purpose` |
| New Rvc64 | 11 / 30 | 3 (encrypt and decrypt) | PASS: encrypt/decrypt, synthetic credential replace/read, reconstructed store read, atomic index round trip |

The production key-generation request is encrypt OR decrypt (3); compiled bytecode was checked. The discrepancy is observed on this specific BlueStacks Android 9 instance, not a claim that all Android 9 devices are unsupported. Android's [documented AES-GCM example](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec) uses the same two key purposes.

## Version 0.3.7 / code 11

- `AndroidKeystoreCipher.verifyAvailable()` exercises encryption and decryption of random synthetic bytes with the same key alias used by credential storage.
- App initialization checks secure storage before reading the active index or profile. OAuth checks it before profile reads, pending registration, host identity, listener, browser, token exchange or credential replacement.
- An unavailable store produces `SecureStorageUnavailable` and an actionable Vietnamese message rather than another browser sign-in cycle.
- Existing production key aliases and encrypted records are retained. There is no plaintext or alternative billing fallback.
- Index-write and credential-readback log markers are now separate. Logs contain fixed stage names and exception class names only; read failures retain their cause inside the exception.

## Verification

`assembleDebug assembleDebugAndroidTest testDebugUnitTest` succeeded. The 113 unit tests have 0 failures, 0 errors and 0 skips. Two new regressions establish that a storage-preflight failure precedes OAuth side effects/profile reads and is shown on startup without setting authenticated state.

The final native runner also exercises the production preflight. On Android 11/API30 it returned `storage_test=PASS`, `synthetic_key_purposes=3`, `INSTRUMENTATION_CODE=-1`. The 0.3.7 app was installed, package version verified, and started with the normal disconnected account UI and no secure-storage error.

APK: `artifacts/DFScanSkin-0.3.7-debug.apk`, 11,352,339 bytes, SHA-256 `CFD253BA6D3FC939614C07E1C4B89AB8D64024975C011721D7DF6BF0B7991D91`.

Native test APK SHA-256: `3E80AE854E1F8C4AC49576C201923A07237BCAE5BCEFAB7C2D7399BBA2249FE1`.

Root reviewed Luna's independent code-path audit and final preflight review. No material correctness blocker was found; root applied and verified the edits. The test harness reports cleanup failures instead of masking the primary result.

## Outstanding

Real-account OAuth on the new Android 11 instance still requires the user's manual browser login. A native synthetic storage PASS does not prove account/profile restoration, live GPT 5.6 resolution, image inference, game capture/navigation, Telegram or scheduling. Those gates remain open. The reduced build still has no automatic game control/capture.
