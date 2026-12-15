package sotaos.test.genesis

import sotaos.domain.shared.CoreId
import sotaos.domain.shared.PersonId
import sotaos.domain.shared.SotaId
import java.time.Instant
import java.util.Collections

internal fun <T> frozen(values: Set<T>): Set<T> = Collections.unmodifiableSet(values.toSet())

internal sealed interface Q02Collective {
    data class Core(val id: CoreId) : Q02Collective
    data class Sota(val id: SotaId) : Q02Collective
}

internal data class Q02Basis(
    val holder: HolderId,
    val collective: Q02Collective,
    val agreementRevision: String,
    val mandateId: String,
    val mandateRevision: Int
)

internal data class Q02Mandate(val basis: Q02Basis, val scope: Set<Capability>, val term: Term)
internal enum class Q02DecisionKind { FIRST, APPOINT, RECALL }

internal data class Q02Decision(
    val id: String,
    val kind: Q02DecisionKind,
    val basis: Q02Basis,
    val predecessor: String?,
    val representative: PersonId?,
    val scope: Set<Capability>,
    val term: Term
) {
    fun snapshot(): Q02Decision = copy(scope = frozen(scope))
}

internal data class Q02Rule(val electorate: Set<PersonId>, val threshold: Int) {
    fun accepts(votes: Set<PersonId>): Boolean = electorate.isNotEmpty() &&
        threshold in 1..electorate.size && electorate.containsAll(votes) && votes.size >= threshold
}

/** Independently attested competence is a fixture input, NOT derived from votes or office. */
internal data class Q02Competence(
    val basis: Q02Basis,
    val kinds: Set<Q02DecisionKind>,
    val rule: Q02Rule,
    val scope: Set<Capability>,
    val term: Term,
    val independentlyProven: Boolean
)

internal data class Q02Approval(
    val exactDecision: Q02Decision,
    val affirmativeSigners: Set<PersonId>,
    val competenceId: String? = null
)

/**
 * Synthetic signature/entitlement/freshness oracle. Equality represents verification of
 * an exact signed statement; no canonical encoding, keys, network or real quorum service.
 * The fixture's electorate and threshold are explicit inputs, never a renewal default.
 */
internal class Q02DecisionReview(val founders: Set<PersonId>, var mandate: Q02Mandate) {
    var available = true
    var sourceCurrent = true
    val approvals = mutableMapOf<String, Q02Approval>()
    val competence = mutableMapOf<String, Q02Competence>()

    fun validate(decision: Q02Decision, now: Instant) {
        check(available && sourceCurrent) { "No current source evidence" }
        check(decision.basis == mandate.basis && decision.basis.collective is Q02Collective.Core)
        check(mandate.term.includes(now) && decision.term.includes(now))
        check(mandate.term.contains(decision.term) && mandate.scope.containsAll(decision.scope))
        val approval = checkNotNull(approvals[decision.id]) { "No separate appointment evidence" }
        check(approval.exactDecision == decision) { "Signed decision mismatch" }
        if (decision.kind == Q02DecisionKind.FIRST) {
            check(decision.predecessor == null && approval.competenceId == null)
            check(founders.isNotEmpty() && approval.affirmativeSigners == founders)
        } else {
            check(decision.predecessor != null)
            val grant = checkNotNull(competence[approval.competenceId]) { "No independently proven competence" }
            check(grant.independentlyProven && grant.basis == decision.basis)
            check(decision.kind in grant.kinds && grant.rule.accepts(approval.affirmativeSigners))
            check(grant.term.includes(now) && grant.term.contains(decision.term))
            check(grant.scope.containsAll(decision.scope))
        }
        if (decision.kind == Q02DecisionKind.RECALL) {
            check(decision.representative == null && decision.scope.isEmpty())
        } else {
            check(decision.representative != null && decision.scope.isNotEmpty())
        }
    }
}

/**
 * Authoritative fixture retained outside a node snapshot. This is an explicit recovery
 * assumption, not a solution to discovering remote revocation after all copies are lost.
 * Facts are appended in a single thread; conflicting children are retained, never LWW.
 */
internal class Q02DecisionLedger(val review: Q02DecisionReview) {
    private val facts = linkedMapOf<String, Q02Decision>()
    val decisions: List<Q02Decision> get() = facts.values.toList()
    val version: Int get() = facts.size

    fun record(decision: Q02Decision, now: Instant) {
        review.validate(decision, now)
        val known = facts[decision.id]
        if (known != null) {
            check(known == decision) { "Decision ID reused for altered terms" }
            return
        }
        check(decision.predecessor == null || facts.containsKey(decision.predecessor)) { "Missing predecessor" }
        facts[decision.id] = decision.snapshot()
    }

    fun current(local: List<Q02Decision>, now: Instant): Q02Decision {
        check(review.available && review.sourceCurrent)
        check(local.associateBy { it.id } == facts) { "Stale authority view" }
        var predecessor: String? = null
        var selected: Q02Decision? = null
        while (true) {
            val children = local.filter { it.predecessor == predecessor }
            check(children.size <= 1) { "Disputed appointment; independent resolution required" }
            val next = children.singleOrNull() ?: break
            selected = next
            predecessor = next.id
        }
        val result = checkNotNull(selected) { "No representative" }
        check(result.kind != Q02DecisionKind.RECALL) { "Recalled without successor" }
        review.validate(result, now)
        return result
    }
}
