package sotaos.test.genesis

import java.nio.file.Path
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Fresh-process reader uses only S, restored W and the independent test archive. Original W is not passed. */
fun main(args: Array<String>) {
    require(args.size == 4)
    val source = Path.of(args[0])
    val journalPath = Path.of(args[1])
    val independent = Path.of(args[2])
    require(source.parent.fileName.toString().startsWith("sota-q02-a3-"))
    require(journalPath.parent == independent.parent)
    require(independent.parent.fileName.toString().startsWith("sota-q02-archive-"))
    val archive = Q02ReplayArchive(independent, journalPath, Q02ArchiveOpen.Restored)
    val rebuilt = archive.restore()
    val envelope = Q02CommandFixture().command()
    val x = A3Command(envelope.copy(capability = envelope.capability.copy(action = "increment")))
    val y = x.copy(envelope = x.envelope.copy(id = "archive-y", operationId = "archive-operation-y",
        appointmentId = "R2", linkedTo = if (args[3] == "RENAMED") x.envelope.id else null),
        intent = if (args[3] == "RENAMED") x.intent else "archive-new-intent", expectedRevision = 1)
    val trust = A3Trust().also { it.signed.addAll(listOf(x, y)); it.mayReadReceipts = args[3] != "NO_READ" }
    val journal = Q02ResultJournal(journalPath, Q02JournalTrust(Q02JournalProfile.Protected(archive)))
    Q02SqliteStore(a4Connection(source), trust).use { store ->
        store.revalidate(A3RecoveryProof(2)) // S survived; its independent currentness remains an A2 fixture premise.
        Q02VisibilityGateway(store, journal, trust).use { gate ->
            val receipt = runCatching { gate.recover("attempt-x", x.digest()) }.getOrNull()
            val read = runCatching { gate.read() }.getOrNull()
            val oldPermit = runCatching { journal.transaction { db ->
                val proof = Q02NoEffectProof(Q02AttemptKey("attempt-x", x.digest(), 1),
                    db.a3Text("SELECT store_id FROM w_state"), "synthetic-enrollment-only")
                Q02WAuthority(db).verify(proof, "reconciler")
            } }.isSuccess
            val before = store.inspect()
            val applied = args[3] in listOf("NEW", "RENAMED") &&
                runCatching { gate.execute(y, "archive-attempt-y") }.isSuccess
            val after = store.inspect()
            println(buildJsonObject {
                put("rebuilt", rebuilt); put("receipt", receipt.toString()); put("read", read.toString())
                put("oldPermit", oldPermit); put("beforeEffects", before.operations)
                put("afterEffects", after.operations)
                put("value", after.value); put("receipts", after.receipts); put("newApplied", applied)
            })
        }
    }
}
