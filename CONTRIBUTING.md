# Contributing to Vigil OS

Vigil OS is security software, so the review bar is higher than for a typical Android app. Read this before
opening a pull request.

## Getting set up

```bash
git clone https://github.com/Sleigh-stack/VigilOS.git
cd VigilOS
./gradlew test
./gradlew :app:assembleDebug
```

Requirements: JDK 17, Android SDK platform 36 with build-tools 36, and a device or emulator on API 26+. Let
Android Studio write `local.properties` for you; it is machine-specific and ignored.

## The three rules

1. **Verdicts stay deterministic.** All scoring happens in `risk-engine` from `RiskSignal`s with explicit
   weights and confidences. A model may contribute signals; it may never produce the verdict, choose the
   action, or take an action.
2. **Privacy by architecture.** Content is analysed on-device by default. Anything leaving the device passes
   the escalation gate, the redaction step and a length cap. Do not add a path that bypasses them.
3. **Intelligence modules depend only on `risk-engine`.** No sideways dependencies between `local-ai`,
   `cloud-ai`, `url-analysis`, `qr-analysis` and `app-security`.

## House rules

- Every new signal has a weight, a confidence, a human-readable explanation and a test.
- New detection rules need both a positive and a negative test case; false positives are the expensive kind of
  bug here.
- Verdict fields, band thresholds and action mapping are part of the public contract — changing them is a
  documented decision, not a tweak.
- The UI must stay honest: never claim protection Vigil does not provide, and keep the settings copy aligned
  with actual behaviour.
- `./gradlew build` must pass (compile, tests, APK).

## What to work on

- Detection quality: new high-precision rules, better confidence calibration.
- Explainability: clearer contribution ledgers, better evidence presentation.
- Accessibility and Compose performance.
- Documentation in `docs/` — especially the data-flow and platform-limitation documents.

Open an issue before changing scoring behaviour or adding a module.

## Commits

Conventional commits: `feat:`, `fix:`, `refactor:`, `perf:`, `docs:`, `test:`, `chore:`.

Security-relevant changes should say explicitly what attack or failure mode they address.
