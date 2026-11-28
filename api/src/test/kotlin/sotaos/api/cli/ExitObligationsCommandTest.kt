package sotaos.api.cli

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.application.ports.*
import sotaos.domain.shared.*
import java.nio.file.Files

class ExitObligationsCommandTest : FunSpec({
    test("obligations rejects mutation signing and Person override options before opening a database") {
        val missing = Files.createTempDirectory("exit-obligations-args-")
        try {
            val path = missing.resolve("absent.db")
            val args = Arguments("exit", "obligations", path, mapOf("handle" to "alice", "core" to "chosen"))
            for (option in listOf("out", "person", "id", "node", "signing-keystore", "signing-alias",
                "governance-context")) {
                shouldThrow<IllegalArgumentException> {
                    validateExitObligations(args.copy(options = args.options + (option to "unused")))
                }
            }
            shouldThrow<IllegalArgumentException> { validateExitObligations(args) }
            Files.exists(path) shouldBe false
            shouldThrow<IllegalArgumentException> { validateExitObligations(args.copy(databasePath = null)) }
            Files.createFile(path)
            shouldThrow<IllegalArgumentException> { validateExitObligations(args) }
            Files.size(path) shouldBe 0L
            withStore(path) { _, _ -> }
            validateExitObligations(args)
            for (field in listOf("handle", "core")) {
                shouldThrow<IllegalArgumentException> {
                    validateExitObligations(args.copy(options = args.options + (field to "")))
                }
            }
        } finally {
            Files.deleteIfExists(missing.resolve("absent.db"))
            Files.delete(missing)
        }
    }
    test("render current states and resolution separately from frozen archive without multiline ambiguity") {
        val target = ExitTarget(PersonId("alice"), CoreId("chosen"))
        val obligations = listOf(
            ExitObligation("open", target, "Return\nequipment", ObligationState.OPEN),
            ExitObligation("retained", target, "Responsibility", ObligationState.RETAINED, "I retain it"),
            ExitObligation("done", target, "Complete", ObligationState.FULFILLED, "evidence-ref")
        )
        val rendered = formatExitObligations(target.core, obligations)
        for (state in ObligationState.entries) rendered.contains("state: $state") shouldBe true
        rendered.contains("Return\\nequipment") shouldBe true
        rendered.contains("Return\nequipment") shouldBe false
        rendered.contains("evidence-ref") shouldBe true
        rendered.contains("I retain it") shouldBe true
        rendered.contains("архів виходу залишається історичним знімком") shouldBe true
        formatExitObligations(target.core, emptyList()).contains("Записів про власні зобов’язання") shouldBe true
    }
})
