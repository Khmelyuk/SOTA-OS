package sotaos.test.genesis

import java.security.MessageDigest
import java.sql.Connection
import java.sql.ResultSet

internal data class Q02WMark(val position: Long, val root: String, val stateHash: String)

/** State commits to policy, grants/revocations, attempts, outcomes, conflicts and the schema used to interpret them. */
internal fun Connection.wStateHash(): String {
    val tables = listOf("w_state", "w_issuers", "w_grants", "w_revocations", "attempts", "conflicts")
    val contents = tables.joinToString("") { table -> table + wRows("SELECT * FROM $table ORDER BY rowid") }
    val schema = wRows("SELECT name,sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name")
    return wHash(schema + contents)
}

private fun Connection.wRows(sql: String): String = createStatement().use { statement ->
    statement.executeQuery(sql).use { row ->
        buildString {
            while (row.next()) {
                append("ROW")
                for (column in 1..row.metaData.columnCount) {
                    val value = row.getString(column)
                    append(if (value == null) "N;" else "S${value.length}:$value;")
                }
            }
        }
    }
}

internal fun Connection.initializeWHistory(): Q02WMark = a3Transaction(A3Hooks()) {
    a3Sql("""CREATE TABLE w_history (position INTEGER PRIMARY KEY, previous_root TEXT NOT NULL,
        state_hash TEXT NOT NULL, root TEXT NOT NULL)""")
    val initial = Q02WMark(0, wHash("GENESIS:" + wStateHash()), wStateHash())
    journalUpdate("INSERT INTO w_history VALUES (0,'',?,?)", initial.stateHash, initial.root)
    initial
}

internal fun Connection.wHistory(): Q02WMark = createStatement().use { statement ->
    statement.executeQuery("SELECT * FROM w_history ORDER BY position").use { it.readWHistory() }
}

private fun ResultSet.readWHistory(): Q02WMark {
    var previous: Q02WMark? = null
    while (next()) {
        val current = Q02WMark(getLong("position"), getString("root"), getString("state_hash"))
        val expected = previous?.let { wNext(it, current.stateHash) }
            ?: Q02WMark(0, wHash("GENESIS:" + current.stateHash), current.stateHash)
        if (current != expected || getString("previous_root") != (previous?.root ?: "")) {
            throw Q02JournalUnknown()
        }
        previous = current
    }
    return previous ?: throw Q02JournalUnknown()
}

internal fun Connection.advanceWHistory(previous: Q02WMark): Q02WMark {
    val state = wStateHash()
    val next = if (state == previous.stateHash) previous else wNext(previous, state)
    if (next != previous) journalUpdate("INSERT INTO w_history VALUES (?,?,?,?)",
        next.position, previous.root, next.stateHash, next.root)
    return next
}

private fun wNext(previous: Q02WMark, state: String): Q02WMark {
    val position = Math.addExact(previous.position, 1)
    return Q02WMark(position, wHash("$position:${previous.root}:$state"), state)
}

private fun wHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
