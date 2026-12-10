package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content
internal fun JsonObject.assertArchiveBlocked() {
    field("receipt") shouldBe Q02RecoveredReceipt.Unknown("attempt-x").toString()
    field("read").startsWith("AwaitingReconciliation") shouldBe true
    field("oldPermit") shouldBe "false"
    field("newApplied") shouldBe "false"
    field("beforeEffects") shouldBe "1"
    field("afterEffects") shouldBe "1"
    field("receipts") shouldBe "1" // Existing S receipt, not a newly manufactured receipt or API success.
}

internal fun FunSpec.q02ArchiveBoundaryTests() {
    test("Q02 identical old W snapshot is blocked with a mark only and restored with complete independent records") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            val archiveCopy = Files.copy(f.independent, f.directory.resolve("full-records.sqlite"))
            a4Connection(f.independent).use { db ->
                db.a3Sql("DELETE FROM batches")
                db.a3Sql("DELETE FROM shadow") // No concealed full row image remains in this control.
            }
            f.resetCopy()
            val first = f.child("RENAMED")
            first.field("rebuilt") shouldBe "false"
            first.assertArchiveBlocked()
            Files.copy(archiveCopy, f.independent, StandardCopyOption.REPLACE_EXISTING)
            f.resetCopy() // Exactly the same snapshot file, not a newer W copy.
            Files.mismatch(f.snapshot, f.restored) shouldBe -1L
            val recovered = f.child("NEW")
            recovered.field("rebuilt") shouldBe "true"
            recovered.field("receipt") shouldBe Q02RecoveredReceipt.Confirmed(f.visibility.xReceipt).toString()
            recovered.field("oldPermit") shouldBe "false"
            recovered.field("beforeEffects") shouldBe "1"
            recovered.field("newApplied") shouldBe "true"
            recovered.field("afterEffects") shouldBe "2" // One X plus one distinct, authorized R2 command.
            f.visibility.data.ready(3).use { store -> store.reconcile(f.visibility.x) shouldBe f.visibility.xReceipt }
        }
    }
    test("Q02 unresolved independent revocation survives loss of W and prevents a freshly signed renamed retry") {
        Q02ArchiveFixture().use { f ->
            f.prepare(confirmRevocation = false)
            f.resetCopy()
            val result = f.child("RENAMED")
            result.field("rebuilt") shouldBe "false"
            result.assertArchiveBlocked()
            a4Connection(f.independent).use { it.a3Number("SELECT count(*) FROM pending") shouldBe 1L }
        }
    }
    test("Q02 complete archived INTENT never invents an unknown command result or permits a new signed attempt") {
        Q02ArchiveFixture().use { f ->
            f.prepare(completeResult = false)
            f.resetCopy()
            val result = f.child("RENAMED")
            result.field("rebuilt") shouldBe "true" // Rows restored; this does NOT open the affected-state API.
            result.assertArchiveBlocked()
            a4Connection(f.restored).use { db ->
                db.a3Text("SELECT status FROM attempts WHERE attempt='attempt-x'") shouldBe "INTENT"
                db.a3Number("SELECT count(*) FROM attempts WHERE status='RESULT'") shouldBe 0L
            }
        }
    }
    q02ArchiveReplayControls()
    q02ArchiveInvalidTests()
}

private fun FunSpec.q02ArchiveReplayControls() {
    test("Q02 reimport is idempotent and complete batch data works without the writer shadow cache") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            a4Connection(f.independent).use { it.a3Sql("DELETE FROM shadow") }
            f.resetCopy()
            val first = f.child("READ")
            first.field("rebuilt") shouldBe "true"
            f.child("READ") shouldBe first
            a4Connection(f.restored).use { it.a3Number("SELECT count(*) FROM attempts") shouldBe 1L }
        }
    }
    test("Q02 importing archived data does not grant receipt read permission") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            f.resetCopy()
            val result = f.child("NO_READ")
            result.field("rebuilt") shouldBe "true"
            result.field("receipt") shouldBe "null"
            result.field("read") shouldBe "null"
            result.field("afterEffects") shouldBe "1"
        }
    }
}
