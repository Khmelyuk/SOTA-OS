package sotaos.application.services

import sotaos.application.ports.AuthorityRepository
import sotaos.application.ports.Clock
import sotaos.application.ports.EventStore
import sotaos.application.ports.KnowledgeRepository
import sotaos.application.ports.RightsConstraint
import sotaos.application.ports.RightsConstraintRequest
import sotaos.domain.agency.Decision
import sotaos.domain.memory.Event
import sotaos.domain.memory.Knowledge
import sotaos.domain.memory.KnowledgeStatus
import sotaos.domain.shared.*

data class SelectedKnowledge(val id: KnowledgeId, val version: Int, val validation: EventId)

data class DecisionKnowledgeBinding(
    val decision: DecisionId,
    val knowledge: KnowledgeId,
    val version: Int,
    val validation: EventId
)

interface DecisionKnowledgeRepository {
    fun insert(binding: DecisionKnowledgeBinding)
    fun find(decision: DecisionId): DecisionKnowledgeBinding?
}

/** Local P05 decision with optional provenance, not a new authority or execution condition. */
@Suppress("LongParameterList")
class DecisionKnowledgeService(
    private val missions: MissionActionService,
    private val authorities: AuthorityRepository,
    private val knowledge: KnowledgeRepository,
    private val events: EventStore,
    private val bindings: DecisionKnowledgeRepository,
    private val rights: RightsConstraint,
    private val clock: Clock
) {
    /** All adapters must share a transaction. Only the ordinary local P07 audit is accepted here. */
    @Suppress("LongParameterList")
    fun decide(invocation: ProtocolInvocation, mission: MissionId, authority: AuthorityId,
        chosen: String, affectedPersons: List<PersonId>, selected: SelectedKnowledge): Decision =
        authorities.transaction {
            val decision = missions.decide(invocation, invocation.actor, mission, authority, chosen, affectedPersons)
            val mandate = requireNotNull(authorities.findById(authority))
            val value = requireNotNull(knowledge.findById(selected.id)) { "Unknown local knowledge." }
            require(value.version == selected.version && value.status == KnowledgeStatus.VALIDATED) {
                "An exact, currently validated knowledge version is required."
            }
            require(value.context.domain == mandate.context.domain &&
                (value.context.mission == null || value.context.mission == mission)) {
                "Knowledge belongs to a different context."
            }
            val validation = requireNotNull(events.findById(selected.validation)) { "Local validation not found." }
            require(matches(validation, value)) { "Validation does not match the selected knowledge version." }
            rights.evaluate(RightsConstraintRequest(actor = invocation.actor, protocol = "P05",
                operation = "useKnowledge", purpose = invocation.purpose, mission = mission,
                authority = mandate, context = value.context))
            bindings.insert(DecisionKnowledgeBinding(decision.id, value.id, value.version, validation.id))
            decision
        }

    private fun matches(event: Event, value: Knowledge): Boolean =
        event.type == "LOCAL_KNOWLEDGE_VALIDATED" &&
            event.actor !is SubjectRef.Agent && event.context == value.context &&
            event.actor == event.provenance.author && event.timestamp <= clock.now() &&
            event.payload["auditVersion"] == 1L && event.payload["entityId"] == value.id.value &&
            event.payload["after"] == LocalMemorySnapshots.knowledge(value)
}
