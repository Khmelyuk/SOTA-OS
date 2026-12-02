package sotaos.test.genesis

import sotaos.domain.shared.CoreId
import sotaos.domain.shared.PersonId
import java.time.Instant

/** Explicit synthetic review decisions; these records are never read from a real store. */
internal class Q02Fixture : FixtureReview {
    val now: Instant = Instant.parse("2026-12-02T12:00:00Z")
    val binding = HolderBinding(HolderId("holder-one"), CoreId("collective-one"))
    val founder = PersonId("founder")
    val administrator = PersonId("host-admin")
    val successor = PersonId("successor")
    val read = Capability("read", "resource-one", "research")
    val write = Capability("write", "resource-one", "research")
    val mandate = FixtureMandate("mandate-one", binding, setOf(read, write),
        Term(now, now.plusSeconds(100)))
    val appointment = ReviewedRepresentation("appointment-one", binding, mandate.id,
        founder, setOf(read), Term(now, now.plusSeconds(60)))
    val mandates = mutableMapOf(mandate.id to mandate)
    val approvals = mutableMapOf<String, ReviewedRepresentation>()
    val prototype = Q02Prototype(binding, this)

    override fun mandate(id: String): FixtureMandate? = mandates[id]
    override fun representation(id: String): ReviewedRepresentation? = approvals[id]

    fun approve(value: ReviewedRepresentation = appointment) {
        approvals[value.id] = value
    }

    fun appoint() {
        approve()
        prototype.appoint(appointment.id, now)
    }

    fun act(actor: PersonId = founder, at: Instant = now): RepresentedAction =
        prototype.act(actor, binding, read, at)

    fun replacement(id: String = "appointment-two"): ReviewedRepresentation = appointment.copy(
        id = id, representative = successor, replaces = appointment.id,
        term = Term(now.plusSeconds(10), now.plusSeconds(80))
    )
}
