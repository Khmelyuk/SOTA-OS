package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import java.sql.SQLException

internal fun FunSpec.q02OutcomeEdgeTests() {
    q02OutcomeBusyRestartTest()
    test("Q02 recovery cannot infer refusal while the original ordered S transaction may still commit") {
        Q02OutcomeFixture().use { f ->
            Q02ControlledTask { pause ->
                f.boundary(Q02SourceHooks(beforeCommit = pause, afterLocalCommit = { throw Q02JournalAckLost() }))
                    .execute(f.visibility.x, f.key.attempt)
            }.use { worker ->
                worker.awaitBoundary()
                val pending = f.child()
                pending.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
                pending.field("wStatus") shouldBe "INTENT"
                pending.field("before") shouldBe "0:0:0:0"
                pending.field("after") shouldBe pending.field("before")
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            }
            f.visibility.data.ready(1).use { it.replace(f.visibility.data.replacement) }
            f.confirmSource()
            f.child().field("outcome") shouldBe Q02RecoveredReceipt.Confirmed(f.visibility.xReceipt).toString()
        }
    }
    test("Q02 contradictory reopened CLOSED cannot overwrite an already confirmed W success") {
        Q02OutcomeFixture().use { f ->
            f.lostCommit()
            f.child().field("wStatus") shouldBe "RESULT"
            a4Connection(f.source).use { db -> db.a3Transaction(A3Hooks()) {
                db.a3Sql("DELETE FROM receipts")
                db.a3Sql("DELETE FROM operations")
                db.a3Sql("UPDATE write_attempts SET status='CLOSED',barrier='contradictory-copy'")
            } }
            f.confirmSource() // Deliberate contradictory-data fixture; W must still refuse to overwrite success.
            val r = f.child()
            r.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
            r.field("wStatus") shouldBe "RESULT"
            r.field("after") shouldBe r.field("before")
            r.field("read").startsWith("Confirmed") shouldBe false
            f.journal.transaction { it.a3Number("SELECT count(*) FROM conflicts") } shouldBe 1L
        }
    }
}

private fun FunSpec.q02OutcomeBusyRestartTest() {
    test("Q02 new JVM cannot turn missing S row after real COMMIT BUSY into a terminal refusal") {
        Q02OutcomeFixture().use { f ->
            var failedCommit: Throwable? = null
            a4Connection(f.source).use { reader ->
                reader.a3Sql("BEGIN")
                reader.a3Number("SELECT value FROM resource") shouldBe 0L
                f.boundary(Q02SourceHooks(onStorageFailure = { failedCommit = it }))
                    .execute(f.visibility.x, f.key.attempt) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                ((failedCommit as A3CommitUnknown).cause as SQLException).errorCode shouldBe 5
                reader.a3Sql("ROLLBACK")
            }
            f.visibility.data.ready().use { it.replace(f.visibility.data.replacement) }
            f.confirmSource()
            val r = f.child()
            r.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
            r.field("wStatus") shouldBe "INTENT"
            r.field("before") shouldBe "0:0:0:0"
            r.field("after") shouldBe r.field("before")
            r.field("renamed").startsWith("Confirmed") shouldBe false
        }
    }
}
