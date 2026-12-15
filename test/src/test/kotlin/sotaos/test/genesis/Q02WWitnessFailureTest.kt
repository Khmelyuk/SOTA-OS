package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.util.concurrent.TimeUnit

internal fun FunSpec.q02WWitnessFailureTests() {
    q02WProofDuringAdmissionTest()
    q02WProofAfterFinalizationTest()
    for (reason in listOf("unavailable witness", "unconfirmed policy")) {
        test("Q02 $reason keeps reads and new effects blocked despite matching W and S") {
            Q02WFixture().use { f ->
                if (reason == "unavailable witness") f.witness.available = false else f.witness.policyConfirmed = false
                f.assertRollbackBlocked()
            }
        }
    }
    test("Q02 missing protected W never creates an empty replacement and explicit protected initialization is denied") {
        Q02WFixture().use { f ->
            val path = f.visibility.journal.path
            val unavailable = path.resolveSibling("offline.sqlite")
            Files.move(path, unavailable)
            try {
                f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                f.visibility.assertProtectedGatewayBlocked()
                shouldThrow<IllegalStateException> {
                    Q02ResultJournal(path, f.visibility.journalTrust, initialize = true)
                }
                Files.exists(path) shouldBe false
            } finally {
                Files.move(unavailable, path)
            }
            f.visibility.assertIntent()
            f.visibility.assertNoEffect()
        }
    }
    test("Q02 absent external profile is Unknown rather than implicit legacy") {
        Q02WFixture().use { f ->
            val unknown = Q02ResultJournal(f.visibility.journal.path, Q02JournalTrust(Q02JournalProfile.Unknown),
                verifyRefusal = f.visibility::verifyRefusal)
            Q02AuthorizedJournal(unknown).finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            unknown.visible { error("Unknown profile cannot expose a state as current") } shouldBe
                Q02VisibleRead.AwaitingReconciliation("w-history")
            f.visibility.assertIntent()
        }
    }
}

private fun FunSpec.q02WProofDuringAdmissionTest() {
    test("Q02 witness lost after successful preflight is rechecked before finalization") {
        Q02WFixture().use { f ->
            Q02ControlledTask { pause -> f.journal.finalizeRefusal(f.proof, afterGatewayCheck = pause) }.use { worker ->
                worker.awaitBoundary()
                f.witness.available = false
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            }
            f.assertRollbackBlocked()
        }
    }
}

private fun FunSpec.q02WProofAfterFinalizationTest() {
    test("Q02 unavailable witness blocks confirmed reads and fresh commands even without any open INTENT") {
        Q02WFixture().use { f ->
            f.journal.finalizeRefusal(f.proof) shouldBe Q02RecoveredReceipt.Refused(f.proof)
            f.visibility.gateway(1).use { it.read() shouldBe Q02VisibleRead.Confirmed(0, 0) }
            f.witness.available = false
            f.visibility.assertProtectedGatewayBlocked()
            a4Connection(f.visibility.journal.path).use {
                it.a3Number("SELECT count(*) FROM attempts WHERE status='INTENT'") shouldBe 0L
                it.a3Number("SELECT count(*) FROM attempts WHERE status='REFUSED'") shouldBe 1L
            }
            f.visibility.assertNoEffect()
            f.witness.available = true
            f.journal.outcome(f.proof) shouldBe Q02AttemptDecision.Refused(f.proof)
        }
    }
}
