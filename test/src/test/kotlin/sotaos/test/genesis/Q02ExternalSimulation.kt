package sotaos.test.genesis

import java.time.Instant

internal class Q02JournalUnavailable : IllegalStateException("Attempt journal unavailable")
internal class Q02ReceiverRejected : IllegalStateException("Recipient rejected stale or invalid authorization")

/** Retained outside a node restart; unavailable is an error, never an empty lookup. */
internal class Q02AttemptJournal {
    private val attempts = mutableMapOf<String, Q02Attempt>()
    private val receipts = mutableListOf<Q02Receipt>()
    var available = true

    // Test observer only: the dispatcher cannot read through this during an outage.
    val inspectedReceipts: List<Q02Receipt> get() = receipts.toList()

    fun lookup(original: String): Q02Attempt? {
        if (!available) throw Q02JournalUnavailable()
        return attempts[original]
    }

    fun begin(original: String, command: Q02Command) {
        val previous = lookup(original)
        check(previous == null || previous.outcome == Q02Outcome.NOT_APPLIED)
        attempts[original] = Q02Attempt(command, Q02Outcome.UNKNOWN)
    }

    fun complete(original: String, outcome: Q02Outcome): Q02Outcome {
        val attempt = checkNotNull(lookup(original))
        if (attempt.outcome != Q02Outcome.UNKNOWN) {
            check(attempt.outcome == outcome)
        } else if (outcome != Q02Outcome.UNKNOWN) {
            attempts[original] = attempt.copy(outcome = outcome)
            if (outcome == Q02Outcome.APPLIED) receipts.add(Q02Receipt(original, attempt.command))
        }
        return outcome
    }
}

/**
 * The RECIPIENT checks current authority in the same single-threaded step as its effect.
 * It uses an always-retained fixture authority, not a sender-supplied claim of freshness.
 * No remote transport, real fence protocol, durable storage or distributed atomicity is proved.
 */
internal class Q02EffectReceiver(
    private val ledger: Q02DecisionLedger,
    private val signatures: Q02CommandSignatures
) {
    private val effects = mutableListOf<Q02Command>()
    private val observed = mutableMapOf<String, Q02Outcome>()
    var calls = 0
        private set
    var rejections = 0
        private set
    var statusQueries = 0
        private set
    var statusAvailable = true
    val inspectedEffects: List<Q02Command> get() = effects.toList()

    fun accept(prepared: Q02PreparedCommand, now: Instant, apply: Boolean) {
        calls++
        try {
            val command = prepared.command
            signatures.verify(command)
            check(signatures.original(command) == prepared.original)
            check(prepared.authorityVersion == ledger.version)
            val current = ledger.current(ledger.decisions, now)
            check(current.id == command.appointmentId && current.basis == command.basis)
            check(current.representative == command.actor && command.capability in current.scope)
        } catch (_: IllegalStateException) {
            rejections++
            throw Q02ReceiverRejected() // Definitive rejection before this attempt's effect.
        }
        // No callback/yield between the recipient's check and its synthetic effect.
        if (observed[prepared.original] != Q02Outcome.APPLIED) {
            if (apply) effects.add(prepared.command)
            observed[prepared.original] = if (apply) Q02Outcome.APPLIED else Q02Outcome.NOT_APPLIED
        }
    }

    fun status(original: String): Q02Outcome {
        statusQueries++
        return if (statusAvailable) observed[original] ?: Q02Outcome.UNKNOWN else Q02Outcome.UNKNOWN
    }
}

/** Fake adapter: attempt journal and recipient are independent of the restarted node. */
internal class Q02FakeEffects(ledger: Q02DecisionLedger, signatures: Q02CommandSignatures) {
    val journal = Q02AttemptJournal()
    val receiver = Q02EffectReceiver(ledger, signatures)
    var loseResponse = false
    var applyOnAttempt = true
    val calls: Int get() = receiver.calls
    val successful: List<Q02Receipt> get() = journal.inspectedReceipts
    val applied: List<Q02Command> get() = receiver.inspectedEffects

    fun attempt(prepared: Q02PreparedCommand, now: Instant): Q02Outcome {
        val previous = journal.lookup(prepared.original) // Outage aborts BEFORE dispatch or receipt.
        check(previous?.outcome != Q02Outcome.UNKNOWN) { "Reconcile unknown outcome before any retry" }
        if (previous?.outcome == Q02Outcome.APPLIED) return Q02Outcome.APPLIED
        journal.begin(prepared.original, prepared.command) // Intent survives a node restart.
        try {
            receiver.accept(prepared, now, applyOnAttempt)
        } catch (denied: Q02ReceiverRejected) {
            journal.complete(prepared.original, Q02Outcome.NOT_APPLIED)
            throw denied
        }
        return if (loseResponse) Q02Outcome.UNKNOWN else reconcile(prepared.original)
    }

    fun reconcile(original: String): Q02Outcome {
        val attempt = checkNotNull(journal.lookup(original))
        return if (attempt.outcome != Q02Outcome.UNKNOWN) attempt.outcome
        else journal.complete(original, receiver.status(original))
    }
}
