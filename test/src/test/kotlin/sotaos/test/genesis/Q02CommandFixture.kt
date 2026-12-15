package sotaos.test.genesis

import sotaos.domain.shared.CoreId
import sotaos.domain.shared.PersonId
import java.time.Instant

internal class Q02CommandFixture(founderCount: Int = 1) {
    val now: Instant = Instant.parse("2026-12-03T12:00:00Z")
    val founders: Set<PersonId> = frozen((1..founderCount).map { PersonId("founder-$it") }.toSet())
    val actor: PersonId = founders.first()
    val successor = PersonId("successor")
    val administrator = PersonId("administrator")
    val body = setOf(PersonId("reviewer-one"), PersonId("reviewer-two"), PersonId("reviewer-three"))
    val read = Capability("read", "synthetic-resource", "Q02")
    val write = read.copy(action = "write")
    val basis = Q02Basis(HolderId("holder"), Q02Collective.Core(CoreId("collective")), "agreement-v1", "mandate", 1)
    val term = Term(now, now.plusSeconds(100))
    val review = Q02DecisionReview(founders, Q02Mandate(basis, frozen(setOf(read, write)), term))
    val ledger = Q02DecisionLedger(review)
    val signatures = Q02CommandSignatures()
    val effects = Q02FakeEffects(ledger, signatures)
    val runtime = Q02CommandRuntime(ledger, signatures, effects)
    val first: Q02Decision = Q02Decision("R1", Q02DecisionKind.FIRST, basis, null, actor,
        frozen(setOf(read)), Term(now, now.plusSeconds(60)))
    val cutover: Instant = now.plusSeconds(10)

    init {
        // Explicit test evidence; the model does not infer this from office or founder status.
        review.competence["body-proof"] = Q02Competence(basis,
            frozen(setOf(Q02DecisionKind.APPOINT, Q02DecisionKind.RECALL)),
            Q02Rule(frozen(body), 3), frozen(setOf(read)), term, independentlyProven = true)
    }

    fun approveFirst(signers: Set<PersonId> = founders) {
        review.approvals[first.id] = Q02Approval(first.snapshot(), frozen(signers))
    }

    fun start() {
        approveFirst()
        ledger.record(first, now)
        runtime.synchronize()
    }

    fun next(person: PersonId = successor, id: String = "R2"): Q02Decision =
        first.copy(id = id, kind = Q02DecisionKind.APPOINT, predecessor = first.id,
            representative = person, term = Term(cutover, now.plusSeconds(80)))

    fun recall(): Q02Decision = next().copy(id = "recall", kind = Q02DecisionKind.RECALL,
        representative = null, scope = emptySet())

    fun approveLater(decision: Q02Decision, signers: Set<PersonId> = body, proof: String = "body-proof") {
        review.approvals[decision.id] = Q02Approval(decision.snapshot(), frozen(signers), proof)
    }

    fun install(decision: Q02Decision) {
        approveLater(decision)
        ledger.record(decision, cutover)
        runtime.synchronize()
    }

    fun command(
        decision: Q02Decision = first,
        id: String = "command-one",
        parent: Q02Command? = null
    ): Q02Command = signatures.sign(Q02Command(id, decision.basis, decision.id,
        checkNotNull(decision.representative), read, parent?.id, parent?.operationId ?: id))
}
