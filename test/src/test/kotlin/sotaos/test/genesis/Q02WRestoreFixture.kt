package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal fun Q02WFixture.snapshotW(name: String): Path =
    Files.copy(visibility.journal.path, visibility.journal.path.resolveSibling(name))

internal fun Q02WFixture.restoreW(snapshot: Path) {
    Files.copy(snapshot, visibility.journal.path, StandardCopyOption.REPLACE_EXISTING)
}

internal fun Q02WFixture.assertRollbackBlocked() {
    journal.finalizeRefusal(proof) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
    shouldThrow<Q02JournalUnknown> { visibility.journal.refuse(proof) }
    visibility.assertProtectedGatewayBlocked()
    visibility.assertIntent()
    visibility.assertNoEffect()
}

internal fun Q02VisibilityFixture.assertProtectedGatewayBlocked() {
    gateway(1).use { gate ->
        gate.reconcileRefusal(x, "attempt-x") shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
        gate.recover("attempt-x", x.digest()) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
        gate.read() shouldBe Q02VisibleRead.AwaitingReconciliation("w-history")
        shouldThrow<Q02JournalUnknown> { gate.execute(x, "attempt-x") }
        val valid = data.sign(x.copy(envelope = x.envelope.copy(id = "r2-new", operationId = "r2-operation",
            appointmentId = "R2"), intent = "fresh-intent"))
        shouldThrow<Q02JournalUnknown> { gate.execute(valid, "fresh-attempt") }
    }
}
