package sotaos.test.genesis

import java.sql.Connection
import java.sql.ResultSet

internal fun Connection.journalView(read: () -> A3State): Q02VisibleRead {
    val pending = createStatement().use { statement ->
        statement.executeQuery("SELECT attempt FROM conflicts UNION ALL " +
            "SELECT attempt FROM attempts WHERE status='INTENT' LIMIT 1").use { row ->
            if (row.next()) row.getString(1) else null
        }
    }
    if (pending != null) return Q02VisibleRead.AwaitingReconciliation(pending)
    val head = journalHead()
    val state = read()
    return if (state.value == head.second && state.resourceRevision == head.third)
        Q02VisibleRead.Confirmed(state.value, state.resourceRevision)
    else Q02VisibleRead.AwaitingReconciliation(head.first)
}

private fun Connection.journalHead(): Triple<String, Long, Long> = createStatement().use { statement ->
    statement.executeQuery("SELECT attempt,value,revision FROM attempts WHERE status='RESULT' " +
        "ORDER BY revision DESC LIMIT 1").use { row ->
        if (row.next()) Triple(row.getString(1), row.getLong(2), row.getLong(3))
        else Triple("fixture-baseline", 0L, 0L) // Synthetic baseline. A refusal never invents a successful revision.
    }
}

internal fun Connection.journalUpdate(sql: String, vararg values: Any): Int = prepareStatement(sql).use { statement ->
    values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
    statement.executeUpdate()
}

internal fun Connection.journalFind(attempt: String, digest: String): Q02AttemptDecision? {
    val conflict = prepareStatement("SELECT count(*) FROM conflicts WHERE attempt=?").use { statement ->
        statement.setString(1, attempt)
        statement.executeQuery().use { row -> check(row.next()); row.getInt(1) != 0 }
    }
    if (conflict) throw Q02JournalConflict(attempt)
    return prepareStatement("SELECT * FROM attempts WHERE attempt=?").use { statement ->
        statement.setString(1, attempt)
        statement.executeQuery().use { row ->
            if (!row.next()) null else row.journalDecision(attempt, digest)
        }
    }
}

private fun ResultSet.journalDecision(attempt: String, digest: String): Q02AttemptDecision {
    check(getString("digest") == digest) { "Attempt digest mismatch" }
    val key = Q02AttemptKey(attempt, digest, getLong("generation"))
    return when (getString("status")) {
        "INTENT" -> Q02AttemptDecision.Pending(key)
        "REFUSED" -> Q02AttemptDecision.Refused(Q02NoEffectProof(key, getString("proof_store"), getString("barrier")))
        else -> Q02AttemptDecision.Applied(Q02JournalResult(digest, getString("intent"), getString("resource"),
            A3Receipt(getString("command_id"), getString("operation_id"), getString("actor"),
                getString("appointment"), getLong("value"), getLong("revision")), key.generation))
    }
}

internal fun Q02AttemptDecision.generation(): Long = when (this) {
    is Q02AttemptDecision.Pending -> key.generation
    is Q02AttemptDecision.Applied -> result.generation
    is Q02AttemptDecision.Refused -> proof.key.generation
}

internal fun Connection.journalStore(key: Q02AttemptKey, next: Q02AttemptDecision) {
    val count = when (next) {
        is Q02AttemptDecision.Applied -> {
            val r = next.result
            journalUpdate("""UPDATE attempts SET status='RESULT',actor=?,appointment=?,value=?,revision=?
                WHERE attempt=? AND digest=? AND generation=? AND command_id=? AND operation_id=?
                AND intent=? AND resource=? AND status='INTENT'""",
                r.receipt.actor, r.receipt.appointment, r.receipt.value, r.receipt.revision,
                key.attempt, key.digest, key.generation,
                r.receipt.commandId, r.receipt.operationId, r.intent, r.resource)
        }
        is Q02AttemptDecision.Refused -> journalUpdate("""UPDATE attempts SET status='REFUSED',proof_store=?,barrier=?
            WHERE attempt=? AND digest=? AND generation=? AND status='INTENT'""",
            next.proof.storeId, next.proof.barrier, key.attempt, key.digest, key.generation)
        is Q02AttemptDecision.Pending -> error("Cannot finalize as an intent")
    }
    check(count == 1) { "Outcome does not match original intent" }
}
