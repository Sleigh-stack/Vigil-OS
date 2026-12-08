package dev.vigil.os.riskengine

/**
 * One proactive, plain-language improvement Vigil suggests.
 * The UI renders these with a one-tap action; never any machinery words.
 */
data class Suggestion(
    val id: String,
    val title: String,
    val body: String,
    val actionLabel: String,
)

/**
 * Pure derivation of suggestions from plain data the app collects.
 * Android capability checks (notification access, etc.) are supplied by the
 * caller, so this stays testable and honest — a suggestion only appears when
 * the underlying facts are real.
 */
object Suggestions {

    data class DeviceFacts(
        val appsUnused90Days: Int = 0,
        val appsWithUnusualAccess: Int = 0,
        val notificationProtectionAvailable: Boolean = false,
        val notificationProtectionEnabled: Boolean = false,
        val advancedAnalysisAvailable: Boolean = false,
    )

    fun from(facts: DeviceFacts): List<Suggestion> {
        val list = mutableListOf<Suggestion>()

        if (facts.notificationProtectionAvailable && !facts.notificationProtectionEnabled) {
            list.add(
                Suggestion(
                    id = "enable-notification-protection",
                    title = "Protection can be improved",
                    body = "Notification protection isn't enabled. Vigil can check notifications for scams before you see them.",
                    actionLabel = "Turn it on",
                ),
            )
        }
        if (facts.appsWithUnusualAccess > 0) {
            val n = facts.appsWithUnusualAccess
            list.add(
                Suggestion(
                    id = "review-unusual-apps",
                    title = if (n == 1) "An app has unusual access" else "$n apps have unusual access",
                    body = "We recommend reviewing what these apps can do.",
                    actionLabel = "Review app" + if (n == 1) "" else "s",
                ),
            )
        }
        if (facts.appsUnused90Days > 0) {
            val n = facts.appsUnused90Days
            list.add(
                Suggestion(
                    id = "remove-unused-apps",
                    title = if (n == 1) "You have 1 app you haven't used in a while" else "You have $n apps you haven't used in 90 days",
                    body = "Removing apps you don't use reduces risk.",
                    actionLabel = "Review them",
                ),
            )
        }
        if (!facts.advancedAnalysisAvailable) {
            list.add(
                Suggestion(
                    id = "set-up-advanced-analysis",
                    title = "Advanced analysis isn't set up yet",
                    body = "Vigil can ask its advanced security system for a second opinion on hard-to-judge messages. It works when you connect it — and your messages stay on your phone unless that check is needed.",
                    actionLabel = "Set up",
                ),
            )
        }
        return list
    }
}
