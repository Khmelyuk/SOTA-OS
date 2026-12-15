package sotaos.test.genesis

import sotaos.domain.shared.CoreId
import sotaos.domain.shared.PersonId
import java.time.Instant
import java.util.Collections

/** Test-only vocabulary. No mapping to production SubjectRef or Authority is installed. */
@JvmInline
internal value class HolderId(val value: String)

internal data class HolderBinding(val holder: HolderId, val collective: CoreId)

internal data class Capability(val action: String, val resource: String, val context: String)

internal data class Term(val from: Instant, val until: Instant) {
    init { require(from < until) }
    fun includes(now: Instant): Boolean = from <= now && now < until
    fun contains(other: Term): Boolean = from <= other.from && other.until <= until
}

internal data class FixtureMandate(
    val id: String,
    val binding: HolderBinding,
    val capabilities: Set<Capability>,
    val term: Term
)

internal data class ReviewedRepresentation(
    val id: String,
    val binding: HolderBinding,
    val mandateId: String,
    val representative: PersonId,
    val capabilities: Set<Capability>,
    val term: Term,
    val replaces: String? = null
)

/**
 * Synthetic trust boundary, supplied only by tests. A lookup returning a record means
 * an independent review approved those exact terms and has not withdrawn them.
 * This is NOT an implementation of signatures, founder entitlement or reviewer legitimacy.
 */
internal interface FixtureReview {
    fun mandate(id: String): FixtureMandate?
    fun representation(id: String): ReviewedRepresentation?
}

internal data class RepresentationChange(
    val previous: ReviewedRepresentation?,
    val next: ReviewedRepresentation,
    val at: Instant
)

internal data class RepresentedAction(
    val binding: HolderBinding,
    val actor: PersonId,
    val mandateId: String,
    val representationId: String,
    val capability: Capability,
    val at: Instant
)

/**
 * In-memory, single-threaded Q02 experiment, confined to the test source set.
 * One representative at a time and atomic replacement are hypotheses, not approved policy.
 * The clock and authenticated actor are trusted test inputs, not caller-verifiable evidence.
 */
internal class Q02Prototype(val binding: HolderBinding, private val review: FixtureReview) {
    private var current: ReviewedRepresentation? = null
    private val changes = mutableListOf<RepresentationChange>()
    private val performed = mutableListOf<RepresentedAction>()

    val representationHistory: List<RepresentationChange> get() = changes.toList()
    val actionHistory: List<RepresentedAction> get() = performed.toList()

    fun appoint(reviewedId: String, now: Instant) {
        val candidate = checkNotNull(review.representation(reviewedId)) { "No reviewed appointment" }
        check(candidate.id == reviewedId) { "Review returned another appointment" }
        validate(candidate, now)
        val snapshot = candidate.copy(capabilities = Collections.unmodifiableSet(candidate.capabilities.toSet()))
        if (snapshot == current) return // Exact re-delivery does not create a second transition.
        check(candidate.replaces == current?.id) { "Stale replacement decision" }
        check(changes.none { it.next.id == candidate.id }) { "Appointment ID already consumed" }
        changes.add(RepresentationChange(current, snapshot, now))
        current = snapshot
    }

    fun act(
        authenticatedActor: PersonId,
        requestedBinding: HolderBinding,
        capability: Capability,
        now: Instant
    ): RepresentedAction {
        check(requestedBinding == binding) { "Wrong collective or holder" }
        val appointment = checkNotNull(current) { "No representative appointed" }
        check(review.representation(appointment.id) == appointment) { "Review withdrawn or altered" }
        validate(appointment, now)
        check(authenticatedActor == appointment.representative) { "Actor is not this representative" }
        check(capability in appointment.capabilities) { "Outside representative scope" }
        val action = RepresentedAction(binding, authenticatedActor, appointment.mandateId,
            appointment.id, capability, now)
        performed.add(action)
        return action
    }

    private fun validate(appointment: ReviewedRepresentation, now: Instant) {
        check(appointment.binding == binding) { "Appointment bound elsewhere" }
        val mandate = checkNotNull(review.mandate(appointment.mandateId)) { "No current mandate" }
        check(mandate.id == appointment.mandateId && mandate.binding == binding) { "Wrong mandate binding" }
        check(mandate.term.includes(now) && appointment.term.includes(now)) { "Outside validity window" }
        check(mandate.term.contains(appointment.term)) { "Representation outlives source" }
        check(appointment.capabilities.isNotEmpty() &&
            mandate.capabilities.containsAll(appointment.capabilities)) { "Representation exceeds source" }
    }
}
