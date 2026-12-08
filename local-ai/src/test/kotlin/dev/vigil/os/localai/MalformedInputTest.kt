package dev.vigil.os.localai

import dev.vigil.os.riskengine.model.RiskCategory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MalformedInputTest {

    private val detector = RuleBasedLocalDetector()

    private fun request(content: String, category: RiskCategory = RiskCategory.MESSAGING) =
        AnalysisRequest(id = "t", category = category, title = "t", content = content)

    @Test
    fun `empty and blank content are clean`() = runTest {
        for (content in listOf("", "   ", "\n\t\n")) {
            val result = detector.analyze(request(content))
            assertTrue(result.signals.isEmpty())
            assertEquals(0.85, result.confidence, 0.0001)
            assertTrue(!result.escalate)
        }
    }

    @Test
    fun `unicode and emoji spam does not crash or match`() = runTest {
        val result = detector.analyze(request("🎉🎉🎉 。。。 ㅋㅋㅋ رد رد رد"))
        assertTrue(result.signals.isEmpty())
    }

    @Test
    fun `case variation still matches rules`() = runTest {
        val result = detector.analyze(request("PLEASE VERIFY YOUR ACCOUNT NOW"))
        assertTrue(result.signals.map { it.id }.contains("local.credential.ask"))
    }

    @Test
    fun `qr wifi payloads with missing fields are handled by category rules only`() = runTest {
        // The detector itself is pattern-based; malformed QR payloads must not
        // produce a false credential match.
        val result = detector.analyze(request("WIFI:T:WPA;S:", RiskCategory.QR_CODE))
        assertTrue(result.signals.isEmpty())
    }

    @Test
    fun `very long input does not slow-match catastrophically`() = runTest {
        val big = "verify your account ".repeat(5_000)
        val result = detector.analyze(request(big))
        assertTrue(result.signals.map { it.id }.contains("local.credential.ask"))
    }
}
