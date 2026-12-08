package dev.vigil.os.backend.storage

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Passphrase management for the encrypted history database.
 *
 * The passphrase is generated once (32 random bytes), stored in
 * EncryptedSharedPreferences whose keys are held in the Android Keystore,
 * and never leaves the device. Losing the Keystore (e.g. a factory reset)
 * invalidates the database — the correct failure mode for security history:
 * unreadable, not decryptable by an attacker.
 */
object EncryptedDbPassphrase {

    private const val PREFS_FILE = "vigil_db_key_store"
    private const val KEY_PASSPHRASE = "vigil_db_passphrase"

    @Volatile
    private var cached: ByteArray? = null

    /** Returns the stable passphrase, creating it on first use. */
    fun passphrase(context: Context): ByteArray {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val prefs = prefs(context)
            val existing = prefs.getString(KEY_PASSPHRASE, null)
            val value = if (existing != null) {
                existing
            } else {
                val generated = generate()
                prefs.edit().putString(KEY_PASSPHRASE, generated).apply()
                generated
            }
            cached = value.toByteArray(Charsets.ISO_8859_1)
            return value.toByteArray(Charsets.ISO_8859_1)
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    private fun generate(): String {
        val bytes = ByteArray(PASSPHRASE_BYTES)
        java.security.SecureRandom().nextBytes(bytes)
        // ISO-8859-1 round-trip keeps every byte reversible through the
        // String storage layer without Base64 size growth.
        return String(bytes, Charsets.ISO_8859_1)
    }

    private const val PASSPHRASE_BYTES = 32
}
