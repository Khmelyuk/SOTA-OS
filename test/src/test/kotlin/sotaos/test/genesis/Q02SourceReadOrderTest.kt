package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.SQLException
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02SourceReadOrderTests() {
    test("Q02 committed S change before admission requires a new independently checked observation") {
        Q02SourceOrderFixture().use { f ->
            Q02ControlledTask { pause ->
                f.boundary(Q02SourceHooks(beforeBegin = pause)).execute(f.y, "ordered-attempt-y")
            }.use { worker ->
                worker.awaitBoundary()
                f.data.ready(2).use { it.setEvidenceReady(true) }
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Unknown("ordered-attempt-y")
                f.journal.find("ordered-attempt-y", f.y.digest()) shouldBe null
                f.boundary().read() shouldBe Q02VisibleRead.AwaitingReconciliation("source-history")
                f.confirmSource()
                val result = f.boundary().execute(f.y, "ordered-attempt-y")
                (result is Q02RecoveredReceipt.Confirmed) shouldBe true
                f.confirmSource()
                f.boundary().execute(f.y, "ordered-attempt-y") shouldBe result
                f.boundary().read() shouldBe Q02VisibleRead.Confirmed(2, 2)
            }
        }
    }
    test("Q02 confirmed read and its S observation share the order before a waiting writer") {
        Q02SourceOrderFixture().use { f ->
            f.data.ready(2).use { writer ->
                Q02ControlledTask { pause ->
                    f.boundary(Q02SourceHooks(afterObservation = pause)).read()
                }.use { worker ->
                    worker.awaitBoundary()
                    shouldThrow<SQLException> { writer.setEvidenceReady(true) }.errorCode shouldBe 5
                    worker.result.isDone shouldBe false
                    worker.resume()
                    worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02VisibleRead.Confirmed(1, 1)
                    writer.setEvidenceReady(true)
                    f.boundary().read() shouldBe Q02VisibleRead.AwaitingReconciliation("source-history")
                    f.confirmSource()
                    f.boundary().read() shouldBe Q02VisibleRead.Confirmed(1, 1)
                    writer.inspect().operations shouldBe 1L
                }
            }
        }
    }
    q02SourcePublicationTests()
}

private fun FunSpec.q02SourcePublicationTests() {
    listOf(false, true).forEach { committed ->
        test("Q02 result visibility waits for both commits with S committed=$committed") {
            Q02SourceOrderFixture().use { f ->
                Q02ControlledTask { pause ->
                    val hooks = if (committed) Q02SourceHooks(afterLocalCommit = pause)
                        else Q02SourceHooks(beforeCommit = pause)
                    f.boundary(hooks).execute(f.y, "ordered-attempt-y")
                }.use { worker ->
                    worker.awaitBoundary()
                    a4Connection(f.source.source).use { db ->
                        db.a3Number("SELECT value FROM resource") shouldBe if (committed) 2L else 1L
                        db.a3Number("SELECT count(*) FROM receipts") shouldBe if (committed) 2L else 1L
                    }
                    (f.journal.find("ordered-attempt-y", f.y.digest()) is Q02AttemptDecision.Pending) shouldBe true
                    worker.result.isDone shouldBe false
                    if (committed) f.confirmSource()
                    (f.boundary().read() is Q02VisibleRead.AwaitingReconciliation) shouldBe true
                    worker.resume()
                    (worker.result.get(30, TimeUnit.SECONDS) is Q02RecoveredReceipt.Confirmed) shouldBe true
                    f.confirmSource()
                    f.boundary().read() shouldBe Q02VisibleRead.Confirmed(2, 2)
                }
            }
        }
    }
}
