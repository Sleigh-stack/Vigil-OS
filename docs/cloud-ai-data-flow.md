# Cloud AI Data Flow — What Leaves the Device

This document is the single source of truth for what information can leave an
Android device running Vigil, under which conditions. It matches the code in
`cloud-ai/` and the pipeline in `backend/`; update it with any change there.

## Default posture

**Nothing leaves the device.** Cloud escalation is disabled by default
(`Settings → Cloud AI escalation`). With the toggle off, Vigil performs no
network activity at all — the `INTERNET` permission exists solely for the
optional escalation tier.

## When the user opts in

An event is escalated only when **all three** conditions hold
(`DefaultCloudEscalationPolicy`):

1. the user enabled **Cloud escalation** **and** **Redact before sharing** in Settings;
2. a cloud endpoint is actually configured (environment variables present);
3. the local pass reports low confidence or explicitly flagged ambiguity.

## Exactly what is transmitted per escalated event

| Field | Content | Bound |
|---|---|---|
| `requestId` | random analysis id (e.g. `sms-1695…`) | — |
| `category` | event category name (e.g. `MESSAGING`) | — |
| `title` | event title; sender numbers/emails are redacted | 120 chars in practice |
| `excerpt` | redacted content excerpt | 600 chars max |
| `metadata` | redacted key/value context (map values) | only keys the source added |

Redaction (`Redaction.redact`, applied by the pipeline **and** re-applied by
the provider boundary) removes:

- email addresses → `[email]`
- phone-number-like digit runs → `[number]`
- remaining digit runs of 2+ → shape-masked (`\##`)

URLs are preserved in excerpts (they are the thing being analyzed) but
credentials in URLs are flagged locally; QR Wi-Fi passwords and payment
payloads are analyzed locally and never need to leave the device.

## What is never transmitted

- message bodies in full (only the capped, redacted excerpt)
- contact lists, SMS history, call logs, installed-app lists
- API keys, device identifiers, location
- anything when the user has not opted in

## Where responses go

The cloud model returns only structured signals (weight/confidence/label).
They enter the **deterministic risk engine as advisory evidence** — an LLM
never renders the final verdict, chooses the action, or triggers a warning on
its own.

## Failure and offline behavior

- Timeouts: connect 5 s, read 12 s (`HttpCloudAiProvider`).
- After 3 consecutive failures the circuit breaker opens for 60 s and further
  events fail fast — the device effectively runs local-only until the
  endpoint is reachable again. Failures are logged as metadata only.
- Unconfigured endpoint ⇒ escalation is skipped silently; the app stays
  fully functional offline.

## Swapping providers

`CloudAiProvider` is the only contract to implement. The shipped
`HttpCloudAiProvider` speaks any OpenAI-compatible chat completions API; the
endpoint URL, model name and API key come exclusively from environment
variables (`VIGIL_CLOUD_BASE_URL`, `VIGIL_CLOUD_API_KEY`, `VIGIL_CLOUD_MODEL`)
at runtime — never from source, build files, or APK assets.
