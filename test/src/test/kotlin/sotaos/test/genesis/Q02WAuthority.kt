package sotaos.test.genesis

import java.sql.Connection

internal data class Q02WRequest(val actor: String)

/** Synthetic enrolled issuer and clock in W; no real A2 competency, signature or wall-clock implementation. */
internal class Q02WAuthority(private val db: Connection) {
    fun revoke() = db.a3Transaction(A3Hooks()) {
        check(db.journalUpdate("UPDATE w_grants SET revoked=1 WHERE id='grant-1' AND revoked=0") == 1)
    }

    fun verify(proof: Q02NoEffectProof, actor: String) {
        val key = proof.key
        if (db.a3Number("SELECT generation FROM w_state") != key.generation ||
            db.a3Text("SELECT store_id FROM w_state") != proof.storeId) throw Q02Unreconciled(key.attempt)
        val count = db.prepareStatement("""SELECT count(*) FROM w_grants g JOIN w_issuers i ON g.issuer=i.id
            CROSS JOIN w_state s WHERE g.id='grant-1' AND g.actor=? AND g.store_id=? AND g.attempt=?
            AND g.digest=? AND g.generation=? AND g.action='finalize-refusal' AND g.revoked=0
            AND i.may_delegate=1 AND i.store_id=g.store_id AND i.action=g.action
            AND g.valid_from>=i.valid_from AND g.valid_until<=i.valid_until
            AND g.valid_from<=s.now AND s.now<g.valid_until AND g.valid_from<g.valid_until""").use { statement ->
            listOf(actor, proof.storeId, key.attempt, key.digest, key.generation).forEachIndexed { index, value ->
                statement.setObject(index + 1, value)
            }
            statement.executeQuery().use { check(it.next()); it.getInt(1) }
        }
        check(count == 1) { "No competent, scoped, current reconciliation grant" }
    }
}

internal fun Connection.initializeWAuthority(proof: Q02NoEffectProof) {
    a3Transaction(A3Hooks()) {
        a3Sql("CREATE TABLE w_state (store_id TEXT NOT NULL, generation INTEGER NOT NULL, now INTEGER NOT NULL, " +
            "may_read INTEGER NOT NULL)")
        journalUpdate("INSERT INTO w_state VALUES (?,?,10,1)", proof.storeId, proof.key.generation)
        a3Sql("""CREATE TABLE w_issuers (id TEXT PRIMARY KEY, store_id TEXT NOT NULL, action TEXT NOT NULL,
            may_delegate INTEGER NOT NULL, valid_from INTEGER NOT NULL, valid_until INTEGER NOT NULL)""")
        journalUpdate("INSERT INTO w_issuers VALUES ('reviewed-issuer',?,'finalize-refusal',1,0,60)", proof.storeId)
        a3Sql("""CREATE TABLE w_grants (id TEXT PRIMARY KEY, issuer TEXT NOT NULL REFERENCES w_issuers(id),
            actor TEXT NOT NULL, store_id TEXT NOT NULL, attempt TEXT NOT NULL, digest TEXT NOT NULL,
            generation INTEGER NOT NULL, action TEXT NOT NULL, valid_from INTEGER NOT NULL,
            valid_until INTEGER NOT NULL, revoked INTEGER NOT NULL)""")
        journalUpdate("INSERT INTO w_grants VALUES " +
            "('grant-1','reviewed-issuer','reconciler',?,?,?,?,'finalize-refusal',0,60,0)",
            proof.storeId, proof.key.attempt, proof.key.digest, proof.key.generation)
    }
}

/** Earlier models have no W policy. Once installed, this endpoint cannot omit or supply its own permission check. */
internal fun Connection.authorizeWRefusal(proof: Q02NoEffectProof, request: Q02WRequest?) {
    val protected = a3Number("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='w_state'") == 1L
    if (protected) {
        Q02WAuthority(this).verify(proof, checkNotNull(request) { "Explicit W request required" }.actor)
    } else {
        check(request == null) { "W authority unavailable" }
    }
}
