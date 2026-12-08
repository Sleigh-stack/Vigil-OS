package dev.vigil.os.localai

import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fakes for the model-provider seam. The real provider is [dev.vigil.os.backend.ml.OnnxTextClassifier]
 * (app module); these exercise the detector's contract with any provider.
 */
private class UnavailableModelProvider : LocalModelProvider {
    override val descriptor = "unavailable-fake"
    override val isAvailable = false
    override suspend fun classify(content: String, category: RiskCategory?) = null
}

private class PhishingModelProvider(
    private val confidence: Double = 0.99,
) : LocalModelProvider {
    override val descriptor = "phishing-fake"
    override val isAvailable = true
    override suspend fun classify(content: String, category: RiskCategory?) = ModelPrediction(
        labels = listOf(ModelLabel("benign", 1.0 - confidence), ModelLabel("phishing", confidence)),
        inferenceTimeMs = 12,
        modelVersion = "fake-v1",
    )
}

class ModelIntegrationContractTest {

    private fun request(content: String) =
        AnalysisRequest(id = "t", category = RiskCategory.MESSAGING, title = "t", content = content)

    @Test
    fun `unavailable model degrades to rules-only without errors`() = runTest {
        val detector = RuleBasedLocalDetector(UnavailableModelProvider())
        val result = detector.analyze(request("Hey, lunch tomorrow?"))
        assertTrue(result.signals.isEmpty())
        assertTrue(!result.escalate)
        assertTrue(detector.descriptor.contains("unavailable-fake"))
    }

    @Test
    fun `unavailable model does not block rule matches`() = runTest {
        val detector = RuleBasedLocalDetector(UnavailableModelProvider())
        val result = detector.analyze(request("Please verify your account now"))
        assertTrue(result.signals.map { it.id }.contains("local.credential.ask"))
    }

    @Test
    fun `model phishing verdict contributes a strong calibrated signal`() = runTest {
        val detector = RuleBasedLocalDetector(PhishingModelProvider(confidence = 0.99))
        val result = detector.analyze(request("Some text with no rule matches at all."))
        val modelSignal = result.signals.firstOrNull { it.id == "model.phishing" }
        assertTrue(modelSignal != null)
        assertEquals(0.85, modelSignal!!.weight, 0.0001)
        assertEquals(0.99, modelSignal.confidence, 0.0001)
        assertTrue(result.confidence >= 0.85) // 0.70 base + 0.20 * 0.85 weight
    }

    @Test
    fun `model benign verdict contributes no evidence`() = runTest {
        val detector = RuleBasedLocalDetector(object : LocalModelProvider {
            override val descriptor = "benign-fake"
            override val isAvailable = true
            override suspend fun classify(content: String, category: RiskCategory?) = ModelPrediction(
                labels = listOf(ModelLabel("benign", 0.99), ModelLabel("phishing", 0.01)),
                inferenceTimeMs = 10,
                modelVersion = "fake-v1",
            )
        })
        val result = detector.analyze(request("Nothing suspicious here."))
        assertTrue(result.signals.isEmpty())
        assertFalse(result.escalate)
    }

    @Test
    fun `model below decision boundary contributes no evidence`() = runTest {
        // 0.49 phishing is below the model's own 0.5 boundary — ignored.
        val detector = RuleBasedLocalDetector(PhishingModelProvider(confidence = 0.49))
        val result = detector.analyze(request("Some text with no rule matches at all."))
        assertTrue(result.signals.isEmpty())
    }
}
