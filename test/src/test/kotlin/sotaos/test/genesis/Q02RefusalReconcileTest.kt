package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02RefusalReconcileTests() {
    test("Q02 authorized refusal reconciliation reconstructs closure from reopened original SQLite") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { restarted ->
                restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                val recovered = restarted.reconcileRefusal(f.x, "attempt-x") as Q02RecoveredReceipt.Refused
                val proof = recovered.proof
                proof.key shouldBe Q02AttemptKey("attempt-x", f.x.digest(), f.recoverySource.generation)
                proof.storeId shouldBe f.recoverySource.storeId
                a4Connection(f.data.path).use { it.a3Text("SELECT barrier FROM write_attempts") shouldBe proof.barrier }
                f.verifyRefusal(proof) shouldBe true
                restarted.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                restarted.reconcileRefusal(f.x, "attempt-x") shouldBe recovered
                restarted.submit(f.x, "attempt-x") shouldBe Q02AttemptDecision.Refused(proof)
                f.assertNoEffect()
                // A different intent still undergoes ordinary A3 authorization; refusal does not grant authority.
                val valid = f.data.sign(f.x.copy(envelope = f.x.envelope.copy(id = "r2", operationId = "r2-op",
                    appointmentId = "R2"), intent = "r2-intent"))
                restarted.execute(valid, "attempt-r2").appointment shouldBe "R2"
                restarted.read() shouldBe Q02VisibleRead.Confirmed(1, 1)
            }
            println("Q02 recovered REFUSED: reopened original DB, exact binding and persisted barrier; no R1 effect")
        }
    }
    q02ReconcileAuthorizationTest()
    q02ReconcileIncompleteTests()
    q02ReconcileOutcomeTests()
    q02ReconcileUnavailableTests()
}

private fun FunSpec.q02ReconcileAuthorizationTest() {
    test("Q02 ordinary receipt read does not grant permission to finalize a pending refusal") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.recoveryAccess.currentAndComplete = true
            f.gateway(1).use { gate ->
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                gate.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                shouldThrow<IllegalStateException> { gate.reconcileRefusal(f.x, "attempt-x") }
                f.assertIntent()
                f.recoveryAccess.mayReconcile = true
                f.data.trust.mayReadReceipts = false
                shouldThrow<IllegalStateException> { gate.reconcileRefusal(f.x, "attempt-x") }
                f.assertIntent()
                f.data.trust.mayReadReceipts = true
                (gate.reconcileRefusal(f.x, "attempt-x") is Q02RecoveredReceipt.Refused) shouldBe true
            }
        }
    }
}

internal fun Q02VisibilityFixture.prepareInterruptedRefusal() {
    data.ready().use { it.replace(data.replacement) }
    interruptBeforeRefusal()
}

internal fun Q02VisibilityFixture.allowReconciliation() {
    recoveryAccess.mayReconcile = true
    recoveryAccess.currentAndComplete = true
}

internal fun Q02VisibilityFixture.assertIntent() {
    a4Connection(journal.path).use { it.a3Text("SELECT status FROM attempts") shouldBe "INTENT" }
}

internal fun Q02VisibilityFixture.assertNoEffect() {
    data.ready(1).use { it.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1) }
}

internal fun Q02VisibilityFixture.interruptBeforeRefusal() {
    gateway(1).use { gate ->
        Q02PausedExecution { pause ->
            gate.submit(x, "attempt-x", beforeRefusal = { pause() })
            error("Worker must stop after durable closure and before independent REFUSED")
        }.use { worker ->
            worker.awaitCommit()
            a4Connection(data.path).use {
                it.a3Text("SELECT status FROM write_attempts") shouldBe "CLOSED"
            }
            worker.stopBeforeResult()
            shouldThrow<ExecutionException> { worker.result.get(30, TimeUnit.SECONDS) }
                .cause!!::class shouldBe Q02BeforeResultStopped::class
        }
    }
    // No proof object leaves the worker; every subsequent proof must be reconstructed from disk.
    assertIntent()
}
