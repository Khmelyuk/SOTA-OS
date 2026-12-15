package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02SourceBoundaryTests() {
    test("Q02 verified surviving S admits restored W history and one distinct current command") {
        Q02SourceFixture().use { f ->
            val r = f.child("NEW")
            r.field("wRebuilt") shouldBe "true"
            r.field("evidenceMatches") shouldBe "true"
            r.field("historical") shouldBe f.archive.visibility.xReceipt.toString()
            r.field("receipt") shouldBe Q02RecoveredReceipt.Confirmed(f.archive.visibility.xReceipt).toString()
            r.field("exact") shouldBe r.field("receipt")
            r.field("read") shouldBe Q02VisibleRead.Confirmed(1, 1).toString()
            r.field("before") shouldBe "1:1:1:1"
            r.field("after") shouldBe "2:2:2:1"
            r.field("result").startsWith("Confirmed") shouldBe true
            r.field("afterRead").startsWith("AwaitingReconciliation") shouldBe true
        }
    }
    listOf(false, true).forEach { oldCopy ->
        listOf("EXACT", "RENAMED", "NEW").forEach { action ->
            test("Q02 missing or old S blocks $action after W rebuild oldCopy=$oldCopy") {
                Q02SourceFixture().use { f ->
                    f.loseSource(oldCopy)
                    if (oldCopy) a4Connection(f.source).use { db ->
                        val old = db.sourceEvidence()
                        old.store shouldBe f.expected.store
                        old.generation shouldBe f.expected.generation
                        old.position shouldBe 0L
                    }
                    val r = f.child(action)
                    r.field("wRebuilt") shouldBe "true"
                    r.field("evidenceMatches") shouldBe "false"
                    r.field("historical") shouldBe f.archive.visibility.xReceipt.toString()
                    r.field("read").startsWith("AwaitingReconciliation") shouldBe true
                    r.field("receipt").startsWith("Unknown") shouldBe true
                    r.field("result").startsWith("Unknown") shouldBe true
                    r.field("exact").startsWith("Unknown") shouldBe true
                    r.field("before") shouldBe if (oldCopy) "0:0:0:0" else "ABSENT"
                    r.field("after") shouldBe r.field("before")
                    r.field("sourceExists") shouldBe oldCopy.toString()
                    r.field("wAttempts") shouldBe "1"
                }
            }
        }
    }
    test("Q02 equal S checkpoint and resource counters do not prove complete operation history") {
        Q02SourceFixture().use { f ->
            a4Connection(f.source).use { db ->
                db.a3Sql("DELETE FROM receipts")
                db.a3Sql("DELETE FROM operations")
            }
            val r = f.child("NEW")
            r.field("evidenceMatches") shouldBe "false"
            r.field("read").startsWith("AwaitingReconciliation") shouldBe true
            r.field("receipt").startsWith("Unknown") shouldBe true
            r.field("result").startsWith("Unknown") shouldBe true
            r.field("before") shouldBe "0:0:1:0"
            r.field("after") shouldBe r.field("before")
        }
    }
}
