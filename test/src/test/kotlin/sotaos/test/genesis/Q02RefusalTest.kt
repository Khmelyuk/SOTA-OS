package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.SQLException

internal fun FunSpec.q02FinalRefusalTests() {
    q02RefusalR2FirstTest()
    q02RefusalR1FirstTest()
    q02RefusalAtomicConflictTest()
    q02RefusalWriteBindingTest()
    q02RefusalRecoveryTests()
}

private fun FunSpec.q02RefusalR2FirstTest() {
    test("Q02 final refusal R2 first closes only R1 attempt and restores reads without a success receipt") {
        Q02VisibilityFixture().use { f ->
            f.data.ready().use { it.replace(f.data.replacement) }
            f.gateway(1).use { gate ->
                val refusal = gate.submit(f.x, "attempt-x") as Q02AttemptDecision.Refused
                refusal.proof.key shouldBe Q02AttemptKey("attempt-x", f.x.digest(), 1)
                f.verifyRefusal(refusal.proof) shouldBe true
                f.journal.lookup("attempt-x", f.x.digest()) shouldBe null
                f.data.ready(1).use { it.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1) }
                gate.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                gate.submit(f.x, "attempt-x") shouldBe refusal
                val key = refusal.proof.key
                val invalid = listOf(key.copy(attempt = "other"), key.copy(digest = f.y.digest()),
                    key.copy(generation = 2))
                for (bad in invalid) {
                    shouldThrow<IllegalStateException> { f.journal.refuse(refusal.proof.copy(key = bad)) }
                }
                gate.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                // Distinct intent, not an automatic reauthorization of the refused operation under R2.
                val next = f.data.sign(f.y.copy(expectedRevision = 0,
                    envelope = f.y.envelope.copy(appointmentId = "R2")))
                gate.execute(next, "attempt-y").appointment shouldBe "R2"
                gate.submit(f.x, "attempt-x") shouldBe refusal
                f.data.ready(2).use { it.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2) }
            }
            println("Q02 refusal: R2 first; R1 final refusal; reads restored; distinct authorized R2 command succeeds")
        }
    }
}

private fun FunSpec.q02RefusalWriteBindingTest() {
    test("Q02 final refusal authority rejects substituted content without certifying the original attempt") {
        Q02VisibilityFixture().use { f ->
            val key = Q02AttemptKey("attempt-x", f.x.digest(), 1)
            f.data.ready().use { store ->
                f.journal.reserve("attempt-x", f.x) { store.inspect() }
                store.registerAttempt(key, f.x)
                val substituted = f.data.sign(f.x.copy(delta = 2))
                shouldThrow<IllegalStateException> { store.execute(substituted, attempt = key) }
                f.journal.find("attempt-x", f.x.digest()) shouldBe Q02AttemptDecision.Pending(key)
                store.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                a4Connection(f.data.path).use { it.a3Text("SELECT status FROM write_attempts") shouldBe "OPEN" }
                // A failed request for DIFFERENT bytes supplies no nonexecution proof for the original command.
                val receipt = store.execute(f.x, attempt = key)
                receipt shouldBe f.xReceipt
                f.journal.complete("attempt-x", f.xResult)
                store.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
            }
        }
    }
}

private fun FunSpec.q02RefusalR1FirstTest() {
    test("Q02 final refusal cannot replace R1 success and a durable contradiction blocks reconciliation") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { gate ->
                gate.execute(f.x, "attempt-x") shouldBe f.xReceipt
                f.journal.complete("attempt-x", f.xResult) shouldBe f.xResult
                f.data.ready(1).use { it.replace(f.data.replacement) }
                f.data.trust.mayReadReceipts = false
                shouldThrow<IllegalStateException> { gate.execute(f.x, "attempt-x") }
                f.data.trust.mayReadReceipts = true
                gate.execute(f.x, "attempt-x") shouldBe f.xReceipt
                val contrary = Q02NoEffectProof(Q02AttemptKey("attempt-x", f.x.digest(), 1),
                    "fixture-source", "claim-N")
                // No genuine proof can be issued for an applied attempt.
                shouldThrow<IllegalStateException> { f.journal.refuse(contrary) }
                // Explicit synthetic source equivocation, solely to exercise conflicting authenticated outcomes.
                val equivocating = Q02ResultJournal(f.journal.path, f.journalTrust, verifyRefusal = { true })
                shouldThrow<Q02JournalConflict> { equivocating.refuse(contrary) }
                a4Connection(f.journal.path).use { db ->
                    db.a3Text("SELECT status FROM attempts") shouldBe "RESULT"
                    db.a3Text("SELECT appointment FROM attempts") shouldBe "R1"
                    db.a3Number("SELECT count(*) FROM conflicts") shouldBe 1L
                }
            }
            f.gateway(2).use { restarted ->
                restarted.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02JournalConflict> { restarted.recover("attempt-x", f.x.digest()) }
                shouldThrow<Q02JournalConflict> { restarted.execute(f.x, "attempt-x") }
                f.data.ready(2).use { it.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2) }
            }
        }
    }
}

private fun FunSpec.q02RefusalAtomicConflictTest() {
    test("Q02 final refusal atomically wins journal transition and rejects late modeled writes and contrary result") {
        Q02VisibilityFixture().use { f ->
            var proof: Q02NoEffectProof? = null
            f.gateway().use { gate ->
                shouldThrow<Q02BeforeResultStopped> {
                    gate.submit(f.x, "attempt-x", hooks = A3Hooks(afterEffect = { error("Injected before COMMIT") }),
                        beforeRefusal = { proof = it; throw Q02BeforeResultStopped() })
                }
                val certified = checkNotNull(proof)
                // R1 is STILL valid. It is the closed attempt guard, not R2, that prevents a late modeled write.
                f.data.ready().use { store ->
                    val denial = shouldThrow<Q02VerifiedRefusal> { store.execute(f.x, attempt = certified.key) }
                    denial.proof shouldBe certified
                    store.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                }
                f.journal.refuse(certified, beforeCommit = {
                    a4Connection(f.journal.path).use { it.a3Text("SELECT status FROM attempts") shouldBe "INTENT" }
                    shouldThrow<SQLException> {
                        Q02ResultJournal(f.journal.path, f.journalTrust).complete("attempt-x", f.xResult)
                    }.errorCode shouldBe 5
                })
                // Exact repeat returns the stored decision without UPDATE on the immutable terminal row.
                f.journal.refuse(certified) shouldBe certified
                gate.submit(f.x, "attempt-x") shouldBe Q02AttemptDecision.Refused(certified)
                shouldThrow<Q02JournalConflict> { f.journal.complete("attempt-x", f.xResult) }
                a4Connection(f.journal.path).use { db ->
                    db.a3Text("SELECT status FROM attempts") shouldBe "REFUSED"
                    db.a3Text("SELECT barrier FROM attempts") shouldBe certified.barrier
                    db.a3Number("SELECT count(*) FROM attempts WHERE actor IS NOT NULL") shouldBe 0L
                }
                gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02JournalConflict> { gate.recover("attempt-x", f.x.digest()) }
            }
        }
    }
}
