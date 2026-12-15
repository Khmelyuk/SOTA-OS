package sotaos.test.genesis

import java.nio.file.Files

internal class Q02VisibilityFixture : AutoCloseable {
    val data = Q02SqliteFixture()
    val journalTrust = Q02JournalTrust(Q02JournalProfile.Legacy) // Explicit selection for earlier models.
    init { initializeWriteAuthority(data.path) }
    // Pinned before any attempt or restore. Freshness and the separate capability remain synthetic inputs.
    val recoverySource = a4Connection(data.path).use {
        Q02RecoverySource(it.a3Text("SELECT store_id FROM executor"), it.a3Number("SELECT generation FROM executor"))
    }
    val recoveryAccess = Q02RecoveryAccess()
    private val journalDirectory = Files.createTempDirectory("sota-q02-results-")
    val journal = Q02ResultJournal(journalDirectory.resolve("results.sqlite"), journalTrust, true, ::verifyRefusal)
    val x = data.command
    val y = data.sign(x.copy(envelope = x.envelope.copy(id = "command-y", operationId = "operation-y"),
        intent = "intent-y", expectedRevision = 1))
    val xReceipt = A3Receipt(x.envelope.id, x.envelope.operationId, "founder-1", "R1", 1, 1)
    val xResult = Q02JournalResult(x.digest(), x.intent, x.envelope.capability.resource, xReceipt)

    fun gateway(checkpoint: Long = 0): Q02VisibilityGateway =
        // A3's checkpoint/clock/signature assumptions stay synthetic; the outer visibility gate is additional.
        Q02VisibilityGateway(data.ready(checkpoint),
            Q02ResultJournal(journal.path, journalTrust, verifyRefusal = ::verifyRefusal),
            data.trust, reconciler = Q02RefusalReconciler(data.path, recoverySource, recoveryAccess))

    fun verifyRefusal(proof: Q02NoEffectProof): Boolean = a4Connection(data.path).use {
        Q02WriteAuthority(it).verifies(proof)
    }

    override fun close() {
        data.close()
        Files.walk(journalDirectory).use { files ->
            files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}
