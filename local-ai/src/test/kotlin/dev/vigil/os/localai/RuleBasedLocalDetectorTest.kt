package dev.vigil.os.localai

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.SignalSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class RuleBasedLocalDetectorTest {

    private val detector = RuleBasedLocalDetector()

    private fun request(content: String, category: RiskCategory = RiskCategory.MESSAGING) =
        AnalysisRequest(id = "t1", category = category, title = "Test", content = content)

    @Test
    fun `benign text is clean and not escalated`() = runTest {
        val result = detector.analyze(request("Hey, are we still meeting for lunch tomorrow?"))
        assertTrue(result.signals.isEmpty())
        assertEquals(0.85, result.confidence, 0.0001)
        assertFalse(result.escalate)
    }

    @Test
    fun `credential phishing text produces high-confidence signal`() = runTest {
        val result = detector.analyze(
            request("Your account is locked. Verify your account within 24 hours at this link. Act now!"),
        )
        val ids = result.signals.map { it.id }
        assertTrue("local.credential.ask" in ids)
        assertTrue("local.urgency.pressure" in ids)
        // 0.70 base + 0.20 * 0.7 (credential weight) + 0.03 corroboration
        assertEquals(0.87, result.confidence, 0.0001)
        assertFalse(result.escalate)
    }

    @Test
    fun `shortened link is category aware`() = runTest {
        val messaging = detector.analyze(request("Check http://bit.ly/xabc", RiskCategory.MESSAGING))
        assertTrue(messaging.signals.map { it.id }.contains("local.link.shortener"))

        // File category is out of scope for the shortener rule.
        val file = detector.analyze(request("Check http://bit.ly/xabc", RiskCategory.FILE))
        assertTrue(file.signals.isEmpty())
    }

    @Test
    fun `crypto payment demand flags messaging content`() = runTest {
        val result = detector.analyze(request("Please pay in crypto to the bitcoin wallet below."))
        assertEquals(listOf("local.payment.demand"), result.signals.map { it.id })
    }

    @Test
    fun `all signals carry the local detector source`() = runTest {
        val result = detector.analyze(request("Urgent: verify your account now, you have won a gift card"))
        assertTrue(result.signals.isNotEmpty())
        assertTrue(result.signals.all { it.source == SignalSource.LOCAL_DETECTOR })
    }

    @Test
    fun `signals below the escalation weight ask for a second opinion`() = runTest {
        // Prize bait weighs 0.4, below the 0.65 escalation weight bar.
        val result = detector.analyze(request("You have won a prize, claim your reward."))
        assertEquals(0.78, result.confidence, 0.0001)
        assertTrue(result.escalate)
    }

    @Test
    fun `threat and otp rules detect coercion attempts`() = runTest {
        val result = detector.analyze(
            request("This is the income tax department. Share the otp or you will be arrested. Legal action will follow."),
        )
        val ids = result.signals.map { it.id }
        assertTrue("local.otp.manipulation" in ids)
        assertTrue("local.threat.intimidation" in ids)
        assertTrue("local.impersonation.authority" in ids)
        assertFalse(result.escalate) // 0.7-weight evidence is strong enough locally
    }

    @Test
    fun `a single weak signal escalates even with several matches`() = runTest {
        // Prize bait (0.4) + urgency (0.35): strong-ish volume, weak evidence.
        val result = detector.analyze(request("Urgent! You have won a gift card, act now"))
        assertTrue(result.escalate)
    }

    @Test
    fun `model provider predictions become signals when available`() = runTest {
        val provider = object : LocalModelProvider {
            override val descriptor = "test-model"
            override val isAvailable = true
            override suspend fun classify(content: String, category: RiskCategory?): ModelPrediction? =
                ModelPrediction(
                    labels = listOf(
                        ModelLabel("phishing", 0.91),
                        ModelLabel("unknown_label", 0.99), // not calibrated -> ignored
                        ModelLabel("benign", 0.4), // benign -> no evidence
                    ),
                    inferenceTimeMs = 12,
                    modelVersion = "test-1",
                )
        }
        val d = RuleBasedLocalDetector(modelProvider = provider)
        val result = d.analyze(request("anything at all"))
        assertEquals(listOf("model.phishing"), result.signals.map { it.id })
    }

    @Test
    fun `unavailable or failing model provider degrades to rules only`() = runTest {
        val unavailable = object : LocalModelProvider {
            override val descriptor = "broken-model"
            override val isAvailable = false
            override suspend fun classify(content: String, category: RiskCategory?): ModelPrediction? =
                throw IllegalStateException("should not be called")
        }
        val d = RuleBasedLocalDetector(modelProvider = unavailable)
        val result = d.analyze(request("verify your account now"))
        assertTrue(result.signals.map { it.id }.contains("local.credential.ask"))
        assertTrue(result.signals.none { it.id.startsWith("model.") })
    }
}
