package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02ReconcileIncompleteTests() {
    test("Q02 original R2 snapshot without closure cannot authorize refusal even with the same source identity") {
        Q02VisibilityFixture().use { f ->
            f.data.ready().use { it.replace(f.data.replacement) }
            val backup = f.data.backup()
            f.interruptBeforeRefusal()
            f.data.restore(backup)
            f.allowReconciliation() // Even a mistaken fixture freshness claim cannot replace the missing barrier.
            f.expectUnknownReconciliation()
        }
    }
    val corruptions = listOf(
        "attempt identity" to "UPDATE write_attempts SET attempt='other'",
        "command digest" to "UPDATE write_attempts SET digest='other'",
        "attempt generation" to "UPDATE write_attempts SET generation=2",
        "storage identity" to "UPDATE executor SET store_id='other'",
        "storage generation" to "UPDATE executor SET generation=2",
        "missing barrier" to "UPDATE write_attempts SET barrier=NULL",
        "empty barrier" to "UPDATE write_attempts SET barrier=' '",
        "open attempt" to "UPDATE write_attempts SET status='OPEN',barrier=NULL"
    )
    for ((name, sql) in corruptions) {
        test("Q02 refusal reconciliation blocks an incomplete or mismatching $name") {
            Q02VisibilityFixture().use { f ->
                f.prepareInterruptedRefusal()
                f.allowReconciliation()
                // Explicit corruption fixture, not an authorized production write path.
                a4Connection(f.data.path).use {
                    it.a3Sql("DROP TRIGGER closed_attempt_immutable")
                    it.a3Sql(sql)
                }
                f.expectUnknownReconciliation()
            }
        }
    }
    test("Q02 a complete closure row without independent current completeness evidence stays Unknown") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.recoveryAccess.mayReconcile = true
            f.expectUnknownReconciliation()
        }
    }
    test("Q02 barrier must still match at independent journal finalization") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            f.gateway(1).use { gate ->
                gate.reconcileRefusal(f.x, "attempt-x", afterProofRead = {
                    a4Connection(f.data.path).use {
                        it.a3Sql("DROP TRIGGER closed_attempt_immutable")
                        it.a3Sql("UPDATE write_attempts SET barrier='substituted-after-read'")
                    }
                }) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                f.assertIntent()
            }
        }
    }
}

internal fun Q02VisibilityFixture.expectUnknownReconciliation() {
    gateway(1).use { gate ->
        gate.reconcileRefusal(x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
        gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
        shouldThrow<Q02Unreconciled> { gate.execute(x, "attempt-x") }
        assertIntent()
        assertNoEffect()
    }
}
