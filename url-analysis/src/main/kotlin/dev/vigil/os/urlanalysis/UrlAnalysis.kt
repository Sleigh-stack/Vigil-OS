package dev.vigil.os.urlanalysis

import dev.vigil.os.riskengine.model.RiskSignal

/**
 * Contract for URL/link risk analysis. The MVP ships a pure heuristic
 * implementation so the pipeline works fully offline; a cloud reputation
 * backend can be layered behind the same interface later.
 */
interface UrlAnalyzer {
    suspend fun analyze(input: UrlAnalysisInput): UrlAnalysisResult
}

data class UrlAnalysisInput(
    val text: String,
    val sourceCategory: dev.vigil.os.riskengine.model.RiskCategory =
        dev.vigil.os.riskengine.model.RiskCategory.LINK,
)

data class UrlAnalysisResult(
    val url: String,
    val signals: List<RiskSignal>,
    val summary: String,
) {
    val isSuspicious: Boolean get() = signals.isNotEmpty()
}
