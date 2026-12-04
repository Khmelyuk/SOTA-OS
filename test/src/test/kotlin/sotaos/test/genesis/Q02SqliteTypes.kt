package sotaos.test.genesis

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/** A1 fixture format, NOT the proposed JSON/JCS wire format or a cryptographic signature. */
internal data class A3Command(
    val envelope: Q02Command,
    val intent: String = "counter-intent-one",
    val expectedRevision: Long = 0,
    val delta: Long = 1,
    val from: Long = 0,
    val until: Long = 60
) {
    fun digest(): String {
        val basis = envelope.basis
        val collective = when (val ref = basis.collective) {
            is Q02Collective.Core -> listOf("Core", ref.id.value)
            is Q02Collective.Sota -> listOf("Sota", ref.id.value)
        }
        val strings = listOf(envelope.id, envelope.operationId, basis.holder.value) + collective +
            listOf(basis.agreementRevision, basis.mandateId, basis.mandateRevision.toString(),
                envelope.appointmentId, envelope.actor.value, envelope.capability.action,
                envelope.capability.resource, envelope.capability.context, intent)
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            strings.forEach { output.writeUTF(it) }
            output.writeBoolean(envelope.linkedTo != null)
            envelope.linkedTo?.let { output.writeUTF(it) }
            listOf(expectedRevision, delta, from, until).forEach { output.writeLong(it) }
        }
        return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

internal data class A3Replacement(
    val predecessor: String = "R1",
    val expectedRevision: Long = 1,
    val appointment: String = "R2",
    val actor: String = "founder-1"
)

/** A2's trusted review, receipt-read permission and clock are explicit test inputs. */
internal class A3Trust {
    val signed = mutableSetOf<A3Command>()
    val replacements = mutableSetOf<A3Replacement>()
    var now: Long = 10
    var mayReadReceipts = true
    fun verify(command: A3Command) { check(command in signed) { "Unverified fixture signature" } }
}

/** Supplied independently of the restored file; no production freshness protocol is implemented. */
internal data class A3RecoveryProof(val checkpoint: Long, val currentAndComplete: Boolean = true)

internal data class A3Hooks(
    val afterBegin: () -> Unit = {},
    val afterValidation: () -> Unit = {},
    val afterEffect: () -> Unit = {},
    val beforeCommit: () -> Unit = {},
    val afterCommit: () -> Unit = {}
)

internal class A3CommitUnknown(cause: Throwable) : IllegalStateException("Reopen and reconcile commit outcome", cause)

internal data class A3Receipt(
    val commandId: String,
    val operationId: String,
    val actor: String,
    val appointment: String,
    val value: Long,
    val revision: Long
)

internal data class A3State(
    val appointment: String,
    val value: Long,
    val resourceRevision: Long,
    val operations: Long,
    val receipts: Long,
    val transitions: Long,
    val checkpoint: Long
)
