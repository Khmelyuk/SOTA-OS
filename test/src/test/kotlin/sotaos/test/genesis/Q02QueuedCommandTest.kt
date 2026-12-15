package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.domain.shared.CoreId
import sotaos.domain.shared.SotaId

internal fun FunSpec.q02QueuedCommandTests() {
    q02ConstituentTests()
    q02CompetenceTests()
    q02CommandBindingTests()
    q02ReviewBoundaryTests()
    q02CutoverTests()
    q02ConflictTests()
    q02RecoveryCommandTests()
    q02ExternalOutcomeTests()
}

private fun FunSpec.q02ConstituentTests() {
    test("queued R1 command cannot execute under R2 for the same person") {
        val f = Q02CommandFixture()
        f.start()
        val old = f.command()
        val next = f.next(f.actor)
        f.install(next)
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
        f.effects.applied shouldBe emptyList()
        val fresh = f.command(next, "new-command", old)
        f.runtime.execute(fresh, f.cutover) shouldBe Q02Outcome.APPLIED
        f.effects.applied shouldBe listOf(fresh)
    }

    test("GEN-01 separate unanimous appointment is required for one and three founders") {
        for (count in listOf(1, 3)) {
            val f = Q02CommandFixture(count)
            // Founding roster and a valid mandate alone do not supply a separate appointment.
            shouldThrow<IllegalStateException> { f.ledger.record(f.first, f.now) }
            f.approveFirst(f.founders.drop(1).toSet())
            shouldThrow<IllegalStateException> { f.ledger.record(f.first, f.now) }
            f.approveFirst(f.founders + f.administrator)
            shouldThrow<IllegalStateException> { f.ledger.record(f.first, f.now) }
            f.ledger.decisions shouldBe emptyList()
            f.start()
            f.runtime.execute(f.command(), f.now) shouldBe Q02Outcome.APPLIED
        }
    }

    test("first appointment cannot start before its source mandate or exceed its scope") {
        val f = Q02CommandFixture()
        for (invalid in listOf(f.first.copy(term = Term(f.now.minusSeconds(1), f.first.term.until)),
            f.first.copy(scope = setOf(f.read.copy(resource = "outsider"))))) {
            f.review.approvals[invalid.id] = Q02Approval(invalid, f.founders)
            shouldThrow<IllegalStateException> { f.ledger.record(invalid, f.now) }
        }
        f.ledger.decisions shouldBe emptyList()
    }

}

private fun FunSpec.q02CompetenceTests() {
    test("GEN-04 and GEN-16 later appointment and recall require proven competence and the body rule") {
        for (recall in listOf(false, true)) {
            val f = Q02CommandFixture()
            f.start()
            val decision = if (recall) f.recall() else f.next()
            val proof = checkNotNull(f.review.competence["body-proof"])
            // A signature by founder/admin/current representative is not a competence proof.
            for (signers in listOf(f.founders, setOf(f.administrator), setOf(f.actor))) {
                f.approveLater(decision, signers, "unproven")
                shouldThrow<IllegalStateException> { f.ledger.record(decision, f.cutover) }
            }
            f.approveLater(decision)
            val invalidProofs = listOf(
                proof.copy(independentlyProven = false),
                proof.copy(kinds = emptySet()),
                proof.copy(basis = f.basis.copy(holder = HolderId("foreign"))),
                proof.copy(term = Term(f.now.minusSeconds(1), f.cutover)),
                proof.copy(scope = emptySet(), kinds = setOf(Q02DecisionKind.APPOINT)),
                proof.copy(rule = Q02Rule(f.body, f.body.size + 1))
            )
            for (invalid in invalidProofs) {
                f.review.competence["body-proof"] = invalid
                shouldThrow<IllegalStateException> { f.ledger.record(decision, f.cutover) }
            }
            f.review.competence["body-proof"] = proof
            // This body's explicitly supplied rule is 3/3; the renewal proposal 2/3 is irrelevant.
            f.approveLater(decision, f.body.take(2).toSet())
            shouldThrow<IllegalStateException> { f.ledger.record(decision, f.cutover) }
            f.ledger.decisions shouldBe listOf(f.first)
            f.install(decision)
            f.ledger.decisions.size shouldBe 2
        }
    }

}

private fun FunSpec.q02CommandBindingTests() {
    test("GEN-11 signed commands reject altered binding and validly signed stale revisions") {
        val f = Q02CommandFixture()
        f.start()
        val original = f.command()
        val foreign = listOf(
            f.basis.copy(holder = HolderId("foreign")),
            f.basis.copy(collective = Q02Collective.Core(CoreId("foreign"))),
            f.basis.copy(collective = Q02Collective.Sota(SotaId("collective"))),
            f.basis.copy(mandateId = "foreign"),
            f.basis.copy(mandateRevision = 2),
            f.basis.copy(agreementRevision = "agreement-v2")
        )
        foreign.forEachIndexed { i, basis ->
            shouldThrow<IllegalStateException> { f.runtime.execute(original.copy(basis = basis), f.now) }
            val signed = f.signatures.sign(original.copy(id = "wrong-$i", operationId = "wrong-$i", basis = basis))
            shouldThrow<IllegalStateException> { f.runtime.execute(signed, f.now) }
        }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
    }

}

private fun FunSpec.q02ReviewBoundaryTests() {
    test("GEN-04 the first-release scope rejects Sota even with matching signed fixture evidence") {
        val f = Q02CommandFixture()
        val basis = f.basis.copy(collective = Q02Collective.Sota(SotaId("collective")))
        val decision = f.first.copy(basis = basis)
        f.review.mandate = f.review.mandate.copy(basis = basis)
        f.review.approvals[decision.id] = Q02Approval(decision, f.founders)
        shouldThrow<IllegalStateException> { f.ledger.record(decision, f.now) }
        f.ledger.decisions shouldBe emptyList()
        f.effects.calls shouldBe 0
    }

    test("GEN-23 missing current competence or altered approval blocks an installed representative") {
        val f = Q02CommandFixture()
        f.start()
        val next = f.next()
        f.install(next)
        val command = f.command(next)
        val proof = checkNotNull(f.review.competence.remove("body-proof"))
        shouldThrow<IllegalStateException> { f.runtime.execute(command, f.cutover) }
        f.review.competence["body-proof"] = proof
        f.review.approvals[next.id] = Q02Approval(next.copy(representative = f.administrator), f.body, "body-proof")
        shouldThrow<IllegalStateException> { f.runtime.execute(command, f.cutover) }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
        f.ledger.decisions.last() shouldBe next
    }
}

private fun FunSpec.q02CutoverTests() {
    test("GEN-23 replacement at the last boundary invalidates a previously queued command") {
        val f = Q02CommandFixture()
        f.start()
        val old = f.command()
        val next = f.next()
        shouldThrow<IllegalStateException> {
            f.runtime.execute(old, f.cutover) { f.install(next) }
        }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
        val continuation = f.command(next, "new-command", old)
        f.runtime.execute(continuation, f.cutover) shouldBe Q02Outcome.APPLIED
        f.effects.applied shouldBe listOf(continuation)
        f.effects.successful.single().executed.actor shouldBe f.successor
        continuation.linkedTo shouldBe old.id
        shouldThrow<IllegalStateException> {
            f.signatures.sign(continuation.copy(id = "unlinked", linkedTo = null))
        }
    }

    test("GEN-08 and GEN-23 recall without successor denies all queued effects and preserves history") {
        val f = Q02CommandFixture()
        f.start()
        val completed = f.command(id = "completed")
        f.runtime.execute(completed, f.now)
        val old = f.command(id = "pending")
        val before = f.effects.successful
        f.install(f.recall())
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        shouldThrow<IllegalStateException> { f.runtime.execute(completed, f.cutover) }
        f.effects.calls shouldBe 1
        f.effects.successful shouldBe before
        f.ledger.decisions.map { it.basis.holder }.toSet() shouldBe setOf(f.basis.holder)
    }

    test("GEN-11 exact redelivery produces neither a new transition nor another effect") {
        val f = Q02CommandFixture()
        f.start()
        val command = f.command()
        repeat(3) {
            f.ledger.record(f.first, f.now)
            f.runtime.execute(command, f.now) shouldBe Q02Outcome.APPLIED
        }
        f.ledger.decisions.size shouldBe 1
        f.effects.calls shouldBe 1
        f.effects.successful shouldBe listOf(Q02Receipt(command.id, command))
    }

}

private fun FunSpec.q02ConflictTests() {
    test("GEN-14 competing appointments in either order retain facts and deny disputed execution") {
        val retained = mutableListOf<Set<String>>()
        for (reverse in listOf(false, true)) {
            val f = Q02CommandFixture()
            f.start()
            val left = f.next(id = "left")
            val right = f.next(f.actor, "right")
            val decisions = listOf(left, right).let { if (reverse) it.reversed() else it }
            decisions.forEach { f.install(it) }
            for (decision in listOf(f.first, left, right)) {
                val command = f.command(decision, "command-${decision.id}")
                shouldThrow<IllegalStateException> { f.runtime.execute(command, f.cutover) }
            }
            retained.add(f.ledger.decisions.map { it.id }.toSet())
            f.effects.calls shouldBe 0
            f.effects.successful shouldBe emptyList()
        }
        retained[0] shouldBe retained[1]
    }

    test("GEN-13 no current proof or changed source denies effects at the boundary") {
        val f = Q02CommandFixture()
        f.start()
        val command = f.command()
        shouldThrow<IllegalStateException> {
            f.runtime.execute(command, f.now) { f.review.available = false }
        }
        f.review.available = true
        shouldThrow<IllegalStateException> {
            f.runtime.execute(command, f.now) { f.review.sourceCurrent = false }
        }
        f.review.sourceCurrent = true
        f.review.mandate = f.review.mandate.copy(basis = f.basis.copy(mandateRevision = 2))
        shouldThrow<IllegalStateException> { f.runtime.execute(command, f.now) }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
    }

}

private fun FunSpec.q02RecoveryCommandTests() {
    test("GEN-21 restoring before recall cannot resurrect authority even after synchronization") {
        val f = Q02CommandFixture()
        f.start()
        val backup = f.runtime.snapshot()
        val old = f.command()
        f.install(f.recall())
        f.runtime.restore(backup)
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        f.review.available = false
        shouldThrow<IllegalStateException> { f.runtime.synchronize() }
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        f.review.available = true
        f.runtime.synchronize()
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        f.effects.calls shouldBe 0
        f.effects.successful shouldBe emptyList()
    }

}

private fun FunSpec.q02ExternalOutcomeTests() {
    test("GEN-21 unknown applied effect survives restore and replacement without retry or reattribution") {
        val f = Q02CommandFixture()
        f.start()
        val backup = f.runtime.snapshot()
        val old = f.command()
        f.effects.loseResponse = true
        f.runtime.execute(old, f.now) shouldBe Q02Outcome.UNKNOWN
        f.effects.successful shouldBe emptyList()
        val next = f.next()
        f.install(next)
        f.runtime.restore(backup)
        f.runtime.synchronize()
        val continuation = f.command(next, "new-command", old)
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        shouldThrow<IllegalStateException> { f.runtime.execute(continuation, f.cutover) }
        f.effects.calls shouldBe 1
        f.effects.reconcile(old.id) shouldBe Q02Outcome.APPLIED
        f.runtime.execute(continuation, f.cutover) shouldBe Q02Outcome.APPLIED
        f.effects.calls shouldBe 1
        f.effects.applied shouldBe listOf(old)
        f.effects.successful shouldBe listOf(Q02Receipt(old.id, old))
    }

    test("GEN-21 known nonexecution allows only a freshly authorized linked retry after reconciliation") {
        val f = Q02CommandFixture()
        f.start()
        val old = f.command()
        f.effects.loseResponse = true
        f.effects.applyOnAttempt = false
        f.runtime.execute(old, f.now) shouldBe Q02Outcome.UNKNOWN
        val next = f.next()
        f.install(next)
        val continuation = f.command(next, "retry", old)
        shouldThrow<IllegalStateException> { f.runtime.execute(continuation, f.cutover) }
        f.effects.calls shouldBe 1
        f.effects.reconcile(old.id) shouldBe Q02Outcome.NOT_APPLIED
        shouldThrow<IllegalStateException> { f.runtime.execute(old, f.cutover) }
        f.effects.applyOnAttempt = true
        f.effects.loseResponse = false
        f.runtime.execute(continuation, f.cutover) shouldBe Q02Outcome.APPLIED
        f.effects.calls shouldBe 2
        f.effects.applied shouldBe listOf(continuation)
        f.effects.successful shouldBe listOf(Q02Receipt(old.id, continuation))
    }
}
