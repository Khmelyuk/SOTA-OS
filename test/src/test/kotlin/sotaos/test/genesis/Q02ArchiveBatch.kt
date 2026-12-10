package sotaos.test.genesis

import java.security.MessageDigest
import java.sql.Connection

internal data class Q02ArchiveBatch(
    val before: Q02WMark, val after: Q02WMark, val oldRows: List<Q02ArchiveRow>, val newRows: List<Q02ArchiveRow>
)

internal fun archiveGenesis(mark: Q02WMark): String = archiveHash(listOf("GENESIS", mark.toString()))
internal fun archiveBatchHash(prefix: String, before: Q02WMark, after: Q02WMark, old: String, next: String): String =
    archiveHash(listOf(prefix, before.toString(), after.toString(), old, next))

private fun archiveHash(parts: List<String>): String = MessageDigest.getInstance("SHA-256")
    .digest(parts.joinToString("") { "${it.length}:$it" }.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

/** Hashes detect changed transport records against the trusted archive head; they are not signatures. */
internal fun Connection.archiveBatches(origin: Q02WMark, target: Q02WMark): List<Q02ArchiveBatch> {
    check(target.position > origin.position) { "A checkpoint alone is not lost-original recovery material" }
    var current = origin
    var root = archiveGenesis(origin)
    check(a3Text("SELECT archive_root FROM origin") == root)
    val batches = mutableListOf<Q02ArchiveBatch>()
    createStatement().use { query ->
        query.executeQuery("SELECT * FROM batches ORDER BY ordinal").use { row ->
            while (row.next()) {
                val before = Q02WMark(row.getLong("from_position"), row.getString("from_root"),
                    row.getString("from_hash"))
                val after = Q02WMark(row.getLong("to_position"), row.getString("to_root"), row.getString("to_hash"))
                check(before == current && after.position == current.position + 1)
                check(row.getLong("ordinal") == after.position)
                val old = row.getString("old_rows")
                val next = row.getString("new_rows")
                root = archiveBatchHash(root, before, after, old, next)
                check(root == row.getString("archive_root"))
                batches.add(Q02ArchiveBatch(before, after, decodeArchiveRows(old), decodeArchiveRows(next)))
                current = after
            }
        }
    }
    check(current == target && root == a3Text("SELECT archive_root FROM checkpoint"))
    return batches
}
