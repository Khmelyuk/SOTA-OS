package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun FunSpec.q02WRestoreTests() {
    q02WHistoryRestoreTests()
    q02WWitnessFailureTests()
    q02WRestorePositiveTests()
    test("Q02 protected restore of pre-policy W must not downgrade the gateway to legacy refusal") {
        Q02VisibilityFixture().use { f ->
            f.prepareInterruptedRefusal()
            f.allowReconciliation()
            val proof = checkNotNull(Q02RefusalReconciler(f.data.path, f.recoverySource, f.recoveryAccess)
                .reconstruct(Q02AttemptKey("attempt-x", f.x.digest(), 1), f.x))
            val old = f.journal.path.resolveSibling("pre-policy.sqlite")
            Files.copy(f.journal.path, old)
            a4Connection(f.journal.path).use { it.initializeWAuthority(proof) }
            val witness = a4Connection(f.journal.path).use { Q02IndependentWitness(it.initializeWHistory()) }
            f.journalTrust.protect(witness) // Trusted selection is outside W and survives the restore.
            Files.copy(old, f.journal.path, StandardCopyOption.REPLACE_EXISTING)
            Q02AuthorizedJournal(f.journal).finalizeRefusal(proof) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            shouldThrow<Q02JournalUnknown> { f.journal.refuse(proof) }
            f.assertProtectedGatewayBlocked()
            f.gateway(1).use { gate ->
                gate.reconcileRefusal(f.x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
                f.assertIntent()
                f.assertNoEffect()
            }
        }
    }
}
