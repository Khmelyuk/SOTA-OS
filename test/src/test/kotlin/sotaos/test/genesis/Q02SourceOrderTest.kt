package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.SQLException
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02SourceOrderTests() {
    test("Q02 S observation and effect own one write order against a normal evidence refresh") {
        Q02SourceOrderFixture().use { f ->
            f.data.ready(2).use { writer ->
                Q02ControlledTask { pause ->
                    f.boundary(Q02SourceHooks(afterObservation = pause)).execute(f.y, "ordered-attempt-y")
                }.use { worker ->
                    worker.awaitBoundary()
                    writer.inspect().value shouldBe 1L
                    shouldThrow<SQLException> { writer.setEvidenceReady(true) }.errorCode shouldBe 5
                    worker.result.isDone shouldBe false
                    worker.resume()
                    val result = worker.result.get(30, TimeUnit.SECONDS)
                    result shouldBe Q02RecoveredReceipt.Confirmed(A3Receipt("ordered-y", "ordered-op-y",
                        "founder-1", "R2", 2, 2))
                    writer.setEvidenceReady(true) // Explicit caller resubmission AFTER the winner's COMMIT.
                    f.boundary().read() shouldBe Q02VisibleRead.AwaitingReconciliation("source-history")
                    f.confirmSource()
                    f.boundary().read() shouldBe Q02VisibleRead.Confirmed(2, 2)
                    f.boundary().execute(f.y, "ordered-attempt-y") shouldBe result
                    f.boundary().recover(f.x) shouldBe
                        Q02RecoveredReceipt.Confirmed(f.source.archive.visibility.xReceipt)
                    writer.inspect().operations shouldBe 2L
                }
            }
        }
    }
}
