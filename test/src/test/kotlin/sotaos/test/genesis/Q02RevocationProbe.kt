package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Disposable-fixture child entry point; no application integration or real authority. */
fun main(args: Array<String>) {
    require(args.size == 6)
    val source = Path.of(args[0])
    val journal = Path.of(args[1])
    val ledger = Path.of(args[2])
    val response = Path.of(args[5])
    require(source.parent.fileName.toString().startsWith("sota-q02-a3-"))
    require(journal.parent.fileName.toString().startsWith("sota-q02-results-"))
    require(ledger.parent.fileName.toString().startsWith("sota-q02-revoke-ledger-"))
    require(response.parent == ledger.parent)
    val stop = { phase: String ->
        if (args[4] == phase) {
            println("REVOKE_READY|$phase")
            System.out.flush()
            System.`in`.read()
            error("Parent must forcibly terminate this JVM")
        }
    }
    val result = when (args[3]) {
        "OBSERVE" -> observeRevocationRestart(source, journal, ledger)
        else -> revokeAfterRestart(source, journal, ledger, args[3], stop)
    }
    Files.writeString(response, result, StandardOpenOption.CREATE_NEW)
}

private fun revokeAfterRestart(
    source: Path, journal: Path, ledger: Path, action: String, stop: (String) -> Unit
): String = try {
    val witness = Q02DurableWitness(ledger)
    val request = witness.find("revoke-1")?.request ?: a4Connection(source).use {
        Q02RevocationRequest("revoke-1", "grant-1", 1, it.a3Text("SELECT store_id FROM executor"),
            1, witness.expected())
    }
    val service = Q02RevocationService(journal, witness)
    val result = when (action) {
        "REVOKE", "RETRY" -> service.revoke(request, stop)
        "RECONCILE" -> service.reconcile(request)
        else -> error("Unknown test action")
    }
    result?.let { "CONFIRMED|${it.receipt}" } ?: "UNKNOWN"
} catch (_: Q02JournalUnknown) {
    "UNKNOWN"
}

private fun observeRevocationRestart(source: Path, path: Path, ledger: Path): String {
    val envelope = Q02CommandFixture().command()
    val command = A3Command(envelope.copy(capability = envelope.capability.copy(action = "increment")))
    val next = command.copy(envelope = command.envelope.copy(id = "restart-r2", operationId = "restart-operation",
        appointmentId = "R2"), intent = "restart-intent")
    val authority = A3Trust().also { it.signed.addAll(listOf(command, next)) }
    val scope = a4Connection(source).use { Q02RecoverySource(it.a3Text("SELECT store_id FROM executor"), 1) }
    val access = Q02RecoveryAccess(mayReconcile = true, currentAndComplete = true) // Existing synthetic A2 premises.
    val proof = checkNotNull(Q02RefusalReconciler(source, scope, access)
        .reconstruct(Q02AttemptKey("attempt-x", command.digest(), 1), command))
    val journal = Q02ResultJournal(path, Q02JournalTrust(Q02JournalProfile.Protected(Q02DurableWitness(ledger))),
        verifyRefusal = { p -> a4Connection(source).use { Q02WriteAuthority(it).verifies(p) } })
    val outcome = try { Q02AuthorizedJournal(journal).finalizeRefusal(proof)::class.simpleName }
        catch (_: IllegalStateException) { "Denied" }
    Q02SqliteStore(a4Connection(source), authority).use { store ->
        store.revalidate(A3RecoveryProof(1))
        Q02VisibilityGateway(store, journal, authority).use { gate ->
            val read = gate.read()::class.simpleName
            val effect = try { gate.execute(next, "restart-attempt"); "APPLIED" }
                catch (_: IllegalStateException) { "BLOCKED" }
            val state = store.inspect()
            return "refusal=$outcome;read=$read;action=$effect;effects=${state.operations};receipts=${state.receipts}"
        }
    }
}
