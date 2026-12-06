package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.sql.SQLException

internal fun FunSpec.q02RefusalRecoveryTests() {
    q02RefusalBeforeRecordTest()
    q02RefusalAfterRecordTest()
    q02RefusalUnknownCommitTest()
    q02RefusalOpenTransactionTest()
}

private fun FunSpec.q02RefusalBeforeRecordTest() {
    test("Q02 final refusal lost before journal record cannot be inferred from R2 and an old snapshot") {
        Q02VisibilityFixture().use { f ->
            f.data.ready().use { it.replace(f.data.replacement) }
            val backup = f.data.backup()
            var sealed: Q02NoEffectProof? = null
            f.gateway(1).use { gate ->
                Q02PausedExecution { pause ->
                    gate.submit(f.x, "attempt-x", beforeRefusal = { sealed = it; pause() })
                    error("The test must interrupt before journal refusal")
                }.use { worker ->
                    worker.awaitCommit() // Signal after authoritative closure COMMIT, before independent N.
                    worker.stopBeforeResult()
                    shouldThrow<ExecutionException> { worker.result.get(30, TimeUnit.SECONDS) }
                        .cause!!::class shouldBe Q02BeforeResultStopped::class
                }
            }
            f.data.restore(backup) // Loses the authoritative attempt/barrier, keeps R2 and independent INTENT.
            f.verifyRefusal(checkNotNull(sealed)) shouldBe false
            shouldThrow<IllegalStateException> { f.journal.refuse(checkNotNull(sealed)) }
            f.gateway(1).use { restarted ->
                restarted.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                shouldThrow<Q02Unreconciled> { restarted.execute(f.x, "attempt-x") }
                f.data.ready(1).use { it.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1) }
            }
        }
    }
}

private fun FunSpec.q02RefusalAfterRecordTest() {
    test("Q02 final refusal lost acknowledgement recovers the same bound refusal and restores reads") {
        Q02VisibilityFixture().use { f ->
            f.data.ready().use { it.replace(f.data.replacement) }
            var response: Q02AttemptDecision? = null
            var proof: Q02NoEffectProof? = null
            f.gateway(1).use { gate ->
                shouldThrow<Q02JournalAckLost> {
                    response = gate.submit(f.x, "attempt-x", beforeRefusal = { proof = it },
                        afterJournalCommit = { throw Q02JournalAckLost() })
                }
            }
            response shouldBe null
            val original = checkNotNull(proof)
            f.gateway(1).use { restarted ->
                shouldThrow<IllegalStateException> { restarted.recover("attempt-x", f.y.digest()) }
                f.data.trust.mayReadReceipts = false
                shouldThrow<IllegalStateException> { restarted.recover("attempt-x", f.x.digest()) }
                f.data.trust.mayReadReceipts = true
                restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Refused(original)
                restarted.submit(f.x, "attempt-x") shouldBe Q02AttemptDecision.Refused(original)
                restarted.read() shouldBe Q02VisibleRead.Confirmed(0, 0)
                f.data.ready(1).use { it.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1) }
            }
            println("Q02 refusal: lost N acknowledgement; same attempt/digest/generation; reads restored, no effect")
        }
    }
}

private fun FunSpec.q02RefusalUnknownCommitTest() {
    test("Q02 final refusal unknown COMMIT stays pending even after R2 becomes current") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { gate ->
                Q02PausedExecution { pause -> gate.execute(f.x, "attempt-x", pause) }.use { worker ->
                    worker.awaitCommit()
                    f.data.ready(1).use { it.replace(f.data.replacement) }
                    worker.stopBeforeResult()
                    shouldThrow<ExecutionException> { worker.result.get(30, TimeUnit.SECONDS) }
                        .cause!!::class shouldBe A3CommitUnknown::class
                }
            }
            f.gateway(2).use { restarted ->
                restarted.recover("attempt-x", f.x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                restarted.read() shouldBe Q02VisibleRead.AwaitingReconciliation("attempt-x")
                shouldThrow<Q02Unreconciled> { restarted.execute(f.x, "attempt-x") }
                a4Connection(f.data.path).use { it.a3Number("SELECT count(*) FROM write_attempts " +
                    "WHERE status='CLOSED'") shouldBe 0L }
                a4Connection(f.journal.path).use { it.a3Text("SELECT status FROM attempts") shouldBe "INTENT" }
                f.data.ready(2).use { it.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2) }
            }
            println("Q02 refusal: uncertain COMMIT plus current R2 is NOT nonexecution; INTENT retained")
        }
    }
}

private fun FunSpec.q02RefusalOpenTransactionTest() {
    test("Q02 final refusal cannot seal an attempt while its original write transaction can still commit") {
        Q02VisibilityFixture().use { f ->
            f.gateway().use { gate ->
                Q02PausedExecution { pause ->
                    val result = gate.submit(f.x, "attempt-x", hooks = A3Hooks(beforeCommit = pause))
                    (result as Q02AttemptDecision.Applied).result.receipt
                }.use { worker ->
                    worker.awaitCommit() // Here the controlled signal is BEFORE local COMMIT.
                    a4Connection(f.data.path).use { observer ->
                        shouldThrow<SQLException> {
                            Q02WriteAuthority(observer).sealRollback(Q02AttemptKey("attempt-x", f.x.digest(), 1), f.x)
                        }.errorCode shouldBe 5 // The authoritative closure transaction cannot acquire the write order.
                    }
                    a4Connection(f.journal.path).use { it.a3Text("SELECT status FROM attempts") shouldBe "INTENT" }
                    worker.resume()
                    worker.result.get(30, TimeUnit.SECONDS) shouldBe f.xReceipt
                    f.journal.lookup("attempt-x", f.x.digest()) shouldBe f.xResult
                    f.data.ready(1).use { it.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1) }
                }
            }
        }
    }
}
