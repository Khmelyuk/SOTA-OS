package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.domain.shared.CoreId

class Q02PrototypeTest : FunSpec({
    q02QueuedCommandTests()
    q02BoundaryTests()
    q02SqliteOrderingTests()
    q02SqliteRecoveryTests()
    q02A4CrashTests()
    q02A4RecoveryTests()
    q02VisibilityTests()
    q02FinalRefusalTests()
    q02RefusalReconcileTests()
    q02WOrderingTests()
    q02WRestoreTests()
    q02RevocationCrashTests()
    q02ArchiveRecoveryTests()
    q02SourceBoundaryTests()
    q02SourceAdmissionTests()
    q02SourceOrderTests()
    q02SourceReadOrderTests()
    q02SourceBusyTests()
    q02SourceOwnershipTests()
    q02OutcomeRecoveryTests()
    q02OutcomeUnknownTests()
    q02OutcomeRightsTests()
    q02OutcomeEdgeTests()

    test("founder consent and administrator access cannot substitute for a reviewed appointment") {
        val f = Q02Fixture()
        for (actor in listOf(f.founder, f.administrator)) {
            shouldThrow<IllegalStateException> { f.act(actor) }
        }
        f.prototype.actionHistory shouldBe emptyList()
        f.prototype.representationHistory shouldBe emptyList()
    }

    test("approved appointment alone is not installed representation") {
        val f = Q02Fixture()
        f.approve()
        shouldThrow<IllegalStateException> { f.act() }
        f.prototype.appoint(f.appointment.id, f.now)
        val action = f.act()
        action.binding shouldBe f.binding
        action.actor shouldBe f.founder
        action.representationId shouldBe f.appointment.id
        action.mandateId shouldBe f.mandate.id
    }

    test("unreviewed self-appointment cannot create or expand a mandate") {
        val f = Q02Fixture()
        shouldThrow<IllegalStateException> { f.prototype.appoint("self-created", f.now) }
        f.prototype.representationHistory shouldBe emptyList()
        f.mandates.values.toList() shouldBe listOf(f.mandate)
    }

    test("replacement preserves holder and collective but removes old representative access") {
        val f = Q02Fixture()
        f.appoint()
        val oldAction = f.act()
        val replacement = f.replacement()
        f.approve(replacement)
        val at = f.now.plusSeconds(10)
        f.prototype.appoint(replacement.id, at)
        shouldThrow<IllegalStateException> { f.act(f.founder, at) }
        val newAction = f.act(f.successor, at)
        oldAction.binding shouldBe newAction.binding
        f.prototype.binding shouldBe f.binding
        f.prototype.actionHistory shouldBe listOf(oldAction, newAction)
        f.prototype.representationHistory.map { it.next.representative } shouldBe
            listOf(f.founder, f.successor)
    }

    test("competing replacement and old appointment replay cannot resurrect a representative") {
        val f = Q02Fixture()
        f.appoint()
        val winner = f.replacement()
        val stale = f.replacement("competing")
        f.approve(winner)
        f.approve(stale)
        val at = f.now.plusSeconds(10)
        f.prototype.appoint(winner.id, at)
        shouldThrow<IllegalStateException> { f.prototype.appoint(stale.id, at) }
        shouldThrow<IllegalStateException> { f.prototype.appoint(f.appointment.id, at) }
        f.prototype.representationHistory.size shouldBe 2
        f.act(f.successor, at).representationId shouldBe winner.id
    }

    test("exact appointment redelivery is idempotent") {
        val f = Q02Fixture()
        f.appoint()
        f.prototype.appoint(f.appointment.id, f.now.plusSeconds(1))
        f.prototype.representationHistory.size shouldBe 1
    }

    test("representation validity is half-open and cannot be prolonged by replay") {
        val f = Q02Fixture()
        f.appoint()
        shouldThrow<IllegalStateException> { f.act(at = f.now.minusSeconds(1)) }
        f.act(at = f.now).actor shouldBe f.founder
        f.act(at = f.appointment.term.until.minusNanos(1)).actor shouldBe f.founder
        shouldThrow<IllegalStateException> { f.act(at = f.appointment.term.until) }
        shouldThrow<IllegalStateException> {
            f.prototype.appoint(f.appointment.id, f.appointment.term.until)
        }
        f.prototype.actionHistory.size shouldBe 2
    }

    test("withdrawal denies future acts and replay while preserving history and holder") {
        val f = Q02Fixture()
        f.appoint()
        val historical = f.act()
        f.approvals.remove(f.appointment.id)
        shouldThrow<IllegalStateException> { f.act() }
        shouldThrow<IllegalStateException> { f.prototype.appoint(f.appointment.id, f.now) }
        f.prototype.actionHistory shouldBe listOf(historical)
        f.prototype.representationHistory.size shouldBe 1
        f.prototype.binding shouldBe f.binding
    }

    test("source withdrawal and source expiry are rechecked at action time") {
        val f = Q02Fixture()
        f.appoint()
        f.mandates.clear()
        shouldThrow<IllegalStateException> { f.act() }
        f.mandates[f.mandate.id] = f.mandate.copy(term = Term(f.now.minusSeconds(1), f.now))
        shouldThrow<IllegalStateException> { f.act() }
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("valid credentials for another representative or holder do not authorize an act") {
        val f = Q02Fixture()
        f.appoint()
        shouldThrow<IllegalStateException> { f.act(f.administrator) }
        for (wrong in listOf(f.binding.copy(holder = HolderId("other")),
            f.binding.copy(collective = CoreId("other")))) {
            shouldThrow<IllegalStateException> { f.prototype.act(f.founder, wrong, f.read, f.now) }
        }
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("capability checks bind action resource and context without implicit expansion") {
        val f = Q02Fixture()
        f.appoint()
        for (wrong in listOf(f.write, f.read.copy(resource = "other"),
            f.read.copy(context = "other"), f.read.copy(action = "mandate.expand"))) {
            shouldThrow<IllegalStateException> { f.prototype.act(f.founder, f.binding, wrong, f.now) }
        }
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("invalid reviewed replacements cannot change current representation") {
        val f = Q02Fixture()
        f.appoint()
        val valid = f.replacement()
        val invalid = listOf(
            valid.copy(binding = f.binding.copy(holder = HolderId("other"))),
            valid.copy(binding = f.binding.copy(collective = CoreId("other"))),
            valid.copy(mandateId = "unknown"),
            valid.copy(capabilities = emptySet()),
            valid.copy(capabilities = setOf(f.read.copy(action = "mandate.expand"))),
            valid.copy(term = Term(f.now.minusSeconds(1), f.now.plusSeconds(80))),
            valid.copy(term = Term(f.now, f.now.plusSeconds(101)))
        )
        invalid.forEachIndexed { index, grant ->
            val candidate = grant.copy(id = "invalid-$index")
            f.approve(candidate)
            shouldThrow<IllegalStateException> { f.prototype.appoint(candidate.id, f.now.plusSeconds(10)) }
        }
        f.prototype.representationHistory.size shouldBe 1
        f.act().actor shouldBe f.founder
    }

    test("changed approval terms cannot silently change an installed appointment") {
        val f = Q02Fixture()
        f.appoint()
        f.approve(f.appointment.copy(representative = f.successor))
        shouldThrow<IllegalStateException> { f.act(f.successor) }
        shouldThrow<IllegalStateException> { f.prototype.appoint(f.appointment.id, f.now) }
        f.prototype.representationHistory.single().next.representative shouldBe f.founder
        f.prototype.actionHistory shouldBe emptyList()
    }

    test("mutating fixture input cannot broaden the installed scope snapshot") {
        val f = Q02Fixture()
        val input = mutableSetOf(f.read)
        f.approve(f.appointment.copy(capabilities = input))
        f.prototype.appoint(f.appointment.id, f.now)
        input.add(f.write)
        shouldThrow<IllegalStateException> { f.prototype.act(f.founder, f.binding, f.write, f.now) }
        f.prototype.representationHistory.single().next.capabilities shouldBe setOf(f.read)
    }
})
