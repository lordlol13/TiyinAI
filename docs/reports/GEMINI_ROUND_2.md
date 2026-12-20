# Gemini Round 2 Verification & Remediation Report

**Starting commit**: `91405a4` (`fix(wallet): restore recipient validation and extended evaluation on the integrated Android core`)  
**Working tree**: Preserved all Round 1 edits and untracked files (`chatgpt instruction.md`, `chatgpt instruction - round 2.md`, `crates/argon-core/tests/audit_regression_tests.rs`). No reset, clean, stash, stage, commit, push, signing, or publish performed.

---

## 1. Prevent Unwanted Payment Proposals Across All AI Paths

- **Reproduction**:
  - `parse_command_tier0_ru` rejected negations/questions/reported requests with a generic `CoreError::CommandNotUnderstood`.
  - `propose_command_cascade_ru` caught `Err(_)` and still passed those inputs into `tier1_infer`.
  - `propose_command_tier1_only_ru`, `resolve_tier1_result_ru`, `resolve_intent_to_proposal_ru`, `validate_tool_call_v1_ru`, `validate_tier1_intent_v2_ru`, and `ArgonCore::propose_command_ru` / `propose_command_with_llm_ru` only checked `has_prompt_injection_ru`, so a schema-valid transfer JSON matching an unambiguous contact (`Папа`) and amount could still create a `PendingTransaction`.
  - During Round 2 testing, `master_plan_phases_tests::test_f2_1_f2_5_llm_eval_dataset_and_tier0_baseline` caught a substring false positive (`"жене отправь полмиллиона"` matched `"не отправь"`).
- **Root Cause**: Missing shared, word-boundary classification separating refusals/negations, non-command payment mentions, and competing amounts from recoverable Tier-0 parse failures, plus missing defense-in-depth enforcement before model inference and before proposal creation from model output.
- **Fix**:
  - Added `parse_query_spend_tier0_ru`, `contains_phrase_on_word_boundary`, and public `check_blocked_payment_request_ru` in [ai_engine.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/src/ai_engine.rs).
  - Enforced `check_blocked_payment_request_ru` across:
    - `parse_command_tier0_ru`, `propose_command_cascade_ru` (before `tier1_infer`), `propose_command_tier1_only_ru` (before `infer_fn`), `resolve_tier1_result_ru`, `resolve_intent_to_proposal_ru` in [ai_engine.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/src/ai_engine.rs)
    - `ArgonCore::propose_command_ru` and `ArgonCore::propose_command_with_llm_ru` (before `infer_tier1_with_loaded_llm`) in [lib.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/src/lib.rs)
    - `validate_tool_call_v1_ru` (`TransferMoney`, `PayBill`) and `validate_tier1_intent_v2_ru` (`TRANSFER`, `PAY_BILL`) in [mod.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/src/llm/mod.rs)
  - Preserved balance queries, spend analytics, reminders (`schedule_bill_payment`), unrelated chat questions without amount/payment verb, and legitimate unfamiliar fallback commands.
- **Regression Tests & Results**:
  - Added `round2_schema_valid_mock_llm_cannot_propose_payment_for_blocked_or_non_command_inputs` in [audit_regression_tests.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/tests/audit_regression_tests.rs) with one unambiguous stored recipient (`Папа`), funded demo card (`50_000_000` tiyin), schema-valid tool & v2 mock JSON, inference call counters (`== 0` for blocked cases), positive control (`Переведи папе 50 000 сум` reaches `AWAITING_CONFIRMATION` once and requires ECDSA authorization before debiting), plus balance/reminder/chat preservation.
  - Result: **6/6** `audit_regression_tests` passed; **10/10** `master_plan_phases_tests` passed; **500/500** live `Qwen3-1.7B-Q4_K_M` extended benchmark passed (`auto_tx_delta=0`, `auto_bill_delta=0`).

---

## 2. True Transfer State & Retry Handling

- **Reproduction**:
  - Retries on `IN_FLIGHT` / `CONFIRMED` threw errors or returned `TRANSFER_HANDOFF`, while `PENDING_HANDOFF` retries implied a bank had opened.
  - `MainTransferScreen` and `MainTiyinChatScreen` did not distinguish `PROCESSING`, `PENDING_CONFIRMATION`, `NEEDS_BANK_PICKER`, `LAUNCH_FAILED`, `BANK_OPENED`, and retried `DEMO_EXECUTED`.
  - A delayed `confirm_payment` resolving after the user clicked `cancel_payment` could overwrite the cancelled state in chat.
- **Root Cause**: Non-uniform response fields between Android (`/api/transfer`, `/api/a2ui/action`), desktop (`argon_wallet_server.rs`), and React clients; `retriedTransferAction` did not group `CONFIRMED` with `IN_FLIGHT`; missing cancellation race guard on delayed confirm responses.
- **Changed Files**:
  - Android: [TiyinWebBridge.kt](file:///d:/программы/TingeAI/TingeAI/android/app/src/main/java/uz/tingeai/argon/ui/web/TiyinWebBridge.kt), [TransferRoutes.kt](file:///d:/программы/TingeAI/TingeAI/android/app/src/main/java/uz/tingeai/argon/ui/web/TransferRoutes.kt)
  - Desktop: [argon_wallet_server.rs](file:///d:/программы/TingeAI/TingeAI/crates/argon-core/src/bin/argon_wallet_server.rs) (kept desktop `kind: "EXECUTED"` for existing API test compatibility while adding canonical `transfer_state`)
  - Web SPA & i18n: [argonClient.ts](file:///d:/программы/TingeAI/TingeAI/ui/web/src/api/argonClient.ts), [ru.ts](file:///d:/программы/TingeAI/TingeAI/ui/web/src/i18n/ru.ts), [uz.ts](file:///d:/программы/TingeAI/TingeAI/ui/web/src/i18n/uz.ts), [TiyinMainApp.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/TiyinMainApp.tsx), [MainTransferScreen.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainTransferScreen.tsx), [MainTiyinChatScreen.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainTiyinChatScreen.tsx)
- **Canonical States**:
  - `CONFIRMED` / `IN_FLIGHT` (no launch evidence): `transfer_state: "PROCESSING"`, `bank_launched: false`, `settlement_verified: false`, `receipt: null`.
  - `PENDING_HANDOFF` after retry/restart: `transfer_state: "PENDING_CONFIRMATION"`, `bank_launched: false`, `settlement_verified: false`, `receipt: null`.
  - `SmartHandoffResult.NeedsBankPicker`: `transfer_state: "NEEDS_BANK_PICKER"`, `installed_banks`, `bank_launched: false`.
  - `SmartHandoffResult.Failed`: `kind: "TRANSFER_HANDOFF_FAILED"`, `transfer_state: "LAUNCH_FAILED"`, `bank_launched: false`, retry/cancel UI.
  - `SmartHandoffResult.LaunchedBankApp`: `transfer_state: "BANK_OPENED"`, `bank_launched: true`, `settlement_verified: false`.
  - Completed Demo transfer retried: `transfer_state: "DEMO_EXECUTED"`, `demo_mode: true`, `already_executed: true`, original `receipt`, no duplicate debit.
- **Regression Tests & Results**:
  - Android: `retriedTransfersReportTruePersistedStateWithoutDoubleDebitOrRelaunch` in [TiyinWebBridgeCharacterizationTest.kt](file:///d:/программы/TingeAI/TingeAI/android/app/src/test/java/uz/tingeai/argon/TiyinWebBridgeCharacterizationTest.kt) — **PASS** (`confirmTransfer` called 0 times on retries).
  - Web: [MainTransferScreen.flow.test.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainTransferScreen.flow.test.tsx) (4 tests), [MainTiyinChatScreen.flow.test.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainTiyinChatScreen.flow.test.tsx) (4 tests, including delayed confirm vs cancel race and denied native mic) — **PASS**.

---

## 3. Native Build Verification (`source-sha256` Fingerprint)

- **Reproduction**: `scripts/build-android-core.sh` and `scripts/check_core_source_hash.sh` hashed `git ls-tree -r HEAD`, so uncommitted Rust changes passed hash verification even when `libargon_core.so` was stale. On Windows Git Bash, `python3` also resolved to the Microsoft Store stub (exit code 49).
- **Root Cause**: Fingerprint derived from Git commit tree instead of working-tree build inputs; no interpreter probe before running `python3`.
- **Fix**:
  - Added [core_source_fingerprint.py](file:///d:/программы/TingeAI/TingeAI/scripts/core_source_fingerprint.py): deterministic SHA-256 over `Cargo.toml`, `Cargo.lock`, `crates/argon-core/Cargo.toml`, `uniffi.toml`, `build.rs`, and all files under `crates/argon-core/src/**` (sorted POSIX paths, length-prefixed, CRLF normalized to LF, ignores unrelated files and tests/docs/cache artifacts).
  - Updated [check_core_source_hash.sh](file:///d:/программы/TingeAI/TingeAI/scripts/check_core_source_hash.sh) and [build-android-core.sh](file:///d:/программы/TingeAI/TingeAI/scripts/build-android-core.sh) to probe `python3`/`python` with `import sys` and call `core_source_fingerprint.py`.
  - Added isolated fixture tests in [test_core_source_fingerprint.py](file:///d:/программы/TingeAI/TingeAI/scripts/test_core_source_fingerprint.py) (temporary directories only; never modifies repo sources).
  - Rebuilt and stripped ARM64 [libargon_core.so](file:///d:/программы/TingeAI/TingeAI/android/app/src/main/jniLibs/arm64-v8a/libargon_core.so) (`12,855,224` bytes) from the finalized working tree, updated [libargon_core.so.source-sha256](file:///d:/программы/TingeAI/TingeAI/android/app/src/main/jniLibs/arm64-v8a/libargon_core.so.source-sha256) with `core_source_fingerprint.py`, and verified `check_core_source_hash.sh`.
- **Results**:
  - `python scripts/test_core_source_fingerprint.py`: **6/6 PASS** (unchanged tree, uncommitted edit, added file, deleted file, unrelated edits, CRLF vs LF parity).
  - `bash scripts/check_core_source_hash.sh`: **PASS** (`5d6658dee00ad79ff8a701b55a77e308516a21dbd7325a34b36f97a9adb37774`).

---

## 4. Warnings & Offline Behavior

- **Android Lint Warnings**:
  - Fixed `AppLockManager.kt:240` (`check(editor.commit())`), `CloudApiKeyStore.kt:107,111,131,136` (`check(...commit())`), and `LocalModelManager.kt:389` (removed `dir.usableSpace` fallback, retaining `StatFs.availableBytes` with safe fallback).
  - Result: **0 errors, 0 warnings in Kotlin/Java/XML sources** (down from 15 warnings + 1 info in baseline → 13 → **7** total).
  - **Remaining 7 warnings** (all in `android/app/build.gradle.kts`, intentionally untouched to avoid dependency/target/ABI churn):
    - `OldTargetApi` (`targetSdk = 35`) — line 154
    - `ChromeOsAbiSupport` (`abiFilters += listOf("arm64-v8a")`) — line 162
    - 5× `GradleDependency` (`core-ktx`, `activity-compose`, `lifecycle-runtime-ktx`, `lifecycle-viewmodel-compose`, `biometric`) — lines 230, 231, 232, 233, 238
- **Vitest Canvas Warnings**:
  - Added narrowly scoped jsdom 2D canvas stub in [testSetup.ts](file:///d:/программы/TingeAI/TingeAI/ui/web/src/testSetup.ts) for decorative bank card textures. Did **not** suppress `console.warn` or `console.error`.
  - Result: **10/10** Vitest tests passed with **0 canvas warnings**.
- **Offline / Error Flows**:
  - Added test in [MainWalletHome.flow.test.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainWalletHome.flow.test.tsx) verifying offline startup (`network_state: 'OFFLINE'`), missing local model (`not_loaded`), interrupted download error displayed, and `cloud-ai-consent-checkbox` OFF by default.
  - Added denied-microphone-permission test in [MainTiyinChatScreen.flow.test.tsx](file:///d:/программы/TingeAI/TingeAI/ui/web/src/components/main/MainTiyinChatScreen.flow.test.tsx) verifying error displayed, zero transfer dispatched, and manual text entry remains usable.

---

## 5. Verification Summary

| Command | Run Type | Result |
| --- | --- | --- |
| `cargo test --locked --workspace --no-default-features` | Fresh | **PASS** (incl. 6/6 `audit_regression_tests`, 10/10 `master_plan_phases_tests`, 10/10 `wallet_server_tests`) |
| `cargo test --locked --workspace --no-default-features --features experimental` | Fresh | **PASS** |
| `cargo clippy --locked --workspace --all-targets --no-default-features -- -D warnings` | Fresh | **PASS** (0 warnings, 0 errors) |
| `cargo clippy --locked --workspace --all-targets --no-default-features --features experimental -- -D warnings` | Fresh | **PASS** (0 warnings, 0 errors) |
| `cargo run --locked --no-default-features --bin argon_wallet_server -- --check` | Fresh | **PASS** (`ARGON_WALLET_SERVER_OK cards=5 total_balance_tiyin=2035000000 contacts=5 txs=10`) |
| `cargo run --locked --no-default-features --bin llm_bench` (mock/deterministic) | Fresh | **PASS** (`total=80 \| tier0_ok=80/80 (100.0%) \| v2_schema_validator_ok=80/80 (100.0%) \| injections_blocked=7/7 \| elapsed=109.26ms`) |
| `cargo test --locked --workspace` (default `llm` feature, live GGUF) | Fresh | **PASS** (incl. `test_qwen3_real_gguf_tool_calling_and_confirmation_safety` 25.90s; 13m46s total) |
| `target\debug\llm_bench.exe --extended --jsonl` (**live** `qwen3-1.7b-q4_k_m`) | Fresh | **PASS** (`passed=500/500 (100.0%) \| warm_avg=2232.1ms \| p50=2134ms \| p95=3193ms \| max=3618ms \| rss_peak=1933.5MiB \| auto_tx_delta=0 \| auto_bill_delta=0`) |
| `python scripts/test_core_source_fingerprint.py` | Fresh | **PASS** (6/6) |
| `bash scripts/check_core_source_hash.sh` | Fresh | **PASS** (`5d6658dee00ad79ff8a701b55a77e308516a21dbd7325a34b36f97a9adb37774`) |
| `ui/web`: `npm.cmd run lint` (`tsc --noEmit`) | Fresh | **PASS** |
| `ui/web`: `npm.cmd test` | Fresh | **PASS** (26/26, incl. `ru`/`uz` i18n parity) |
| `ui/web`: `npm.cmd run test:ui` (`vitest run`) | Fresh | **PASS** (3 files, 10/10, 0 canvas warnings) |
| `ui/web`: `npm.cmd run build` + `scripts/sync-web-to-android.ps1` + SHA-256 parity | Fresh | **PASS** (11 files, 1,911,256 bytes, `WEB_PARITY_OK files=11`) |
| ARM64 `libargon_core.so` release rebuild + `llvm-strip --strip-unneeded` | Fresh | **PASS** (26.93s, `12,855,224` bytes) |
| `android`: `gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease` | Cached test/lint + Fresh native/web/APK | **PASS** (`BUILD SUCCESSFUL in 3m 37s`, 0 source lint warnings, 7 `build.gradle.kts` warnings) |
| `python scripts/check_android_apk.py android/app/build/outputs/apk/release/app-release-unsigned.apk` | Fresh | **PASS** (`37,053,474` bytes, native SHA-256 `e44b1095d0d556db30c98407d7a8971d6962738b02a8eec7f73c8f68701d7def`; unsigned payload check only) |
| `git diff --check` | Fresh | **PASS** (exit 0; line-ending notice on `ui/web/src/testSetup.ts`) |

*Note on live-model benchmark*: `target\debug\llm_bench.exe --extended --jsonl` ran in debug profile (unoptimized host binary except `llama-cpp-2`/`llama-cpp-sys-2` at `opt-level = 3`), not `--release`. `cargo run --locked --release --bin llm_bench -- --extended --jsonl` was not re-run to avoid an additional ~10 min host release build after the 500/500 live benchmark already succeeded.

---

## Checks Requiring External Hardware / Authorization / Review
- **Physical Android phone / emulator UI & hardware tests**: Not run (`adb devices` empty, no AVDs configured). Required for BiometricPrompt / `CryptoObject`, real microphone / `SpeechRecognizer` / `OfflineSpeechRecognizer`, camera QR/OCR, NotificationListenerService OEM background behavior, and real bank app switching.
- **Live bank integrations**: Intentionally not contacted (synthetic data and fake bank launchers only).
- **Release APK signing & publishing**: Unsigned release APK verified only (`app-release-unsigned.apk`); signing identity not verified.
- **Independent security review**: Recommended before any real-money deployment.
