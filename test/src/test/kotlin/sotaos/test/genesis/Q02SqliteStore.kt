package sotaos.test.genesis

import java.sql.Connection

/** Local option-A rehearsal only. All final state reads and writes follow BEGIN IMMEDIATE. */
internal class Q02SqliteStore(private val db: Connection, private val trust: A3Trust) : AutoCloseable {
    private val sql = Q02SqliteQueries(db)
    private val authority = Q02WriteAuthority(db)
    private var revalidated = false
    val closed: Boolean get() = db.isClosed

    fun revalidate(proof: A3RecoveryProof) {
        revalidated = false
        db.a3Transaction(A3Hooks()) {
            check(proof.currentAndComplete && proof.checkpoint == sql.checkpoint()) {
                "Recovery evidence missing or stale"
            }
        }
        revalidated = true
    }

    fun registerAttempt(key: Q02AttemptKey, command: A3Command) { authority.register(key, command) }

    fun execute(command: A3Command, hooks: A3Hooks = A3Hooks(), attempt: Q02AttemptKey? = null): A3Receipt =
        db.a3Transaction(hooks.copy(afterBegin = {
            attempt?.let {
                check(it.digest == command.digest()) { "Attempt command binding mismatch" }
                authority.requireOpen(it)
            }
            hooks.afterBegin()
        }), afterRollback = { failure ->
            if (attempt != null) throw Q02VerifiedRefusal(authority.sealRollback(attempt, command), failure)
        }) {
        check(revalidated) { "Recovery gate closed" }
        trust.verify(command)
        val existing = sql.find(command)
        if (existing != null) {
            check(trust.mayReadReceipts) { "Historical receipt read not authorized" }
            existing // An exact historical read; R2 never reattributes or reexecutes it.
        } else {
            val authorityRevision = sql.authorize(command, trust.now)
            val resource = sql.resource(command)
            hooks.afterValidation()
            val value = Math.addExact(resource.first, command.delta)
            sql.apply(command, authorityRevision, value)
            hooks.afterEffect()
            val receipt = A3Receipt(command.envelope.id, command.envelope.operationId,
                command.envelope.actor.value, command.envelope.appointmentId, value, resource.second + 1)
            sql.save(command, receipt)
            sql.advanceCheckpoint()
            receipt // Returned to the caller ONLY after SQL COMMIT and its acknowledgement.
        }
    }

    fun replace(change: A3Replacement, hooks: A3Hooks = A3Hooks()) = db.a3Transaction(hooks) {
        check(revalidated && change in trust.replacements) { "Missing reviewed replacement/recovery evidence" }
        sql.replace(change, trust.now)
        sql.advanceCheckpoint()
    }

    /** Reconciliation never invokes execute or manufactures a missing receipt. */
    fun reconcile(command: A3Command): A3Receipt? = db.a3Transaction(A3Hooks()) {
        check(revalidated && trust.mayReadReceipts) { "Reconciliation needs current recovery and read evidence" }
        trust.verify(command)
        sql.find(command)
    }

    fun setEvidenceReady(ready: Boolean) = db.a3Transaction(A3Hooks()) {
        check(revalidated)
        sql.update("UPDATE authority SET evidence_ready=? WHERE singleton=1", if (ready) 1 else 0)
        sql.advanceCheckpoint()
    }

    // Independent assertions may observe stored state; not an authorization API.
    fun inspect(): A3State = sql.inspect()

    override fun close() { if (!closed) db.close() }
}

/** Raw SQL transaction control: JDBC autoCommit is not used as a substitute for write ordering. */
internal fun <T> Connection.a3Transaction(
    hooks: A3Hooks,
    afterRollback: (Throwable) -> Unit = {},
    action: () -> T
): T {
    check(!isClosed) { "Store unavailable" }
    a3Sql("BEGIN IMMEDIATE") // SQLITE_BUSY here means no transaction began; do not auto-retry.
    var committing = false
    try {
        hooks.afterBegin()
        val result = action()
        hooks.beforeCommit()
        committing = true
        a3Sql("COMMIT")
        hooks.afterCommit() // Fault injection models loss after commit, not a real process crash.
        return result
    } catch (failure: Throwable) {
        var unknown = committing
        if (!committing) {
            try {
                a3Sql("ROLLBACK")
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
                unknown = true
            }
        }
        if (unknown) {
            // COMMIT error, lost acknowledgement or failed rollback: reopen and reconcile.
            close()
            throw A3CommitUnknown(failure)
        }
        afterRollback(failure) // Only reached after a successful explicit ROLLBACK and no attempted COMMIT.
        throw failure
    }
}
