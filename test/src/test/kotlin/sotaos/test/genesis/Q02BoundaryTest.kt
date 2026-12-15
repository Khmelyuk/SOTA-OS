package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02BoundaryTests() {
    q02RecipientBoundaryTest()
    q02RecoveredJournalConfirmedTest()
    q02RecoveredJournalUnknownTest()
}

private fun FunSpec.q02RecipientBoundaryTest() {
    test("GEN-23 recipient rejects R1 replaced after successful local validation for the same subject") {
        val f = Q02CommandFixture()
        f.start()
        val old = f.command()
        val paused = f.runtime.prepare(old, f.cutover)
        // prepare has returned AFTER successful validation. Nothing was dispatched yet.
        paused.command.appointmentId shouldBe f.first.id
        paused.authorityVersion shouldBe f.ledger.version
        f.effects.calls shouldBe 0
        val next = f.next(f.actor)
        f.install(next)
        shouldThrow<Q02ReceiverRejected> { f.runtime.deliver(paused, f.cutover) }
        // The resumed dispatch reached the recipient; this was not another sender-side rejection.
        f.effects.receiver.calls shouldBe 1
        f.effects.receiver.rejections shouldBe 1
        f.effects.applied shouldBe emptyList()
        f.effects.successful shouldBe emptyList()
        val fresh = f.command(next, "linked-R2", old)
        repeat(2) { f.runtime.execute(fresh, f.cutover) shouldBe Q02Outcome.APPLIED }
        f.effects.applied shouldBe listOf(fresh)
        f.effects.successful shouldBe listOf(Q02Receipt(old.id, fresh))
        f.effects.calls shouldBe 2 // One rejected R1, one accepted R2; redelivery never dispatches.
    }
}

private data class Q02InterruptedOperation(
    val fixture: Q02CommandFixture,
    val restarted: Q02CommandRuntime,
    val original: Q02Command,
    val continuation: Q02Command
)

private fun interruptedWithUnavailableJournal(): Q02InterruptedOperation {
    val f = Q02CommandFixture()
    f.start()
    val original = f.command()
    f.effects.loseResponse = true
    f.runtime.execute(original, f.now) shouldBe Q02Outcome.UNKNOWN
    // Test observer proves dispatch/effect happened; the restarted node cannot use this observer.
    f.effects.calls shouldBe 1
    f.effects.applied shouldBe listOf(original)
    f.effects.successful shouldBe emptyList()
    f.effects.journal.available = false
    val next = f.next()
    f.install(next)
    // A new node instance, not restoration of a cached result. Only external fixtures survive.
    val restarted = Q02CommandRuntime(f.ledger, f.signatures, f.effects)
    restarted.synchronize()
    val continuation = f.command(next, "linked-after-restart", original)
    shouldThrow<Q02JournalUnavailable> { restarted.execute(continuation, f.cutover) }
    shouldThrow<Q02JournalUnavailable> { f.effects.reconcile(original.id) }
    shouldThrow<Q02JournalUnavailable> { f.effects.journal.lookup(original.id) }
    // Even an ID with no recorded attempt must fail closed in the unavailable namespace.
    val unrelated = f.command(next, "new-operation")
    shouldThrow<Q02JournalUnavailable> { restarted.execute(unrelated, f.cutover) }
    f.effects.calls shouldBe 1
    f.effects.receiver.statusQueries shouldBe 0
    f.effects.successful shouldBe emptyList()
    return Q02InterruptedOperation(f, restarted, original, continuation)
}

private fun FunSpec.q02RecoveredJournalConfirmedTest() {
    test("GEN-21 unavailable journal after lost response blocks replay then confirmed effect keeps original actor") {
        val scenario = interruptedWithUnavailableJournal()
        val f = scenario.fixture
        f.effects.journal.available = true
        f.effects.journal.lookup(scenario.original.id)?.outcome shouldBe Q02Outcome.UNKNOWN
        repeat(2) { f.effects.reconcile(scenario.original.id) shouldBe Q02Outcome.APPLIED }
        f.effects.receiver.statusQueries shouldBe 1
        f.effects.successful shouldBe listOf(Q02Receipt(scenario.original.id, scenario.original))
        repeat(2) {
            scenario.restarted.execute(scenario.continuation, f.cutover) shouldBe Q02Outcome.APPLIED
        }
        shouldThrow<IllegalStateException> { scenario.restarted.execute(scenario.original, f.cutover) }
        f.effects.calls shouldBe 1
        f.effects.applied shouldBe listOf(scenario.original)
        f.effects.successful.single().executed.actor shouldBe f.actor
        f.effects.successful.single().executed.appointmentId shouldBe f.first.id
    }
}

private fun FunSpec.q02RecoveredJournalUnknownTest() {
    test("GEN-21 recovered journal with unresolved provider outcome never enables automatic retry") {
        val scenario = interruptedWithUnavailableJournal()
        val f = scenario.fixture
        f.effects.journal.available = true
        f.effects.receiver.statusAvailable = false
        repeat(2) {
            f.effects.reconcile(scenario.original.id) shouldBe Q02Outcome.UNKNOWN
            shouldThrow<IllegalStateException> {
                scenario.restarted.execute(scenario.continuation, f.cutover)
            }.message shouldBe "Reconcile unknown outcome before any retry"
        }
        f.effects.journal.lookup(scenario.original.id)?.outcome shouldBe Q02Outcome.UNKNOWN
        f.effects.receiver.statusQueries shouldBe 2
        f.effects.calls shouldBe 1
        f.effects.applied shouldBe listOf(scenario.original)
        f.effects.successful shouldBe emptyList()
    }
}
