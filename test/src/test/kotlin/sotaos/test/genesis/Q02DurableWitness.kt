package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/** Separate disposable SQLite file. Opening an existing witness always uses mode=rw, never creates a missing file. */
internal class Q02DurableWitness(val path: Path) : Q02Witness {
    override fun expected(): Q02WMark = transaction { db -> db.requireNoPending(); db.durableMark() }

    override fun confirm(previous: Q02WMark, next: Q02WMark) {
        transaction { db ->
            db.requireNoPending()
            check(db.durableMark() == previous)
            db.saveDurableMark(next)
        }
    }

    fun find(id: String): Q02RevocationRecord? = transaction { it.revocation(id) }

    /** Return true only after a NEW intent's COMMIT acknowledgement. Existing intents never authorize replay. */
    fun reserve(request: Q02RevocationRequest): Boolean = transaction { db ->
        val existing = db.revocation(request.id)
        if (existing != null) {
            check(existing.request == request) { "Revocation identity collision" }
            false
        } else {
            db.requireNoPending()
            check(db.durableMark() == request.from)
            db.journalUpdate("INSERT INTO revocations VALUES (?,?,?,?,?,?,?,?,'INTENT',NULL,NULL,NULL,NULL)",
                *request.values().toTypedArray())
            true
        }
    }

    fun finish(result: Q02RevocationRecord): Q02RevocationRecord = transaction { db ->
        val prior = checkNotNull(db.revocation(result.request.id))
        check(prior.request == result.request)
        if (prior.next != null) {
            check(prior == result) { "Conflicting result cannot replace original" }
        } else {
            val next = checkNotNull(result.next)
            checkNotNull(result.receipt)
            check(db.durableMark() == result.request.from)
            check(next.position == result.request.from.position + 1)
            check(db.journalUpdate("""UPDATE revocations SET status='RESULT',to_position=?,to_root=?,to_hash=?,
                receipt=? WHERE id=? AND status='INTENT'""", next.position, next.root, next.stateHash,
                result.receipt, result.request.id) == 1)
            db.saveDurableMark(next)
        }
        result
    }

    fun <T> transaction(action: (Connection) -> T): T = try {
        a4Connection(path).use { db -> db.a3Transaction(A3Hooks()) { action(db) } }
    } catch (_: SQLException) {
        throw Q02JournalUnknown()
    }
}

internal fun initializeDurableWitness(path: Path, mark: Q02WMark) {
    DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
        db.a3Sql("PRAGMA journal_mode=DELETE")
        db.a3Sql("PRAGMA synchronous=FULL")
        db.a3Transaction(A3Hooks()) {
            db.a3Sql("""CREATE TABLE checkpoint (singleton INTEGER PRIMARY KEY CHECK(singleton=1),
                position INTEGER NOT NULL, root TEXT NOT NULL, state_hash TEXT NOT NULL)""")
            db.journalUpdate("INSERT INTO checkpoint VALUES (1,?,?,?)", mark.position, mark.root, mark.stateHash)
            db.initializeRevocations()
        }
    }
}

private fun Connection.requireNoPending() {
    if (a3Number("SELECT count(*) FROM revocations WHERE status='INTENT'") != 0L) throw Q02JournalUnknown()
}

internal fun Connection.durableMark(): Q02WMark = createStatement().use { statement ->
    statement.executeQuery("SELECT position,root,state_hash FROM checkpoint WHERE singleton=1").use {
        check(it.next())
        Q02WMark(it.getLong(1), it.getString(2), it.getString(3))
    }
}

internal fun Connection.saveDurableMark(mark: Q02WMark) {
    check(journalUpdate("UPDATE checkpoint SET position=?,root=?,state_hash=? WHERE singleton=1",
        mark.position, mark.root, mark.stateHash) == 1)
}
