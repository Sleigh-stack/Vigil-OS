package dev.vigil.os.appsecurity

/**
 * Snapshot of one installed application as exposed by PackageManager.
 *
 * This is everything Android legitimately tells a normal app about another
 * app; behavioral internals (memory, traffic, private data) are not exposed
 * by the platform and are deliberately absent from the model.
 */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val isSystemApp: Boolean,
    val installerSource: InstallerSource,
    val requestedPermissions: List<String>,
    val targetSdk: Int?,
    val firstInstallAtEpochMs: Long?,
    val lastUpdateAtEpochMs: Long?,
)

/** Where the app came from, as far as the platform will disclose. */
enum class InstallerSource {
    PLAY_STORE,
    OEM_OR_SYSTEM,
    OTHER_STORE,
    SIDELOADED,
    UNKNOWN,
}
