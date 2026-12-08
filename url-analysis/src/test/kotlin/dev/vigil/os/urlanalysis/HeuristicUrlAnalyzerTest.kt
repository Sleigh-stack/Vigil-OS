package dev.vigil.os.urlanalysis

import dev.vigil.os.riskengine.model.SignalSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeuristicUrlAnalyzerTest {

    private val analyzer = HeuristicUrlAnalyzer()

    @Test
    fun `clean https url passes`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("See https://www.wikipedia.org/wiki/Android for details"))
        assertTrue(result.signals.isEmpty())
        assertFalse(result.isSuspicious)
        assertEquals("www.wikipedia.org", hostOf(result))
    }

    @Test
    fun `no url yields empty result`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("no links here at all"))
        assertEquals("", result.url)
        assertTrue(result.signals.isEmpty())
    }

    @Test
    fun `http links are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("http://example.com/login"))
        assertTrue(result.signals.any { it.id == "url.insecure-transport" })
    }

    @Test
    fun `ip literal hosts are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("http://192.168.4.22/secure-login"))
        assertTrue(result.signals.any { it.id == "url.ip-literal-host" })
        assertTrue(result.signals.any { it.id == "url.insecure-transport" })
    }

    @Test
    fun `shorteners are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://bit.ly/3xYzAbc"))
        assertTrue(result.signals.any { it.id == "url.shortener" })
    }

    @Test
    fun `brand typosquats are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://paypa1.com/login"))
        assertTrue(result.signals.any { it.id == "url.brand-impersonation" })
    }

    @Test
    fun `official brand domains are not flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://paypal.com/signin"))
        assertTrue(result.signals.none { it.id == "url.brand-impersonation" })
    }

    @Test
    fun `brand in subdomain of another host is flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://paypal.secure-login.ru/verify"))
        assertTrue(result.signals.any { it.id == "url.brand-impersonation" })
    }

    @Test
    fun `risky tlds are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://download-now.xyz/setup"))
        assertTrue(result.signals.any { it.id == "url.risky-tld" })
    }

    @Test
    fun `host hidden in path is flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://tiny-redirect.net/https://bank.com/session"))
        assertTrue(result.signals.any { it.id == "url.redirect-disguise" })
    }

    @Test
    fun `signals carry the local detector source`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("http://10.0.0.1/admin"))
        assertTrue(result.signals.all { it.source == SignalSource.LOCAL_DETECTOR })
    }

    private fun hostOf(result: UrlAnalysisResult): String =
        result.url.substringAfter("://").substringBefore('/')
}
