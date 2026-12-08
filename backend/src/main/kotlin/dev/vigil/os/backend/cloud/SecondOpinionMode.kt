package dev.vigil.os.backend.cloud

/**
 * How Vigil decides when a finding gets a second opinion. Lives in the
 * backend module so the coordinator and settings can share it.
 */
enum class SecondOpinionMode {
    /** Vigil requests one automatically when deeper analysis could help. */
    AUTOMATIC,

    /** Every eligible alert gets a second opinion (uses more network). */
    ALWAYS,

    /** Only when the user taps the button on an alert. */
    MANUAL,
}
