package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager

/** Separate disposable file, opened afresh for every operation; no in-memory result cache on restart. */
internal class Q02ResultJournal(val path: Path, initialize: Boolean = false) {
    init {
        if (initialize) DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.a3Sql("PRAGMA journal_mode=DELETE")
            db.a3Sql("PRAGMA synchronous=FULL")
            db.a3Sql("""CREATE TABLE attempts (
                attempt TEXT PRIMARY KEY, digest TEXT NOT NULL, command_id TEXT NOT NULL UNIQUE,
                operation_id TEXT NOT NULL UNIQUE, intent TEXT NOT NULL UNIQUE, resource TEXT NOT NULL,
                status TEXT NOT NULL CHECK(status IN ('INTENT','RESULT')),
                actor TEXT, appointment TEXT, value INTEGER, revision INTEGER,
                CHECK((status='INTENT' AND actor IS NULL AND appointment IS NULL AND value IS NULL AND revision IS NULL)
                   OR (status='RESULT' AND actor IS NOT NULL AND appointment IS NOT NULL
                       AND value IS NOT NULL AND revision IS NOT NULL)))""")
        }
    }

    fun reserve(attempt: String, command: A3Command, read: () -> A3State) = transaction { db ->
        val visibility = db.journalView(read)
        if (visibility is Q02VisibleRead.AwaitingReconciliation) throw Q02Unreconciled(visibility.attempt)
        db.journalUpdate("INSERT INTO attempts VALUES (?,?,?,?,?,?,'INTENT',NULL,NULL,NULL,NULL)",
            attempt, command.digest(), command.envelope.id, command.envelope.operationId,
            command.intent, command.envelope.capability.resource)
    }

    fun complete(attempt: String, result: Q02JournalResult, afterCommit: () -> Unit = {}) {
        transaction { db ->
            val previous = db.journalLookup(attempt, result.digest)
            if (previous != null) {
                check(previous == result) { "Conflicting journal result" }
            } else {
                val receipt = result.receipt
                val count = db.journalUpdate("""UPDATE attempts SET status='RESULT',actor=?,appointment=?,value=?,revision=?
                    WHERE attempt=? AND digest=? AND command_id=? AND operation_id=? AND intent=? AND resource=?
                    AND status='INTENT'""", receipt.actor, receipt.appointment, receipt.value, receipt.revision,
                    attempt, result.digest, receipt.commandId, receipt.operationId, result.intent, result.resource)
                check(count == 1) { "Result does not match original intent" }
            }
        }
        afterCommit() // Outside transaction: lost acknowledgement cannot roll back the recorded R.
    }

    fun lookup(attempt: String, digest: String): Q02JournalResult? = transaction { it.journalLookup(attempt, digest) }

    // Hold the journal write order throughout the state read: no new I can race between guard and observation.
    fun visible(read: () -> A3State): Q02VisibleRead = transaction { it.journalView(read) }

    private fun <T> transaction(block: (Connection) -> T): T = a4Connection(path).use { db ->
        db.a3Sql("BEGIN IMMEDIATE")
        try {
            val result = block(db)
            db.a3Sql("COMMIT")
            result
        } catch (failure: Throwable) {
            runCatching { db.a3Sql("ROLLBACK") }.exceptionOrNull()?.let { failure.addSuppressed(it) }
            throw failure
        }
    }
}

private fun Connection.journalView(read: () -> A3State): Q02VisibleRead {
    val pending = journalPending()
    if (pending != null) return Q02VisibleRead.AwaitingReconciliation(pending)
    val head = journalHead()
    val state = read()
    return if (state.value == head.second && state.resourceRevision == head.third)
        Q02VisibleRead.Confirmed(state.value, state.resourceRevision)
    else Q02VisibleRead.AwaitingReconciliation(head.first) // Complete R cannot certify an older local file.
}

private fun Connection.journalPending(): String? = createStatement().use { statement ->
    statement.executeQuery("SELECT attempt FROM attempts WHERE status='INTENT' LIMIT 1").use { row ->
        if (row.next()) row.getString(1) else null
    }
}

private fun Connection.journalHead(): Triple<String, Long, Long> = createStatement().use { statement ->
    statement.executeQuery("SELECT attempt,value,revision FROM attempts WHERE status='RESULT' " +
        "ORDER BY revision DESC LIMIT 1").use { row ->
        if (row.next()) Triple(row.getString(1), row.getLong(2), row.getLong(3))
        else Triple("fixture-baseline", 0L, 0L) // Explicit trusted zero-counter baseline, not production evidence.
    }
}

private fun Connection.journalUpdate(sql: String, vararg values: Any): Int = prepareStatement(sql).use { statement ->
    values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
    statement.executeUpdate()
}

private fun Connection.journalLookup(attempt: String, digest: String): Q02JournalResult? =
    prepareStatement("SELECT * FROM attempts WHERE attempt=?").use { statement ->
        statement.setString(1, attempt)
        statement.executeQuery().use { row ->
            check(row.next()) { "Attempt not found; absence is not proof of nonexecution" }
            check(row.getString("digest") == digest) { "Attempt digest mismatch" }
            if (row.getString("status") == "INTENT") null else Q02JournalResult(
                digest, row.getString("intent"), row.getString("resource"),
                A3Receipt(row.getString("command_id"), row.getString("operation_id"), row.getString("actor"),
                    row.getString("appointment"), row.getLong("value"), row.getLong("revision"))
            )
        }
    }
