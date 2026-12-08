package dev.vigil.os.appsecurity

/**
 * Platform-agnostic source of the installed-app inventory. The pure module
 * defines the contract and the analysis; the Android binding (PackageManager)
 * lives in the app module, keeping this module JVM-testable.
 */
interface InventorySource {
    /** Current snapshot of installed, inspectable apps. */
    suspend fun snapshot(): List<InstalledApp>
}
