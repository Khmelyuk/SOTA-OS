package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.Connection

internal fun FunSpec.q02ArchiveConflictTests() {
    test("Q02 archive profile cannot bypass durable revocation intent through the older writer") {
        Q02ArchiveFixture().use { f ->
            a4Connection(f.original).use { db ->
                shouldThrow<IllegalStateException> { Q02WAuthority(db).revoke(f.visibility.journalTrust) }
                db.a3Number("SELECT revoked FROM w_grants") shouldBe 0L
            }
            f.archive.access { it.a3Number("SELECT count(*) FROM pending") shouldBe 0L }
        }
    }
    test("Q02 consistent transport hashes cannot hide conflicting recovered receipt state") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            a4Connection(f.independent).use { db ->
                db.a3Sql("UPDATE batches SET new_rows=replace(new_rows,'founder-1','imposter') WHERE ordinal=2")
                db.rehashArchiveTransport() // Keep the independent W state/root anchor unchanged.
            }
            f.resetCopy()
            val initial = a4Connection(f.restored).use { it.wHistory() }
            val result = f.child("RENAMED")
            result.field("rebuilt") shouldBe "false"
            result.assertArchiveBlocked()
            a4Connection(f.restored).use { db ->
                db.wHistory() shouldBe initial
                db.a3Number("SELECT count(*) FROM attempts") shouldBe 0L // First imported INTENT was rolled back too.
            }
        }
    }
}

private fun Connection.rehashArchiveTransport() {
    var root = a3Text("SELECT archive_root FROM origin")
    val replacements = mutableListOf<Pair<Long, String>>()
    createStatement().use { query ->
        query.executeQuery("SELECT * FROM batches ORDER BY ordinal").use { row ->
            while (row.next()) {
                val before = Q02WMark(row.getLong("from_position"), row.getString("from_root"),
                    row.getString("from_hash"))
                val after = Q02WMark(row.getLong("to_position"), row.getString("to_root"), row.getString("to_hash"))
                root = archiveBatchHash(root, before, after, row.getString("old_rows"), row.getString("new_rows"))
                replacements.add(row.getLong("ordinal") to root)
            }
        }
    }
    replacements.forEach { (ordinal, hash) -> journalUpdate("UPDATE batches SET archive_root=? WHERE ordinal=?",
        hash, ordinal) }
    journalUpdate("UPDATE checkpoint SET archive_root=?", root)
}
