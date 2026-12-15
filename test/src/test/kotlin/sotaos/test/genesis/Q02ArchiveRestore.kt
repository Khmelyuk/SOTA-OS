package sotaos.test.genesis

import java.sql.Connection
import java.sql.SQLException

/** Imports verified data in one W transaction. Has no S connection and cannot execute a business action. */
internal fun restoreArchivedJournal(archive: Q02ReplayArchive): Boolean = try {
    archive.access { records ->
        records.archiveNoPending()
        val target = records.durableMark()
        a4Connection(archive.journal).use { db -> db.a3Transaction(A3Hooks()) {
            val initial = records.archiveOrigin(db)
            val batches = records.archiveBatches(initial, target)
            var current = db.wHistory()
            check(db.wStateHash() == current.stateHash)
            if (current != target) {
                check(current == initial) { "The selected snapshot is not the archived starting point" }
                batches.forEach { batch ->
                    check(current == batch.before)
                    db.applyArchiveRows(batch.oldRows, batch.newRows)
                    current = db.advanceWHistory(current)
                    check(current == batch.after) { "Imported data does not match the archived state/root" }
                }
            }
            check(current == target && db.wStateHash() == target.stateHash) { "Incomplete or conflicting history" }
            true
        } }
    }
} catch (_: IllegalStateException) {
    false
} catch (_: IllegalArgumentException) {
    false
} catch (_: SQLException) {
    false
}

private fun Connection.archiveOrigin(target: Connection): Q02WMark = createStatement().use { query ->
    query.executeQuery("SELECT * FROM origin").use { row ->
        check(row.next())
        check(row.getString("store_id") == target.a3Text("SELECT store_id FROM w_state"))
        check(row.getLong("generation") == target.a3Number("SELECT generation FROM w_state"))
        Q02WMark(row.getLong("position"), row.getString("root"), row.getString("state_hash"))
    }
}
