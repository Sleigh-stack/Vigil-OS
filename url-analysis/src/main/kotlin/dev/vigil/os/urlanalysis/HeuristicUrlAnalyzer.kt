package dev.vigil.os.urlanalysis

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource

/**
 * Offline heuristic URL analyzer with a normalization pre-pass.
 *
 * Pipeline per analysis:
 *   extract → normalize (host lowercased, default ports and tracking
 *   parameters removed) → structural checks → summary.
 *
 * Checks: transport scheme, punycode hosts, IP literals, shorteners, brand
 * impersonation (including character-swap typosquats), risky TLDs, embedded
 * credentials, host-like disguises in the path, deep subdomain chains and
 * excessive length. Every check is local and deterministic.
 *
 * Honesty rule: an empty signal list means "no structural red flags found",
 * never "this link is safe" — no reputation data has been consulted.
 */
class HeuristicUrlAnalyzer : UrlAnalyzer {

    override suspend fun analyze(input: UrlAnalysisInput): UrlAnalysisResult {
        val raw = URL_PATTERN.findAll(input.text).firstOrNull()?.value
            ?: findDangerousScheme(input.text)
            ?: return UrlAnalysisResult("", emptyList(), "No URL found in content.")

        val url = normalize(raw)
        val signals = mutableListOf<RiskSignal>()

        val scheme = extractScheme(url)
        if (scheme == "http") {
            signals.add(signal("url.insecure-transport", "Unencrypted HTTP link", 0.35, 0.9,
                "The link does not use HTTPS, so credentials could be intercepted."))
        }

        if (scheme in DANGEROUS_SCHEMES) {
            signals.add(signal("url.dangerous-scheme", "Executable or non-web scheme", 0.6, 0.95,
                "This link uses '$scheme:', which can execute code or fetch content outside the web's security model."))
        }

        val host = extractHost(url) ?: return UrlAnalysisResult(url, signals, "URL structure could not be parsed.")

        if (host.startsWith("xn--") || host.substringAfter('.').startsWith("xn--")) {
            signals.add(signal("url.punycode-host", "Internationalized (punycode) host", 0.5, 0.85,
                "The host uses punycode encoding, which can visually imitate familiar domains."))
        }

        if (host.isIpAddress()) {
            signals.add(signal("url.ip-literal-host", "Raw IP address host", 0.5, 0.95,
                "The link points to a bare IP address instead of a named domain."))
        }

        if (host in SHORTENER_HOSTS) {
            signals.add(signal("url.shortener", "Shortened link", 0.3, 0.9,
                "A link shortener hides the final destination."))
        }

        val brand = BRAND_DOMAINS.entries.firstOrNull { (brand, canonical) ->
            host != canonical && (brand in host || isTyposquat(host, brand))
        }
        if (brand != null) {
            signals.add(signal("url.brand-impersonation", "Possible ${brand.key} impersonation", 0.65, 0.85,
                "Host '$host' resembles ${brand.value} but is not the official domain."))
        }

        if (host.substringAfterLast('.') in RISKY_TLDS) {
            signals.add(signal("url.risky-tld", "High-abuse TLD", 0.25, 0.7,
                "The '.${host.substringAfterLast('.')}' domain space sees heavy phishing abuse."))
        }

        if ("@" in extractAuthority(url)) {
            signals.add(signal("url.credentials-in-url", "Credentials embedded in URL", 0.45, 0.9,
                "The URL embeds user information before the host, a classic disguise."))
        }

        val path = url.substringAfter(extractAuthority(url), "").ifEmpty { "/" }
        if (HOST_LIKE_IN_PATH.matcher(path).find()) {
            signals.add(signal("url.redirect-disguise", "Real host hidden in path", 0.4, 0.8,
                "Another domain name appears in the URL path, often used to disguise redirects."))
        }

        val labels = host.split('.').filter { it.isNotBlank() }
        if (labels.size > SUBDOMAIN_DEPTH_LIMIT) {
            signals.add(signal("url.deep-subdomains", "Unusually deep subdomain chain", 0.3, 0.75,
                "The host has ${labels.size} levels; long subdomain chains are used to bury the real domain."))
        }

        if (url.length > MAX_URL_LENGTH) {
            signals.add(signal("url.excessive-length", "Unusually long URL", 0.2, 0.8,
                "At ${url.length} characters the URL is long enough to hide details from a casual reader."))
        }

        val summary = when {
            signals.isEmpty() ->
                "No structural red flags in $host. Structural checks are not a verdict: the destination itself has not been inspected."
            else -> "${signals.size} risk indicator(s) detected in $host."
        }
        return UrlAnalysisResult(url, signals, summary)
    }

    /**
     * Normalizes a URL for analysis: lowercases scheme and host, strips a
     * default port, and removes common tracking parameters so checks run on
     * the meaningful form of the address.
     */
    internal fun normalize(raw: String): String {
        val scheme = raw.substringBefore("://").lowercase()
        val rest = raw.substringAfter("://", "")
        if (rest.isEmpty()) return raw.lowercase()
        val authority = rest.substringBefore('/')
        val tail = rest.removePrefix(authority)

        val userInfo = if ('@' in authority) authority.substringBeforeLast('@') + "@" else ""
        val hostPort = authority.substringAfterLast('@')
        val ipv6 = hostPort.startsWith("[")
        val host = if (ipv6) {
            hostPort.substringBefore(']')
                .plus("]")
        } else {
            hostPort.substringBefore(':')
        }
        val port = if (ipv6) hostPort.substringAfter(']', "") else hostPort.substringAfter(':', "")
        val defaultPort = (scheme == "https" && port == "443") || (scheme == "http" && port == "80")

        val pathAndQuery = tail
        val query = pathAndQuery.substringAfter('?', "")
        val cleanQuery = query.split('&')
            .filter { it.isNotBlank() && it.substringBefore('=').lowercase() !in TRACKING_PARAMS }
            .joinToString("&")
        val pathOnly = pathAndQuery.substringBefore('?') // whole string when no query
        val rebuiltQuery = if (cleanQuery.isEmpty()) "" else "?$cleanQuery"

        val authorityNormalized = buildString {
            append(userInfo)
            append(host.lowercase())
            if (port.isNotEmpty() && !defaultPort) append(":").append(port)
        }
        return "$scheme://$authorityNormalized$pathOnly$rebuiltQuery"
    }

    /** data:/javascript:/ftp-style URIs that the http(s) pattern does not capture. */
    private fun findDangerousScheme(text: String): String? {
        val lower = text.lowercase()
        return when {
            "data:text/html" in lower -> lower.substring(lower.indexOf("data:text/html")).take(80)
            "javascript:" in lower -> "javascript:"
            "ftp://" in lower -> lower.substring(lower.indexOf("ftp://")).split(Regex("\\s")).first()
            else -> null
        }
    }

    private fun signal(id: String, label: String, weight: Double, confidence: Double, detail: String) =
        RiskSignal(
            id = id,
            category = RiskCategory.LINK,
            label = label,
            weight = weight,
            confidence = confidence,
            source = SignalSource.LOCAL_DETECTOR,
            detail = detail,
        )

    private fun extractScheme(url: String): String = url.substringBefore(":", "")

    private fun extractAuthority(url: String): String = url.substringAfter("://", "").substringBefore('/')

    private fun extractHost(url: String): String? {
        val authority = extractAuthority(url)
        if (authority.isEmpty()) return null
        val hostPart = authority.substringAfterLast('@')
        return hostPart.substringBefore(':').takeIf { it.isNotBlank() }
    }

    private fun String.isIpAddress(): Boolean = IP_HOST.matcher(this).matches()

    /** True when [host] is within small edit distance of the brand but not the real domain. */
    private fun isTyposquat(host: String, brand: String): Boolean {
        val registrable = host.substringBeforeLast('.')
        if (registrable == brand) return false
        val distance = levenshtein(registrable, brand)
        return distance in 1..2 && brand !in host
    }

    private fun levenshtein(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1).also { it[0] = i }
            for (j in 1..b.length) {
                val substitution = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, substitution)
            }
            previous = current
        }
        return previous[b.length]
    }

    private companion object {
        val URL_PATTERN = Regex("(?i)\\b(?:https?|ftp)://[^\\s<>\"']+")

        val IP_HOST = java.util.regex.Pattern.compile(
            "\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}(:\\d+)?",
        )

        val HOST_LIKE_IN_PATH = java.util.regex.Pattern.compile("/.{4,}\\.(com|net|org|io|ru|info)(/|$)")

        val SHORTENER_HOSTS = setOf("bit.ly", "tinyurl.com", "t.co", "is.gd", "cutt.ly", "rb.gy", "shorturl.at")

        val RISKY_TLDS = setOf("zip", "mov", "top", "xyz", "gq", "tk", "cf", "work", "click")

        val DANGEROUS_SCHEMES = setOf("javascript", "data", "ftp", "file")

        val TRACKING_PARAMS = setOf(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "mc_cid", "mc_eid", "igshid", "ref_src", "ref",
        )

        const val SUBDOMAIN_DEPTH_LIMIT = 4
        const val MAX_URL_LENGTH = 120

        val BRAND_DOMAINS = mapOf(
            "paypal" to "paypal.com",
            "google" to "google.com",
            "microsoft" to "microsoft.com",
            "apple" to "apple.com",
            "amazon" to "amazon.com",
            "netflix" to "netflix.com",
            "facebook" to "facebook.com",
            "instagram" to "instagram.com",
            "whatsapp" to "whatsapp.com",
            "outlook" to "outlook.com",
            "sbi" to "sbi.co.in",
            "hdfcbank" to "hdfcbank.com",
            "icicibank" to "icicibank.com",
        )
    }
}
