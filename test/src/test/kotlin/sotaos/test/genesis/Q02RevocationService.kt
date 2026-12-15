package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection

/** Single test writer and trusted independent file are assumptions, NOT distributed atomicity/fencing. */
internal class Q02RevocationService(private val path: Path, private val witness: Q02DurableWitness) {
    fun revoke(request: Q02RevocationRequest, boundary: (String) -> Unit = {}): Q02RevocationRecord? {
        val fresh = witness.reserve(request) // Never touch W until independent INTENT commit is acknowledged.
        if (fresh) {
            boundary("AFTER_INTENT")
            a4Connection(path).use { db ->
                db.a3Transaction(A3Hooks()) {
                    check(witness.find(request.id) == Q02RevocationRecord(request))
                    check(db.wHistory() == request.from && db.wStateHash() == request.from.stateHash)
                    db.verifyRevocationScope(request)
                    check(db.journalUpdate("UPDATE w_grants SET revoked=1 WHERE id=? AND version=? AND revoked=0",
                        request.grant, request.version) == 1)
                    db.journalUpdate("INSERT INTO w_revocations VALUES (?,?)", request.id, request.binding())
                    db.advanceWHistory(request.from)
                }
            }
            boundary("AFTER_W_COMMIT")
            val result = reconcile(request) // Reopen W; do not use a proof left in the writer's memory.
            boundary("AFTER_CONFIRM")
            return result
        }
        return witness.find(request.id)?.takeIf { it.next != null }
    }

    fun reconcile(request: Q02RevocationRequest): Q02RevocationRecord? {
        val prior = checkNotNull(witness.find(request.id))
        check(prior.request == request)
        val result = if (prior.next != null) prior else a4Connection(path).use { db ->
            db.a3Transaction(A3Hooks()) { db.confirmedRevocation(request) }
        }
        return result?.let { witness.finish(it) }
    }
}

private fun Connection.verifyRevocationScope(request: Q02RevocationRequest) {
    check(a3Text("SELECT store_id FROM w_state") == request.store)
    check(a3Number("SELECT generation FROM w_state") == request.generation)
}

private fun Connection.confirmedRevocation(request: Q02RevocationRequest): Q02RevocationRecord? {
    verifyRevocationScope(request)
    val mark = wHistory()
    check(mark.stateHash == wStateHash())
    val exact = prepareStatement("""SELECT count(*) FROM w_revocations r JOIN w_grants g
        WHERE r.id=? AND r.binding=? AND g.id=? AND g.version=? AND g.revoked=1""").use { query ->
        listOf(request.id, request.binding(), request.grant, request.version).forEachIndexed { i, value ->
            query.setObject(i + 1, value)
        }
        query.executeQuery().use { check(it.next()); it.getLong(1) == 1L }
    }
    val predecessor = prepareStatement("SELECT root,state_hash FROM w_history WHERE position=?").use { query ->
        query.setLong(1, request.from.position)
        query.executeQuery().use { it.next() && it.getString(1) == request.from.root &&
            it.getString(2) == request.from.stateHash }
    }
    return if (exact && predecessor && mark.position == request.from.position + 1) {
        Q02RevocationRecord(request, mark, "REVOKED:${request.binding()}:${mark.position}:${mark.root}")
    } else null // Absence, old matching copies or a timeout never prove completion/non-execution.
}
