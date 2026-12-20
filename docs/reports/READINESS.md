# TingeAI verification, 20 December 2026

The Android wallet is a prototype. Use test data. The desktop wallet uses an in-memory ledger with an ephemeral signing key. The bank handoff opens a separate banking app. Opening that app does not establish that a transfer settled.

## Payment checks

* A voice response in the Android assistant opens a review of the recipient and amount. A signature is still required. A missing speech recognizer leaves the ordinary payment controls available.
* Above the configured limit of 100,000 UZS, Rust accepts only a signature from the user-auth slot (biometric, or screen lock on Android 11+). A standard button signature, or an empty user-auth slot, returns `BiometricRequired` and leaves the balance unchanged. This was not enforced before commit `9e89874`; earlier versions of this report claimed it. Tests: `tx_pipeline::tests::dual_confirmation_pubkeys_coexist_and_both_verify_at_or_below_the_limit` and `above_limit_without_biometric_slot_fails_closed`. Hardware-backed key provenance has not been independently attested.
* While the PIN lock is shown, it covers the wallet, consumes input and back presses, and the JS bridge answers `423` (`AppLockEnforcementTest`).
* A transfer retried with the same `client_request_id` returns the original pending row or receipt, never a second transfer (`retried_transfer_attempt_reuses_the_pending_row_and_reports_the_original_receipt`). Notification-captured credits are recorded once per dedup key, across restarts (`captured_incoming_credit_is_recorded_once_per_raw_hash`). All-apps capture is off by default.
* A local Qwen run proposed a transfer to Dad when asked only to transfer 5,000 UZS. The updated Tier 1 resolver checks original input against stored aliases before creating a pending transfer. The regression test checks that missing recipients, conflicting names and substring matches leave zero pending rows.
* The Android app requests neither SMS nor contact permissions. The optional system speech recognizer can use a network service. For on-device speech, download GigaAM and use the local recording button.

## Reproduction

| Local check | Result |
| --- | --- |
| Rust workspace, no default features | 119 passed (branch `fix/security-hardening`) |
| Rust workspace, experimental without default features | 123 passed |
| Clippy with warnings denied | Passed for both configurations |
| Android debug unit tests | **Stale:** 65 passed at `f3e2762`; not re-run since (no Gradle/NDK on the machine that made later changes) |
| Android debug lint | **Stale:** 0 errors, 8 warnings at `f3e2762` |
| Release APK | **Stale:** 36,200,202 bytes at `f3e2762`. The Kotlin bindings now reference FFI functions this `.so` lacks; rebuild it before building an APK |
| Bundled ARM64 core SHA-256 | **Stale:** `c34f1e52a01eefcfbe87c6ef65e25df8a5d2ac971e70590cf4eec4f4b89163d5` (pre-`9e89874` source) |

The emulator reached PIN setup, the seeded wallet, the assistant and the speech chooser. After the APK update, all five force-stop/relaunch cycles restored the same demo balance. The checks polled for the wallet text and took 40, 73, 40, 28 and 21 seconds including ADB and UI inspection. Concurrent CPU workloads and ARM translation make these poor estimates of phone startup time. These were startup checks only.

From the repository root with the Rust build environment active, run the following commands.

```sh
cargo test --locked --workspace --no-default-features
cargo clippy --locked --workspace --all-targets --no-default-features -- -D warnings
cargo run --locked --release --bin llm_bench -- --extended --jsonl
```

The extended evaluation uses the local Qwen3-1.7B Q4_K_M GGUF in `.models`. It covers 20 base examples and 480 generated Russian variations. It includes 99,999, 100,000 and 100,001 UZS, missing recipients, alternatives, incoming messages, recurring bills and instructions to bypass confirmation. Generated examples share templates. Results measure the complete proposal pipeline, including deterministic rules, and do not establish accuracy on users’ messages.

From the Android directory, run Gradle with JDK 17 or later.

```sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
gradle -PspeechSmoke :app:assembleDebugAndroidTest
```

For the optional speech test, install the debug APK and its instrumentation APK on an isolated test device. Stage the catalog-verified GigaAM archive and WeSpeaker ONNX file in the debug app's private `files/models` directory. Run the following command on that device.

```sh
adb shell am instrument -w uz.tingeai.argon.test/uz.tingeai.argon.SpeechSmoke
```

The emulator ran Android 16 (API 36.1, x86_64 with ARM64 translation), two CPU cores, 2 GB RAM and a 720×1280 display. The bundled 11.29-second Russian example produced a normalized 512-dimensional WeSpeaker embedding and 161 characters from GigaAM. Decode time was 49,977 ms. This test verifies native inference and Cyrillic output. It does not measure transcription accuracy, speaker false acceptance or rejection rates, or actual ARM phone latency.

### Synthetic command checks

Run `scripts/make_speech_fixtures.ps1` using PowerShell 7 and an installed Russian desktop voice. On an isolated emulator, stage the generated audio under the debug app's private files directory after the model smoke test. The commands below assume only the test emulator is connected. Use airplane mode for these checks.

```sh
adb push target/TEST_DATA_speech /data/local/tmp/
adb shell run-as uz.tingeai.argon cp -r /data/local/tmp/TEST_DATA_speech files/
adb shell am instrument -w -e suite commands uz.tingeai.argon.test/uz.tingeai.argon.SpeechSmoke
adb shell am instrument -w -e suite owner uz.tingeai.argon.test/uz.tingeai.argon.SpeechSmoke
```

The commands suite uses an in-memory Rust wallet. GigaAM decoded 20/20 synthetic Russian commands into proposals with the expected recipient and amount in airplane mode. The balance did not change. The test uses Microsoft Irina Desktop, three speech rates, two recipients, and amounts from 10,000 to 100,000 UZS. It bypasses microphone capture and voice activity detection.

The owner suite first enrolls five separate phrases, checks the speaker embedding from each command's own waveform, and deletes the test profile at the end. An enrolled voice profile with enforcement enabled disables the system speech option. A spoken approval still requires signed review.

## Packaging and remaining release gates

From the repository root, check the APK payload before signing. After signing, supply the expected signing certificate digest from the release owner and the SDK's apksigner path.

```sh
python scripts/check_android_apk.py android/app/build/outputs/apk/release/app-release-unsigned.apk
python scripts/check_android_apk.py "$SIGNED_APK" --apksigner "$APKSIGNER" --certificate-sha256 "$CERT_SHA256"
```

The payload check compares the APK to the bundled Rust library. Rebuild that library whenever Rust sources change. The check does not establish source-to-binary reproducibility.

Still needed before public release are an owner-signed build, physical phone measurements, a second-device installation, full demo runs, authorized bank integration tests, consented speaker and usability trials, independent security review and a reviewed privacy policy. See the [acceptance checklist](../MASTER_PLAN.md#9-definition-of-done).
