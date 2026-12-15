package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Only disposable files; independent currentness and permission enrollment are explicit A2 premises. */
internal class Q02OutcomeFixture : AutoCloseable {
    val visibility = Q02VisibilityFixture()
    val source = visibility.data.path
    val directory = Files.createTempDirectory("sota-q02-source-outcome-")
    val evidence = directory.resolve("source-observation.json")
    val ledger = directory.resolve("witness.sqlite")
    val snapshot = Files.copy(source, directory.resolve("old-s.sqlite"))
    val key = Q02AttemptKey("attempt-x", visibility.x.digest(), 1)
    val journal get() = visibility.journal
    init {
        val enrollment = Q02NoEffectProof(key, visibility.recoverySource.storeId, "fixture-enrollment-only")
        a4Connection(journal.path).use { db ->
            db.initializeWAuthority(enrollment)
            db.a3Transaction(A3Hooks()) {
                db.a3Sql("""INSERT INTO w_issuers SELECT 'result-issuer',store_id,'finalize-result',
                    may_delegate,valid_from,valid_until FROM w_issuers WHERE id='reviewed-issuer'""")
                db.a3Sql("""INSERT INTO w_grants SELECT 'result-grant','result-issuer',actor,store_id,attempt,
                    digest,generation,'finalize-result',valid_from,valid_until,revoked,version
                    FROM w_grants WHERE id='grant-1'""")
            }
            initializeDurableWitness(ledger, db.initializeWHistory())
        }
        visibility.journalTrust.protect(Q02DurableWitness(ledger))
        confirmSource()
    }

    fun boundary(hooks: Q02SourceHooks = Q02SourceHooks()) =
        Q02SourceBoundary(source, evidence, journal, visibility.data.trust, hooks)

    fun lostCommit() {
        val result = boundary(Q02SourceHooks(afterLocalCommit = { throw Q02JournalAckLost() }))
            .execute(visibility.x, key.attempt)
        check(result is Q02RecoveredReceipt.Unknown) // COMMIT happened; only its acknowledgement was lost.
        visibility.data.ready(1).use { it.replace(visibility.data.replacement) }
        confirmSource()
    }

    fun rolledBack(close: Boolean = false, open: Boolean = false) {
        val failure = runCatching {
            boundary(Q02SourceHooks(beforeCommit = { throw Q02BeforeResultStopped() }))
                .execute(visibility.x, key.attempt)
        }.exceptionOrNull()
        check(failure is Q02BeforeResultStopped) // a3Transaction completed its ROLLBACK before rethrowing.
        if (close || open) a4Connection(source).use { db ->
            val authority = Q02WriteAuthority(db)
            authority.register(key, visibility.x)
            if (close) authority.sealRollback(key, visibility.x) // Durable barrier, not the exception, proves closure.
        }
        visibility.data.ready().use { it.replace(visibility.data.replacement) }
        confirmSource()
    }

    fun confirmSource() = pinSourceEvidence(source, evidence)
    fun restoreOld() { Files.copy(snapshot, source, StandardCopyOption.REPLACE_EXISTING) }
    fun mutateSource(sql: String) { a4Connection(source).use { it.a3Sql(sql) }; confirmSource() }
    fun mutateJournal(sql: String) = journal.transaction { it.a3Sql(sql) }
    fun child(mode: String = "RECONCILE") = outcomeChild(this, mode)
    override fun close() {
        visibility.close()
        Files.walk(directory).use { files -> files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
