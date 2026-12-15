package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import java.sql.SQLException

internal fun FunSpec.q02SourceBusyTests() {
    test("Q02 SQLITE_BUSY at S BEGIN makes no intent or success and has no automatic retry") {
        Q02SourceOrderFixture().use { f ->
            Q02ControlledTask { pause ->
                a4Connection(f.source.source).use { db -> db.a3Transaction(A3Hooks()) {
                    Q02SqliteQueries(db).advanceCheckpoint()
                    pause()
                } }
            }.use { writer ->
                writer.awaitBoundary()
                val failures = mutableListOf<Throwable>()
                val gate = f.boundary(Q02SourceHooks(onStorageFailure = { failures.add(it) }))
                gate.execute(f.y, "ordered-attempt-y") shouldBe Q02RecoveredReceipt.Unknown("ordered-attempt-y")
                (failures.single() as SQLException).errorCode shouldBe 5
                println("Q02 ordered S: SQLITE_BUSY=5 at BEGIN; no retry or INTENT")
                f.journal.find("ordered-attempt-y", f.y.digest()) shouldBe null
                f.boundary().read() shouldBe Q02VisibleRead.AwaitingReconciliation("source-history")
                writer.resume()
                writer.result.get(30, TimeUnit.SECONDS)
                f.boundary().execute(f.y, "ordered-attempt-y") shouldBe Q02RecoveredReceipt.Unknown("ordered-attempt-y")
                a4Connection(f.source.source).use { it.a3Number("SELECT count(*) FROM operations") } shouldBe 1L
                f.confirmSource()
                (f.boundary().execute(f.y, "ordered-attempt-y") is Q02RecoveredReceipt.Confirmed) shouldBe true
            }
        }
    }
    q02SourceCommitBusyTest()
}

private fun FunSpec.q02SourceCommitBusyTest() {
    test("Q02 SQLITE_BUSY at S COMMIT leaves independent INTENT and never publishes staged success") {
        Q02SourceOrderFixture().use { f ->
            var beforeCommit = false
            var acknowledged = false
            var storageFailure: Throwable? = null
            a4Connection(f.source.source).use { reader ->
                reader.a3Sql("BEGIN")
                reader.a3Number("SELECT value FROM resource") shouldBe 1L // Real SHARED lock in DELETE mode.
                val result = f.boundary(Q02SourceHooks(beforeCommit = { beforeCommit = true },
                    afterLocalCommit = { acknowledged = true },
                    onStorageFailure = { storageFailure = it })).execute(f.y, "ordered-attempt-y")
                beforeCommit shouldBe true
                acknowledged shouldBe false
                ((storageFailure as A3CommitUnknown).cause as SQLException).errorCode shouldBe 5
                println("Q02 ordered S: SQLITE_BUSY=5 at COMMIT; independent INTENT retained")
                result shouldBe Q02RecoveredReceipt.Unknown("ordered-attempt-y")
                reader.a3Sql("ROLLBACK")
            }
            // Reopening observes rollback after the failed COMMIT/closed connection, not an inferred refusal.
            a4Connection(f.source.source).use { db ->
                db.a3Number("SELECT value FROM resource") shouldBe 1L
                db.a3Number("SELECT count(*) FROM operations") shouldBe 1L
                db.a3Number("SELECT count(*) FROM receipts") shouldBe 1L
            }
            (f.journal.find("ordered-attempt-y", f.y.digest()) is Q02AttemptDecision.Pending) shouldBe true
            f.boundary().execute(f.y, "ordered-attempt-y") shouldBe Q02RecoveredReceipt.Unknown("ordered-attempt-y")
            (f.boundary().read() is Q02VisibleRead.AwaitingReconciliation) shouldBe true
            f.journal.transaction { it.a3Number("SELECT count(*) FROM attempts WHERE status='REFUSED'") } shouldBe 0L
        }
    }
}
