package dev.vigil.os.appsecurity

/**
 * Behavioral-baseline seam for the app-security module.
 *
 * "Normal behavior for this app" is tracked as a **fingerprint** of the
 * findings observed in the last scan. On the next scan, a new fingerprint
 * means "new/unusual behavior detected" — the only honest approximation of
 * behavioral monitoring available through public Android APIs, which expose
 * no app-internal behavior to normal applications.
 *
 * The store is intentionally a narrow interface so a future implementation
 * can persist to an encrypted database without touching callers.
 */
interface BaselineStore {
    /** Fingerprint recorded for [packageName], or null when never scanned. */
    fun fingerprintFor(packageName: String): String?

    fun setFingerprint(packageName: String, fingerprint: String)

    /** Number of tracked baselines (developer diagnostics). */
    fun size(): Int
}

/** In-memory implementation (per-process). Tests and the MVP use this. */
class InMemoryBaselineStore : BaselineStore {
    private val fingerprints = HashMap<String, String>()

    override fun fingerprintFor(packageName: String): String? = fingerprints[packageName]

    fun all(): Map<String, String> = fingerprints.toMap()

    override fun size(): Int = fingerprints.size

    override fun setFingerprint(packageName: String, fingerprint: String) {
        fingerprints[packageName] = fingerprint
    }
}
