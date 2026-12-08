package dev.vigil.os.backend

import android.content.Context
import dev.vigil.os.backend.alert.EventAlertDispatcher
import dev.vigil.os.backend.alert.SmsWarningNotifier
import dev.vigil.os.appsecurity.AppSecurityAnalyzer
import dev.vigil.os.appsecurity.FileBaselineStore
import dev.vigil.os.backend.appsec.AndroidInventorySource
import dev.vigil.os.backend.log.LogcatVigilLogger
import dev.vigil.os.cloudai.CloudAiProvider
import dev.vigil.os.cloudai.CloudEndpoint
import dev.vigil.os.cloudai.DefaultCloudEscalationPolicy
import dev.vigil.os.cloudai.HttpCloudAiProvider
import dev.vigil.os.backend.ml.OnnxTextClassifier
import dev.vigil.os.localai.LocalModelProvider
import dev.vigil.os.localai.RuleBasedLocalDetector
import dev.vigil.os.qranalysis.HeuristicQrPayloadAnalyzer
import dev.vigil.os.qranalysis.ZxingQrDecoder
import dev.vigil.os.riskengine.RulesRiskEngine
import dev.vigil.os.riskengine.event.SecurityEvent
import dev.vigil.os.riskengine.event.SecurityEventStore
import dev.vigil.os.backend.storage.RoomSecurityEventStore
import dev.vigil.os.backend.storage.VigilDatabase
import dev.vigil.os.urlanalysis.HeuristicUrlAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Model warm-up lifecycle surfaced to developer diagnostics. */
sealed interface ModelStatus {
    data object Loading : ModelStatus

    data object Ready : ModelStatus

    data object Failed : ModelStatus
}

/** Second-opinion request outcomes; weekly counters surface in Settings. */
data class SecondOpinionStats(
    val requests: Int = 0,
    val successes: Int = 0,
    val failures: Int = 0,
    val lastFailureKind: String? = null,
    val lastLatencyMs: Long = 0,
    val lastRequestAtEpochMs: Long = 0,
    val lastAutomatic: Boolean = false,
    /** What was actually sent (already redacted) — developer diagnostics. */
    val lastExcerpt: String? = null,
    // Rolling week bucket for the Settings activity summary.
    val weekStartEpochMs: Long = 0,
    val weekRequests: Int = 0,
    val weekSuccesses: Int = 0,
    val weekFailures: Int = 0,
)

/** User-controllable Vigil preferences. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * Service locator for Vigil. Composition happens once here; every other layer
 * depends on interfaces, which keeps the graph trivially swappable (different
 * detectors, providers or stores) without touching callers.
 */
class VigilContainer(appContext: Context, private val appScope: CoroutineScope) {

    val settings = VigilAppSettings(appContext)

    val logger: CompositeVigilLogger = CompositeVigilLogger(listOf(LogcatVigilLogger(), ConsoleVigilLogger()))

    val riskEngine = RulesRiskEngine()

    // Encrypted-at-rest store: history survives restarts (SQLCipher; degrades
    // to in-memory only if the native library cannot load). The in-memory
    // mirror inside it gives the UI synchronous cold-start data after warmUp().
    val eventStore: SecurityEventStore = VigilDatabase.build(appContext)

    // Real on-device classifier. If the model asset or runtime is unavailable,
    // isAvailable=false and the detector transparently runs rules-only.
    val modelProvider: LocalModelProvider = OnnxTextClassifier(appContext)

    /** Model warm-up readiness: loading → ready → failed (developer UI only). */
    private val _modelStatus = MutableStateFlow<ModelStatus>(ModelStatus.Loading)
    val modelStatus: StateFlow<ModelStatus> = _modelStatus

    /** Kicks off one background model load so the first analysis doesn't pay for it. */
    fun warmUpModel() {
        appScope.launch {
            val ready = modelProvider.isAvailable
            _modelStatus.value = if (ready) ModelStatus.Ready else ModelStatus.Failed
            logger.info(
                "VigilContainer",
                "Model warm-up: ${if (ready) "ready" else "unavailable — rules-only fallback active"}",
            )
        }
    }

    val localDetector = RuleBasedLocalDetector(modelProvider)

    val urlAnalyzer = HeuristicUrlAnalyzer()

    val qrPayloadAnalyzer = HeuristicQrPayloadAnalyzer(urlAnalyzer)

    val qrDecoder = ZxingQrDecoder()

    // ── Second opinion (user-configured, optional) ─────────────────────────
    // The user's own OpenAI-compatible service, stored encrypted on device.
    val cloudCredentials = dev.vigil.os.backend.cloud.CloudCredentialsStore(appContext)

    /**
     * Provider that always reflects the current user configuration. A fresh
     * [HttpCloudAiProvider] per request is deliberate: credentials can change
     * at any moment in Settings, and the provider holds no reusable state.
     */
    val cloudProvider: CloudAiProvider = object : CloudAiProvider {
        override val descriptor: String = "openai-compatible cloud AI (user-configured)"

        override val isConfigured: Boolean
            get() = cloudCredentials.isConfigured

        override suspend fun analyze(request: dev.vigil.os.cloudai.CloudAnalysisPayload): dev.vigil.os.cloudai.CloudAnalysisResponse {
            val config = cloudCredentials.config.value
                ?: throw dev.vigil.os.cloudai.CloudAiException(
                    "Second-opinion service is not configured",
                    dev.vigil.os.cloudai.CloudFailureKind.NOT_CONFIGURED,
                )
            return dev.vigil.os.cloudai.HttpCloudAiProvider(runtimeConfig = config).analyze(request)
        }
    }

    // Automatic local→cloud escalation is protected by a circuit breaker so
    // an unreachable service fails fast instead of stalling every analysis.
    private val breakerProvider = dev.vigil.os.cloudai.CircuitBreakerCloudAiProvider(cloudProvider)

    val escalationPolicy = DefaultCloudEscalationPolicy(
        escalationEnabled = { settings.advancedAnalysisEnabled.value && settings.shareRedactedExcerpts.value },
        provider = breakerProvider,
    )

    // Manual second opinions deliberately bypass the breaker: the user is
    // explicitly waiting on that one answer and should get a real attempt
    // (and a real error message) every time.
    private val _secondOpinionStats = MutableStateFlow(SecondOpinionStats())
    val secondOpinionStats: StateFlow<SecondOpinionStats> = _secondOpinionStats.asStateFlow()

    val secondOpinion = dev.vigil.os.backend.cloud.SecondOpinionService(
        provider = cloudProvider,
        engine = riskEngine,
        eventStore = eventStore,
        redact = { settings.shareRedactedExcerpts.value },
        onCompleted = { ok, latency, kind, automatic, excerpt ->
            val now = System.currentTimeMillis()
            val s = _secondOpinionStats.value
            // Roll the weekly bucket at ISO-week boundaries (7-day window).
            val weekStart = if (now - s.weekStartEpochMs > 7L * 24 * 60 * 60 * 1000 || s.weekStartEpochMs == 0L) now else s.weekStartEpochMs
            val sameWeek = weekStart == s.weekStartEpochMs
            _secondOpinionStats.value = s.copy(
                requests = s.requests + 1,
                successes = s.successes + if (ok) 1 else 0,
                failures = s.failures + if (ok) 0 else 1,
                lastFailureKind = if (ok) null else kind,
                lastLatencyMs = latency,
                lastRequestAtEpochMs = now,
                lastAutomatic = automatic,
                lastExcerpt = excerpt,
                weekStartEpochMs = weekStart,
                weekRequests = (if (sameWeek) s.weekRequests else 0) + 1,
                weekSuccesses = (if (sameWeek) s.weekSuccesses else 0) + if (ok) 1 else 0,
                weekFailures = (if (sameWeek) s.weekFailures else 0) + if (ok) 0 else 1,
            )
        },
    )

    val warningNotifier = SmsWarningNotifier(appContext)

    val alertDispatcher = EventAlertDispatcher(
        notifier = warningNotifier,
        warningsEnabled = { settings.securityWarningsEnabled.value },
        logger = logger,
    )

    //​ Autonomy layer: after every stored event, the coordinator decides
    // from the user's mode whether Vigil asks for a deeper check on its own.
    val secondOpinionCoordinator = dev.vigil.os.backend.cloud.SecondOpinionCoordinator(
        service = secondOpinion,
        scope = appScope,
        store = eventStore,
        mode = { settings.secondOpinionMode.value },
        advancedEnabled = { settings.advancedAnalysisEnabled.value },
        serviceConfigured = { cloudCredentials.isConfigured },
        localInputs = { id -> pipeline.localInputsFor(id) },
    )

    val pipeline: AnalysisPipeline = AnalysisPipeline(
        localDetector = localDetector,
        urlAnalyzer = urlAnalyzer,
        qrPayloadAnalyzer = qrPayloadAnalyzer,
        escalationPolicy = escalationPolicy,
        cloudProvider = breakerProvider,
        riskEngine = riskEngine,
        eventStore = eventStore,
        logger = logger,
        onEventStored = { event: SecurityEvent ->
            alertDispatcher.onEventAdded(event)
            secondOpinionCoordinator.onEventStored(event)
        },
    )

    val postureMonitor = DevicePostureMonitor(eventStore)

    // App & permission security (user-triggered scans; on-device only).
    val inventorySource = AndroidInventorySource(appContext)

    // App-behavior baselines persist across restarts (files dir, app-private).
    // Guarded by the same per-package name used by the history database so
    // the two stores can never share a file.
    val appSecurityBaseline =
        FileBaselineStore(
            java.io.File(appContext.filesDir, "security").apply { mkdirs() },
            "app-baselines-${VigilDatabase.NAME}.json",
        )
    val appSecurityAnalyzer = AppSecurityAnalyzer(riskEngine, appSecurityBaseline)

    /**
     * Developer-mode helper: runs realistic sample messages through the real
     * pipeline (rules + on-device model + engine) so the UI can be exercised
     * without waiting for genuine threats. Never called in normal user flows.
     */
    suspend fun addSampleEvents() {
        val samples = listOf(
            "URGENT: Your bank account has been locked. Verify your banking details immediately at http://secure-verify.top/login or your account will be permanently closed.",
            "Congratulations! You have won a prize. Claim your reward now by sharing the OTP code we sent you.",
            "Final warning: your parcel is waiting and a delivery fee is required. Pay via gift card only.",
            "Hey, are we still meeting for lunch tomorrow at the usual place?",
        )
        samples.forEachIndexed { index, text ->
            pipeline.analyzeText(
                dev.vigil.os.localai.AnalysisRequest(
                    id = "dev-sample-${System.currentTimeMillis()}-$index",
                    category = dev.vigil.os.riskengine.model.RiskCategory.MESSAGING,
                    title = "Sample message check",
                    content = text,
                    metadata = mapOf("source" to "developer-sample"),
                ),
            )
        }
    }
}
