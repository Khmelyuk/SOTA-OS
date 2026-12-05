package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.util.UUID

/** All modeled writers check this row inside the same SQLite write transaction as the effect. */
internal class Q02WriteAuthority(private val db: Connection) {
    fun register(key: Q02AttemptKey, command: A3Command) = db.a3Transaction(A3Hooks()) {
        check(key.digest == command.digest() && key.generation == db.a3Number("SELECT generation FROM executor"))
        db.journalUpdate("INSERT INTO write_attempts VALUES (?,?,?,'OPEN',NULL)",
            key.attempt, key.digest, key.generation)
    }

    fun requireOpen(key: Q02AttemptKey) {
        check(key.generation == db.a3Number("SELECT generation FROM executor")) { "Old executor generation" }
        check(state(key).first == "OPEN") { "Attempt is permanently closed to writes" }
    }

    /** Called ONLY after a3Transaction has confirmed ROLLBACK, never just because a caller caught an exception. */
    fun sealRollback(key: Q02AttemptKey, command: A3Command): Q02NoEffectProof = db.a3Transaction(A3Hooks()) {
        check(command.digest() == key.digest)
        val previous = state(key)
        check(Q02SqliteQueries(db).find(command) == null) { "An operation exists; cannot attest nonexecution" }
        val barrier = previous.second ?: UUID.randomUUID().toString()
        if (previous.first == "OPEN") {
            check(db.journalUpdate("UPDATE write_attempts SET status='CLOSED',barrier=? " +
                "WHERE attempt=? AND digest=? AND generation=? AND status='OPEN'",
                barrier, key.attempt, key.digest, key.generation) == 1)
        }
        // This commit serializes against every attempt write. Future retries fail requireOpen before their effect.
        Q02NoEffectProof(key, db.a3Text("SELECT store_id FROM executor"), barrier)
    }

    fun verifies(proof: Q02NoEffectProof): Boolean {
        val key = proof.key
        return db.prepareStatement("""SELECT count(*) FROM write_attempts,executor WHERE attempt=? AND digest=?
            AND write_attempts.generation=? AND status='CLOSED' AND barrier=? AND store_id=?
            AND executor.generation=? AND length(trim(barrier))>0""").use { statement ->
            listOf(key.attempt, key.digest, key.generation, proof.barrier, proof.storeId, key.generation)
                .forEachIndexed { i, v ->
                statement.setObject(i + 1, v)
            }
            statement.executeQuery().use { row -> check(row.next()); row.getInt(1) == 1 }
        }
    }

    private fun state(key: Q02AttemptKey): Pair<String, String?> =
        db.prepareStatement("SELECT status,barrier FROM write_attempts WHERE attempt=? AND digest=? AND generation=?")
            .use { statement ->
                statement.setString(1, key.attempt)
                statement.setString(2, key.digest)
                statement.setLong(3, key.generation)
                statement.executeQuery().use { row ->
                    check(row.next()) { "No authoritative attempt record" }
                    row.getString(1) to row.getString(2)
                }
            }
}

internal fun initializeWriteAuthority(path: Path) = a4Connection(path).use { db ->
    db.a3Transaction(A3Hooks()) {
        db.a3Sql("CREATE TABLE executor (store_id TEXT NOT NULL, generation INTEGER NOT NULL)")
        db.journalUpdate("INSERT INTO executor VALUES (?,1)", UUID.randomUUID().toString())
        db.a3Sql("""CREATE TABLE write_attempts (attempt TEXT PRIMARY KEY, digest TEXT NOT NULL,
            generation INTEGER NOT NULL, status TEXT NOT NULL CHECK(status IN ('OPEN','CLOSED')), barrier TEXT)""")
        db.a3Sql("""CREATE TRIGGER closed_attempt_immutable BEFORE UPDATE ON write_attempts
            WHEN OLD.status='CLOSED' BEGIN SELECT RAISE(ABORT,'Closed attempt is immutable'); END""")
    }
}
