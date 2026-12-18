package sotaos.api.collective

import sotaos.application.ports.*
import sotaos.domain.collective.Membership
import sotaos.domain.collective.RoleId
import sotaos.domain.memory.Event
import sotaos.domain.shared.*
import sotaos.domain.sync.SyncRecord
import sotaos.protocol.JsonSyncRecordCodec
import sotaos.security.EventSigner
import sotaos.security.SyncRecordIntegrity
import java.time.Instant

/** Local R0/R1 audit. Optional acceptance signatures are evidence, not P09 mutations. */
internal class MembershipAdmissionAudit(
    private val events: EventStore,
    private val unit: SotaId,
    private val context: Context,
    private val clock: Clock,
    private val ids: IdGenerator,
    private val acceptanceSigning: AcceptanceSigning? = null
) {
    class AcceptanceSigning(
        val keys: ActorSigningKeyRepository,
        val signerFor: (SubjectRef.Person) -> EventSigner
    )

    private val integrity = SyncRecordIntegrity(JsonSyncRecordCodec())

    fun append(session: AuthenticatedSession, membership: Membership, purpose: String,
        authority: AuthorityId?, parent: EventId? = null,
        type: String = if (parent == null) INVITED else MembershipAcceptanceEvidence.ACCEPTED): EventId {
        val actor = SubjectRef.Person(session.person)
        val now = clock.now()
        val event = Event(EventId(ids.next()), type, actor,
            now, context, authority?.value, null,
            mapOf("version" to "1", "membership" to snapshot(membership), "unitId" to unit.value,
                "purpose" to purpose, "providerId" to session.providerId), null,
            Provenance(parent, actor, now, listOfNotNull(parent?.value)), "", null)
        val persisted = if (type == MembershipAcceptanceEvidence.ACCEPTED && acceptanceSigning != null) {
            val key = requireNotNull(acceptanceSigning.keys.findByActor(actor)) {
                "An active actor key is required for signed acceptance."
            }
            val source = verifiedSource(requireNotNull(parent))
            val evidence = event.copy(payload = event.payload + ("invitationContentHash" to source.contentHash))
            MembershipAcceptanceEvidence.sign(evidence, unit, key, acceptanceSigning.signerFor(actor))
        } else {
            event.copy(contentHash = integrity.hash(SyncRecord(event, unit)))
        }
        events.append(persisted)
        return event.id
    }

    fun preview(id: EventId): InvitationPreview {
        val source = verifiedSource(id)
        val terms = source.payload["membership"] as? Map<*, *> ?: error("Invitation terms are missing.")
        fun field(name: String) = requireNotNull(terms[name] as? String) { "Invitation field is missing: $name." }
        val membership = Membership(PersonId(field("person")), SubjectRef.Core(CoreId(field("core"))),
            (terms["role"] as? String)?.let(::RoleId), Instant.parse(field("start")), null, LifecycleState.PROPOSED)
        require(terms == snapshot(membership)) { "Invitation terms differ." }
        return InvitationPreview(RecordedInvitation(membership, id), source.actor as SubjectRef.Person,
            requireNotNull(source.payload["purpose"] as? String))
    }

    fun source(invitation: RecordedInvitation): Event = verifiedSource(invitation.auditEvent).also {
        require(it.payload["membership"] == snapshot(invitation.membership)) { "Invitation terms differ." }
    }

    private fun verifiedSource(id: EventId): Event {
        val source = requireNotNull(events.findById(id)) { "Invitation audit is missing." }
        require(source.type == INVITED && source.context == context && source.actor is SubjectRef.Person)
        require(source.payload["version"] == "1" && source.payload["unitId"] == unit.value)
        require(!source.timestamp.isAfter(clock.now()) && source.provenance.author == source.actor)
        integrity.check(SyncRecord(source, unit))
        return source
    }

    private fun snapshot(membership: Membership): Map<String, String?> = mapOf(
        "person" to membership.subject.value,
        "core" to (membership.collective as? SubjectRef.Core)?.id?.value,
        "role" to membership.role?.value, "start" to membership.start.toString(),
        "end" to membership.end?.toString(), "state" to membership.state.name
    )

    companion object {
        const val INVITED = "MEMBERSHIP_INVITED"
        const val WITHDRAWN = "MEMBERSHIP_INVITATION_WITHDRAWN"
    }
}
