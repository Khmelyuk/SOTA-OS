package sotaos.test.genesis

import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02VisibilityTests() {
    test("A4 visibility COMMIT gap hides the new revision and rejects dependent Y until complete R") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { xGate ->
                Q02PausedExecution { pause -> xGate.execute(f.x, "attempt-x", pause) }.use { x ->
                    x.awaitCommit()
                    a4Connection(f.data.path).use { observer ->
                        observer.a3Number("SELECT revision FROM resource") shouldBe 1L
                        observer.a3Number("SELECT value FROM resource") shouldBe 1L
                    }
                    f.gateway(1).use { freshApi ->
                        assertSoftly {
                            freshApi.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                            shouldThrow<Q02Unreconciled> { freshApi.execute(f.y, "attempt-y") }
                            f.data.connect().use { it.inspect().operations shouldBe 1L }
                            x.result.isDone shouldBe false
                            f.journal.lookup("attempt-x", f.x.digest()) shouldBe null
                        }
                        x.resume()
                        x.result.get(30, TimeUnit.SECONDS) shouldBe f.xReceipt
                        f.journal.lookup("attempt-x", f.x.digest()) shouldBe f.xResult
                        freshApi.read() shouldBe Q02VisibleRead.Confirmed(1, 1)
                        freshApi.execute(f.y, "attempt-y").revision shouldBe 2L
                        freshApi.read() shouldBe Q02VisibleRead.Confirmed(2, 2)
                        f.data.ready(2).use { it.inspect() shouldBe A3State("R1", 2, 2, 2, 2, 1, 2) }
                    }
                }
            }
            println("A4 visibility: raw revision=1 while API pending; Y denied; complete R exposes revision 1")
        }
    }
    q02VisibilityLossTest()
    q02VisibilityAckTest()
    q02VisibilityFreshAuthorityTest()
    q02VisibilityOldResultTest()
}

private fun FunSpec.q02VisibilityLossTest() {
    test("A4 visibility lost original before R leaves restored old state unknown and blocks X and Y") {
        Q02VisibilityFixture().use { f ->
            val backup = f.data.backup()
            f.gateway().use { gate ->
                Q02PausedExecution { pause -> gate.execute(f.x, "attempt-x", pause) }.use { x ->
                    x.awaitCommit()
                    a4Connection(f.data.path).use { it.a3Number("SELECT revision FROM resource") shouldBe 1L }
                    x.stopBeforeResult()
                    val failure = shouldThrow<ExecutionException> { x.result.get(30, TimeUnit.SECONDS) }
                    (failure.cause as A3CommitUnknown).cause!!::class shouldBe Q02BeforeResultStopped::class
                }
            }
            f.journal.lookup("attempt-x", f.x.digest()) shouldBe null
            Files.delete(f.data.path) // Original local result is now unavailable; only snapshot plus I survive.
            f.data.restore(backup)
            f.gateway().use { restarted ->
                restarted.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                shouldThrow<Q02Unreconciled> { restarted.execute(f.x, "attempt-x") }
                shouldThrow<Q02Unreconciled> { restarted.execute(f.y, "attempt-y") }
                f.data.ready().use { it.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0) }
                f.journal.lookup("attempt-x", f.x.digest()) shouldBe null
            }
            println("A4 visibility: original lost; old revision 0 is not confirmed; X unknown; X/Y blocked")
        }
    }
}

private fun FunSpec.q02VisibilityAckTest() {
    test("A4 visibility lost journal acknowledgement recovers exact original receipt only with current read right") {
        Q02VisibilityFixture().use { f ->
            var success: A3Receipt? = null
            f.gateway().use { gate ->
                shouldThrow<Q02JournalAckLost> {
                    success = gate.execute(f.x, "attempt-x", afterJournalCommit = { throw Q02JournalAckLost() })
                }
            }
            success shouldBe null
            Q02ResultJournal(f.journal.path).lookup("attempt-x", f.x.digest()) shouldBe f.xResult
            f.gateway(1).use { restarted ->
                shouldThrow<IllegalStateException> { restarted.recover("attempt-x", f.y.digest()) }
                shouldThrow<IllegalStateException> { restarted.recover("unknown-attempt", f.x.digest()) }
                f.data.trust.mayReadReceipts = false
                shouldThrow<IllegalStateException> { restarted.recover("attempt-x", f.x.digest()) }
                f.data.trust.mayReadReceipts = true
                repeat(2) {
                    restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Confirmed(f.xReceipt)
                }
                restarted.read() shouldBe Q02VisibleRead.Confirmed(1, 1)
                f.data.ready(1).use { it.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1) }
            }
            println("A4 visibility: R survives lost ack; current read right checked; original R1 receipt, one effect")
        }
    }
}

private fun FunSpec.q02VisibilityFreshAuthorityTest() {
    test("A4 visibility confirmed R does not authorize dependent Y after replacement of its appointment") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { gate ->
                gate.execute(f.x, "attempt-x") shouldBe f.xReceipt
                gate.read() shouldBe Q02VisibleRead.Confirmed(1, 1)
                f.data.ready(1).use { it.replace(f.data.replacement) } // Same actor; R1 command is still obsolete.
                shouldThrow<IllegalStateException> { gate.execute(f.y, "attempt-y") }
                f.data.ready(2).use { it.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2) }
                f.journal.lookup("attempt-y", f.y.digest()) shouldBe null
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-y")
            }
        }
    }
}

private fun FunSpec.q02VisibilityOldResultTest() {
    test("A4 visibility complete R does not certify an older restored local counter") {
        Q02VisibilityFixture().use { f ->
            val backup = f.data.backup()
            f.gateway().use { it.execute(f.x, "attempt-x") shouldBe f.xReceipt }
            f.data.restore(backup)
            f.gateway().use { restarted ->
                f.journal.lookup("attempt-x", f.x.digest()) shouldBe f.xResult
                restarted.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02Unreconciled> { restarted.execute(f.y, "attempt-y") }
                shouldThrow<Q02Unreconciled> { restarted.recover("attempt-x", f.x.digest()) }
                f.data.ready().use { it.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0) }
            }
        }
    }
}
