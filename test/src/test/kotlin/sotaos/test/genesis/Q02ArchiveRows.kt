package sotaos.test.genesis

import java.sql.Connection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal val archiveTables = listOf("w_state", "w_issuers", "w_grants", "w_revocations", "attempts", "conflicts")
internal data class Q02ArchiveRow(
    val table: String, val id: Long, val columns: List<String>, val values: List<String?>
) {
    fun json(): JsonArray = JsonArray(listOf(JsonPrimitive(table), JsonPrimitive(id),
        JsonArray(columns.map(::JsonPrimitive)), JsonArray(values.map { it?.let(::JsonPrimitive) ?: JsonNull })))
}

internal fun Connection.archiveRows(): List<Q02ArchiveRow> = archiveTables.flatMap { table ->
    createStatement().use { query ->
        query.executeQuery("SELECT rowid,* FROM $table ORDER BY rowid").use { row ->
            buildList {
                while (row.next()) add(Q02ArchiveRow(table, row.getLong(1),
                    (2..row.metaData.columnCount).map { row.metaData.getColumnName(it) },
                    (2..row.metaData.columnCount).map { row.getString(it) }))
            }
        }
    }
}

internal fun encodeArchiveRows(rows: List<Q02ArchiveRow>): String = JsonArray(rows.map { it.json() }).toString()
internal fun decodeArchiveRows(payload: String): List<Q02ArchiveRow> = Json.parseToJsonElement(payload).jsonArray.map {
    val row = it.jsonArray
    Q02ArchiveRow(row[0].jsonPrimitive.content, row[1].jsonPrimitive.long,
        row[2].jsonArray.map { column -> column.jsonPrimitive.content },
        row[3].jsonArray.map { value -> if (value == JsonNull) null else value.jsonPrimitive.content })
}

/** Row images only, never replay executable SQL or a business command from the archive. */
internal fun Connection.applyArchiveRows(before: List<Q02ArchiveRow>, after: List<Q02ArchiveRow>) {
    val current = archiveRows().associateBy { it.table to it.id }
    check(before.all { current[it.table to it.id] == it }) { "Row predecessor mismatch" }
    check(after.all { current[it.table to it.id] == null || current[it.table to it.id] in before })
    check(before.all { old -> after.any { it.table == old.table && it.id == old.id } }) { "Deletion unsupported" }
    after.forEach { row -> applyArchiveRow(current[row.table to row.id], row) }
}

private fun Connection.applyArchiveRow(previous: Q02ArchiveRow?, next: Q02ArchiveRow) {
    check(next.table in archiveTables && next.id > 0)
    val columns = createStatement().use { query ->
        query.executeQuery("PRAGMA table_info(${next.table})").use { rows ->
            buildList { while (rows.next()) add(rows.getString("name")) }
        }
    }
    check(next.columns == columns && next.values.size == columns.size)
    if (previous == null) {
        val names = (listOf("rowid") + columns).joinToString(",")
        val values = listOf(next.id) + next.values
        archiveUpdate("INSERT INTO ${next.table}($names) VALUES (${values.joinToString(",") { "?" }})", values)
    } else {
        val changed = columns.indices.filter { next.values[it] != previous.values[it] }
        check(changed.isNotEmpty()) { "Redundant/duplicate row image" }
        val assignments = changed.joinToString(",") { "${columns[it]}=?" }
        check(archiveUpdate("UPDATE ${next.table} SET $assignments WHERE rowid=?",
            changed.map { next.values[it] } + next.id) == 1)
    }
}

private fun Connection.archiveUpdate(sql: String, values: List<Any?>): Int = prepareStatement(sql).use { query ->
    values.forEachIndexed { index, value -> query.setObject(index + 1, value) }
    query.executeUpdate()
}
