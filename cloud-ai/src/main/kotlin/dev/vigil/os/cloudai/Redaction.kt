package dev.vigil.os.cloudai

/**
 * Strips personally identifying content before anything is handed to a
 * cloud provider. Vigil applies this even to the already-minimal
 * [CloudAnalysisPayload], so the data-minimisation guarantee does not depend
 * on individual call sites remembering to redact.
 */
object Redaction {

    /** Digits replaced with a mask, keeping message shape but not the numbers. */
    private val DIGIT_RUN = Regex("\\d{2,}")

    /** Email addresses are replaced with a fixed placeholder. */
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    /** Phone-number-like runs (international or local) are masked. */
    private val PHONE = Regex("(\\+?\\d[\\d\\s().-]{6,}\\d)")

    fun redact(text: String): String = text
        .replace(EMAIL, "[email]")
        .replace(PHONE, "[number]")
        .replace(DIGIT_RUN, "\\##")

    fun redactMap(metadata: Map<String, String>): Map<String, String> =
        metadata.mapValues { (_, v) -> redact(v) }
}
