package dev.vigil.os.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.vigil.os.backend.VigilContainer
import dev.vigil.os.riskengine.AlertAction
import kotlinx.coroutines.launch

private data class VigilNavItem(val route: String, val label: String, val icon: ImageVector)

private val NAV_ITEMS = listOf(
    VigilNavItem("home", "Home", Icons.Outlined.Home),
    VigilNavItem("alerts", "Alerts", Icons.Outlined.History),
    VigilNavItem("scan", "Scan", Icons.Outlined.QrCodeScanner),
    VigilNavItem("protect", "Protect", Icons.Outlined.VerifiedUser),
    VigilNavItem("settings", "Settings", Icons.Outlined.Settings),
)

private val HomeTab = NAV_ITEMS.first()

/** Routes that are tabs; anything else (alert/{id}, appscan) is a detail on top of one. */
internal val TAB_ROUTES: Set<String> = NAV_ITEMS.map { it.route }.toSet()

/**
 * The tab-switch policy, held as data so the navigation regression test can
 * lock it on the JVM.
 *
 * Tabs are authoritative: tapping a tab must always land on that tab's own
 * screen.
 *
 * History: the standard `popUpTo(start) { saveState = true }` +
 * `restoreState = true` pattern resurrected deep-linked detail screens — an
 * alert pushed on top of Home was saved together with Home and restored when
 * the user tapped Home, so the app appeared to ignore the tap. Details must
 * therefore never be saved into tab state, so tabs neither save nor restore
 * state at all (tab content is small and rebuilding it is free).
 */
internal data class TabSwitchPolicy(
    val popUpToStartDestination: Boolean = true,
    val popUpToInclusive: Boolean = false,
    val saveState: Boolean = false,
    val restoreState: Boolean = false,
    val launchSingleTop: Boolean = true,
)

internal val TAB_SWITCH_POLICY = TabSwitchPolicy()

internal fun androidx.navigation.NavOptionsBuilder.tabOptions(startDestinationId: Int) {
    if (TAB_SWITCH_POLICY.popUpToStartDestination) {
        popUpTo(startDestinationId) {
            inclusive = TAB_SWITCH_POLICY.popUpToInclusive
            saveState = TAB_SWITCH_POLICY.saveState
        }
    }
    launchSingleTop = TAB_SWITCH_POLICY.launchSingleTop
    restoreState = TAB_SWITCH_POLICY.restoreState
}

/**
 * Root of the Vigil console. Five tabs, plain language throughout.
 * [highlightedEventId] opens a specific alert exactly once (warning tap,
 * shared message) — Home is always the navigation root, so back behavior
 * stays predictable no matter how the app was entered.
 * [showDevMode] swaps Settings for the developer console — never part of the
 * normal user experience.
 */
@Composable
fun VigilApp(
    container: VigilContainer,
    highlightedEventId: String? = null,
    highlightSequence: Int = 0,
    showDevMode: Boolean = false,
    onDevTap: () -> Unit = {},
    onHighlightConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val soConfig by container.cloudCredentials.config.collectAsStateWithLifecycle()
    val soConfigured = soConfig != null

    // A detail screen (alert/{id}, appscan) sits on top of the tab that opened
    // it; keep that tab visually selected instead of leaving the bar empty.
    var selectedTab by remember { mutableStateOf(HomeTab.route) }
    androidx.compose.runtime.SideEffect {
        if (currentRoute in TAB_ROUTES) selectedTab = currentRoute!!
    }

    // Runtime ground truth for navigation debugging. Debug builds only —
    // the release APK carries no navigation breadcrumbs in logcat.
    if (dev.vigil.os.BuildConfig.DEBUG) {
        androidx.compose.runtime.remember(navController) {
            navController.addOnDestinationChangedListener { _, destination, _ ->
                android.util.Log.i(
                    "VigilNav",
                    "dest=${destination.route} stack=${navController.currentBackStack.value.joinToString(">") { it.destination.route ?: "?" }}",
                )
            }
        }
    }

    // Deep link / share intent / warning tap: open the resulting alert once,
    // on top of the fixed Home root. The sequence key re-fires even when the
    // same alert is opened twice; consuming clears the pending id so a later
    // activity recreation can never re-open a stale alert.
    LaunchedEffect(highlightedEventId, highlightSequence) {
        val id = highlightedEventId
        if (id != null) {
            navController.navigate("alert/$id") { launchSingleTop = true }
            onHighlightConsumed()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp,
            ) {
                NAV_ITEMS.forEach { item ->
                    NavigationBarItem(
                        selected = selectedTab == item.route,
                        onClick = {
                            navController.navigate(item.route) {
                                tabOptions(navController.graph.findStartDestination().id)
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.padding(innerPadding),
        ) {
            composable("home") {
                HomeScreen(
                    container = container,
                    onOpenAlerts = { navController.navigate("alerts") { launchSingleTop = true } },
                    onOpenAlert = { id -> navController.navigate("alert/$id") { launchSingleTop = true } },
                    onOpenAppScan = { navController.navigate("appscan") { launchSingleTop = true } },
                    onOpenSettings = { navController.navigate("settings") { launchSingleTop = true } },
                )
            }
            composable("alerts") {
                AlertsScreen(
                    container = container,
                    highlightedEventId = null,
                    onOpenEvent = { id ->
                        navController.navigate("alert/$id") { launchSingleTop = true }
                    },
                )
            }
            composable("scan") {
                QrScannerScreen(
                    container = container,
                    // The scan produces a real stored alert — open it so the user
                    // sees the verdict and its recommended actions, not just "Done".
                    onDone = { eventId ->
                        if (eventId.isNotBlank()) {
                            navController.navigate("alert/$eventId") { launchSingleTop = true }
                        } else {
                            navController.popBackStack()
                        }
                    },
                )
            }
            composable("protect") {
                ProtectionScreen(
                    container = container,
                    onOpenAppScan = { navController.navigate("appscan") { launchSingleTop = true } },
                    onOpenSettings = { navController.navigate("settings") { launchSingleTop = true } },
                )
            }
            composable("appscan") {
                AppSecurityScanScreen(
                    container = container,
                    onOpenEvent = { id -> navController.navigate("alert/$id") { launchSingleTop = true } },
                )
            }
            composable("settings") {
                if (showDevMode) {
                    DeveloperScreen(container)
                } else {
                    SettingsScreen(
                        container,
                        onVersionTap = onDevTap,
                        onOpenSecondOpinion = { navController.navigate("secondopinion") { launchSingleTop = true } },
                    )
                }
            }
            composable("secondopinion") {
                SecondOpinionScreen(container = container, onBack = { navController.popBackStack() })
            }
            composable(
                route = "alert/{id}",
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                AlertDetailScreen(
                    eventStore = container.eventStore,
                    eventId = entry.arguments?.getString("id"),
                    onBack = { navController.popBackStack() },
                    onAction = { action, event ->
                        when (action.kind) {
                            AlertAction.Kind.COPY_TEXT -> {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Vigil", action.data ?: event.detail))
                            }
                            AlertAction.Kind.OPEN_SETTINGS -> {
                                val (action0, pkg) = (action.data ?: "").split(':', limit = 2).let { it[0] to (it.getOrNull(1) ?: "") }
                                runCatching {
                                    context.startActivity(
                                        Intent(action0)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            .setData(Uri.fromParts("package", pkg, null)),
                                    )
                                }
                            }
                            AlertAction.Kind.MARK_HANDLED ->
                                scope.launch { container.eventStore.setHandled(event.id, true) }
                        }
                    },
                    secondOpinion = container.secondOpinion,
                    serviceConfigured = soConfigured,
                    advancedAnalysisEnabled = container.settings.advancedAnalysisEnabled.value,
                    onRequestSecondOpinion = { event -> container.secondOpinion.request(event) },
                    onOpenSecondOpinionSetup = { navController.navigate("secondopinion") { launchSingleTop = true } },
                )
            }
        }
    }
}
