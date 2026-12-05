package sotaos.test.genesis

/** Complete result for this single-counter fixture, not a production recovery archive or trusted signature. */
internal data class Q02JournalResult(
    val digest: String,
    val intent: String,
    val resource: String,
    val receipt: A3Receipt
)

internal sealed interface Q02VisibleRead {
    data class Confirmed(val value: Long, val revision: Long) : Q02VisibleRead
    data class AwaitingReconciliation(val attempt: String) : Q02VisibleRead
}

internal sealed interface Q02RecoveredReceipt {
    data class Confirmed(val receipt: A3Receipt) : Q02RecoveredReceipt
    data class Unknown(val attempt: String) : Q02RecoveredReceipt
}

internal class Q02Unreconciled(val attempt: String) : IllegalStateException("Awaiting reconciliation: $attempt")
internal class Q02JournalAckLost : IllegalStateException("Injected lost response after durable journal result")
internal class Q02BeforeResultStopped : IllegalStateException("Stopped fixture worker before independent result")

/** Only this API classifies current state as confirmed. A3Store and direct SQL are test observers. */
internal class Q02VisibilityGateway(
    private val store: Q02SqliteStore,
    private val journal: Q02ResultJournal,
    private val trust: A3Trust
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
    ): A3Receipt {
        trust.verify(command) // Admission only; A3 rechecks current stored authority in its write transaction.
        journal.reserve(attempt, command) { store.inspect() }
        val receipt = store.execute(command, A3Hooks(afterCommit = afterLocalCommit))
        journal.complete(attempt, Q02JournalResult(command.digest(), command.intent,
            command.envelope.capability.resource, receipt), afterJournalCommit)
        return receipt // Never escape between local COMMIT and confirmed independent R.
    }

    fun recover(attempt: String, digest: String): Q02RecoveredReceipt {
        check(trust.mayReadReceipts) { "No current receipt-read permission" }
        val result = journal.lookup(attempt, digest)
        if (result == null) return Q02RecoveredReceipt.Unknown(attempt)
        val visibility = journal.visible { store.inspect() }
        if (visibility is Q02VisibleRead.AwaitingReconciliation) throw Q02Unreconciled(visibility.attempt)
        return Q02RecoveredReceipt.Confirmed(result.receipt) // Historical read; no call to execute.
    }

    override fun close() { store.close() }
}
