package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02OutcomeRightsTests() {
    test("Q02 ordinary source read never acquires permission to finalize W INTENT") {
        Q02OutcomeFixture().use { f ->
            f.lostCommit()
            val r = f.child("READ_ONLY")
            r.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
            r.field("wStatus") shouldBe "INTENT"
            r.field("after") shouldBe "1:1:1:1"
        }
    }
    listOf("RESULT_REVOKED", "REFUSAL_REVOKED", "NO_READ", "NO_ISSUER", "WRONG_SCOPE").forEach { fault ->
        test("Q02 source recovery requires current independent scoped permission $fault") {
            Q02OutcomeFixture().use { f ->
                if (fault == "REFUSAL_REVOKED") f.rolledBack(close = true) else f.lostCommit()
                f.mutateJournal(when (fault) {
                    "RESULT_REVOKED" -> "UPDATE w_grants SET revoked=1 WHERE id='result-grant'"
                    "REFUSAL_REVOKED" -> "UPDATE w_grants SET revoked=1 WHERE id='grant-1'"
                    "NO_READ" -> "UPDATE w_state SET may_read=0"
                    "NO_ISSUER" -> "UPDATE w_issuers SET may_delegate=0"
                    else -> "UPDATE w_grants SET attempt='another-attempt'"
                })
                val r = f.child()
                r.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
                r.field("wStatus") shouldBe "INTENT"
                r.field("after") shouldBe r.field("before")
            }
        }
    }
    test("Q02 revocation after S reconstruction is rechecked inside W finalization") {
        Q02OutcomeFixture().use { f ->
            f.lostCommit()
            val recovery = Q02SourceRecovery(f.source, f.evidence, f.journal, f.visibility.data.trust)
            recovery.reconcile(f.visibility.x, f.key, beforeFinalize = {
                f.mutateJournal("UPDATE w_grants SET revoked=1 WHERE id='result-grant'")
            }) shouldBe Q02RecoveredReceipt.Unknown("attempt-x")
            (f.journal.find(f.key.attempt, f.key.digest) is Q02AttemptDecision.Pending) shouldBe true
            outcomeCounts(f.source) shouldBe "1:1:1:1"
        }
    }
}
