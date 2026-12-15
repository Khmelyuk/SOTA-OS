package sotaos.test.genesis

internal class Q02WFixture : AutoCloseable {
    val visibility = Q02VisibilityFixture()
    val proof: Q02NoEffectProof
    val journal: Q02AuthorizedJournal
    val witness: Q02IndependentWitness
    init {
        visibility.prepareInterruptedRefusal()
        visibility.allowReconciliation()
        proof = checkNotNull(Q02RefusalReconciler(visibility.data.path, visibility.recoverySource,
            visibility.recoveryAccess).reconstruct(Q02AttemptKey("attempt-x", visibility.x.digest(), 1), visibility.x))
        a4Connection(visibility.journal.path).use { it.initializeWAuthority(proof) }
        witness = a4Connection(visibility.journal.path).use { Q02IndependentWitness(it.initializeWHistory()) }
        visibility.journalTrust.protect(witness)
        journal = Q02AuthorizedJournal(visibility.journal)
    }

    fun mutateW(sql: String) = visibility.journal.transaction { db -> db.a3Sql(sql) }

    override fun close() { visibility.close() }
}
