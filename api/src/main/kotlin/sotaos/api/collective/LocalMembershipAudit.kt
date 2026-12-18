package sotaos.api.collective

import sotaos.application.ports.EventStore
import sotaos.domain.memory.Event
import sotaos.domain.shared.SotaId
import sotaos.domain.shared.SubjectRef
import sotaos.domain.sync.SyncRecord
import sotaos.protocol.JsonSyncRecordCodec
import sotaos.security.SyncRecordIntegrity

/** Recognizes only the existing P08 v1 audit family. This is not trust or permission to share. */
internal class LocalMembershipAudit(private val events: EventStore) {
    private val integrity = SyncRecordIntegrity(JsonSyncRecordCodec())

    fun retainsLocally(event: Event): Boolean {
        if (!isReserved(event.type)) return false
        if (event.type == MembershipAdmissionAudit.INVITED) requireInvitation(event)
        else requireOutcome(event)
        return true
    }

    private fun requireInvitation(event: Event) {
        val unit = requireEnvelope(event, BASE_FIELDS)
        val terms = terms(event)
        require(terms["state"] == "PROPOSED" && terms["end"] == null)
        require(event.provenance.sourceEventId == null && !event.authorityRef.isNullOrBlank())
        require(event.signature == null)
        integrity.check(SyncRecord(event, unit))
    }

    private fun requireOutcome(event: Event) {
        val signed = event.signature != null
        val unit = requireEnvelope(event, if (signed) BASE_FIELDS + SIGNED_FIELDS else BASE_FIELDS)
        val parent = requireNotNull(event.provenance.sourceEventId) { "Local membership audit lacks its invitation." }
        val invite = requireNotNull(events.findById(parent)) { "Local membership invitation is absent." }
        require(invite.type == MembershipAdmissionAudit.INVITED)
        requireInvitation(invite)
        require(invite.context == event.context && invite.payload["unitId"] == unit.value)
        require(!event.timestamp.isBefore(invite.timestamp))
        val terms = terms(event)
        require(terms.filterKeys { it in TERMS_IDENTITY } == terms(invite).filterKeys { it in TERMS_IDENTITY })
        if (event.type == MembershipAcceptanceEvidence.ACCEPTED) {
            requireAcceptance(event, terms)
        } else {
            require(!signed && event.actor == invite.actor && !event.authorityRef.isNullOrBlank())
            require(terms["state"] == "ABORTED" && terms["end"] is String)
        }
        if (signed) {
            require(event.payload["invitationContentHash"] == invite.contentHash)
            MembershipAcceptanceEvidence.requireLocalDigest(event, unit)
        } else integrity.check(SyncRecord(event, unit))
    }

    private fun requireAcceptance(event: Event, terms: Map<*, *>) {
        val actor = event.actor as SubjectRef.Person
        require(terms["person"] == actor.id.value && terms["state"] == "ACTIVE" && terms["end"] == null)
        require(event.authorityRef == null)
    }

    private fun requireEnvelope(event: Event, fields: Set<String>): SotaId {
        require(event.actor is SubjectRef.Person && event.provenance.author == event.actor)
        require(event.provenance.recordedAt == event.timestamp)
        require(event.provenance.derivedFrom == listOfNotNull(event.provenance.sourceEventId?.value))
        require(event.decisionRef == null && event.resultRef == null && event.correctsEventId == null)
        require(event.payload.keys == fields && event.payload["version"] == "1")
        require((event.payload["purpose"] as? String)?.isNotBlank() == true)
        require((event.payload["providerId"] as? String)?.isNotBlank() == true)
        val unit = requireNotNull(event.payload["unitId"] as? String)
        require(unit.isNotBlank())
        return SotaId(unit)
    }

    private fun terms(event: Event): Map<*, *> {
        val fields = requireNotNull(event.payload["membership"] as? Map<*, *>)
        require(fields.keys == TERMS_IDENTITY + setOf("state", "end"))
        require(listOf("person", "core", "start").all { (fields[it] as? String)?.isNotBlank() == true })
        require(fields["role"] == null || fields["role"] is String)
        return fields
    }

    companion object {
        private val BASE_FIELDS = setOf("version", "membership", "unitId", "purpose", "providerId")
        private val SIGNED_FIELDS = setOf("invitationContentHash", MembershipAcceptanceEvidence.KEY_ID)
        private val TERMS_IDENTITY = setOf("person", "core", "role", "start")
        private val TYPES = setOf(
            MembershipAdmissionAudit.INVITED, MembershipAcceptanceEvidence.ACCEPTED, MembershipAdmissionAudit.WITHDRAWN
        )

        fun isReserved(type: String): Boolean = type in TYPES
    }
}
