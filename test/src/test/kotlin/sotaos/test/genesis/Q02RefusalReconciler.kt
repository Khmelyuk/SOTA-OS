package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.sql.SQLException
import java.sql.ResultSet

/** Fixture-only trusted enrollment, independent of the restored database. Not an A2 trust implementation. */
internal data class Q02RecoverySource(val storeId: String, val generation: Long)
internal class Q02RecoveryAccess(var mayReconcile: Boolean = false, var currentAndComplete: Boolean = false)

/** Reopens the original authority; does not retain an in-memory closure proof from the interrupted worker. */
internal class Q02RefusalReconciler(
    private val path: Path,
    private val source: Q02RecoverySource,
    private val access: Q02RecoveryAccess
) {
    fun authorize() { check(access.mayReconcile) { "Explicit reconciliation permission required" } }

    fun reconstruct(key: Q02AttemptKey, command: A3Command): Q02NoEffectProof? {
        authorize()
        if (!access.currentAndComplete || key.digest != command.digest() || key.generation != source.generation) {
            return null
        }
        return try {
            a4Connection(path).use { db ->
                db.a3Transaction(A3Hooks()) {
                    val proof = db.closedProof(key, source) ?: return@a3Transaction null
                    // Absence alone is insufficient: a matching durable CLOSED barrier is also mandatory.
                    if (Q02SqliteQueries(db).find(command) != null) null else proof
                }
            }
        } catch (_: SQLException) {
            null // Unavailable storage/lock/malformed record is Unknown, never nonexecution.
        }
    }
}

private fun Connection.closedProof(key: Q02AttemptKey, source: Q02RecoverySource): Q02NoEffectProof? =
    prepareStatement("""SELECT barrier FROM write_attempts,executor
        WHERE attempt=? AND digest=? AND write_attempts.generation=? AND status='CLOSED'
        AND store_id=? AND executor.generation=?""").use { statement ->
        listOf(key.attempt, key.digest, key.generation, source.storeId, source.generation)
            .forEachIndexed { i, value -> statement.setObject(i + 1, value) }
        statement.executeQuery().use { it.closedProof(key, source) }
    }

private fun ResultSet.closedProof(key: Q02AttemptKey, source: Q02RecoverySource): Q02NoEffectProof? {
    if (!next()) return null
    val barrier = getString(1)
    return if (barrier.isNullOrBlank() || next()) null else Q02NoEffectProof(key, source.storeId, barrier)
}
