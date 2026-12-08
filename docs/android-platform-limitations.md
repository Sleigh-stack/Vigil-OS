# Android Platform Limitations

> Vigil OS uses only official, permitted Android APIs. This document records what Android does **not** allow — and the legitimate alternative Vigil implements instead. It exists so that no one "fixes" a missing capability by attempting a policy-violating workaround.

## How to read this

For each capability: what Android permits, what it forbids, and what Vigil does about it. Every "closest legitimate alternative" listed here is either already implemented in the MVP or a planned seam (see architecture.md §8).

## 1. SMS content access

**Android:** Since API 19, `SmsMessage` content is not broadcast with `SMS_RECEIVED`. Reading SMS requires the `READ_SMS` permission, which Google Play restricts to default SMS handler apps (or users granting it via ADB to sideloaded apps). There is no user-approvable dialog for non-default apps.

**Vigil:** The `LocalDetector`/`AnalysisPipeline` contracts already accept SMS-shaped `AnalysisRequest`s. When real ingestion lands, it will offer two legitimate paths:
- **Default SMS handler mode** — Vigil can register as a default SMS app for power users, with full `READ_SMS` access. Heavyweight: it must then provide SMS send/display functionality.
- **User-forwarded content** (MVP) — the Detection Lab already lets a user paste a suspect message for full-pipeline analysis. This is the closest legitimate general-purpose alternative and is live today.

## 2. Call metadata

**Android:** Call *screening* roles exist (`CallScreeningService`, API 24+) but only for calls during ringing; call log access needs `READ_CALL_LOG`, which Play restricts similarly to `READ_SMS`.

**Vigil:** Not implemented in the MVP. Future: `CallScreeningService` integration for caller reputation during ringing (permitted for user-granted role holders), documented as ringing-time-only coverage.

## 3. Notification content

**Android:** `NotificationListenerService` requires the user to grant notification access through a dedicated Settings screen. It is a legitimate, user-approvable API — but it sees *all* notifications, which is a large privacy surface.

**Vigil:** Planned, with a deliberate design: user grants access in Settings, content is analyzed **on-device only** (never escalated to cloud even with escalation enabled — redaction cannot remove what we cannot classify), and the user can exclude apps.

## 4. App inventory & permissions

**Android:** Listing installed packages and their declared permissions is fully permitted via `PackageManager`. Determining *behavioral* abuse (an app reading contacts without declaring it) is not possible without OS-level or Accessibility privileges — Google restricts `AccessibilityService` API to accessibility use cases, and Play reviews it accordingly.

**Vigil:** Planned: permission-anomaly heuristics over `PackageManager` data (declared dangerous permissions + install source + target SDK) entirely on-device. Behavioral monitoring is documented as out of reach; the heuristic posture score is the closest legitimate alternative.

## 5. Reading other apps' internal data

**Android:** Not possible — sandboxing. No API reads another app's private storage, memory, or traffic (VPN-based traffic capture requires a VpnService dialog with persistent notification and user consent, and gives flow-level, not per-app-content, visibility).

**Vigil:** Not implemented and not planned. Vigil watches *signals* (permissions, install sources, user-visible content), not other apps' internals. Any future network inspection would be opt-in `VpnService`-based and flow-level only.

## 6. Blocking actions

**Android:** Vigil cannot programmatically block an SMS from being delivered, prevent an app install from any source, or intercept arbitrary intents globally.

**Vigil:** `RiskAction` values (`WARN_USER`, `BLOCK_INTERACTION`, `QUARANTINE`) are enforced at the **UI layer**: blocking means full-screen interstitial + recommend-uninstall, quarantine hides the event from the main list and surfaces it in a quarantined view. This is honest about what an app can do: it influences the user, it does not seize control of the device.

## 7. Background execution

**Android:** Since API 26, apps cannot hold long-running background services; foreground services need a visible notification and (API 34+) a declared type. WorkManager batches and defers work. Real-time SMS/notification analysis therefore runs inside the event-driven components (`SmsReceiver` broadcasts, `NotificationListenerService` callbacks), not a poller.

**Vigil:** The MVP is foreground-only (open the app, watch the dashboard). Future ingestion uses the event-driven components above — no polling service, no battery-hostile watchdog.

## 8. Device-wide file scanning

**Android:** Broad storage access (`MANAGE_EXTERNAL_STORAGE`) is Play-restricted to file managers/antivirus use cases with review; scoped storage limits access to app-owned and user-picked files.

**Vigil:** File/download risk analysis will use only user-initiated flows (`ACTION_OPEN_DOCUMENT` picks, MediaStore-downloaded file queries with proper permissions) — no background sweeping.

## 9. What this means for the roadmap

The architecture was designed around these constraints rather than in spite of them:
- Every real signal source plugs into `AnalysisPipeline` via the same `AnalysisRequest` contract — the Detection Lab is effectively the "manual ingestion" for every source Android restricts.
- On-device-first processing is not just privacy philosophy; for notification and SMS content it is the only defensible design.
- `RiskAction` semantics are UI-enforcement, and the UI is built to present them that way (no fake "SMS blocked" claims).

## 10. Update policy for this document

Any feature request that touches a restricted capability must update this document first, stating the legitimate alternative chosen. That keeps the product honest with users and reviewable against Play policy.
