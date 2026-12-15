package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02ReconcileOutcomeTests() {
    test("Q02 reconciliation acknowledgement loss rediscovers exactly the durable refusal after reopening") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                shouldThrow<Q02JournalAckLost> {
                    gate.reconcileRefusal(f.x, "attempt-x", afterJournalCommit = { throw Q02JournalAckLost() })
                }
            }
            // The persisted record, not the lost response, is the only source of the expected proof.
            val persisted = f.journal.find("attempt-x", f.x.digest()) as Q02AttemptDecision.Refused
            f.gateway(1).use { gate ->
                gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Refused(persisted.proof)
                gate.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Refused(persisted.proof)
                gate.submit(f.x, "attempt-x") shouldBe persisted
                gate.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                f.assertNoEffect()
            }
        }
    }
    test("Q02 repeated interruption after proof read leaves INTENT until authorized reconciliation succeeds") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                shouldThrow<Q02BeforeResultStopped> {
                    gate.reconcileRefusal(f.x, "attempt-x", afterProofRead = { throw Q02BeforeResultStopped() })
                }
                f.assertIntent()
            }
            f.gateway(1).use { gate ->
                (gate.reconcileRefusal(f.x, "attempt-x") is Q02RecoveredReceipt.Refused) shouldBe true
                gate.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                f.assertNoEffect()
            }
        }
    }
    test("Q02 refusal reconciliation preserves an existing success after replacement") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { it.execute(f.x, "attempt-x") shouldBe f.xReceipt }
            f.data.ready(1).use { it.replace(f.data.replacement) }
            f.allowReconciliation()
            f.gateway(2).use { gate ->
                gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Confirmed(f.xReceipt)
                gate.execute(f.x, "attempt-x") shouldBe f.xReceipt
                f.journal.lookup("attempt-x", f.x.digest()) shouldBe f.xResult
                shouldThrow<IllegalStateException> { gate.reconcileRefusal(f.y, "attempt-x") }
                f.data.ready(2).use { it.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2) }
            }
        }
    }
    q02ReconcileUnknownCommitTest()
}

private fun FunSpec.q02ReconcileUnknownCommitTest() {
    test("Q02 refusal reconciliation cannot turn a committed operation and open attempt into nonexecution") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { gate ->
                Q02PausedExecution { pause -> gate.execute(f.x, "attempt-x", pause) }.use { worker ->
                    worker.awaitCommit()
                    worker.stopBeforeResult()
                    shouldThrow<ExecutionException> { worker.result.get(30, TimeUnit.SECONDS) }
                        .cause!!::class shouldBe A3CommitUnknown::class
                }
            }
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02Unreconciled> { gate.execute(f.x, "attempt-x") }
                f.assertIntent()
                f.data.ready(1).use { it.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1) }
            }
        }
    }
}
