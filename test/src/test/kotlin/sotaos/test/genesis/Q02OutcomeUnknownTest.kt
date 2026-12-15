package sotaos.test.genesis

import java.nio.file.Files
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02OutcomeUnknownTests() {
    listOf("MISSING_ROW", "OPEN_ROW", "STALE", "MISSING_STORE", "NO_EVIDENCE", "WRONG_DIGEST",
        "MISSING_RECEIPT", "CLOSED_WITH_SUCCESS", "GENERATION", "ATTRIBUTION").forEach { fault ->
        test("Q02 new S recovery leaves INTENT Unknown for $fault even with a freshly signed R2 intent") {
            Q02OutcomeFixture().use { f ->
                prepareUnknown(f, fault)
                val r = f.child()
                r.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
                r.field("wStatus") shouldBe "INTENT"
                r.field("wRows") shouldBe "1"
                r.field("before") shouldBe r.field("after")
                r.field("retry").startsWith("Confirmed") shouldBe false
                r.field("renamed").startsWith("Confirmed") shouldBe false
                r.field("read").startsWith("Confirmed") shouldBe false
                if (fault == "MISSING_STORE") r.field("sourceExists") shouldBe "false"
            }
        }
    }
}

private fun prepareUnknown(f: Q02OutcomeFixture, fault: String) {
    when (fault) {
        "MISSING_ROW" -> f.rolledBack()
        "OPEN_ROW" -> f.rolledBack(open = true)
        else -> f.lostCommit()
    }
    when (fault) {
        "STALE" -> f.restoreOld()
        "MISSING_STORE" -> Files.delete(f.source)
        "NO_EVIDENCE" -> Files.delete(f.evidence)
        "WRONG_DIGEST" -> f.mutateSource("UPDATE write_attempts SET digest='another-command'")
        "MISSING_RECEIPT" -> f.mutateSource("DELETE FROM receipts")
        "CLOSED_WITH_SUCCESS" -> f.mutateSource("UPDATE write_attempts SET status='CLOSED',barrier='contradiction'")
        "GENERATION" -> f.mutateSource("UPDATE executor SET generation=2")
        "ATTRIBUTION" -> f.mutateSource("UPDATE receipts SET appointment='R2'")
    }
}
