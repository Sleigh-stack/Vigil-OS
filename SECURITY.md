# Security policy

## Reporting a vulnerability

Vigil OS is security software; a vulnerability in it is more serious than in an ordinary app. Please report
privately through [GitHub Security Advisories](../../security/advisories/new) or contact the maintainer via
<https://github.com/Sleigh-stack>. Do not open a public issue.

Include: affected module, reproduction steps, the Android version and device, and the impact you believe it
has (data exposure, false negative, privilege use, etc.).

## Design invariants

These are treated as security properties. A bug in any of them is a vulnerability:

| Invariant | Why it matters |
|---|---|
| The verdict comes from `risk-engine`, never from a model | Prompt injection must not be able to cause an action |
| Cloud escalation requires opt-in **and** configuration **and** low local confidence | Prevents silent transmission of content |
| Redaction strips emails, phone numbers, OTP-like tokens and long digit sequences before transmission | Limits what a provider can learn |
| Cloud failure degrades to local-only | An outage must never make Vigil silent |
| No background SMS or notification reading without the platform's legitimate grant | Android forbids it; workarounds would be a privacy breach |

## Data handling

- The security event store is local to the device.
- The cloud layer reads `VIGIL_CLOUD_BASE_URL`, `VIGIL_CLOUD_API_KEY` and `VIGIL_CLOUD_MODEL` from the
  environment at runtime. No key is ever placed in the repository, build files or app preferences.
- Nothing about URLs is transmitted: `UrlReputationService` ships as a no-op.

## Out of scope

- Detection accuracy against a specific real-world campaign.
- Missing protection for channels Android does not permit (see `docs/android-platform-limitations.md`).
- The absence of encrypted storage at rest — this is a documented, known limitation and is on the roadmap.

## Never commit

- API keys, keystores, `google-services.json` or `local.properties`.
- Real messages, screenshots or logs from a real device that contain personal data.
