package sotaos.test.genesis

import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException

/** File-backed test trust source. Authentication, independent failure domain and writer exclusion are assumptions. */
internal enum class Q02ArchiveOpen { Original, Restored }

internal class Q02ReplayArchive(val path: Path, val journal: Path, profile: Q02ArchiveOpen) : Q02Witness {
    // Trusted caller choice, never read from the restored file.
    private var admitted = profile == Q02ArchiveOpen.Original

    fun restore(): Boolean {
        admitted = false
        return restoreArchivedJournal(this).also { admitted = it }
    }
    override fun expected(): Q02WMark = access { db ->
        if (!admitted) throw Q02JournalUnknown()
        db.archiveNoPending()
        db.durableMark()
    }

    override fun confirm(previous: Q02WMark, next: Q02WMark) = capture(previous, next)

    fun capture(previous: Q02WMark, next: Q02WMark, revocation: Q02RevocationRequest? = null) {
        val rows = a4Connection(journal).use { db -> db.a3Transaction(A3Hooks()) {
            check(db.wHistory() == next && db.wStateHash() == next.stateHash)
            if (revocation != null) db.verifyArchivedRevocation(revocation)
            db.archiveRows()
        } }
        access { db ->
            check(db.durableMark() == previous)
            if (revocation == null) db.archiveNoPending()
            else check(db.a3Text("SELECT binding FROM pending") == revocation.binding())
            if (previous != next) db.appendArchiveBatch(previous, next, rows)
            db.saveDurableMark(next)
            if (revocation != null) db.journalUpdate("DELETE FROM pending WHERE binding=?", revocation.binding())
        } // Full rows, original receipts and the trusted head commit before success returns to the caller.
    }

    fun beginRevocation(request: Q02RevocationRequest) = access { db ->
        db.archiveNoPending()
        check(db.durableMark() == request.from)
        db.journalUpdate("INSERT INTO pending VALUES (?)", request.binding())
    }

    fun <T> access(action: (Connection) -> T): T = try {
        a4Connection(path).use { db -> db.a3Transaction(A3Hooks()) { action(db) } }
    } catch (_: SQLException) {
        throw Q02JournalUnknown()
    }
}

internal fun Connection.archiveNoPending() {
    if (a3Number("SELECT count(*) FROM pending") != 0L) throw Q02JournalUnknown()
}

private fun Connection.verifyArchivedRevocation(request: Q02RevocationRequest) {
    check(a3Text("SELECT binding FROM w_revocations") == request.binding())
    check(a3Number("SELECT revoked FROM w_grants WHERE id='grant-1' AND version=1") == 1L)
}

private fun Connection.appendArchiveBatch(before: Q02WMark, after: Q02WMark, rows: List<Q02ArchiveRow>) {
    check(after.position == before.position + 1)
    val old = decodeArchiveRows(a3Text("SELECT rows FROM shadow"))
    val changed = rows.filter { it !in old }
    val predecessors = old.filter { p -> changed.any { it.table == p.table && it.id == p.id } }
    check(old.all { p -> rows.any { it.table == p.table && it.id == p.id } })
    val oldPayload = encodeArchiveRows(predecessors)
    val newPayload = encodeArchiveRows(changed)
    val digest = archiveBatchHash(a3Text("SELECT archive_root FROM checkpoint"), before, after, oldPayload, newPayload)
    journalUpdate("INSERT INTO batches VALUES (?,?,?,?,?,?,?,?,?,?)", after.position, before.position,
        before.root, before.stateHash, after.position, after.root, after.stateHash, oldPayload, newPayload, digest)
    journalUpdate("UPDATE checkpoint SET archive_root=?", digest)
    journalUpdate("UPDATE shadow SET rows=?", encodeArchiveRows(rows))
}

internal fun initializeReplayArchive(path: Path, journal: Path) {
    a4Connection(journal).use { source ->
        val mark = source.wHistory()
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.a3Sql("PRAGMA journal_mode=DELETE")
            db.a3Sql("PRAGMA synchronous=FULL")
            db.a3Transaction(A3Hooks()) {
                db.a3Sql("CREATE TABLE checkpoint(singleton INTEGER PRIMARY KEY,position INTEGER," +
                    "root TEXT,state_hash TEXT,archive_root TEXT)")
                db.journalUpdate("INSERT INTO checkpoint VALUES(1,?,?,?,?)", mark.position, mark.root, mark.stateHash,
                    archiveGenesis(mark))
                db.a3Sql("CREATE TABLE origin(store_id TEXT,generation INTEGER,position INTEGER," +
                    "root TEXT,state_hash TEXT,archive_root TEXT)")
                db.journalUpdate("INSERT INTO origin VALUES (?,?,?,?,?,?)",
                    source.a3Text("SELECT store_id FROM w_state"),
                    source.a3Number("SELECT generation FROM w_state"), mark.position, mark.root, mark.stateHash,
                    archiveGenesis(mark))
                db.a3Sql("CREATE TABLE shadow(rows TEXT NOT NULL)")
                db.journalUpdate("INSERT INTO shadow VALUES (?)", encodeArchiveRows(source.archiveRows()))
                db.a3Sql("CREATE TABLE pending(binding TEXT NOT NULL)")
                db.a3Sql("""CREATE TABLE batches(ordinal INTEGER PRIMARY KEY,from_position INTEGER,from_root TEXT,
                    from_hash TEXT,to_position INTEGER,to_root TEXT,to_hash TEXT,old_rows TEXT,new_rows TEXT,
                    archive_root TEXT)""")
            }
        }
    }
}
