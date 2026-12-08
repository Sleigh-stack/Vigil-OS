package dev.vigil.os.appsecurity

import dev.vigil.os.riskengine.model.RiskSignal

/**
 * Static, deterministic app-security analysis over PackageManager data.
 *
 * Everything here runs on-device from public APIs only. The rules cover the
 * observations Android actually exposes: dangerous permission grants,
 * high-abuse permission combinations, sideloaded provenance, and low target
 * SDK. Each finding becomes a [RiskSignal] for the deterministic engine;
 * nothing here claims to observe app *behavior*, which Android does not
 * expose to normal apps.
 */
object AppSecurityRules {

    /**
     * Permissions whose grant materially increases device exposure, with
     * evidence weights. Only permissions an app can actually request on
     * vanilla Android are listed — no invented capabilities.
     *
     * Note on accessibility abuse: there is no "ACCESSIBILITY" permission.
     * Accessibility access comes from a bound service the *user* enables in
     * system settings, so it is invisible to PackageManager permission
     * queries. The closest legitimate observations are the overlay and
     * install-permission findings below, plus the combinations that pair
     * them with data access.
     */
    val SENSITIVE_PERMISSIONS: Map<String, SensitivePermission> = mapOf(
        "android.permission.READ_SMS" to SensitivePermission(
            "Read SMS", 0.55,
            "Can read all text messages, including verification codes.",
        ),
        "android.permission.RECEIVE_SMS" to SensitivePermission(
            "Receive SMS", 0.45,
            "Sees every incoming message, including OTPs.",
        ),
        "android.permission.READ_CONTACTS" to SensitivePermission(
            "Read contacts", 0.4,
            "Access to the user's entire address book.",
        ),
        "android.permission.RECORD_AUDIO" to SensitivePermission(
            "Microphone", 0.45,
            "Can capture audio at any time the grant is active.",
        ),
        "android.permission.CAMERA" to SensitivePermission(
            "Camera", 0.45,
            "Can capture images and video.",
        ),
        "android.permission.READ_CALL_LOG" to SensitivePermission(
            "Read call log", 0.45,
            "Full history of calls made and received.",
        ),
        "android.permission.CALL_PHONE" to SensitivePermission(
            "Direct dial", 0.4,
            "Can place calls without user interaction.",
        ),
        "android.permission.ACCESS_FINE_LOCATION" to SensitivePermission(
            "Precise location", 0.45,
            "Continuous precise location tracking is possible.",
        ),
        "android.permission.REQUEST_INSTALL_PACKAGES" to SensitivePermission(
            "Install other apps", 0.6,
            "Can trigger installation of additional packages.",
        ),
        "android.permission.SYSTEM_ALERT_WINDOW" to SensitivePermission(
            "Draw over other apps", 0.5,
            "Overlays can disguise phishing screens above legitimate apps.",
        ),
        "android.permission.MANAGE_EXTERNAL_STORAGE" to SensitivePermission(
            "All files access", 0.55,
            "Reads and modifies every file the user can access.",
        ),
        "android.permission.BODY_SENSORS" to SensitivePermission(
            "Body sensors", 0.35,
            "Access to health and fitness sensor data.",
        ),
        "android.permission.READ_PHONE_STATE" to SensitivePermission(
            "Phone state", 0.35,
            "Device and call identifiers are readable.",
        ),
    )

    /**
     * Permission combinations that are individually plausible but jointly
     * characteristic of spyware/stalkerware patterns.
     */
    val RISKY_COMBINATIONS: List<Combination> = listOf(
        Combination(
            id = "app.combo.sms-interception",
            label = "SMS reading combined with overlay capability",
            weight = 0.7,
            requires = setOf(
                "android.permission.READ_SMS",
                "android.permission.RECEIVE_SMS",
            ),
            plusAnyOf = setOf("android.permission.SYSTEM_ALERT_WINDOW"),
            detail = "Reading messages plus screen-overlay access is characteristic of SMS-OTP interception tools.",
        ),
        Combination(
            id = "app.combo.remote-surveillance",
            label = "Microphone, camera and location together",
            weight = 0.6,
            requires = setOf(
                "android.permission.RECORD_AUDIO",
                "android.permission.CAMERA",
                "android.permission.ACCESS_FINE_LOCATION",
            ),
            plusAnyOf = emptySet(),
            detail = "Full audio/video/location triad matches commercial spyware profiles.",
        ),
        Combination(
            id = "app.combo.contact-harvest",
            label = "Contacts plus SMS and call log",
            weight = 0.5,
            requires = setOf(
                "android.permission.READ_CONTACTS",
                "android.permission.READ_CALL_LOG",
            ),
            plusAnyOf = setOf("android.permission.READ_SMS"),
            detail = "Bulk personal-data harvesting pattern.",
        ),
        Combination(
            id = "app.combo.self-spread",
            label = "Can install apps and draw overlays",
            weight = 0.65,
            requires = setOf("android.permission.REQUEST_INSTALL_PACKAGES"),
            plusAnyOf = setOf("android.permission.SYSTEM_ALERT_WINDOW", "android.permission.ACCESSIBILITY"),
            detail = "Self-propagation potential combined with screen overlaying.",
        ),
    )

    /** Analyze one app; produces zero or more signals (empty list = no findings). */
    fun analyze(app: InstalledApp, nowEpochMs: Long): List<RiskSignal> {
        val findings = mutableListOf<RiskSignal>()
        fun add(id: String, label: String, weight: Double, detail: String) {
            findings.add(
                RiskSignal(
                    id = id,
                    category = dev.vigil.os.riskengine.model.RiskCategory.APPLICATION,
                    label = label,
                    weight = weight,
                    confidence = 0.9,
                    source = dev.vigil.os.riskengine.model.SignalSource.RULE,
                    detail = detail,
                ),
            )
        }
        val granted = app.requestedPermissions.toSet()

        for ((permission, meta) in SENSITIVE_PERMISSIONS) {
            if (permission in granted) {
                add(
                    "app.sensitive.${meta.name.lowercase().replace(' ', '-')}",
                    "${meta.name} permission held",
                    meta.weight,
                    meta.detail,
                )
            }
        }

        for (combo in RISKY_COMBINATIONS) {
            val hasAll = combo.requires.all { it in granted }
            val hasPlus = combo.plusAnyOf.isEmpty() || combo.plusAnyOf.any { it in granted }
            if (hasAll && hasPlus) {
                add(combo.id, combo.label, combo.weight, combo.detail)
            }
        }

        when (app.installerSource) {
            InstallerSource.SIDELOADED -> add(
                "app.sideloaded",
                "Installed from outside an app store",
                0.35,
                "Package origin could not be verified by a store review process.",
            )
            InstallerSource.UNKNOWN, InstallerSource.OTHER_STORE -> add(
                "app.unverified-source",
                "Unverified installation source",
                0.25,
                "The installer of this package is unknown or not a recognized store.",
            )
            else -> Unit
        }

        val target = app.targetSdk
        if (target != null && target < OLD_TARGET_SDK) {
            add(
                "app.legacy-targetsdk",
                "Targets an old Android version",
                0.3,
                "Target SDK ${app.targetSdk} predates modern permission and background restrictions.",
            )
        }

        return findings
    }

    data class SensitivePermission(val name: String, val weight: Double, val detail: String)

    data class Combination(
        val id: String,
        val label: String,
        val weight: Double,
        val requires: Set<String>,
        val plusAnyOf: Set<String>,
        val detail: String,
    )

    const val OLD_TARGET_SDK = 28
}
