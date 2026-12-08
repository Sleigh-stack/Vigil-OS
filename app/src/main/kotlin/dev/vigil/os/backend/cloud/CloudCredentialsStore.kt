package dev.vigil.os.backend.cloud

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.vigil.os.cloudai.CloudRuntimeConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's own second-opinion service configuration: base URL, model and
 * API key. The key is stored in [EncryptedSharedPreferences] whose keys live
 * in the Android Keystore — never in source code, never in the APK, never in
 * plaintext preferences. A factory reset destroys the Keystore key and with
 * it the stored credential, which is the correct failure mode for a secret.
 */
class CloudCredentialsStore(context: Context) {

    private val prefs = createPrefs(context)

    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<CloudRuntimeConfig?> = _config.asStateFlow()

    /** True when a usable service configuration is present. */
    val isConfigured: Boolean
        get() = _config.value != null

    /**
     * Saves (or replaces) the service configuration. Values are trimmed;
     * an empty key is stored as absent — some self-hosted gateways do not
     * require authentication.
     */
    fun save(baseUrl: String, model: String, apiKey: String) {
        val trimmedUrl = baseUrl.trim().trimEnd('/')
        val trimmedModel = model.trim()
        val trimmedKey = apiKey.trim()
        if (trimmedUrl.isEmpty() || trimmedModel.isEmpty()) return
        prefs.edit()
            .putString(KEY_BASE_URL, trimmedUrl)
            .putString(KEY_MODEL, trimmedModel)
            .putString(KEY_API_KEY, trimmedKey.takeIf { it.isNotEmpty() })
            .apply()
        _config.value = CloudRuntimeConfig(trimmedUrl, trimmedKey.takeIf { it.isNotEmpty() }, trimmedModel)
    }

    /** Removes the stored credential entirely ("Disconnect" in settings). */
    fun clear() {
        prefs.edit().clear().apply()
        _config.value = null
    }

    private fun loadConfig(): CloudRuntimeConfig? {
        val url = prefs.getString(KEY_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val model = prefs.getString(KEY_MODEL, null)?.takeIf { it.isNotBlank() } ?: return null
        val key = prefs.getString(KEY_API_KEY, null)?.takeIf { it.isNotBlank() }
        return CloudRuntimeConfig(url, key, model)
    }

    private fun createPrefs(context: Context): android.content.SharedPreferences = try {
        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (t: Throwable) {
        // A corrupted Keystore entry must never crash startup: fall back to
        // a fresh encrypted file (old credentials are discarded, which is
        // safe — the user simply re-enters them).
        android.util.Log.e("Vigil.CloudCreds", "Encrypted credential store unreadable; resetting", t)
        context.deleteSharedPreferences(PREFS_FILE)
        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private companion object {
        const val PREFS_FILE = "vigil_cloud_credentials"
        const val KEY_BASE_URL = "base_url"
        const val KEY_MODEL = "model"
        const val KEY_API_KEY = "api_key"
    }
}
