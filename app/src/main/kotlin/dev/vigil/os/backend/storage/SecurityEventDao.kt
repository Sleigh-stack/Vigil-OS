package dev.vigil.os.backend.storage

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One stored security event. Domain objects are mapped at the store boundary;
 * [contributionsJson] holds the serialized per-signal score ledger so the
 * explainable detail view survives restarts.
 */
@Entity(tableName = "security_events", indices = [androidx.room.Index("occurredAtEpochMs")])
data class SecurityEventEntity(
    @PrimaryKey val id: String,
    val category: String,
    val title: String,
    val detail: String,
    val occurredAtEpochMs: Long,
    val score: Int,
    val band: String,
    val recommendedAction: String,
    val summary: String,
    val decisionPath: String,
    val redacted: Boolean,
    val explanation: String,
    val contributionsJson: String,
    val sourcePackage: String? = null,
    val handled: Boolean = false,
    val secondOpinionVerdict: String? = null,
    val secondOpinionReasonsJson: String = "[]",
    val secondOpinionAdvice: String? = null,
    val secondOpinionStatus: String = "NOT_REQUESTED",
    val secondOpinionError: String? = null,
    val secondOpinionAutomatic: Boolean = false,
)

@Dao
interface SecurityEventDao {

    @Upsert
    suspend fun upsert(event: SecurityEventEntity)

    @Upsert
    suspend fun upsertAll(events: List<SecurityEventEntity>)

    @Query("SELECT * FROM security_events ORDER BY occurredAtEpochMs DESC, id DESC LIMIT :limit")
    fun observeNewestFirst(limit: Int): Flow<List<SecurityEventEntity>>

    @Query("SELECT COUNT(*) FROM security_events")
    suspend fun count(): Int

    /**
     * Keeps the table bounded: removes everything outside the newest [limit]
     * rows. Called opportunistically after inserts.
     */
    @Query(
        "DELETE FROM security_events WHERE id NOT IN " +
            "(SELECT id FROM security_events ORDER BY occurredAtEpochMs DESC, id DESC LIMIT :limit)",
    )
    suspend fun trimBeyond(limit: Int)

    /** Wipes all stored history (user-initiated "clear alert history"). */
    @Query("DELETE FROM security_events")
    suspend fun clearAll()

    /** Flips the handled flag for one event ("Mark as handled" action). */
    @Query("UPDATE security_events SET handled = :handled WHERE id = :id")
    suspend fun setHandled(id: String, handled: Boolean)

    /** Loads one event by id (dismissal dedup / detail view refresh). */
    @Query("SELECT * FROM security_events WHERE id = :id")
    suspend fun byId(id: String): SecurityEventEntity?
}
