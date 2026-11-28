package sotaos.application.services

import sotaos.application.ports.*
import sotaos.domain.shared.*

/** Current local responsibilities of the authenticated Person, independent of frozen exit archives. */
class ExitObligationsService(
    private val exits: ExitRepository,
    private val inventory: ExitInventoryRepository,
    private val rights: RightsConstraint
) {
    fun obligations(invocation: ProtocolInvocation, core: CoreId): List<ExitObligation> = exits.transaction {
        val person = requireNotNull(invocation.actor as? SubjectRef.Person) {
            "Only a Person may inspect own obligations."
        }
        rights.check(invocation, "P10", "obligations", SubjectRef.Core(core),
            scope = Scope(setOf("obligations"), setOf("core:${core.value}")))
        inventory.obligations(ExitTarget(person.id, core)).sortedBy { it.id }
    }
}
