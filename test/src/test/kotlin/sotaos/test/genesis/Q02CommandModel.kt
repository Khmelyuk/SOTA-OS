package sotaos.test.genesis

import sotaos.domain.shared.PersonId
import java.time.Instant

/** All authority references are immutable values captured in the signed fixture envelope. */
internal data class Q02Command(
    val id: String,
    val basis: Q02Basis,
    val appointmentId: String,
    val actor: PersonId,
    val capability: Capability,
    val linkedTo: String? = null,
    val operationId: String = id
)

/** Exact-payload signature stub. It deliberately does not decide authority. */
internal class Q02CommandSignatures {
    private val signed = mutableMapOf<String, Q02Command>()

    fun sign(command: Q02Command): Q02Command {
        check(signed[command.id] == null || signed[command.id] == command)
        if (command.linkedTo == null) {
            check(signed.values.none { it.operationId == command.operationId && it.id != command.id }) {
                "A continuation needs a new linked command"
            }
        }
        command.linkedTo?.let { parentId ->
            val parent = checkNotNull(signed[parentId]) { "Missing original command" }
            check(parent.basis.holder == command.basis.holder &&
                parent.basis.collective == command.basis.collective && parent.capability == command.capability &&
                parent.operationId == command.operationId)
            check(parent.id != command.id)
        }
        signed[command.id] = command
        return command
    }

    fun verify(command: Q02Command) { check(signed[command.id] == command) { "Bad synthetic signature" } }

    fun original(command: Q02Command): String {
        verify(command)
        var root = command
        while (root.linkedTo != null) root = checkNotNull(signed[root.linkedTo])
        return root.id
    }
}

internal enum class Q02Outcome { UNKNOWN, APPLIED, NOT_APPLIED }
internal data class Q02Receipt(val original: String, val executed: Q02Command)
internal data class Q02Attempt(val command: Q02Command, val outcome: Q02Outcome)

/**
 * Fake external system AND retained attempt journal, outside the restored node snapshot.
 * No real side effects. Reconciliation reads the fake provider's own stored observation.
 * Production needs an independently reviewed durable intent/idempotency/reconciliation protocol.
 */
internal class Q02FakeEffects {
    private val attempts = mutableMapOf<String, Q02Attempt>()
    private val observed = mutableMapOf<String, Boolean>()
    private val receipts = mutableListOf<Q02Receipt>()
    private val effects = mutableListOf<Q02Command>()
    var calls = 0
        private set
    var loseResponse = false
    var applyOnAttempt = true
    val successful: List<Q02Receipt> get() = receipts.toList()
    val applied: List<Q02Command> get() = effects.toList()

    fun attempt(original: String, command: Q02Command): Q02Outcome {
        val previous = attempts[original]
        check(previous?.outcome != Q02Outcome.UNKNOWN) { "Reconcile unknown outcome before any retry" }
        if (previous?.outcome == Q02Outcome.APPLIED) return Q02Outcome.APPLIED
        // Intent is retained before invoking the fake external action.
        attempts[original] = Q02Attempt(command, Q02Outcome.UNKNOWN)
        calls++
        observed[original] = applyOnAttempt
        if (applyOnAttempt) effects.add(command)
        return if (loseResponse) Q02Outcome.UNKNOWN else reconcile(original)
    }

    fun reconcile(original: String): Q02Outcome {
        val attempt = checkNotNull(attempts[original])
        if (attempt.outcome != Q02Outcome.UNKNOWN) return attempt.outcome
        val result = if (checkNotNull(observed[original])) Q02Outcome.APPLIED else Q02Outcome.NOT_APPLIED
        attempts[original] = attempt.copy(outcome = result)
        if (result == Q02Outcome.APPLIED) receipts.add(Q02Receipt(original, attempt.command))
        return result
    }
}

internal data class Q02NodeSnapshot(val decisions: List<Q02Decision>, val version: Int)

/** Single-threaded effect boundary; explicitly no SQL transaction/distributed atomicity claim. */
internal class Q02CommandRuntime(
    private val ledger: Q02DecisionLedger,
    private val signatures: Q02CommandSignatures,
    private val effects: Q02FakeEffects
) {
    private var local = emptyList<Q02Decision>()
    private var version = -1
    private var revalidated = false

    fun synchronize() {
        check(ledger.review.available) { "No current authoritative evidence" }
        local = ledger.decisions
        version = ledger.version
        revalidated = true
    }

    fun snapshot(): Q02NodeSnapshot = Q02NodeSnapshot(local.map { it.snapshot() }, version)

    fun restore(snapshot: Q02NodeSnapshot) {
        local = snapshot.decisions.map { it.snapshot() }
        version = snapshot.version
        revalidated = false // Even an apparently current backup needs an external witness.
    }

    fun execute(command: Q02Command, now: Instant, beforeBoundary: () -> Unit = {}): Q02Outcome {
        signatures.verify(command)
        val original = signatures.original(command)
        beforeBoundary() // Deterministic test interleaving before the last authority check.
        check(revalidated && version == ledger.version) { "Freshness fence" }
        val appointment = ledger.current(local, now)
        check(command.basis == appointment.basis && command.appointmentId == appointment.id)
        check(command.actor == appointment.representative && command.capability in appointment.scope)
        // No yield/callback between these checks and the simulated effect in this model.
        return effects.attempt(original, command)
    }
}
