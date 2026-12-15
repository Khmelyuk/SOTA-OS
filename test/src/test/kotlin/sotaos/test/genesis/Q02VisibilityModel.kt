package sotaos.test.genesis

/** Complete result for this single-counter fixture, not a production recovery archive or trusted signature. */
internal data class Q02JournalResult(
    val digest: String,
    val intent: String,
    val resource: String,
    val receipt: A3Receipt,
    val generation: Long = 1
)

internal sealed interface Q02VisibleRead {
    data class Confirmed(val value: Long, val revision: Long) : Q02VisibleRead
    data class AwaitingReconciliation(val attempt: String) : Q02VisibleRead
}

internal sealed interface Q02RecoveredReceipt {
    data class Confirmed(val receipt: A3Receipt) : Q02RecoveredReceipt
    data class Unknown(val attempt: String) : Q02RecoveredReceipt
    data class Refused(val proof: Q02NoEffectProof) : Q02RecoveredReceipt
}

internal class Q02Unreconciled(val attempt: String) : IllegalStateException("Awaiting reconciliation: $attempt")
internal class Q02JournalAckLost : IllegalStateException("Injected lost response after durable journal result")
internal class Q02BeforeResultStopped : IllegalStateException("Stopped fixture worker before independent result")

/** Only this API classifies current state as confirmed. A3Store and direct SQL are test observers. */
internal class Q02VisibilityGateway(
    private val store: Q02SqliteStore,
    private val journal: Q02ResultJournal,
    private val trust: A3Trust,
    private val generation: Long = 1,
    private val reconciler: Q02RefusalReconciler? = null
) : AutoCloseable {
    fun read(): Q02VisibleRead {
        check(trust.mayReadReceipts) { "No current read permission" }
        return journal.visible { store.inspect() }
    }

    fun execute(
        command: A3Command,
        attempt: String,
        afterLocalCommit: () -> Unit = {},
        afterJournalCommit: () -> Unit = {}
    ): A3Receipt = when (val result = submit(command, attempt, A3Hooks(afterCommit = afterLocalCommit),
        afterJournalCommit = afterJournalCommit)) {
        is Q02AttemptDecision.Applied -> result.result.receipt
        is Q02AttemptDecision.Refused -> throw Q02FinalRefusal(result.proof)
        is Q02AttemptDecision.Pending -> throw Q02Unreconciled(result.key.attempt)
    }

    fun submit(
        command: A3Command,
        attempt: String,
        hooks: A3Hooks = A3Hooks(),
        beforeRefusal: (Q02NoEffectProof) -> Unit = {},
        afterJournalCommit: () -> Unit = {}
    ): Q02AttemptDecision {
        val prior = journal.find(attempt, command.digest())
        if (prior != null) return replay(prior)
        trust.verify(command) // Admission only; A3 rechecks current stored authority in its write transaction.
        journal.reserve(attempt, command, generation) { store.inspect() }
        val key = Q02AttemptKey(attempt, command.digest(), generation) // Issued generation is a fixture input.
        store.registerAttempt(key, command)
        return executeAttempt(command, key, hooks, beforeRefusal, afterJournalCommit)
    }

    private fun executeAttempt(
        command: A3Command,
        key: Q02AttemptKey,
        hooks: A3Hooks,
        beforeRefusal: (Q02NoEffectProof) -> Unit,
        afterJournalCommit: () -> Unit
    ): Q02AttemptDecision {
        val receipt = try {
            store.execute(command, hooks, key)
        } catch (refusal: Q02VerifiedRefusal) {
            beforeRefusal(refusal.proof)
            return Q02AttemptDecision.Refused(journal.refuse(refusal.proof, afterJournalCommit))
        }
        val result = Q02JournalResult(command.digest(), command.intent,
            command.envelope.capability.resource, receipt, key.generation)
        return Q02AttemptDecision.Applied(journal.complete(key.attempt, result, afterJournalCommit))
    }

    fun recover(attempt: String, digest: String): Q02RecoveredReceipt = try {
        check(trust.mayReadReceipts) { "No current receipt-read permission" }
        val decision = checkNotNull(journal.find(attempt, digest)) { "Unknown attempt is not nonexecution proof" }
        when (decision) {
            is Q02AttemptDecision.Pending -> Q02RecoveredReceipt.Unknown(attempt)
            is Q02AttemptDecision.Applied -> {
                replay(decision)
                Q02RecoveredReceipt.Confirmed(decision.result.receipt)
            }
            is Q02AttemptDecision.Refused -> {
                replay(decision)
                Q02RecoveredReceipt.Refused(decision.proof)
            }
        }
    } catch (_: Q02JournalUnknown) {
        Q02RecoveredReceipt.Unknown(attempt)
    }

    fun reconcileRefusal(
        command: A3Command,
        attempt: String,
        afterProofRead: () -> Unit = {},
        afterJournalCommit: () -> Unit = {}
    ): Q02RecoveredReceipt = try {
        val recovery = checkNotNull(reconciler) { "No configured reconciliation authority" }
        recovery.authorize() // Current read permission alone never authorizes journal mutation.
        check(trust.mayReadReceipts) { "No current outcome-read permission" }
        when (val prior = journal.find(attempt, command.digest())) {
            null -> Q02RecoveredReceipt.Unknown(attempt)
            is Q02AttemptDecision.Pending -> reconcilePending(command, prior.key, recovery,
                afterProofRead, afterJournalCommit)
            else -> recover(attempt, command.digest())
        }
    } catch (_: Q02JournalUnknown) {
        Q02RecoveredReceipt.Unknown(attempt)
    }

    private fun reconcilePending(
        command: A3Command,
        key: Q02AttemptKey,
        recovery: Q02RefusalReconciler,
        afterProofRead: () -> Unit,
        afterJournalCommit: () -> Unit
    ): Q02RecoveredReceipt {
        val unknown = Q02RecoveredReceipt.Unknown(key.attempt)
        val proof = recovery.reconstruct(key, command) ?: return unknown
        afterProofRead()
        return if (recovery.reconstruct(key, command) != proof) unknown else {
            journal.refuse(proof, afterJournalCommit) // Rechecks the exact barrier; atomic INTENT transition.
            recover(key.attempt, key.digest)
        }
    }

    private fun replay(decision: Q02AttemptDecision): Q02AttemptDecision {
        if (decision is Q02AttemptDecision.Pending) throw Q02Unreconciled(decision.key.attempt)
        check(trust.mayReadReceipts) { "No current outcome-read permission" }
        val visibility = journal.visible { store.inspect() }
        if (visibility is Q02VisibleRead.AwaitingReconciliation) throw Q02Unreconciled(visibility.attempt)
        return decision // Both success and refusal replay are reads; neither reexecutes or reattributes an effect.
    }

    override fun close() { store.close() }
}
