package dev.vigil.os.backend.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.vigil.os.riskengine.event.InMemorySecurityEventStore
import dev.vigil.os.riskengine.event.SecurityEventStore
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

/**
 * Vigil's on-disk store, encrypted at rest with SQLCipher.
 *
 * Schema history:
 *  - v1: initial security_events table
 *  - v2: adds source_package and handled columns (alert actions + dismissal);
 *        the migration is additive with defaults, so history survives intact.
 *
 * The schema JSON is exported to app/schemas on every build so future
 * versions register real, reviewed migrations instead of destroying history.
 */
@Database(
    entities = [SecurityEventEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class VigilDatabase : RoomDatabase() {

    abstract fun securityEventDao(): SecurityEventDao

    companion object {
        /**
         * The encrypted history file. The legacy plaintext store from earlier
         * builds was also called "vigil.db"; the encrypted store uses a
         * distinct name and the old file is removed on launch by
         * [deleteLegacyPlaintextDb]. Never change this name casually — Room
         * would open a fresh empty file and all stored history would
         * disappear from the UI.
         */
        const val NAME = "vigil-secure.db"

        /**
         * SQLCipher's JNI bridge is NOT loaded by the class loader — using
         * [SupportOpenHelperFactory] without an explicit
         * `System.loadLibrary("sqlcipher")` crashes with
         * `UnsatisfiedLinkError: nativeOpen` on the first database open.
         * Held as a lazy [Result] so a load failure is a capturable value
         * (degrade to in-memory history) instead of an
         * `ExceptionInInitializerError` tearing the app down.
         */
        private val sqlcipherLoad: Result<Unit> by lazy {
            runCatching { System.loadLibrary(SQLCIPHER_NATIVE_LIBRARY) }
        }

        fun build(context: Context): SecurityEventStore =
            try {
                sqlcipherLoad.getOrThrow()
                Room.databaseBuilder(context, VigilDatabase::class.java, NAME)
                    .openHelperFactory(
                        SupportOpenHelperFactory(EncryptedDbPassphrase.passphrase(context)),
                    )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    // No destructive fallback: user security history must
                    // survive upgrades. New schema versions must add real,
                    // reviewed migrations.
                    .build()
                    .securityEventDao()
                    .let(::RoomSecurityEventStore)
            } catch (t: Throwable) {
                // Degraded mode: analysis, alerts and suggestions all keep
                // working; history simply resets when the process dies.
                // Crash-at-startup would be the worse failure mode. Logged
                // loudly so degraded storage is never silent.
                android.util.Log.e(
                    "Vigil.VigilDatabase",
                    "Encrypted history unavailable — falling back to in-memory store",
                    t,
                )
                inMemoryFallback()
            }

        /** Fallback store when SQLCipher is unavailable. */
        private fun inMemoryFallback(): SecurityEventStore =
            InMemorySecurityEventStore(maxEvents = 500)

        /**
         * Legacy plaintext database from earlier builds (before the SQLCipher
         * upgrade). Removing it on launch guarantees no unencrypted security
         * history survives on disk.
         */
        fun deleteLegacyPlaintextDb(context: Context) {
            listOf("vigil.db", "vigil.db-shm", "vigil.db-wal").forEach { name ->
                File(context.getDatabasePath(name).path).delete()
            }
        }

        private const val SQLCIPHER_NATIVE_LIBRARY = "sqlcipher"

        /** v1 → v2: add the alert-action columns with non-null defaults. */
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN sourcePackage TEXT DEFAULT NULL",
                )
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN handled INTEGER DEFAULT 0 NOT NULL",
                )
            }
        }

        /** v2 → v3: second-opinion result fields (additive, all nullable/defaulted). */
        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionVerdict TEXT DEFAULT NULL",
                )
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionReasonsJson TEXT DEFAULT '[]' NOT NULL",
                )
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionAdvice TEXT DEFAULT NULL",
                )
            }
        }

        /** v3 → v4: second-opinion lifecycle state (additive, all defaulted). */
        private val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionStatus TEXT DEFAULT 'NOT_REQUESTED' NOT NULL",
                )
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionError TEXT DEFAULT NULL",
                )
                db.execSQL(
                    "ALTER TABLE security_events ADD COLUMN secondOpinionAutomatic INTEGER DEFAULT 0 NOT NULL",
                )
            }
        }
    }
}
