package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02WRestorePositiveTests() {
    test("Q02 current protected W finalizes exactly once and exact replay does not advance independent history") {
        Q02WFixture().use { f ->
            val before = f.witness.expected()
            f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Refused(f.proof)
            val finalized = f.witness.expected()
            finalized.position shouldBe before.position + 1
            f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Refused(f.proof)
            f.witness.expected() shouldBe finalized
            f.journal.outcome(f.proof) shouldBe Q02AttemptDecision.Refused(f.proof)
            a4Connection(f.visibility.journal.path).use {
                it.a3Number("SELECT count(*) FROM attempts WHERE status='REFUSED'") shouldBe 1L
                it.a3Number("SELECT count(*) FROM attempts WHERE status='RESULT'") shouldBe 0L
                it.wHistory() shouldBe finalized
            }
            f.visibility.gateway(1).use { it.read() shouldBe Q02VisibleRead.Confirmed(0, 0) }
            f.visibility.assertNoEffect()
        }
    }
    test("Q02 protected current success cannot be replaced by a contradictory refusal") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { it.execute(f.x, "attempt-x") shouldBe f.xReceipt }
            val contradictory = Q02NoEffectProof(Q02AttemptKey("attempt-x", f.x.digest(), 1),
                f.recoverySource.storeId, "injected-contradictory-closure")
            a4Connection(f.journal.path).use { it.initializeWAuthority(contradictory) }
            val witness = a4Connection(f.journal.path).use { Q02IndependentWitness(it.initializeWHistory()) }
            f.journalTrust.protect(witness)
            val current = Q02AuthorizedJournal(f.journal)
            current.outcome(contradictory) shouldBe Q02AttemptDecision.Applied(f.xResult)
            current.finalizeRefusal(contradictory) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            // Inject a conflicting source claim to exercise atomic terminal immutability, not a real proof.
            val conflicting = Q02ResultJournal(f.journal.path, f.journalTrust, verifyRefusal = { true })
            shouldThrow<Q02JournalConflict> { Q02AuthorizedJournal(conflicting).finalizeRefusal(contradictory) }
            a4Connection(f.journal.path).use {
                it.a3Text("SELECT status FROM attempts") shouldBe "RESULT"
                it.a3Text("SELECT appointment FROM attempts") shouldBe "R1"
                it.a3Number("SELECT count(*) FROM conflicts") shouldBe 1L
            }
            f.gateway(1).use { it.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x") }
            f.data.ready(1).use { it.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1) }
        }
    }
}
