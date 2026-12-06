package sotaos.test.genesis

internal class Q02WFixture : AutoCloseable {
    val visibility = Q02VisibilityFixture()
    val proof: Q02NoEffectProof
    val journal: Q02AuthorizedJournal
    init {
        visibility.prepareInterruptedRefusal()
        visibility.allowReconciliation()
        proof = checkNotNull(Q02RefusalReconciler(visibility.data.path, visibility.recoverySource,
            visibility.recoveryAccess).reconstruct(Q02AttemptKey("attempt-x", visibility.x.digest(), 1), visibility.x))
        a4Connection(visibility.journal.path).use { it.initializeWAuthority(proof) }
        journal = Q02AuthorizedJournal(visibility.journal)
    }

    fun mutateW(sql: String) = a4Connection(visibility.journal.path).use { db ->
        db.a3Transaction(A3Hooks()) { db.a3Sql(sql) }
    }

    override fun close() { visibility.close() }
}
