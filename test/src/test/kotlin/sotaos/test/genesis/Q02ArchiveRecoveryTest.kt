package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.jsonPrimitive

internal fun FunSpec.q02ArchiveRecoveryTests() {
    q02ArchiveBoundaryTests()
    q02ArchiveConflictTests()
    test("Q02 complete independent records restore lost W and the original receipt without reexecution") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            f.resetCopy()
            val result = f.child("READ")
            result["rebuilt"]?.jsonPrimitive?.content shouldBe "true"
            result["receipt"]?.jsonPrimitive?.content shouldBe
                Q02RecoveredReceipt.Confirmed(f.visibility.xReceipt).toString()
            result["read"]?.jsonPrimitive?.content shouldBe Q02VisibleRead.Confirmed(1, 1).toString()
            result["oldPermit"]?.jsonPrimitive?.content shouldBe "false"
            result["beforeEffects"]?.jsonPrimitive?.content shouldBe "1"
            result["afterEffects"]?.jsonPrimitive?.content shouldBe "1"
        }
    }
}
