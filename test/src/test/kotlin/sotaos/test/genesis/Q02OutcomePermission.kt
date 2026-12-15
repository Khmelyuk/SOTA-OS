package sotaos.test.genesis

import java.sql.Connection

/** Same synthetic W issuer/clock/permission model; result-finalization is a separately enrolled test grant. */
internal fun Connection.authorizeSourceOutcome(
    source: Q02SourceOutcome,
    key: Q02AttemptKey,
    actor: String,
    trust: A3Trust
) {
    check(trust.mayReadReceipts && a3Number("SELECT may_read FROM w_state") == 1L) { "Current read right required" }
    if (journalFind(key.attempt, key.digest) == source.decision) return // Exact terminal replay is a read.
    when (val decision = source.decision) {
        is Q02AttemptDecision.Refused -> Q02WAuthority(this).verify(decision.proof, actor)
        is Q02AttemptDecision.Applied -> verifyResultGrant(source.store, key, actor)
        is Q02AttemptDecision.Pending -> error("Pending is not a result")
    }
}

private fun Connection.verifyResultGrant(store: String, key: Q02AttemptKey, actor: String) {
    check(a3Text("SELECT store_id FROM w_state") == store &&
        a3Number("SELECT generation FROM w_state") == key.generation)
    val count = prepareStatement("""SELECT count(*) FROM w_grants g JOIN w_issuers i ON g.issuer=i.id
        CROSS JOIN w_state s WHERE g.id='result-grant' AND g.actor=? AND g.store_id=? AND g.attempt=?
        AND g.digest=? AND g.generation=? AND g.action='finalize-result' AND g.revoked=0
        AND i.may_delegate=1 AND i.store_id=g.store_id AND i.action=g.action
        AND g.valid_from>=i.valid_from AND g.valid_until<=i.valid_until
        AND g.valid_from<=s.now AND s.now<g.valid_until AND g.valid_from<g.valid_until""").use { statement ->
        listOf(actor, store, key.attempt, key.digest, key.generation).forEachIndexed { i, v ->
            statement.setObject(i + 1, v)
        }
        statement.executeQuery().use { check(it.next()); it.getInt(1) }
    }
    check(count == 1) { "Explicit competent current scoped result-reconciliation right required" }
}
