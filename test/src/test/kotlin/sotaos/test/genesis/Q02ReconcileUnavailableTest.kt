package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files

internal fun FunSpec.q02ReconcileUnavailableTests() {
    test("Q02 unavailable original SQLite is Unknown and is not recreated as an empty database") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                val unavailable = f.data.path.resolveSibling("unavailable.sqlite")
                Files.move(f.data.path, unavailable)
                try {
                    gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                    Files.exists(f.data.path) shouldBe false
                    gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                    f.assertIntent()
                } finally {
                    Files.move(unavailable, f.data.path)
                }
                (gate.reconcileRefusal(f.x, "attempt-x") is Q02RecoveredReceipt.Refused) shouldBe true
                f.assertNoEffect()
            }
        }
    }
    test("Q02 busy authoritative proof read does not infer nonexecution from the failed lookup") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                a4Connection(f.data.path).use { other ->
                    other.a3Sql("BEGIN IMMEDIATE")
                    gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                    gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                    f.assertIntent()
                    other.a3Sql("ROLLBACK")
                }
                (gate.reconcileRefusal(f.x, "attempt-x") is Q02RecoveredReceipt.Refused) shouldBe true
            }
        }
    }
    q02ReconcileConflictTests()
}

private fun FunSpec.q02ReconcileConflictTests() {
    test("Q02 reconciliation rechecks its independent permission and freshness before finalization") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                shouldThrow<IllegalStateException> {
                    gate.reconcileRefusal(f.x, "attempt-x", afterProofRead = { f.recoveryAccess.mayReconcile = false })
                }
                f.assertIntent()
                f.allowReconciliation()
                gate.reconcileRefusal(f.x, "attempt-x", afterProofRead = {
                    f.recoveryAccess.currentAndComplete = false
                }) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                f.assertIntent()
            }
        }
    }
    test("Q02 contradictory independent success cannot be overwritten by reconstructed refusal") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                shouldThrow<Q02JournalConflict> {
                    gate.reconcileRefusal(f.x, "attempt-x", afterProofRead = {
                        // Inject contradictory trusted evidence, not an actual successful action in this fixture.
                        f.journal.complete("attempt-x", f.xResult)
                    })
                }
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02JournalConflict> { gate.reconcileRefusal(f.x, "attempt-x") }
                shouldThrow<Q02JournalConflict> { gate.recover("attempt-x", f.x.digest()) }
                a4Connection(f.journal.path).use {
                    it.a3Text("SELECT status FROM attempts") shouldBe "RESULT"
                    it.a3Text("SELECT appointment FROM attempts") shouldBe "R1"
                    it.a3Number("SELECT count(*) FROM conflicts") shouldBe 1L
                }
                f.assertNoEffect()
            }
        }
    }
}
