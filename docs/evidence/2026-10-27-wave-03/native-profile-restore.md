# Native encrypted-profile restore evidence — 2026-10-27

Scope: OAuth credential restoration after application process crashes and APK update on POCOF3 / Android13, not device reboot or power-loss durability.

The capture PNG from DFScanSkin0.2.1/code3 shows the app's restored identity and plan-use badges. Root inspected the owning initialization path: DFScanSkinAppGraph constructs EncryptedSecretStore with AndroidKeystoreCipher; AuthProbeState.initialize reads the active profile and encrypted record, and sets these badges from that returned CredentialSet. No credential values are hard-coded into the screen.

Root read only credential-file metadata: one app-private mode600 encrypted record, 3816bytes, modified2026-10-27 21:21 local. That modification predates the independently logged process crashes at22:05/22:06 and the0.2.1 capture at22:10. The installed package version3 was checked. This correlates a previously stored encrypted profile with successful app initialization after the later process deaths/update. No token, ciphertext, profile filename/ID, identity claim or key material was copied to the host.

Outcome: native OAuth encrypted-profile restore across these app process restarts/update PASS on this device. It is not proof of a live model entitlement or correct GPT5.6 resolution; the current catalog-name discrepancy remains open. Device reboot, storage power loss, new Telegram credential alias/runtime setup and complete account cancellation/recovery are separate integration checks.

T011 core evidence also includes the focused29 storage JVM tests (AES-GCM test cipher, manifests/atomic replacement, retention/ownership/secret separation) and the complete92-test Android build. Root accepts the storage-component scope; actual Telegram delivery, capacity admission policy for whole scan runs and higher-level OAuth index recovery remain T014/T015/T018 work.
