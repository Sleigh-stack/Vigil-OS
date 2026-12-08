<div align="center">

<img src="assets/banner.svg" alt="Vigil OS — an AI security layer for Android" width="100%">

**A security layer that explains every verdict — and never lets a model make one.**

[![Build](https://img.shields.io/badge/build-Gradle%208.14.3-02303a?logo=gradle&logoColor=white)](#build-and-run)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7f52ff?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Android](https://img.shields.io/badge/Android-API%2026%2B-3ddc84?logo=android&logoColor=white)](#requirements)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-BoM%202026.06-4285f4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Tests](https://img.shields.io/badge/tests-197%20cases-10b981)](#testing)
[![License](https://img.shields.io/badge/license-not%20selected-6b7280.svg)](#license)

</div>

---

## Overview

Vigil OS is an AI-powered digital security layer for Android. It analyses security-relevant activity —
messages, links, QR codes, installed apps — and presents everything through one unified interface with a
transparent, deterministic risk verdict for every event.

Vigil is a downloadable Android application, not a replacement operating system. The long-term vision is
deeper OS-level integration, and the architecture is built so detection, scoring and UI layers can be lifted
lower in the stack without redesign.

> **IMPORTANT**
> **The LLM never writes the verdict.** A language model may contribute *signals*. The score, band and
> recommended action always come from a deterministic rule engine whose inputs are visible per signal. That
> is what makes a verdict auditable and prompt injection non-actionable.

---

## Table of contents

- [How it thinks](#how-it-thinks)
- [Features](#features)
- [Architecture](#architecture)
- [Modules](#modules)
- [Requirements](#requirements)
- [Build and run](#build-and-run)
- [Configuration](#configuration)
- [Usage](#usage)
- [Privacy model](#privacy-model)
- [Testing](#testing)
- [Project structure](#project-structure)
- [Dependencies](#dependencies)
- [Contributing](#contributing)
- [Roadmap](#roadmap)
- [License](#license)

---

## How it thinks

Every security event passes through a **hybrid three-stage architecture**:

1. **Local detection** (`local-ai`) — fast, offline, privacy-preserving. Produces an initial classification
   with calibrated confidence. The shipped detector is a rule set (`vigil-local-rules-v1`) plus an
   on-device text classifier.
2. **Cloud escalation** (`cloud-ai`) — consulted *only* when local confidence is low or the event is
   ambiguous, and only if the user enabled it. Cloud models receive a redacted, length-capped excerpt, never
   the full content.
3. **Deterministic risk engine** (`risk-engine`) — pure Kotlin rules that combine all signals into a final
   0–100 score, risk band and recommended action.

```
device activity
      │
      ▼
AnalysisPipeline ──► LocalDetector (offline rules + on-device model) ──► UrlAnalyzer / QrPayloadAnalyzer
      │                                                              │
      │        escalation policy: low confidence, user opted in,
      │        provider configured
      ▼                                                              ▼
RiskEngine ◄──────── redacted, 600-char-capped excerpt ──────── CloudAiProvider
      │
      ▼
RiskVerdict — score 0-100 · band · action · per-signal contributions
      │
      ▼
SecurityEventStore ──► Compose UI (dashboard · timeline · sections)
```

---

## Features

**Dashboard and timeline**

- Live posture score, security snapshot (events, threats, apps flagged, escalations — all real data), posture
  factors and recent events.
- Security event timeline with category filters and an explainable detail view: verdict fields plus a
  per-signal contribution ledger that answers *"why is this 74?"*.

**SMS protection**

- Share-to-Vigil ingestion — forward any suspect SMS into Vigil from your messaging app.
- Eleven on-device rules: urgency, credential requests, threats, OTP manipulation, impersonation, prize
  bait, payment demands, lures, shorteners and IP-literal links.
- High-risk warning notifications.

**Link and QR analysis**

- Live QR scanning with CameraX and the on-device ML Kit barcode model; decoded payloads run the full
  pipeline before you act. Paste-analysis remains available in the Lab.
- URL normalisation (host lowercase, default-port strip, tracking-parameter removal) and checks for insecure
  transport, punycode hosts, IP literals, shorteners, brand typosquats, risky TLDs, credentials-in-URL, path
  disguises, deep subdomains, over-long URLs and dangerous schemes (`javascript:`, `data:`, …).

**App and permission scanning**

- User-triggered, on-device review of installed apps: sensitive permissions, risky permission combinations,
  install-source findings and old target SDKs, with per-app behavioural baselining ("new behaviour since last
  scan").

**Resilience and honesty**

- Connect/read timeouts, a circuit breaker with offline fail-fast, graceful local-only degradation.
- Settings for theme, cloud escalation, redaction and warnings — honest about what Vigil can and cannot do.

---

## Architecture

```mermaid
flowchart TB
  subgraph App["app — Android / Compose"]
    UI["ui/ screens · theme · components"]
    DI["backend/ VigilContainer (DI)"]
    LOG["VigilLogger → logcat"]
  end

  subgraph Backend["backend — JVM"]
    Pipe["AnalysisPipeline"]
    Posture["DevicePostureMonitor"]
    Alerts["Alerting"]
  end

  subgraph Core["Pure JVM Kotlin modules"]
    Risk["risk-engine<br/>domain · RulesRiskEngine · event store"]
    Local["local-ai<br/>LocalDetector · rules-v1 · model seam"]
    Cloud["cloud-ai<br/>provider · escalation · redaction · breaker"]
    Url["url-analysis<br/>normaliser · heuristics · reputation seam"]
    Qr["qr-analysis<br/>zxing decoder · payload analyser"]
    Sec["app-security<br/>permissions · provenance · baseline"]
  end

  UI --> DI
  DI --> Pipe
  Pipe --> Local
  Pipe --> Url
  Pipe --> Qr
  Pipe --> Cloud
  Pipe --> Risk
  Risk --> Pipe
  Local --> Risk
  Url --> Risk
  Qr --> Risk
  Cloud --> Risk
  Pipe --> LOG
  Backend --> Posture
  Posture --> UI
  Backend --> Alerts
```

`risk-engine` is the foundation everything else speaks in (`RiskSignal`, `RiskCategory`, `SecurityEvent`).
Intelligence modules never depend on each other sideways — only on `risk-engine` — so any of them can be
rewritten independently.

**The event lifecycle** is documented in full in [`docs/architecture.md`](docs/architecture.md): local pass →
specialist analysis → escalation gate → cloud contribution → deterministic verdict → persist and surface,
each step logged with request IDs.

---

## Modules

| Module | Type | Purpose |
|---|---|---|
| `app` | Android (Compose) | Dashboard, timeline, QR scanner, protection areas, app-security scan, detection lab, settings |
| `backend` | JVM | `AnalysisPipeline`, `DevicePostureMonitor`, alerting, logging, seed data |
| `risk-engine` | JVM | Deterministic scoring engine, risk domain model, event store |
| `local-ai` | JVM | On-device detection abstraction, rule-based detector, replaceable model provider |
| `cloud-ai` | JVM | Provider abstraction, escalation policy, redaction, circuit breaker, OpenAI-compatible client |
| `url-analysis` | JVM | URL normalisation and heuristic threat analysis, optional reputation seam |
| `qr-analysis` | JVM | QR decoding (zxing) and payload threat analysis |
| `app-security` | JVM | Installed-app risk analysis: permissions, combinations, provenance, behavioural baseline |

Everything except `app` is pure-JVM Kotlin — fast to test and portable to other targets later.

---

## Requirements

| Component | Version |
|---|---|
| Kotlin | 2.2.21 |
| Android Gradle Plugin | 8.13.2 |
| Gradle (wrapper) | 8.14.3 |
| Compose BoM | 2026.06.01 |
| Android SDK | compile/target 36, min 26 |
| JDK | 17 |

The project builds with the standard wrapper (`./gradlew`) — no local Gradle installation is needed.

---

## Build and run

```bash
# full check: compile every module, run all unit tests, build the APK
./gradlew build

# JVM unit tests only
./gradlew test

# debug APK → app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleDebug

# install on a connected device or emulator
./gradlew :app:installDebug
```

Or open the project in Android Studio and press **Run ▶** on the `app` configuration.

> **WARNING**
> `local.properties` (your SDK path) is machine-specific and git-ignored. Android Studio writes it for you;
> do not commit it.

---

## Configuration

Cloud escalation is **off by default**, and the app runs fully on-device without any configuration.

To enable it, provide credentials through the environment (never in the repository or build files):

```bash
export VIGIL_CLOUD_BASE_URL="https://api.openai.com/v1"   # or any OpenAI-compatible endpoint
export VIGIL_CLOUD_API_KEY="sk-..."                       # your key, never committed
export VIGIL_CLOUD_MODEL="gpt-4o-mini"                    # optional override
```

| Variable | Purpose | Default |
|---|---|---|
| `VIGIL_CLOUD_BASE_URL` | OpenAI-compatible base URL | unset — cloud disabled |
| `VIGIL_CLOUD_API_KEY` | Provider key, read at runtime | unset |
| `VIGIL_CLOUD_MODEL` | Model identifier | provider default |

Then toggle **Cloud escalation** in **Settings → Privacy** inside the app.

> **CAUTION**
> Enabling cloud escalation sends a redacted excerpt off the device. Read
> [`docs/cloud-ai-data-flow.md`](docs/cloud-ai-data-flow.md) first — it states exactly what leaves and what
> is stripped (emails, phone numbers, OTP-like tokens, long digit/card sequences, capped at 600 characters).

---

## Usage

1. **Scan a link** — paste it into the Lab or open a link through Vigil. The verdict shows the score, the
   band, and the contribution of every signal that produced it.
2. **Scan a QR code** — CameraX captures it on-device; the payload is classified and analysed *before* you
   act on it. Dangerous actions (install intents, credential URLs, payment URIs) are flagged explicitly.
3. **Forward a suspicious SMS** — use Android's share sheet to send it into Vigil. Eleven local rules run
   immediately; high-risk results raise a warning notification.
4. **Review your apps** — run an app and permission scan to see sensitive permissions, risky combinations and
   install provenance, with "new behaviour since last scan" baselining.
5. **Read the ledger** — open any event to see why it scored what it scored, per signal.

---

## Privacy model

- Private content is processed **on-device by default**.
- Cloud escalation requires three independent conditions: the user opted in, a provider is configured, and
  local confidence is below the threshold (or the local pass flagged ambiguity).
- Excerpts are redacted and capped before transmission; failure of the cloud path degrades to local-only and
  never silences a verdict.
- There is no URL reputation backend. `UrlReputationService` ships as a no-op — nothing about your URLs is
  sent anywhere.

---

## Testing

197 unit tests across the eight modules, including malformed-input, network-failure and offline-behaviour
suites. Verified with `./gradlew test` (Gradle 8.14.3, JDK 27, Android SDK 36): 197 passing, 0 failures.

```bash
./gradlew test                 # every module
./gradlew :risk-engine:test    # one module
```

> **NOTE**
> The risk engine tests are the specification. If you change scoring, expect them to fail first — that is the
> point, not an obstacle.

---

## Project structure

```
VigilOS/
├── app/                     # Android app: Compose UI, DI container, logcat adapter
│   └── src/main/assets/model/vigil-text-classifier-int8.onnx
├── app-security/            # installed-app risk analysis
├── backend/                 # AnalysisPipeline, posture monitor, alerting, logging
├── cloud-ai/                # provider abstraction, escalation, redaction, circuit breaker
├── local-ai/                # local detector, rules-v1, model provider seam
├── qr-analysis/             # zxing decoding + payload analysis
├── risk-engine/             # domain model, deterministic engine, event store
├── url-analysis/            # normalisation + heuristics + reputation seam
├── docs/
│   ├── architecture.md
│   ├── cloud-ai-data-flow.md
│   ├── android-platform-limitations.md
│   └── model-card.json
├── gradle/libs.versions.toml
├── tools/ml/                # training and re-export scripts
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew / gradlew.bat
```

---

## Dependencies

**Runtime** — Kotlin 2.2, Jetpack Compose (BoM 2026.06.01), AndroidX (Lifecycle, CameraX, Room), ML Kit
barcode scanning, zxing core, ONNX Runtime (Android), kotlinx-serialization/coroutines.

**Build** — Android Gradle Plugin 8.13.2, KSP, Gradle 8.14.3 via wrapper, JDK 17.

**Model** — a fine-tuned MobileBERT-family text classifier (ONNX int8, 4.5 MB) trained on the Apache-2.0
`ealvaradob/phishing-dataset`; measured 97.2% accuracy / 0.96 F1 on a held-out test set. Provenance in
[`docs/model-card.json`](docs/model-card.json); pipeline in `tools/ml/`.

---

## Contributing

Read [`CONTRIBUTING.md`](CONTRIBUTING.md). The non-negotiables: verdicts stay deterministic, private content
stays on-device by default, and new intelligence modules depend only on `risk-engine`.

> **WARNING**
> This is security software. A change that makes a verdict non-reproducible, or that lets a model decide an
> action, will be rejected regardless of how well it scores on a demo.

---

## Roadmap

- [ ] Encrypted Room/SQLCipher-backed `SecurityEventStore` behind the existing interface
- [ ] Notification analysis via `NotificationListenerService`, on-device only
- [ ] URL reputation behind `UrlReputationService` (Safe Browsing or self-hosted)
- [ ] Extend the on-device model to multilingual SMS and chat-app messages
- [ ] Deeper OS integration: a system-wide share target and a quick-settings tile

See [`docs/architecture.md`](docs/architecture.md) for the full design,
[`docs/cloud-ai-data-flow.md`](docs/cloud-ai-data-flow.md) for exactly what leaves the device, and
[`docs/android-platform-limitations.md`](docs/android-platform-limitations.md) for what Android does and does
not permit.

---

## License

No license has been selected for this repository, so all rights are reserved. The bundled classifier weights
derive from an Apache-2.0 dataset; see `docs/model-card.json` for provenance. Open an issue if you need a
specific license for reuse.

---

<div align="center">
<sub>Deterministic verdicts. On-device by default. Every score explainable.</sub>
</div>
