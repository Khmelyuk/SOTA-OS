package sotaos.test.genesis

import java.sql.Connection

internal class Q02SqliteQueries(private val db: Connection) {
    fun update(query: String, vararg values: Any): Int = db.prepareStatement(query).use { statement ->
        values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
        statement.executeUpdate()
    }

    fun checkpoint(): Long = db.a3Number("SELECT revision FROM history_checkpoint WHERE singleton=1")
    fun advanceCheckpoint() { update("UPDATE history_checkpoint SET revision=revision+1 WHERE singleton=1") }

    fun find(command: A3Command): A3Receipt? {
        val envelope = command.envelope
        val query = """SELECT o.*, r.actor, r.appointment, r.value, r.resource_revision FROM operations o
            LEFT JOIN receipts r ON r.command_id=o.command_id
            WHERE o.command_id=? OR o.operation_id=? OR o.intent=?"""
        return db.prepareStatement(query).use { statement ->
            listOf(envelope.id, envelope.operationId, command.intent).forEachIndexed { i, v ->
                statement.setString(i + 1, v)
            }
            statement.executeQuery().use { rows ->
                if (!rows.next()) null else {
                    check(rows.getString("command_id") == envelope.id &&
                        rows.getString("operation_id") == envelope.operationId &&
                        rows.getString("intent") == command.intent && rows.getString("digest") == command.digest()) {
                        "Command/operation/intent identity conflict"
                    }
                    check(rows.getString("status") == "SUCCESS" && rows.getString("actor") != null) {
                        "Incomplete history"
                    }
                    val result = A3Receipt(envelope.id, envelope.operationId, rows.getString("actor"),
                        rows.getString("appointment"), rows.getLong("value"), rows.getLong("resource_revision"))
                    check(!rows.next()) { "Conflicting operation identities" }
                    result
                }
            }
        }
    }

    fun authorize(command: A3Command, now: Long): Long = db.createStatement().use { statement ->
        statement.executeQuery("SELECT * FROM authority WHERE singleton=1").use { row ->
            check(row.next() && row.getInt("evidence_ready") == 1) { "Missing current authority evidence" }
            val envelope = command.envelope
            val basis = envelope.basis
            val core = basis.collective as? Q02Collective.Core
            check(core != null && row.getString("core_kind") == "Core" && core.id.value == row.getString("core"))
            check(basis.holder.value == row.getString("holder") &&
                basis.agreementRevision == row.getString("agreement"))
            check(basis.mandateId == row.getString("mandate") &&
                basis.mandateRevision == row.getInt("mandate_revision"))
            check(envelope.appointmentId == row.getString("appointment") &&
                envelope.actor.value == row.getString("actor"))
            check(envelope.capability.action == row.getString("action") &&
                envelope.capability.resource == row.getString("resource") &&
                envelope.capability.context == row.getString("context"))
            check(command.from >= row.getLong("valid_from") && command.until <= row.getLong("valid_until"))
            check(command.from <= now && now < command.until && command.from < command.until) { "Outside validity" }
            check(command.delta > 0)
            row.getLong("revision")
        }
    }

    fun resource(command: A3Command): Pair<Long, Long> =
        db.prepareStatement("SELECT value,revision FROM resource WHERE id=?").use {
        it.setString(1, command.envelope.capability.resource)
        it.executeQuery().use { row ->
            check(row.next() && row.getLong("revision") == command.expectedRevision) { "Resource precondition failed" }
            row.getLong("value") to row.getLong("revision")
        }
    }

    fun apply(command: A3Command, authorityRevision: Long, value: Long) {
        check(update("""UPDATE resource SET value=?, revision=revision+1 WHERE id=? AND revision=?
            AND EXISTS(SELECT 1 FROM authority WHERE singleton=1 AND revision=? AND evidence_ready=1)""",
            value, command.envelope.capability.resource, command.expectedRevision, authorityRevision) == 1)
    }

    fun save(command: A3Command, receipt: A3Receipt) {
        update("INSERT INTO operations VALUES (?,?,?,?,'SUCCESS')", receipt.commandId,
            receipt.operationId, command.intent, command.digest())
        update("INSERT INTO receipts VALUES (?,?,?,?,?)", receipt.commandId, receipt.actor,
            receipt.appointment, receipt.value, receipt.revision)
    }

    fun replace(change: A3Replacement, now: Long) {
        check(update("""UPDATE authority SET appointment=?,actor=?,revision=revision+1
            WHERE singleton=1 AND appointment=? AND revision=? AND evidence_ready=1
            AND valid_from<=? AND ?<valid_until""",
            change.appointment, change.actor, change.predecessor, change.expectedRevision, now, now) == 1) {
            "Replacement predecessor or current evidence mismatch"
        }
        update("INSERT INTO transitions VALUES (?,?,?,?)", change.expectedRevision + 1,
            change.predecessor, change.appointment, change.actor)
    }

    fun inspect(): A3State = db.createStatement().use { statement ->
        statement.executeQuery("""SELECT appointment, value, resource.revision,
            (SELECT count(*) FROM operations), (SELECT count(*) FROM receipts),
            (SELECT count(*) FROM transitions), (SELECT revision FROM history_checkpoint)
            FROM authority CROSS JOIN resource WHERE singleton=1""").use { row ->
            check(row.next())
            A3State(row.getString(1), row.getLong(2), row.getLong(3), row.getLong(4),
                row.getLong(5), row.getLong(6), row.getLong(7))
        }
    }
}
