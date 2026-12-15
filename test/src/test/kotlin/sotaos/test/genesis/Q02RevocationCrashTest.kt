package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal const val REVOCATION_UNKNOWN =
    "refusal=Unknown;read=AwaitingReconciliation;action=BLOCKED;effects=0;receipts=0"
internal const val REVOCATION_DENIED =
    "refusal=Denied;read=AwaitingReconciliation;action=BLOCKED;effects=0;receipts=0"

internal fun FunSpec.q02RevocationCrashTests() {
    test("Q02 durable revocation survives W rollback after COMMIT before independent acknowledgement") {
        Q02RevocationFixture().use { f ->
            f.child.killAt("AFTER_W_COMMIT") {
                f.revoked() shouldBe 1L
                f.changes() shouldBe 1L
                f.rawMark() shouldBe f.initial
                f.result() shouldBe Q02RevocationRecord(f.request)
            }
            f.restoreW()
            a4Connection(f.journal).use { it.wHistory() shouldBe f.initial }
            f.rawMark() shouldBe f.initial // Equal old positions do not establish current authority.
            f.child.run("OBSERVE") shouldBe REVOCATION_UNKNOWN
            f.child.run("RETRY") shouldBe "UNKNOWN"
            f.child.run("RECONCILE") shouldBe "UNKNOWN"
            f.result() shouldBe Q02RevocationRecord(f.request)
            f.changes() shouldBe 0L
        }
    }
    test("Q02 crash after durable revocation INTENT before W COMMIT blocks a fresh process") {
        Q02RevocationFixture().use { f ->
            f.child.killAt("AFTER_INTENT") {
                f.result() shouldBe Q02RevocationRecord(f.request)
                f.revoked() shouldBe 0L
                f.changes() shouldBe 0L
            }
            f.child.run("OBSERVE") shouldBe REVOCATION_UNKNOWN
            f.child.run("RETRY") shouldBe "UNKNOWN"
            f.child.run("RECONCILE") shouldBe "UNKNOWN"
            f.rawMark() shouldBe f.initial
            f.result() shouldBe Q02RevocationRecord(f.request)
        }
    }
    test("Q02 original W supplies durable committed revocation evidence after child crash") {
        Q02RevocationFixture().use { f ->
            f.child.killAt("AFTER_W_COMMIT")
            f.child.run("OBSERVE") shouldBe REVOCATION_UNKNOWN
            f.child.run("RECONCILE").startsWith("CONFIRMED|") shouldBe true
            f.child.run("OBSERVE") shouldBe REVOCATION_DENIED
            f.revoked() shouldBe 1L
            f.changes() shouldBe 1L
            f.rawMark().position shouldBe f.initial.position + 1
        }
    }
    q02RevocationRestartTests()
    q02RevocationGuardTests()
}
