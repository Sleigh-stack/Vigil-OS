package dev.vigil.os.appsecurity

import dev.vigil.os.riskengine.RiskEngine
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskEvaluationInput
import dev.vigil.os.riskengine.model.RiskSignal

/** Findings for a single app after rule evaluation. */
data class AppFinding(
    val app: InstalledApp,
    val signals: List<RiskSignal>,
    /** True when this scan observed findings the app had no baseline for. */
    val isNewBehavior: Boolean,
)

/** One completed app-security scan. */
data class AppSecurityReport(
    val scannedAtEpochMs: Long,
    val appsScanned: Int,
    val findings: List<AppFinding>,
)

/**
 * Runs static, deterministic app-security analysis over a device inventory.
 *
 * Scope honesty: only *user-installed* apps are scanned (system/OEM apps are
 * managed by the platform and would flood findings), and accessibility abuse
 * is NOT observable through requested permissions — the closest legitimate
 * signals are overlay/install-permission combinations, which the rules cover.
 * See docs/android-platform-limitations.md §4.
 */
class AppSecurityAnalyzer(
    private val riskEngine: RiskEngine,
    private val baselineStore: BaselineStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    suspend fun scanAll(inventory: List<InstalledApp>): AppSecurityReport {
        val now = clock()
        val findings = mutableListOf<AppFinding>()
        for (app in inventory) {
            if (app.isSystemApp) continue
            val signals = AppSecurityRules.analyze(app, now)
            if (signals.isEmpty()) continue

            val fingerprint = findingsFingerprint(signals)
            val isNew = baselineStore.fingerprintFor(app.packageName)?.let { it != fingerprint } ?: false
            baselineStore.setFingerprint(app.packageName, fingerprint)

            findings.add(AppFinding(app, signals, isNew))
        }
        return AppSecurityReport(
            scannedAtEpochMs = now,
            appsScanned = inventory.count { !it.isSystemApp },
            findings = findings,
        )
    }

    /** Turns each finding into a scored, stored SecurityEvent ("needs attention" if HIGH+). */
    suspend fun toEvents(report: AppSecurityReport): List<SecurityEvent> =
        report.findings.map { finding ->
            val verdict = riskEngine.evaluate(
                RiskEvaluationInput(
                    category = RiskCategory.APPLICATION,
                    title = "${finding.app.label}: security observations",
                    signals = finding.signals,
                    context = mapOf(
                        "package" to finding.app.packageName,
                        "installer" to finding.app.installerSource.name,
                    ),
                ),
            )
            val base = SecurityEvent.fromVerdict(
                id = "appsec-${finding.app.packageName}-${finding.signals.hashCode()}",
                category = RiskCategory.APPLICATION,
                title = "${finding.app.label}: security observations",
                detail = finding.app.packageName,
                occurredAtEpochMs = report.scannedAtEpochMs,
                verdict = verdict,
                // Deep links ("Open app settings", "Notification settings")
                // in the alert's Action Center key off this field.
                sourcePackage = finding.app.packageName,
            )
            if (finding.isNewBehavior) {
                base.copy(
                    summary = base.summary + " New behavior compared with the previous scan.",
                )
            } else {
                base
            }
        }

    private fun findingsFingerprint(signals: List<RiskSignal>): String =
        signals.map { it.id }.sorted().joinToString("|").hashCode().toString()
}
