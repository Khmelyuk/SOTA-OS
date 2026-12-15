package sotaos.test.genesis

import java.sql.SQLException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02OutcomeRecoveryTests() {
    test("Q02 ordered S lost COMMIT acknowledgement is reconciled from reopened full history without execution") {
        Q02OutcomeFixture().use { f ->
            f.lostCommit()
            val r = f.child()
            r.field("outcome") shouldBe Q02RecoveredReceipt.Confirmed(f.visibility.xReceipt).toString()
            r.field("wStatus") shouldBe "RESULT"
            r.field("before") shouldBe "1:1:1:1"
            r.field("after") shouldBe r.field("before")
            r.field("wRows") shouldBe "1"
            f.mutateJournal("UPDATE w_grants SET revoked=1 WHERE id='result-grant'")
            f.child().field("outcome") shouldBe r.field("outcome") // Existing result needs read, not a new write grant.
        }
    }
    test("Q02 known rollback needs durable immutable CLOSED before a new JVM can finalize refusal") {
        Q02OutcomeFixture().use { f ->
            f.rolledBack(close = true)
            a4Connection(f.source).use { db ->
                shouldThrow<SQLException> {
                    Q02SourceTransaction.run(db, readSourceEvidence(f.evidence), f.visibility.data.trust) {
                        it.apply(f.visibility.x, f.key) // Same closed attempt cannot perform a late local COMMIT.
                    }
                }.errorCode shouldBe 19
                shouldThrow<SQLException> { db.a3Sql("UPDATE write_attempts SET status='OPEN',barrier=NULL") }
            }
            val r = f.child()
            r.field("outcome").startsWith("Refused") shouldBe true
            r.field("wStatus") shouldBe "REFUSED"
            r.field("before") shouldBe "0:0:0:1"
            r.field("after") shouldBe r.field("before")
            r.field("retry") shouldBe r.field("outcome")
            f.child().field("outcome") shouldBe r.field("outcome")
            f.journal.transaction { it.a3Number("SELECT count(*) FROM attempts WHERE status='RESULT'") } shouldBe 0L
        }
    }
    q02OutcomeLostJournalReplyTests()
}

private fun FunSpec.q02OutcomeLostJournalReplyTests() {
    listOf(false, true).forEach { refused ->
        test("Q02 restart recovers same W finalization after lost acknowledgement refused=$refused") {
            Q02OutcomeFixture().use { f ->
                if (refused) f.rolledBack(close = true) else f.lostCommit()
                val lost = f.child("LOST_ACK")
                lost.field("outcome") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
                lost.field("wStatus") shouldBe if (refused) "REFUSED" else "RESULT"
                val recovered = f.child()
                recovered.field("outcome").startsWith(if (refused) "Refused" else "Confirmed") shouldBe true
                recovered.field("after") shouldBe lost.field("before")
                recovered.field("wRows") shouldBe "1"
            }
        }
    }
}
