package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02WGenerationTests() {
    test("Q02 W rejects genuine generation-one CLOSED after controlled transition to generation two") {
        Q02WFixture().use { f ->
            f.visibility.verifyRefusal(f.proof) shouldBe true
            Q02ControlledTask { pause -> f.journal.finalizeRefusal(f.proof, afterGatewayCheck = pause) }.use { worker ->
                worker.awaitBoundary()
                f.advanceGeneration()
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            }
            f.assertOldProofBlocked()
            println("Q02 generation: real CLOSED in generation 1; W and S advanced to 2; no carry-forward certificate")
        }
    }
    test("Q02 W independent generation floor rejects an old copy with the same storeId and valid local closure") {
        Q02WFixture().use { f ->
            val old = f.visibility.data.backup() // Includes the real CLOSED barrier in generation 1.
            Q02ControlledTask { pause -> f.journal.finalizeRefusal(f.proof, afterGatewayCheck = pause) }.use { worker ->
                worker.awaitBoundary()
                f.advanceGeneration()
                f.visibility.data.restore(old) // W remains at generation 2 outside the restored copy.
                f.visibility.verifyRefusal(f.proof) shouldBe true // The copy alone is internally consistent.
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            }
            a4Connection(f.visibility.data.path).use {
                it.a3Text("SELECT store_id FROM executor") shouldBe f.proof.storeId
                it.a3Number("SELECT generation FROM executor") shouldBe 1L
            }
            f.assertOldProofBlocked()
            println("Q02 old copy: same storeId, locally valid CLOSED, independent W generation 2 -> Unknown")
        }
    }
    test("Q02 W accepts a current same-generation closure and preserves its refusal") {
        Q02WFixture().use { f ->
            f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Refused(f.proof)
            f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Refused(f.proof)
            f.journal.outcome(f.proof) shouldBe Q02AttemptDecision.Refused(f.proof)
            f.visibility.gateway(1).use { it.read() shouldBe Q02VisibleRead.Confirmed(0, 0) }
            f.visibility.assertNoEffect()
        }
    }
}

private fun Q02WFixture.advanceGeneration() {
    // Quiescent fixture transition, not an atomic network protocol or physical fencing proof.
    // W advances first: any incomplete transition fails closed. No proof transfer is recorded or implemented.
    a4Connection(visibility.journal.path).use { db ->
        db.a3Transaction(A3Hooks()) {
            check(db.journalUpdate("UPDATE w_state SET generation=2 WHERE generation=1") == 1)
        }
    }
    a4Connection(visibility.data.path).use { db ->
        db.a3Transaction(A3Hooks()) {
            check(db.journalUpdate("UPDATE executor SET generation=2 WHERE generation=1") == 1)
            db.a3Text("SELECT status FROM write_attempts") shouldBe "CLOSED"
            db.a3Number("SELECT generation FROM write_attempts") shouldBe 1L
        }
    }
}

private fun Q02WFixture.assertOldProofBlocked() {
    journal.finalizeRefusal(proof) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
    a4Connection(visibility.journal.path).use { it.a3Number("SELECT generation FROM w_state") shouldBe 2L }
    visibility.assertIntent()
    visibility.assertNoEffect()
    visibility.gateway(1).use { gate ->
        gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
        shouldThrow<Q02Unreconciled> { gate.execute(visibility.x, "attempt-x") }
    }
}
