# Vigil OS — Architecture

> Audience: engineers working on Vigil OS or integrating with it. This document describes the MVP as actually implemented — file-level references are real, not aspirational.

## 1. Design goals

1. **Auditable security decisions.** Every verdict is reproducible from its inputs. An LLM can contribute evidence but never renders the verdict.
2. **Privacy by architecture.** Private content is processed on-device by default. Anything leaving the device passes an explicit opt-in + redaction gate.
3. **Replaceable intelligence.** Local models, cloud providers, and URL reputation services are all interfaces. Swapping an implementation never touches callers.
4. **Pure core, thin shell.** All detection/scoring logic is pure JVM Kotlin with no Android dependencies; the Android app is a rendering + integration shell.

## 2. Module graph

```
            ┌─────────────────────── app (Android/Compose) ───────────────────────┐
            │  ui/ (screens, theme, components)   backend/ (VigilContainer, DI)   │
            └───────┬─────────────────────────────────────────────┬───────────────┘
                    │                                             │
                    ▼                                             ▼
                backend (JVM) ──── AnalysisPipeline, DevicePostureMonitor, VigilLogger
                    │  api() on: risk-engine, local-ai, cloud-ai, url-analysis, qr-analysis
                    │
      ┌─────────────┼──────────────┬────────────────┬───────────────┐
      ▼             ▼              ▼                ▼               ▼
risk-engine    local-ai       cloud-ai        url-analysis    qr-analysis
 (domain,       (LocalDetector, rules-v1) (CloudAiProvider,       │               │
  RiskEngine,        │         escalation,           │               │
  SecurityEvent,     │         Redaction)           │               │
  event store)       │                              │               │
      └──── each depends only on risk-engine ───────┴──── zxing ─────┘
```

`risk-engine` is the foundation everything else speaks in (`RiskSignal`, `RiskCategory`, `SecurityEvent`). Intelligence modules never depend on each other sideways — only on `risk-engine` — so any of them can be rewritten independently.

## 3. The event lifecycle

Every piece of device activity becomes a `SecurityEvent` through `AnalysisPipeline.analyzeText()` (backend):

1. **Local pass** — `LocalDetector.analyze(AnalysisRequest)` returns a `LocalAnalysis`: zero or more `RiskSignal`s, a calibrated confidence, and an `escalate` hint. The MVP implementation is `RuleBasedLocalDetector` (`vigil-local-rules-v1`): seven high-precision pattern rules (urgency, credential asks, prize bait, payment demands, financial lures, shorteners, IP-literal links).
2. **Specialist analysis** — for `LINK` events, `UrlAnalyzer` adds signals (typosquat detection against popular brands, punycode/hostage tricks, IP literals, non-https schemes). For QR payloads, `QrPayloadAnalyzer` classifies the payload type and flags dangerous actions (install intents, credential URLs, payment URIs). `ZxingQrDecoder` (zxing) turns bitmaps into payloads before this stage.
3. **Escalation gate** — `DefaultCloudEscalationPolicy.shouldEscalate()` requires **all** of: user opt-in (Settings → Privacy), provider configured, and local confidence < 0.75 (or the local pass flagged ambiguity). Only then does the pipeline build a `CloudAnalysisPayload` — a **redacted, 600-char-capped excerpt** plus category/title metadata. `Redaction` strips emails, phone numbers, OTP-like tokens, and long digit/card sequences before anything leaves the device.
4. **Cloud contribution** — `CloudAiProvider.analyze()` returns cloud-generated signals mapped to `SignalSource.CLOUD_AI`. The MVP ships `HttpCloudAiProvider`, an OpenAI-compatible `/chat/completions` client whose endpoint, API key, and model come from environment variables (`VIGIL_CLOUD_BASE_URL`, `VIGIL_CLOUD_API_KEY`, `VIGIL_CLOUD_MODEL`). Failures degrade to local-only — a cloud outage must never make Vigil silent.
5. **Deterministic verdict** — `RulesRiskEngine.evaluate(RiskEvaluationInput)` computes the final `RiskVerdict` (see §4).
6. **Persist + surface** — the `SecurityEvent` (verdict + metadata) is added to the `SecurityEventStore` and appears in the timeline. The UI observes the store via coroutine `StateFlow`.

Every step is logged through `VigilLogger` (logcat adapter in the app) with request IDs, so a verdict can be traced end-to-end.

## 4. The deterministic risk engine

`RulesRiskEngine` (profile `vigil-rules-v1`) is a pure function of its input:

- Each distinct signal contributes `weight × confidence × 100` points. Duplicate signal IDs are collapsed (max by `weight × confidence`) so detectors cannot stack the same evidence.
- **Correlation bonus:** ≥ 3 distinct strong signals (confidence ≥ 0.6, weight ≥ 0.5) add a small bonus per extra signal — modeling that urgency + credential-ask + unfamiliar-sender together indicate real phishing, not noise.
- Total clamps to 0–100 and maps to a band: `SECURE (<20)`, `LOW (<40)`, `ELEVATED (<60)`, `HIGH (<80)`, `CRITICAL (≥80)`.
- Band → recommended action: `ALLOW`, `MONITOR`, `WARN_USER`, `BLOCK_INTERACTION`, `QUARANTINE`.
- The verdict carries a per-signal `contributions` ledger (`SignalContribution`) — the UI and logs can always answer "why is this 74?" — plus the `DecisionPath` (`RULES_ONLY`, `RULES_WITH_LOCAL_AI`, `RULES_WITH_CLOUD_ESCALATION`).

**Rule: the LLM never writes the verdict.** Cloud output enters the engine only as `RiskSignal`s with weights and confidences, exactly like local signals. This keeps security-critical behavior deterministic, testable, and immune to prompt-injection-driven action-taking.

## 5. Privacy model

| Layer | Guarantee |
|---|---|
| Local detection | Content never leaves the process; rules run offline |
| Escalation | Opt-in only, confidence-gated, provider-config-gated |
| Cloud payload | Redacted (emails/phones/OTPs/card-like digits), capped at 600 chars, metadata redacted too |
| Keys | Environment variables only; never in git, build files, or device-local files tracked by the repo |
| App data | `allowBackup=false`, no data-extraction rules enabled, no permissions requested in the MVP |

The escalation policy is an interface, so stricter policies (per-category rules, network-type rules, enterprise policy) drop in without touching the pipeline.

## 6. Android integration shell

- `VigilApplication` boots the app; `VigilContainer` is the hand-rolled DI graph (no framework yet — deliberate for MVP clarity).
- `MainActivity` sets up Compose + `VigilApp` scaffold: bottom navigation across **Dashboard / Timeline / Protection / Lab / Settings**.
- `DevicePostureMonitor` derives the device-level posture score (used on the dashboard) from stored events + seed data; `SeedEvents` generates demo history **through the real pipeline**, so seed events exercise the same code path as real ones.
- Theme (`ui/theme/`) implements the dark/light system-aware palette with security-band accent colors (see `docs/design.md` when present).

## 7. Testing strategy

- Pure modules get plain JUnit tests (no Robolectric needed — no Android APIs): engine scoring and band mapping, signal collapsing, escalation gating, redaction patterns, URL/QR heuristics, pipeline end-to-end with a fake cloud provider.
- The cloud provider is tested with deliberately unset env vars (`VIGIL_TEST_DEFINITELY_UNSET`) to prove unconfigured ≠ crash.
- `./gradlew test` runs everything; `./gradlew :risk-engine:test` runs one module.

## 8. Extension points (deliberate seams)

| Seam | Interface | Status |
|---|---|---|
| On-device ML | `LocalModelProvider` | **Shipped**: fine-tuned ONNX int8 classifier (see §10) |
| Cloud AI | `CloudAiProvider` | OpenAI-compatible client ships today; any provider swappable |
| Escalation policy | `CloudEscalationPolicy` | Per-category/network/enterprise rules |
| Event persistence | `SecurityEventStore` | **Shipped**: Room-backed store (§10); encryption is the next step |
| URL reputation | `UrlAnalyzer` (signals composable) | Safe Browsing / reputation providers |
| QR input | `ZxingQrDecoder` | **Shipped**: ML Kit barcode via CameraX |
| OS signals | new detectors → `AnalysisPipeline` | NotificationListener shipped; SMS via share-sheet (platform-limited) |

The pipeline, engine, event model, and UI already speak in these contracts — new sources plug in as new `RiskSignal` producers.

## 9. Addendum — second milestone additions

- **`:app-security` module** (pure JVM): `InstalledApp`/`InstallerSource` model, `AppSecurityRules` (sensitive permissions, risky permission combinations, install-source findings, target-SDK floor), `AppSecurityAnalyzer` (per-app engine verdicts with stable event ids so rescans do not stack), `BaselineStore` (behavioral fingerprinting: "new/unusual behavior detected" = findings changed since the previous scan). The Android binding (`AndroidInventorySource`, PackageManager) lives in the app module; the module itself is JVM-testable. Honesty note: accessibility abuse is invisible to PackageManager permission queries — the rules cover the closest observable proxies (overlay + install permissions) and the limitation is documented.
- **Verdict enrichment**: `RiskVerdict` now carries `confidence` (0.25–0.95, derived from dominant-signal strength + corroboration) and `severity` (`MINIMAL…CRITICAL`). `Explanations` composes the deterministic "Vigil flagged this because…" narrative persisted on every `SecurityEvent` alongside the per-signal contribution ledger.
- **`LocalModelProvider`** seam in `local-ai`: on-device classification contract (`classify → ModelPrediction`, `isAvailable`, calibrated label→weight map). Production binds a real classifier (§10); any provider that cannot load reports `isAvailable = false` and the detector degrades to rules-only.
- **Cloud resilience**: `CircuitBreakerCloudAiProvider` opens after 3 consecutive failures, fails fast for 60 s (offline fallback), auto-closes on success. `HttpCloudAiProvider` keeps 5 s connect / 12 s read timeouts. Data-flow guarantees in `docs/cloud-ai-data-flow.md`.
- **URL analysis v2**: normalization pre-pass (scheme/host lowercase, default-port strip, tracking-param removal), punycode-host, deep-subdomain, over-long-URL and dangerous-scheme checks; clean summaries explicitly state structural checks "are not a verdict". `UrlReputationService` seam ships as a no-op.
- **SMS ingestion (legitimate path)**: share-to-Vigil `ACTION_SEND` text/plain target + `SmsWarningNotifier` (high-priority channel, API-33-aware permission handling) + `EventAlertDispatcher` (pipeline hook; seed events never notify). Android forbids background SMS reading for non-default handlers — documented in `docs/android-platform-limitations.md` §1.
- **QR camera scanning**: CameraX preview/analysis + bundled ML Kit barcode model (on-device, no GMS requirement). `QrScannerScreen` handles runtime camera permission with an honest rationale and a Lab fallback.
- **UI**: `AppSecurityScanScreen` (user-triggered scan), `EventDetailScreen` (explanation + contribution ledger), dashboard security snapshot (events/threats/apps-flagged/escalations from real store data), timeline highlight support.

## 10. Addendum — production milestone

- **Real on-device model (no mock)**: `OnnxTextClassifier` (app module, `backend/ml`) runs a fine-tuned
  `google/bert_uncased_L-2_H-128_A-2` (MobileBERT-family, Apache-2.0) trained on the Apache-2.0
  `ealvaradob/phishing-dataset` texts subset — benign/phishing binary classification, dynamic int8
  quantization, 4.5 MB asset. Measured: **97.2% accuracy / 0.96 F1 / 0.995 AUC** on a held-out
  3,021-text test set; ~115–140 ms model load, low-tens-of-ms inference per message on the MuMu
  emulator. Full provenance in `docs/model-card.json`; training pipeline in `tools/ml/`.
  The Kotlin `WordPieceTokenizer` is validated against the training tokenizer by a ground-truth
  equivalence test. Inference is on-device only; the model never sends content anywhere and the
  detector degrades to rules-only on any model failure.
- **Room persistence**: `VigilDatabase` + `RoomSecurityEventStore` replace the in-memory store in
  production; history survives restarts (verified on emulator). The pure `InMemorySecurityEventStore`
  remains for unit tests. Schema JSON is exported to `app/schemas/` so future versions add explicit
  migrations (no destructive fallback). The contribution ledger persists with each event.
- **No demo data in production**: seeds are removed; a fresh install shows the genuine empty state.
  Developer mode (5 taps on the version footer) can generate sample events through the real pipeline.
- **Navigation hardening**: Home is always the graph root; deep links (share intents, warning taps)
  open the alert exactly once on top of it, so Back is always predictable.
- **Clean input**: the engine now treats "no signals" as a deterministic secure verdict instead of an
  analysis error (found by emulator smoke testing).

## 11. Addendum — encrypted storage, actions, second opinion

- **Encrypted history**: `VigilDatabase` (`vigil-secure.db`) is opened through SQLCipher 4.6.1
  (`SupportOpenHelperFactory`) with a Keystore-protected passphrase held in
  `EncryptedSharedPreferences` (`EncryptedDbPassphrase`). The SQLCipher JNI library is loaded
  explicitly before first use; if that load ever fails, storage degrades to the in-memory store
  with a loud log instead of crashing. The legacy plaintext `vigil.db` from earlier builds is
  deleted on launch. DB and key files are excluded from cloud backup and device transfer.
  Schema v3 adds `sourcePackage`, `handled` and the second-opinion result columns via explicit
  additive migrations (no destructive fallback anywhere).
- **Alert Action Center**: `AlertActions.forEvent()` derives per-event actions (copy text,
  open app / notification settings deep links, mark as handled). Nothing is offered that Android
  forbids; `sourcePackage` on the event powers the per-app deep links.
- **Automatic notification protection**: `VigilNotificationListenerService` analyses incoming
  notifications fully on-device (`localOnly = true`), reading both `EXTRA_TEXT` and
  `EXTRA_BIG_TEXT` (BigTextStyle apps). Warning decisions stay with `EventAlertDispatcher`, so
  disabling warnings never silently disables the analysis; the warning tap opens the stored alert
  via its real id.
- **Second opinion (user-configured, optional)**: `SecondOpinionService` (backend) sends the
  minimum relevant, redacted excerpt of one finding to the user's own OpenAI-compatible service,
  converts the answer into advisory `RiskSignal`s and re-scores them through the deterministic
  engine — the remote model never sets verdicts directly. Results persist on the event (v3
  columns). `HttpCloudAiProvider` takes a runtime `CloudRuntimeConfig` (base URL, model, API key
  stored in `EncryptedSharedPreferences`), enforces HTTPS for non-loopback hosts, maps HTTP 401/403
  to auth failure, 429/4xx to request-rejected, timeouts and socket errors to network failures and
  bad payloads to malformed-response — all surfaced to users as one honest sentence. Manual
  second-opinion requests bypass the circuit breaker (the user is explicitly waiting); automatic
  pipeline escalation keeps going through `CircuitBreakerCloudAiProvider`.
- **Second-opinion autonomy (modes)**: the user picks AUTOMATIC (default — Vigil decides),
  ALWAYS (every eligible alert), or MANUAL (button only) in Settings; the choice persists in
  `VigilAppSettings`. `SecondOpinionPolicy` (pure, risk-engine) gates AUTOMATIC on five factors:
  local-AI uncertainty, rules/model disagreement, novel signal patterns, high-value findings,
  thin single-signal evidence — clean verdicts are never sent. `SecondOpinionCoordinator`
  fires after each stored event, persists per-event lifecycle state (`NOT_REQUESTED`,
  `PENDING`, `COMPLETED`, `FAILED`, `UNAVAILABLE`, `DISABLED`; Room v4) so no alert is ever
  requested twice — across restarts — and one failure marks the alert FAILED without retries
  or local-protection interruption; the user can retry from the alert. Weekly activity counters
  surface in Settings; mode, payload and failure-kind diagnostics stay in Developer Mode.
- **Settings**: "Advanced analysis" carries the setup screen (service address, model, key,
  real "Test connection" request, connected state, disconnect) and the redaction + master
  toggles. Developer mode adds second-opinion request/latency/failure diagnostics.
- **Debug-only logging**: navigation breadcrumbs (`VigilNav`) are compiled out of release builds
  via `BuildConfig.DEBUG`; release builds ship no navigation logging.
