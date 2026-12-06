package sotaos.test.genesis

import java.nio.file.Files
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

internal fun FunSpec.q02SourceAdmissionTests() {
    listOf("MISSING", "MALFORMED", "STORE", "GENERATION").forEach { fault ->
        test("Q02 S admission fails closed for independent observation $fault") {
            Q02SourceFixture().use { f ->
                val original = Files.readString(f.evidence)
                when (fault) {
                    "MISSING" -> Files.delete(f.evidence)
                    "MALFORMED" -> Files.writeString(f.evidence, "{}")
                    "STORE" -> Files.writeString(f.evidence, original.replace(f.expected.store, "other-store"))
                    "GENERATION" -> Files.writeString(f.evidence,
                        original.replace("\"generation\":1", "\"generation\":2"))
                }
                val r = f.child("NEW")
                r.field("evidenceMatches") shouldBe "false"
                r.field("read").startsWith("AwaitingReconciliation") shouldBe true
                r.field("exact").startsWith("Unknown") shouldBe true
                r.field("receipt").startsWith("Unknown") shouldBe true
                r.field("result").startsWith("Unknown") shouldBe true
                r.field("before") shouldBe "1:1:1:1"
                r.field("after") shouldBe r.field("before")
                r.field("wAttempts") shouldBe "1"
            }
        }
    }
    test("Q02 actual S proof and immutable W receipt do not grant current read permission") {
        Q02SourceFixture().use { f ->
            val archive = Q02ReplayArchive(f.archive.independent, f.archive.restored, Q02ArchiveOpen.Restored)
            archive.restore() shouldBe true
            val journal = Q02ResultJournal(f.archive.restored, Q02JournalTrust(Q02JournalProfile.Protected(archive)))
            val x = f.archive.visibility.x
            val trust = A3Trust().also { it.signed.add(x); it.mayReadReceipts = false }
            val boundary = Q02SourceBoundary(f.source, f.evidence, journal, trust)
            a4Connection(f.source).use { it.sourceEvidence() } shouldBe f.expected
            journal.lookup("attempt-x", x.digest())?.receipt shouldBe f.archive.visibility.xReceipt
            shouldThrow<IllegalStateException> { boundary.read() }.message shouldBe "No current read permission"
            shouldThrow<IllegalStateException> { boundary.recover(x) }.message shouldBe
                "No current receipt-read permission"
            shouldThrow<IllegalStateException> { boundary.execute(x, "attempt-x") }.message shouldBe
                "No current outcome-read permission"
            a4Connection(f.source).use { it.sourceEvidence() } shouldBe f.expected
        }
    }
}
