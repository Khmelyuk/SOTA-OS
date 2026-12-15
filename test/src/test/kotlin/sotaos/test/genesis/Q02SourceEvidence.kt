package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.Connection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** Actual S contents are compared; trust in who pins this current/complete observation is still synthetic A2. */
internal data class Q02SourceEvidence(val store: String, val generation: Long, val position: Long, val root: String)

internal fun Connection.sourceEvidence(): Q02SourceEvidence {
    val tables = listOf("authority", "executor", "history_checkpoint", "operations", "receipts", "resource",
        "transitions", "write_attempts")
    val rows = tables.joinToString("") { table -> table + sourceRows("SELECT * FROM $table ORDER BY rowid") }
    val schema = sourceRows("SELECT name,sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name")
    val hash = MessageDigest.getInstance("SHA-256").digest((schema + rows).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return Q02SourceEvidence(a3Text("SELECT store_id FROM executor"), a3Number("SELECT generation FROM executor"),
        a3Number("SELECT revision FROM history_checkpoint"), hash)
}

private fun Connection.sourceRows(sql: String): String = createStatement().use { query ->
    query.executeQuery(sql).use { row ->
        buildString {
            while (row.next()) {
                append("ROW")
                for (i in 1..row.metaData.columnCount) {
                    val value = row.getString(i)
                    append(if (value == null) "N;" else "S${value.length}:$value;")
                }
            }
        }
    }
}

internal fun pinSourceEvidence(source: Path, destination: Path): Q02SourceEvidence {
    val proof = a4Connection(source).use { db -> db.a3Transaction(A3Hooks()) { db.sourceEvidence() } }
    Files.writeString(destination, buildJsonObject {
        put("store", proof.store); put("generation", proof.generation)
        put("position", proof.position); put("root", proof.root)
    }.toString()) // Independent fixture enrollment, never called by recovery or the execution gateway.
    return proof
}

internal fun readSourceEvidence(path: Path): Q02SourceEvidence {
    val json = Json.parseToJsonElement(Files.readString(path)).jsonObject
    return Q02SourceEvidence(json.getValue("store").jsonPrimitive.content,
        json.getValue("generation").jsonPrimitive.long, json.getValue("position").jsonPrimitive.long,
        json.getValue("root").jsonPrimitive.content)
}
