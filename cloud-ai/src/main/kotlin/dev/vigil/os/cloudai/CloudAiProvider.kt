package dev.vigil.os.cloudai

import dev.vigil.os.riskengine.model.RiskCategory
import dev.vigil.os.riskengine.model.RiskSignal
import dev.vigil.os.riskengine.model.SignalSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Why a second opinion could not be obtained, in a form the UI can translate
 * into one honest, human sentence. Raw exceptions never reach users.
 */
enum class CloudFailureKind {
    /** Nothing configured yet — the user must set up a service first. */
    NOT_CONFIGURED,

    /** The key was rejected. The user should re-check their credentials. */
    AUTH_FAILED,

    /** The service refused the request (rate limit, quota, bad request). */
    REQUEST_REJECTED,

    /** The service answered, but in a form Vigil could not understand. */
    MALFORMED_RESPONSE,

    /** No usable route to the service (offline, DNS, timeout). */
    NETWORK,
}

/** Raised for any cloud escalation failure; callers must degrade gracefully. */
class CloudAiException(
    message: String,
    val kind: CloudFailureKind = CloudFailureKind.NETWORK,
    cause: Throwable? = null,
) : IOException(message, cause)

/** What Vigil sends to the cloud model. Already redacted by the caller. */
@Serializable
data class CloudAnalysisPayload(
    val requestId: String,
    val category: String,
    val title: String,
    val excerpt: String,
    val metadata: Map<String, String> = emptyMap(),
)

/** One risk signal produced by the cloud model. Advisory input for the rules engine. */
@Serializable
data class CloudSignal(
    val id: String,
    val label: String,
    val weight: Double,
    val confidence: Double,
    val detail: String? = null,
)

/** Structured answer expected from the cloud model. */
@Serializable
data class CloudAnalysisResponse(
    val signals: List<CloudSignal> = emptyList(),
    val confidence: Double = 0.0,
    val rationale: String = "",
)

/**
 * Contract for the cloud escalation tier. Implementations receive the
 * minimum necessary, already-redacted information and must never receive
 * API keys from Vigil's source code.
 */
interface CloudAiProvider {
    val descriptor: String

    /** False when no endpoint/credentials are present; callers skip escalation. */
    val isConfigured: Boolean

    suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse
}

/**
 * Destination of a second-opinion request. [CloudEndpoint.GENERIC_OPENAI_COMPATIBLE]
 * reads from environment variables (JVM hosts, tests); on Android the user's
 * own configuration is supplied through the runtime constructor parameters of
 * [HttpCloudAiProvider]. URLs, model names and API keys are never compiled
 * into Vigil.
 */
data class CloudEndpoint(
    val providerName: String,
    val baseUrlEnvVar: String,
    val apiKeyEnvVar: String?,
    val requestPath: String,
    val modelEnvVar: String? = null,
    val defaultModel: String? = null,
) {
    val baseUrl: String?
        get() = System.getenv(baseUrlEnvVar)?.trim()?.takeIf { it.isNotEmpty() }

    val apiKey: String?
        get() = apiKeyEnvVar?.let { System.getenv(it)?.trim()?.takeIf { v -> v.isNotEmpty() } }

    val model: String?
        get() = modelEnvVar?.let { System.getenv(it)?.trim()?.takeIf { v -> v.isNotEmpty() } } ?: defaultModel

    val isConfigured: Boolean
        get() = !baseUrl.isNullOrEmpty()

    companion object {
        /**
         * Any OpenAI-compatible chat completions endpoint works: hosted
         * vendors, self-hosted gateways or an internal inference service.
         */
        val GENERIC_OPENAI_COMPATIBLE = CloudEndpoint(
            providerName = "openai-compatible",
            baseUrlEnvVar = "VIGIL_CLOUD_BASE_URL",
            apiKeyEnvVar = "VIGIL_CLOUD_API_KEY",
            requestPath = "/v1/chat/completions",
            modelEnvVar = "VIGIL_CLOUD_MODEL",
            defaultModel = "gpt-4o-mini",
        )
    }
}

/** User-supplied second-opinion service configuration (never a compiled value). */
data class CloudRuntimeConfig(
    val baseUrl: String,
    val apiKey: String?,
    val model: String,
)

private const val SYSTEM_PROMPT =
    "You are the second-opinion analyst for Vigil, an Android security layer. " +
        "Analyse the supplied security event and respond ONLY with a JSON object of the shape " +
        "{\"signals\":[{\"id\":\"string\",\"label\":\"string\",\"weight\":0.0,\"confidence\":0.0,\"detail\":\"string\"}]," +
        "\"confidence\":0.0,\"rationale\":\"string\"}. " +
        "weight and confidence are doubles between 0 and 1. No prose, no markdown fences."

/**
 * HTTP implementation over any OpenAI-compatible chat completions API.
 *
 * Design notes:
 *  - without a runtime config the endpoint, model and key come from the
 *    environment (JVM hosts and tests); on Android the user's own service is
 *    supplied through the runtime constructor parameter
 *  - failures are surfaced as [CloudAiException] with a [CloudFailureKind];
 *    callers decide how to degrade (Vigil continues local-only)
 *  - the model is instructed to return structured JSON and the parser is
 *    tolerant of stray prose around the JSON object
 */
class HttpCloudAiProvider(
    private val endpoint: CloudEndpoint = CloudEndpoint.GENERIC_OPENAI_COMPATIBLE,
    private val runtimeConfig: CloudRuntimeConfig? = null,
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 12_000,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true },
) : CloudAiProvider {

    override val descriptor: String =
        "${endpoint.providerName} cloud AI (env-configured)"

    override val isConfigured: Boolean
        get() = runtimeConfig != null || endpoint.isConfigured

    /** Effective settings: runtime config first, environment fallback. */
    private val effectiveBaseUrl: String?
        get() = runtimeConfig?.baseUrl ?: endpoint.baseUrl

    private val effectiveApiKey: String?
        get() = runtimeConfig?.apiKey ?: endpoint.apiKey

    private val effectiveModel: String?
        get() = runtimeConfig?.model ?: endpoint.model

    /**
     * Rejects cleartext endpoints early: second opinions must use HTTPS.
     * Loopback hosts are exempt so local gateways and test servers work.
     */
    private fun secureUrlOrThrow(baseUrl: String): URI {
        val uri = URI(baseUrl.trimEnd('/') + endpoint.requestPath)
        val host = uri.host ?: ""
        val loopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
        if (uri.scheme != "https" && !loopback) {
            throw CloudAiException(
                "Second-opinion services must use HTTPS",
                CloudFailureKind.REQUEST_REJECTED,
            )
        }
        return uri
    }

    override suspend fun analyze(request: CloudAnalysisPayload): CloudAnalysisResponse =
        withContext(Dispatchers.IO) {
            val baseUrl = effectiveBaseUrl
                ?: throw CloudAiException(
                    "Cloud AI is not configured: set ${endpoint.baseUrlEnvVar} " +
                        "(and ${endpoint.apiKeyEnvVar ?: "no key needed"}) before enabling escalation.",
                    CloudFailureKind.NOT_CONFIGURED,
                )
            val connection = try {
                (secureUrlOrThrow(baseUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = this@HttpCloudAiProvider.connectTimeoutMs
                    readTimeout = this@HttpCloudAiProvider.readTimeoutMs
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    effectiveApiKey?.let { setRequestProperty("Authorization", "Bearer $it") }
                }
            } catch (e: CloudAiException) {
                throw e
            } catch (e: Exception) {
                throw CloudAiException("Invalid service address", CloudFailureKind.REQUEST_REJECTED, e)
            }
            try {
                val body = json.encodeToString(
                    buildJsonObject {
                        effectiveModel?.let { put("model", it) }
                        put("temperature", 0.1)
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "system")
                                put("content", SYSTEM_PROMPT)
                            }
                            addJsonObject {
                                put("role", "user")
                                put("content", json.encodeToString(request))
                            }
                        }
                    },
                )
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

                val code = connection.responseCode
                if (code !in 200..299) {
                    throw CloudAiException(
                        "Second-opinion service returned HTTP $code",
                        when (code) {
                            401, 403 -> CloudFailureKind.AUTH_FAILED
                            429 -> CloudFailureKind.REQUEST_REJECTED
                            else -> CloudFailureKind.REQUEST_REJECTED
                        },
                    )
                }
                val envelope = connection.inputStream.bufferedReader().use { it.readText() }
                try {
                    parseContent(json.decodeFromString<OpenAiChatResponse>(envelope))
                } catch (e: CloudAiException) {
                    throw e
                } catch (e: kotlinx.serialization.SerializationException) {
                    throw CloudAiException(
                        "The service answered in a form Vigil couldn't understand",
                        CloudFailureKind.MALFORMED_RESPONSE,
                        e,
                    )
                }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                throw e
            } catch (e: CloudAiException) {
                throw e
            } catch (e: java.net.SocketTimeoutException) {
                throw CloudAiException("The service took too long to answer", CloudFailureKind.NETWORK, e)
            } catch (e: IOException) {
                throw CloudAiException("Could not reach the service", CloudFailureKind.NETWORK, e)
            } catch (e: Exception) {
                throw CloudAiException("Unexpected cloud AI failure: ${e.message}", CloudFailureKind.NETWORK, e)
            } finally {
                connection.disconnect()
            }
        }

    private fun parseContent(envelope: OpenAiChatResponse): CloudAnalysisResponse {
        val content = envelope.choices.firstOrNull()?.message?.content
            ?: throw CloudAiException("Cloud AI response contained no message content", CloudFailureKind.MALFORMED_RESPONSE)
        val start = content.indexOf('{')
        val end = content.lastIndexOf('}')
        if (start < 0 || end <= start) {
            throw CloudAiException("Cloud AI response did not contain a JSON object", CloudFailureKind.MALFORMED_RESPONSE)
        }
        try {
            return json.decodeFromString<CloudAnalysisResponse>(content.substring(start, end + 1))
        } catch (e: Exception) {
            throw CloudAiException(
                "Cloud AI returned a response Vigil could not interpret",
                CloudFailureKind.MALFORMED_RESPONSE,
                e,
            )
        }
    }

    @Serializable
    private data class OpenAiChatResponse(val choices: List<Choice> = emptyList()) {
        @Serializable
        data class Choice(val message: Message = Message())

        @Serializable
        data class Message(val content: String? = null)
    }
}

/** Maps a cloud signal into engine vocabulary, tagged with its advisory source. */
fun CloudSignal.toRiskSignal(category: RiskCategory): RiskSignal = RiskSignal(
    id = id.ifBlank { "cloud." + label.lowercase().replace(' ', '.') },
    category = category,
    label = label,
    weight = weight.coerceIn(0.0, 1.0),
    confidence = confidence.coerceIn(0.0, 1.0),
    source = SignalSource.CLOUD_AI,
    detail = detail ?: "Cloud AI escalation",
)
