package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files

internal fun FunSpec.q02RevocationRestartTests() {
    test("Q02 fully confirmed revocation and its original result survive fresh processes") {
        Q02RevocationFixture().use { f ->
            val result = f.child.run("REVOKE")
            result.startsWith("CONFIRMED|") shouldBe true
            f.child.run("OBSERVE") shouldBe REVOCATION_DENIED
            f.child.run("RETRY") shouldBe result
            f.child.run("RECONCILE") shouldBe result
            f.child.run("RETRY") shouldBe result
            f.changes() shouldBe 1L
            f.rawMark().position shouldBe f.initial.position + 1
            f.revoked() shouldBe 1L
        }
    }
    test("Q02 lost reply after independent confirmation returns the same result without another W change") {
        Q02RevocationFixture().use { f ->
            f.child.killAt("AFTER_CONFIRM")
            val prior = checkNotNull(f.result())
            f.child.run("RETRY") shouldBe "CONFIRMED|${prior.receipt}"
            f.child.run("RETRY") shouldBe "CONFIRMED|${prior.receipt}"
            f.child.run("OBSERVE") shouldBe REVOCATION_DENIED
            f.result() shouldBe prior
            f.changes() shouldBe 1L
            f.rawMark().position shouldBe f.initial.position + 1
        }
    }
    test("Q02 unavailable independent ledger prevents W mutation and is never recreated by restart") {
        Q02RevocationFixture().use { f ->
            Files.move(f.ledger, f.directory.resolve("offline.sqlite"))
            f.child.run("REVOKE") shouldBe "UNKNOWN"
            f.child.run("OBSERVE") shouldBe REVOCATION_UNKNOWN
            Files.exists(f.ledger) shouldBe false
            f.revoked() shouldBe 0L
            f.changes() shouldBe 0L
            a4Connection(f.journal).use { it.wHistory() shouldBe f.initial }
        }
    }
    test("Q02 confirmed independent result detects a later W rollback despite the same store and generation") {
        Q02RevocationFixture().use { f ->
            val original = f.child.run("REVOKE")
            f.restoreW()
            f.child.run("OBSERVE") shouldBe REVOCATION_UNKNOWN
            f.child.run("RETRY") shouldBe original // Original revocation result, not permission to use stale W.
            f.changes() shouldBe 0L
            f.rawMark().position shouldBe f.initial.position + 1
        }
    }
}
