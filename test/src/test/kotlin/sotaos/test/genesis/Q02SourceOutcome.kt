package sotaos.test.genesis

import java.sql.Connection

internal data class Q02SourceOutcome(val store: String, val decision: Q02AttemptDecision)

/** Called only from the admitted S transaction; absence is never a terminal outcome. */
internal fun Connection.sourceOutcome(command: A3Command, key: Q02AttemptKey): Q02SourceOutcome? {
    val state = if (key.digest == command.digest() && key.generation == a3Number("SELECT generation FROM executor"))
        boundAttempt(key) else null
    if (state == null) return null
    val sql = Q02SqliteQueries(this)
    val receipt = sql.find(command) // Rejects changed command/operation/intent/digest and incomplete receipts.
    val store = a3Text("SELECT store_id FROM executor")
    val decision = when {
        state.first == "CLOSED" && !state.second.isNullOrBlank() && receipt == null ->
            Q02AttemptDecision.Refused(Q02NoEffectProof(key, store, checkNotNull(state.second)))
        state.first == "OPEN" && state.second == null && receipt != null -> {
            check(receipt.actor == command.envelope.actor.value &&
                receipt.appointment == command.envelope.appointmentId)
            check(receipt.revision == command.expectedRevision + 1)
            val current = sql.inspect()
            check(current.resourceRevision >= receipt.revision)
            check(current.resourceRevision != receipt.revision || current.value == receipt.value)
            Q02AttemptDecision.Applied(Q02JournalResult(key.digest, command.intent,
                command.envelope.capability.resource, receipt, key.generation))
        }
        else -> null // OPEN without a result or CLOSED with success is not proof of nonexecution.
    }
    return decision?.let { Q02SourceOutcome(store, it) }
}

private fun Connection.boundAttempt(key: Q02AttemptKey): Pair<String, String?>? =
    prepareStatement("SELECT digest,generation,status,barrier FROM write_attempts WHERE attempt=?").use { s ->
        s.setString(1, key.attempt)
        s.executeQuery().use { r ->
            if (!r.next() || r.getString(1) != key.digest || r.getLong(2) != key.generation) null
            else r.getString(3) to r.getString(4)
        }
    }
