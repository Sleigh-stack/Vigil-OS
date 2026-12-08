package dev.vigil.os.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression test for the user-reported navigation bug: after a deep-linked
 * alert opened on top of Home (share intent or warning-notification tap),
 * tapping Home re-opened the alert instead of showing Home.
 *
 * Root cause: tab switches used the standard
 * `popUpTo(startDestination) { saveState = true }` + `restoreState = true`
 * pattern. The deep-linked alert sat on top of Home, so switching tabs saved
 * the alert *together with* Home, and the next Home tap restored the alert
 * back on top — the tap appeared to be ignored.
 *
 * The fix makes tabs authoritative: tab switches must never save or restore
 * per-tab back-stack state, so a detail screen can never be resurrected by a
 * later tab tap. This test locks that policy; the on-device repro
 * (deep-link entry -> tap Home -> Home content renders) is verified manually
 * per release because Navigation Compose state lives in Android framework
 * classes that are not constructible in JVM tests.
 */
class TabSwitchPolicyTest {

    @Test
    fun `tab switches do not save per-tab back stack state`() {
        // If saveState were true, the deep-linked alert stacked above Home
        // would be captured into the saved tab state — the bug's mechanism.
        assertFalse(
            "saveState must be false: saving tab state resurrects deep-linked detail screens",
            TAB_SWITCH_POLICY.saveState,
        )
    }

    @Test
    fun `tab switches do not restore per-tab back stack state`() {
        // If restoreState were true, tapping Home would restore the saved
        // stack (Home + stale alert) instead of showing Home itself.
        assertFalse(
            "restoreState must be false: restoring tab state resurrects deep-linked detail screens",
            TAB_SWITCH_POLICY.restoreState,
        )
    }

    @Test
    fun `tab switch pops everything above the start destination`() {
        // The popUpTo(startDestination) with inclusive=false is what clears
        // any deep-linked alert sitting on top of Home before showing a tab.
        assertTrue(
            "tab switches must pop back to the start destination",
            TAB_SWITCH_POLICY.popUpToStartDestination,
        )
        assertFalse(
            "the start destination itself must remain on the stack (inclusive = false)",
            TAB_SWITCH_POLICY.popUpToInclusive,
        )
    }

    @Test
    fun `tab switch does not duplicate the tab on the stack`() {
        // launchSingleTop prevents Home > Home stacking when Home is already
        // on top; without it, back from a detail screen could loop tabs.
        assertTrue(
            "tab switches must use launchSingleTop",
            TAB_SWITCH_POLICY.launchSingleTop,
        )
    }
}
