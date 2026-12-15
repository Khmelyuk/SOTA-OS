package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** New JVM receives only paths and command data; no retained worker receipt or CLOSED proof. */
fun main(args: Array<String>) {
    require(args.size == 5)
    val source = Path.of(args[0])
    val w = Path.of(args[1])
    val ledger = Path.of(args[2])
    val evidence = Path.of(args[3])
    require(source.parent.fileName.toString().startsWith("sota-q02-a3-"))
    require(w.parent.fileName.toString().startsWith("sota-q02-results-"))
    require(ledger.parent == evidence.parent)
    require(ledger.parent.fileName.toString().startsWith("sota-q02-source-outcome-"))
    val base = Q02CommandFixture().command()
    val x = A3Command(base.copy(capability = base.capability.copy(action = "increment")))
    val journal = Q02ResultJournal(w, Q02JournalTrust(Q02JournalProfile.Protected(Q02DurableWitness(ledger))))
    val trust = A3Trust().also {
        it.signed.add(x)
        it.mayReadReceipts = journal.transaction { db -> db.a3Number("SELECT may_read FROM w_state") == 1L }
    }
    val boundary = Q02SourceBoundary(source, evidence, journal, trust)
    val before = outcomeCounts(source)
    val outcome = if (args[4] == "READ_ONLY") boundary.recover(x) else
        Q02SourceRecovery(source, evidence, journal, trust).reconcile(x, Q02AttemptKey("attempt-x", x.digest(), 1),
            afterJournalCommit = { if (args[4] == "LOST_ACK") throw Q02JournalAckLost() })
    val revision = if (Files.exists(source)) a4Connection(source).use {
        it.a3Number("SELECT revision FROM resource")
    } else 0L
    val r2 = x.copy(envelope = x.envelope.copy(id = "recovery-r2", operationId = "recovery-r2-op",
        appointmentId = "R2", linkedTo = x.envelope.id), expectedRevision = revision)
    trust.signed.add(r2) // Fresh fixture signature, same logical intent: no authorization to repeat an unknown action.
    val retry = runCatching { boundary.execute(x, "attempt-x") }.getOrNull()
    val renamed = runCatching { boundary.execute(r2, "new-attempt-r2") }.getOrNull()
    println(buildJsonObject {
        put("outcome", outcome.toString()); put("before", before); put("after", outcomeCounts(source))
        put("retry", retry.toString()); put("renamed", renamed.toString())
        put("read", runCatching { boundary.read().toString() }.getOrDefault("Denied"))
        put("wStatus", journal.transaction { it.a3Text("SELECT status FROM attempts WHERE attempt='attempt-x'") })
        put("wRows", journal.transaction { it.a3Number("SELECT count(*) FROM attempts") })
        put("sourceExists", Files.exists(source))
    })
}

internal fun outcomeCounts(path: Path): String = if (!Files.exists(path)) "ABSENT" else a4Connection(path).use { db ->
    "${db.a3Number("SELECT value FROM resource")}:${db.a3Number("SELECT count(*) FROM operations")}:" +
        "${db.a3Number("SELECT count(*) FROM receipts")}:${db.a3Number("SELECT count(*) FROM write_attempts")}"
}
