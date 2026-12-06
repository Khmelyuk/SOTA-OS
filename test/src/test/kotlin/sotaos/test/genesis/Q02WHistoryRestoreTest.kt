package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02WHistoryRestoreTests() {
    test("Q02 protected journal cannot recover legacy access when restored without policy and history tables") {
        Q02WFixture().use { f ->
            // Equivalent pre-policy snapshot: preserve the INTENT, remove only later policy/history schema.
            val snapshot = f.snapshotW("pre-policy.sqlite")
            a4Connection(snapshot).use { db ->
                db.a3Sql("DROP TABLE w_grants")
                db.a3Sql("DROP TABLE w_issuers")
                db.a3Sql("DROP TABLE w_state")
                db.a3Sql("DROP TABLE w_history")
            }
            f.restoreW(snapshot)
            (f.visibility.journalTrust.profile is Q02JournalProfile.Protected) shouldBe true
            f.assertRollbackBlocked()
        }
    }
    test("Q02 independent position and root detect restored policy from before revocation with identical identity") {
        Q02WFixture().use { f ->
            val snapshot = f.snapshotW("before-revoke.sqlite")
            val before = f.witness.expected()
            f.journal.revoke()
            val after = f.witness.expected()
            after.position shouldBe before.position + 1
            (after.root != before.root) shouldBe true
            f.restoreW(snapshot)
            a4Connection(f.visibility.journal.path).use {
                it.a3Text("SELECT store_id FROM w_state") shouldBe f.proof.storeId
                it.a3Number("SELECT generation FROM w_state") shouldBe f.proof.key.generation
                it.a3Number("SELECT revoked FROM w_grants") shouldBe 0L
                it.wHistory() shouldBe before
            }
            f.assertRollbackBlocked()
            f.witness.expected() shouldBe after // A read of the old file never re-enrolls it as the new truth.
        }
    }
    q02WFreshOldViewTest()
    q02WForkedRootTest()
    q02WBothFilesRestoredTest()
}

private fun FunSpec.q02WFreshOldViewTest() {
    test("Q02 newly issued witness response over an old prefix cannot override the independently retained floor") {
        Q02WFixture().use { f ->
            val snapshot = f.snapshotW("old-prefix.sqlite")
            val old = f.witness.expected()
            f.journal.revoke()
            f.restoreW(snapshot)
            val serial = f.witness.responseSerial
            f.witness.presentedOldMark = old // Simulated fresh response/signature claim, NOT real cryptography.
            f.assertRollbackBlocked()
            (f.witness.responseSerial > serial) shouldBe true
            f.witness.presentedOldMark = null
            f.assertRollbackBlocked() // The authoritative current response still exposes the stale file.
        }
    }
}

private fun FunSpec.q02WForkedRootTest() {
    test("Q02 equal history positions with different valid roots cannot restore the revoked grant") {
        Q02WFixture().use { f ->
            val snapshot = f.snapshotW("fork-base.sqlite")
            val old = f.witness.expected()
            f.journal.revoke()
            val current = f.witness.expected()
            f.restoreW(snapshot)
            a4Connection(f.visibility.journal.path).use { db ->
                db.a3Transaction(A3Hooks()) {
                    db.a3Sql("UPDATE w_state SET now=11") // Locally valid branch with grant still live.
                    val fork = db.advanceWHistory(old)
                    fork.position shouldBe current.position
                    (fork.root != current.root) shouldBe true
                }
            }
            f.assertRollbackBlocked()
        }
    }
}

private fun FunSpec.q02WBothFilesRestoredTest() {
    test("Q02 simultaneous rollback of W and S cannot make mutually consistent old data current") {
        Q02WFixture().use { f ->
            val w = f.snapshotW("old-w.sqlite")
            val s = f.visibility.data.backup()
            f.journal.revoke()
            f.visibility.data.ready(1).use { it.setEvidenceReady(false) }
            f.restoreW(w)
            f.visibility.data.restore(s)
            f.visibility.verifyRefusal(f.proof) shouldBe true
            f.assertRollbackBlocked()
        }
    }
}
