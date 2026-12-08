package dev.vigil.os.qranalysis

import dev.vigil.os.urlanalysis.HeuristicUrlAnalyzer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeuristicQrPayloadAnalyzerTest {

    private val analyzer = HeuristicQrPayloadAnalyzer(HeuristicUrlAnalyzer())

    @Test
    fun `plain text payload is clean`() = runTest {
        val result = analyzer.analyze("hello world")
        assertEquals("Plain text", result.payloadType)
        assertTrue(result.signals.isEmpty())
    }

    @Test
    fun `wifi payload with open network is flagged twice`() = runTest {
        val result = analyzer.analyze("WIFI:T:nopass;S:CoffeeShop;P:;")
        assertEquals("Wi-Fi credentials", result.payloadType)
        val ids = result.signals.map { it.id }
        assertTrue("qr.auto-network-join" in ids)
        assertTrue("qr.wifi-open-network" in ids)
    }

    @Test
    fun `wifi payload with wpa is flagged once`() = runTest {
        val result = analyzer.analyze("WIFI:T:WPA;S:Home;P:secret;")
        assertEquals(listOf("qr.auto-network-join"), result.signals.map { it.id })
    }

    @Test
    fun `payment payload is flagged`() = runTest {
        val result = analyzer.analyze("upi://pay?pa=victim@upi&pn=Street Parking")
        assertEquals("Payment link", result.payloadType)
        assertTrue(result.signals.any { it.id == "qr.payment-flow" })
    }

    @Test
    fun `web payload runs the url analyzer`() = runTest {
        val result = analyzer.analyze("https://paypa1.com/login")
        assertEquals("Web link", result.payloadType)
        assertTrue(result.signals.any { it.id == "url.brand-impersonation" })
    }

    @Test
    fun `dialer payload is flagged`() = runTest {
        val result = analyzer.analyze("tel:+18005550100")
        assertEquals("Phone dialer", result.payloadType)
        assertTrue(result.signals.any { it.id == "qr.dialer-launch" })
    }

    @Test
    fun `sms payload is flagged`() = runTest {
        val result = analyzer.analyze("SMSTO:+18005550100:Hello")
        assertEquals("SMS", result.payloadType)
        assertTrue(result.signals.any { it.id == "qr.sms-compose" })
    }
}
