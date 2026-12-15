package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import java.sql.SQLException

internal fun FunSpec.q02WOrderingTests() {
    q02WSplitControlTest()
    q02WFinalizationFirstTest()
    q02WGrantScopeTests()
    q02WGenerationTests()
    test("Q02 W revocation after gateway preflight prevents REFUSED and keeps the attempt blocked") {
        Q02WFixture().use { f ->
            Q02ControlledTask { pause ->
                runCatching { f.journal.finalizeRefusal(f.proof, afterGatewayCheck = pause) }
            }.use { worker ->
                worker.awaitBoundary()
                f.journal.revoke()
                worker.resume()
                val result = worker.result.get(30, TimeUnit.SECONDS)
                f.visibility.assertIntent()
                result.isFailure shouldBe true
                f.visibility.gateway(1).use { gate ->
                    gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                    shouldThrow<Q02Unreconciled> { gate.execute(f.visibility.x, "attempt-x") }
                }
                f.visibility.assertNoEffect()
            }
        }
    }
}

private fun FunSpec.q02WSplitControlTest() {
    test("Q02 W negative control detects the split permission check and write race") {
        Q02WFixture().use { f ->
            Q02ControlledTask { pause ->
                f.journal.preflight(f.proof, "reconciler")
                pause()
                // Deliberately broken raw-SQL variant; the real protected journal endpoint refuses this bypass.
                a4Connection(f.visibility.journal.path).use { db ->
                    db.a3Transaction(A3Hooks()) {
                        db.journalStore(f.proof.key, Q02AttemptDecision.Refused(f.proof))
                    }
                }
                f.proof
            }.use { worker ->
                worker.awaitBoundary()
                f.journal.revoke()
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe f.proof
                val violation = shouldThrow<AssertionError> { f.visibility.assertIntent() }
                (violation.message?.contains("REFUSED") == true) shouldBe true
                f.visibility.assertNoEffect()
                println("Q02 W split control: revoked grant still produced REFUSED; invariant failure detected")
            }
        }
    }
}

private fun FunSpec.q02WFinalizationFirstTest() {
    test("Q02 W finalization lock prevents revocation between its last permission check and refusal write") {
        Q02WFixture().use { f ->
            a4Connection(f.visibility.journal.path).use { revoker ->
                Q02ControlledTask { pause ->
                    f.journal.finalizeRefusal(f.proof, afterWValidation = pause)
                }.use { worker ->
                    worker.awaitBoundary() // Finalizer has validated inside W and still owns its write transaction.
                    revoker.a3Text("SELECT status FROM attempts") shouldBe "INTENT"
                    shouldThrow<SQLException> {
                        Q02WAuthority(revoker).revoke(f.visibility.journalTrust)
                    }.errorCode shouldBe 5
                    revoker.a3Number("SELECT revoked FROM w_grants") shouldBe 0L
                    worker.resume()
                    worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Refused(f.proof)
                    // Explicit caller retry, only after finalization COMMIT.
                    Q02WAuthority(revoker).revoke(f.visibility.journalTrust)
                    revoker.a3Number("SELECT revoked FROM w_grants") shouldBe 1L
                }
            }
            shouldThrow<IllegalStateException> { f.journal.finalizeRefusal(f.proof) }
            f.journal.outcome(f.proof) shouldBe Q02AttemptDecision.Refused(f.proof)
            f.mutateW("UPDATE w_state SET may_read=0")
            shouldThrow<IllegalStateException> { f.journal.outcome(f.proof) }
            f.mutateW("UPDATE w_state SET may_read=1")
            f.journal.outcome(f.proof) shouldBe Q02AttemptDecision.Refused(f.proof)
            f.visibility.assertNoEffect()
            println("Q02 W finalization first: second connection SQLITE_BUSY=5; REFUSED committed before revoke")
        }
    }
}
