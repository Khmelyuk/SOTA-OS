package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Fresh JVM; restored W and its historical receipt are observed separately from S admission. */
fun main(args: Array<String>) {
    require(args.size == 5)
    val source = Path.of(args[0])
    val w = Path.of(args[1])
    val archivePath = Path.of(args[2])
    val evidence = Path.of(args[3])
    require(source.parent.fileName.toString().startsWith("sota-q02-a3-"))
    require(w.parent == archivePath.parent && w.parent == evidence.parent)
    require(w.parent.fileName.toString().startsWith("sota-q02-archive-"))
    val archive = Q02ReplayArchive(archivePath, w, Q02ArchiveOpen.Restored)
    val rebuilt = archive.restore()
    val base = Q02CommandFixture().command()
    val x = A3Command(base.copy(capability = base.capability.copy(action = "increment")))
    val y = x.copy(envelope = x.envelope.copy(id = "source-y", operationId = "source-operation-y",
        appointmentId = "R2", linkedTo = if (args[4] == "RENAMED") x.envelope.id else null),
        intent = if (args[4] == "RENAMED") x.intent else "source-new-intent", expectedRevision = 1)
    val trust = A3Trust().also { it.signed.addAll(listOf(x, y)) }
    val journal = Q02ResultJournal(w, Q02JournalTrust(Q02JournalProfile.Protected(archive)))
    val boundary = Q02SourceBoundary(source, evidence, journal, trust)
    val historical = journal.lookup("attempt-x", x.digest())?.receipt // Test observer, not permission to read.
    val matches = runCatching { a4Connection(source).use { db ->
        db.a3Transaction(A3Hooks()) { db.sourceEvidence() == readSourceEvidence(evidence) }
    } }.getOrDefault(false)
    val read = boundary.read()
    val receipt = boundary.recover(x)
    val exact = boundary.execute(x, "attempt-x")
    val before = sourceCounts(source)
    val result = if (args[4] in listOf("NEW", "RENAMED")) boundary.execute(y, "source-attempt-y") else exact
    val after = sourceCounts(source)
    val afterRead = boundary.read()
    println(buildJsonObject {
        put("wRebuilt", rebuilt); put("evidenceMatches", matches); put("historical", historical.toString())
        put("read", read.toString()); put("receipt", receipt.toString()); put("exact", exact.toString())
        put("result", result.toString()); put("before", before); put("after", after)
        put("afterRead", afterRead.toString())
        put("sourceExists", Files.exists(source))
        put("wAttempts", journal.transaction { it.a3Number("SELECT count(*) FROM attempts") })
    })
}

private fun sourceCounts(path: Path): String = if (!Files.exists(path)) "ABSENT" else a4Connection(path).use { db ->
    "${db.a3Number("SELECT count(*) FROM operations")}:${db.a3Number("SELECT count(*) FROM receipts")}:" +
        "${db.a3Number("SELECT value FROM resource")}:${db.a3Number("SELECT count(*) FROM operations " +
            "WHERE command_id='command-one'")}"
}
