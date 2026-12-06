package sotaos.test.genesis

import java.sql.Connection
import java.sql.ResultSet

/** Synthetic identity and encoding, not an A1 signature format or an A2 trust source. */
internal data class Q02RevocationRequest(
    val id: String,
    val grant: String,
    val version: Long,
    val store: String,
    val generation: Long,
    val from: Q02WMark
) {
    fun values(): List<Any> = listOf(id, grant, version, store, generation, from.position, from.root, from.stateHash)
    fun binding(): String = values().joinToString("") { "${it.toString().length}:$it" }
}

internal data class Q02RevocationRecord(
    val request: Q02RevocationRequest,
    val next: Q02WMark? = null,
    val receipt: String? = null
)

internal fun Connection.revocation(id: String): Q02RevocationRecord? = prepareStatement(
    "SELECT * FROM revocations WHERE id=?"
).use { query ->
    query.setString(1, id)
    query.executeQuery().use { row ->
        if (row.next()) row.readRevocation() else null
    }
}

private fun ResultSet.readRevocation(): Q02RevocationRecord {
    val request = Q02RevocationRequest(getString("id"), getString("grant_id"),
        getLong("grant_version"), getString("store_id"), getLong("writer_generation"),
        Q02WMark(getLong("from_position"), getString("from_root"), getString("from_hash")))
    val next = if (getString("status") == "RESULT") Q02WMark(getLong("to_position"),
        getString("to_root"), getString("to_hash")) else null
    return Q02RevocationRecord(request, next, getString("receipt"))
}

internal fun Connection.initializeRevocations() {
    a3Sql("""CREATE TABLE revocations (id TEXT PRIMARY KEY, grant_id TEXT NOT NULL, grant_version INTEGER NOT NULL,
        store_id TEXT NOT NULL, writer_generation INTEGER NOT NULL, from_position INTEGER NOT NULL,
        from_root TEXT NOT NULL, from_hash TEXT NOT NULL, status TEXT NOT NULL CHECK(status IN ('INTENT','RESULT')),
        to_position INTEGER, to_root TEXT, to_hash TEXT, receipt TEXT,
        CHECK((status='INTENT' AND to_position IS NULL AND to_root IS NULL AND to_hash IS NULL AND receipt IS NULL)
        OR (status='RESULT' AND to_position IS NOT NULL AND to_root IS NOT NULL AND to_hash IS NOT NULL
        AND receipt IS NOT NULL)))""")
    a3Sql("""CREATE TRIGGER revocation_binding BEFORE UPDATE ON revocations WHEN
        OLD.id IS NOT NEW.id OR OLD.grant_id IS NOT NEW.grant_id OR OLD.grant_version IS NOT NEW.grant_version
        OR OLD.store_id IS NOT NEW.store_id OR OLD.writer_generation IS NOT NEW.writer_generation
        OR OLD.from_position IS NOT NEW.from_position OR OLD.from_root IS NOT NEW.from_root
        OR OLD.from_hash IS NOT NEW.from_hash OR OLD.status='RESULT'
        BEGIN SELECT RAISE(ABORT,'Immutable revocation'); END""")
    a3Sql("""CREATE TRIGGER revocation_no_delete BEFORE DELETE ON revocations
        BEGIN SELECT RAISE(ABORT,'Retain revocation'); END""")
}
