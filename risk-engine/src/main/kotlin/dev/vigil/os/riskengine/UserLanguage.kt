package dev.vigil.os.riskengine

import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskAction
import dev.vigil.os.riskengine.model.RiskBand
import dev.vigil.os.riskengine.model.RiskCategory

/**
 * The user-facing language layer. Everything the UI shows to a normal person
 * comes from here — no scores, confidence numbers, decision paths, providers,
 * or engine vocabulary. Complex verdicts go in, plain sentences come out.
 *
 * Grouped rule: what happened → is it dangerous → what should I do.
 */
object UserLanguage {

    /** One-word danger level for an event, in calm human terms. */
    fun riskWord(band: RiskBand): String = when (band) {
        RiskBand.CRITICAL -> "Serious risk"
        RiskBand.HIGH -> "Risky"
        RiskBand.ELEVATED -> "Worth checking"
        RiskBand.LOW -> "Minor concern"
        RiskBand.SECURE -> "No risk found"
    }

    /** Short label used on pills/badges. */
    fun riskLabel(band: RiskBand): String = when (band) {
        RiskBand.CRITICAL -> "Serious"
        RiskBand.HIGH -> "Needs attention"
        RiskBand.ELEVATED -> "Worth checking"
        RiskBand.LOW -> "Minor"
        RiskBand.SECURE -> "Looks fine"
    }

    /** The single recommended action, in one plain sentence. */
    fun actionAdvice(action: RiskAction): String = when (action) {
        RiskAction.ALLOW -> "No action needed."
        RiskAction.MONITOR -> "Vigil is keeping an eye on this."
        RiskAction.WARN_USER -> "Be careful before continuing."
        RiskAction.BLOCK_INTERACTION -> "We recommend not opening this."
        RiskAction.QUARANTINE -> "Do not open this."
    }

    /** What kind of thing this alert is about. */
    fun categoryWord(category: RiskCategory): String = when (category) {
        RiskCategory.MESSAGING -> "message"
        RiskCategory.LINK -> "link"
        RiskCategory.QR_CODE -> "QR code"
        RiskCategory.APPLICATION -> "app"
        RiskCategory.PERMISSION -> "permission"
        RiskCategory.FILE -> "file"
        RiskCategory.PRIVACY -> "privacy setting"
        RiskCategory.NETWORK -> "network"
        RiskCategory.CALL -> "call"
        RiskCategory.SYSTEM -> "device check"
    }

    /** Headline for an alert card — plain, calm, specific enough to tap. */
    fun alertTitle(event: SecurityEvent): String {
        val flagged = event.band != RiskBand.SECURE
        return when (event.category) {
            RiskCategory.MESSAGING -> if (flagged) "Suspicious message" else "Message looked fine"
            RiskCategory.LINK -> if (flagged) "Suspicious link" else "Link looked fine"
            RiskCategory.QR_CODE -> if (flagged) "Suspicious QR code" else "QR code looked fine"
            RiskCategory.APPLICATION -> "App with unusual access"
            RiskCategory.PERMISSION -> "Permission worth reviewing"
            RiskCategory.SYSTEM -> if (flagged) "Device alert" else "Device check passed"
            else -> if (flagged) "Security alert" else "Checked — no issues"
        }
    }

    /**
     * Level 2 explanation: one or two plain sentences describing the concern.
     * Composed from the top contributing reasons, never from scores.
     */
    fun alertSummary(event: SecurityEvent): String {
        if (event.band == RiskBand.SECURE || event.contributions.isEmpty()) {
            return "Nothing risky was found in this ${categoryWord(event.category)}."
        }
        // Reasons read as "it can use your camera"; after "This app" the
        // leading "it" must be dropped ("This app can use your camera").
        val reasons = whyBullets(event).take(2).map { reason ->
            if (reason.startsWith("it ")) reason.removePrefix("it ") else reason
        }
        val joined = when (reasons.size) {
            0 -> return "This ${categoryWord(event.category)} needs a closer look."
            1 -> reasons[0]
            else -> "${reasons[0]} and ${reasons[1]}"
        }
        return "This ${categoryWord(event.category)} $joined."
    }

    /**
     * Level 3 explanation: the specific reasons, in plain words.
     * "Why Vigil thinks this" — mapped from signal ids, falling back to
     * simplified signal labels.
     */
    fun whyBullets(event: SecurityEvent): List<String> =
        event.contributions
            .sortedByDescending { it.points }
            .map { plainReason(it.signalId, it.label) }
            .distinct()

    /** One contributing signal, translated. */
    fun plainReason(signalId: String, label: String): String {
        ID_REASONS[signalId]?.let { return it }

        // App permission findings: "X permission held" → "it can use your X".
        if (signalId.startsWith("app.sensitive.")) {
            val perm = label.removeSuffix(" permission held").lowercase()
            return "it can use your $perm"
        }
        if (signalId.startsWith("model.")) {
            // Must read naturally in "This message ___" summaries and as a
            // standalone "Why?" bullet alike.
            return "looks like a scam based on how it reads"
        }
        return simplifyLabel(label)
    }

    /** Where a reason came from, in plain words (used in "Why" details). */
    fun sourceName(source: String): String = when (source) {
        "CLOUD_AI" -> "Vigil's advanced security system"
        "LOCAL_DETECTOR", "RULE" -> "Vigil's on-device check"
        "REPUTATION" -> "a reputation lookup"
        "USER_REPORT" -> "your report"
        "DEVICE_TELEMETRY" -> "your device's own signals"
        else -> "Vigil's security check"
    }

    /** Progressive disclosure: whether there is more to show beyond level 2. */
    fun hasWhy(event: SecurityEvent): Boolean = event.contributions.isNotEmpty()

    private fun simplifyLabel(label: String): String = when {
        label.isBlank() -> "it raised a concern"
        else -> "it involves ${label.lowercase()}"
    }

    private val ID_REASONS: Map<String, String> = mapOf(
        // Local message/link rules
        "local.credential.ask" to "it asks for account details or passwords",
        "local.otp.manipulation" to "it tries to get a security code from you",
        "local.threat.intimidation" to "it uses threats or scare tactics",
        "local.impersonation.authority" to "it pretends to be a company or an official body",
        "local.urgency.pressure" to "it pressures you to act fast",
        "local.prize.bait" to "it offers a prize or reward you did not enter for",
        "local.payment.demand" to "it asks for payment in ways that are hard to reverse",
        "local.finance.lure" to "it promises unrealistic financial returns",
        "local.link.shortener" to "the link hides its real destination",
        "local.link.ip.literal" to "the link uses a bare technical address instead of a website name",

        // URL analyzer findings
        "url.insecure-transport" to "the link is not encrypted",
        "url.punycode-host" to "the address is dressed up to look like a familiar website",
        "url.ip-literal-host" to "the link uses a bare technical address instead of a website name",
        "url.shortener" to "the link hides its real destination",
        "url.brand-impersonation" to "the link imitates a well-known service",
        "url.risky-tld" to "the address ends in a domain often used by scammers",
        "url.credentials-in-url" to "the address hides login details inside itself",
        "url.redirect-disguise" to "the link tries to hide where it really goes",
        "url.deep-subdomains" to "the address buries the real website name",
        "url.excessive-length" to "the address is unusually long, which can hide details",
        "url.dangerous-scheme" to "it can run code instead of opening a website",

        // QR payload findings
        "qr.auto-network-join" to "scanning it would join a Wi-Fi network automatically",
        "qr.wifi-open-network" to "the network it joins is not encrypted",
        "qr.dialer-launch" to "it starts a phone call",
        "qr.sms-compose" to "it prepares a text message",
        "qr.payment-flow" to "it starts a payment",

        // App-security findings
        "app.combo.sms-interception" to "it can read your messages and draw over other apps",
        "app.combo.remote-surveillance" to "it can use your microphone, camera and location together",
        "app.combo.contact-harvest" to "it can read your contacts, messages and call history",
        "app.combo.self-spread" to "it can install other apps and draw over your screen",
        "app.sideloaded" to "it was not installed from an app store",
        "app.unverified-source" to "its source could not be verified",
        "app.legacy-targetsdk" to "it has not been updated to modern Android standards",
    )
}
