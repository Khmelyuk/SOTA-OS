package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class Q02RevocationFixture : AutoCloseable {
    val original = Q02WFixture()
    val source = original.visibility.data.path
    val journal = original.visibility.journal.path
    val directory = Files.createTempDirectory("sota-q02-revoke-ledger-")
    val ledger = directory.resolve("witness.sqlite")
    val snapshot = original.snapshotW("before-revocation.sqlite")
    val initial = original.witness.expected()
    init { initializeDurableWitness(ledger, initial) }
    val child = Q02RevocationChild(this)
    val request get() = Q02RevocationRequest("revoke-1", "grant-1", 1, original.proof.storeId, 1, initial)
    val witness get() = Q02DurableWitness(ledger)
    val service get() = Q02RevocationService(journal, witness)

    fun restoreW() { Files.copy(snapshot, journal, StandardCopyOption.REPLACE_EXISTING) }

    fun rawMark() = a4Connection(ledger).use { it.durableMark() }
    fun revoked() = a4Connection(journal).use { it.a3Number("SELECT revoked FROM w_grants") }
    fun changes() = a4Connection(journal).use { it.a3Number("SELECT count(*) FROM w_revocations") }
    fun result() = witness.find("revoke-1")

    override fun close() {
        original.close()
        Files.walk(directory).use { files -> files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
