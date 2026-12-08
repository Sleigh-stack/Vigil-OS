package dev.vigil.os.urlanalysis

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlNormalizationTest {

    private val analyzer = HeuristicUrlAnalyzer()

    @Test
    fun `host is lowercased and default https port stripped`() {
        assertEquals("https://example.com/path", analyzer.normalize("https://EXAMPLE.com:443/path"))
    }

    @Test
    fun `tracking parameters are removed`() {
        val normalized = analyzer.normalize("https://example.com/p?utm_source=sms&id=7&q=hello")
        assertTrue(normalized.endsWith("id=7&q=hello"))
        assertTrue("utm_source" !in normalized)
    }

    @Test
    fun `non-default ports are preserved`() {
        val normalized = analyzer.normalize("http://example.com:8080/x")
        assertTrue(":8080" in normalized)
    }

    @Test
    fun `userinfo is preserved for the credentials check`() {
        val normalized = analyzer.normalize("http://user:pass@example.com/")
        assertTrue(normalized.startsWith("http://user:pass@example.com"))
    }

    @Test
    fun `punycode hosts are flagged`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://xn--pple-43d.com/login"))
        assertTrue(result.signals.any { it.id == "url.punycode-host" })
    }

    @Test
    fun `deep subdomain chains are flagged`() = runTest {
        val result = analyzer.analyze(
            UrlAnalysisInput("https://a.b.c.d.paypal-secure-login.example.com/reset"),
        )
        assertTrue(result.signals.any { it.id == "url.deep-subdomains" })
    }

    @Test
    fun `very long urls are flagged`() = runTest {
        val filler = "a".repeat(140)
        val result = analyzer.analyze(UrlAnalysisInput("https://example.com/$filler"))
        assertTrue(result.signals.any { it.id == "url.excessive-length" })
    }

    @Test
    fun `javascript and data uris are caught without an http host`() = runTest {
        val js = analyzer.analyze(UrlAnalysisInput("Paste this: javascript:alert(document.cookie) anywhere"))
        assertTrue(js.isSuspicious)

        val data = analyzer.analyze(UrlAnalysisInput("data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg=="))
        assertTrue(data.isSuspicious)
    }

    @Test
    fun `clean summary never claims the url is safe`() = runTest {
        val result = analyzer.analyze(UrlAnalysisInput("https://www.wikipedia.org/wiki/Android"))
        assertTrue(result.signals.isEmpty())
        assertTrue(result.summary.contains("not a verdict"))
    }

    @Test
    fun `malformed urls do not crash`() = runTest {
        // Empty authority.
        val empty = analyzer.analyze(UrlAnalysisInput("http://"))
        assertTrue(empty.signals.isEmpty())

        // Scheme only.
        val schemeOnly = analyzer.analyze(UrlAnalysisInput("https://"))
        assertTrue(schemeOnly.signals.isEmpty())

        // Garbage characters.
        val garbage = analyzer.analyze(UrlAnalysisInput("::///\\\\ ???"))
        assertTrue(garbage.signals.isEmpty())

        // Empty input.
        val blank = analyzer.analyze(UrlAnalysisInput(""))
        assertEquals("", blank.url)
    }

    @Test
    fun `no reputation service is configured by default`() {
        val service = NoOpUrlReputationService()
        assertTrue(!service.isConfigured)
    }
}
