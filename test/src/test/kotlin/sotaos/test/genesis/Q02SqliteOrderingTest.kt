package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.domain.shared.SotaId
import java.sql.SQLException

internal fun FunSpec.q02SqliteOrderingTests() {
    test("A3 SQLite R2 wins the write order and same-subject R1 has no effect or receipt") {
        Q02SqliteFixture().use { f ->
            println("A3 backend: ${f.backend}")
            val delayed = f.ready()
            val replacing = f.ready()
            var attempted = false
            replacing.replace(f.replacement, A3Hooks(beforeCommit = {
                attempted = true
                // R2 holds the real write lock; the independent R1 connection cannot BEGIN.
                shouldThrow<SQLException> { delayed.execute(f.command) }.errorCode shouldBe 5
            }))
            attempted shouldBe true
            shouldThrow<IllegalStateException> { delayed.execute(f.command) }
            delayed.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1)
            delayed.close()
            replacing.close()
            f.ready(1).use { it.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1) }
        }
    }

    test("A3 SQLite R1 wins and later replacement preserves its committed receipt") {
        Q02SqliteFixture().use { f ->
            val executing = f.ready()
            val replacing = f.ready()
            var checked = false
            val receipt = executing.execute(f.command, A3Hooks(afterValidation = {
                checked = true
                shouldThrow<SQLException> { replacing.replace(f.replacement) }.errorCode shouldBe 5
                replacing.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
            }))
            checked shouldBe true
            replacing.replace(f.replacement)
            receipt.appointment shouldBe "R1"
            receipt.actor shouldBe f.command.envelope.actor.value
            executing.close()
            replacing.close()
            f.ready(2).use { reopened ->
                reopened.execute(f.command) shouldBe receipt
                reopened.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2)
            }
        }
    }

    q02SqliteOperationTests()
    q02SqliteAuthorityTests()
}

private fun FunSpec.q02SqliteOperationTests() {
    test("A3 SQLite competing connections commit one operation and reject renamed or altered requests") {
        Q02SqliteFixture().use { f ->
            val first = f.ready()
            val second = f.ready()
            var secondBegan = false
            val receipt = first.execute(f.command, A3Hooks(beforeCommit = {
                // The winner has written effect/operation/receipt, but none is committed yet.
                second.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                shouldThrow<SQLException> {
                    second.execute(f.command, A3Hooks(afterBegin = { secondBegan = true }))
                }.errorCode shouldBe 5
            }))
            secondBegan shouldBe false
            second.execute(f.command) shouldBe receipt // Fresh transaction after known BEGIN failure.
            val original = f.command.envelope
            val conflicting = listOf(
                f.command.copy(delta = 2),
                f.command.copy(envelope = original.copy(id = "renamed-command")),
                f.command.copy(envelope = original.copy(id = "renamed-both", operationId = "renamed-operation")),
                f.command.copy(intent = "changed-intent")
            )
            for (command in conflicting) {
                f.sign(command) // Even another fixture-verified signature cannot bypass durable identity.
                shouldThrow<IllegalStateException> { second.execute(command) }
            }
            first.close()
            second.close()
            f.ready(1).use { reopened ->
                reopened.reconcile(f.command) shouldBe receipt
                reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
                f.trust.mayReadReceipts = false
                shouldThrow<IllegalStateException> { reopened.execute(f.command) }
            }
        }
    }
}

private fun FunSpec.q02SqliteAuthorityTests() {
    test("A3 SQLite checks stored authority time resource precondition and evidence inside the write transaction") {
        Q02SqliteFixture().use { f ->
            f.ready().use { store ->
                val original = f.command.envelope
                val invalid = listOf(
                    f.command.copy(expectedRevision = 1), f.command.copy(until = 61),
                    f.command.copy(envelope = original.copy(appointmentId = "R0")),
                    f.command.copy(envelope = original.copy(basis = original.basis.copy(mandateRevision = 2))),
                    f.command.copy(envelope = original.copy(basis = original.basis.copy(holder = HolderId("foreign")))),
                    f.command.copy(envelope = original.copy(basis = original.basis.copy(
                        collective = Q02Collective.Sota(SotaId("collective"))))),
                    f.command.copy(envelope = original.copy(capability = original.capability.copy(action = "expand")))
                )
                for (command in invalid) {
                    shouldThrow<IllegalStateException> { store.execute(f.sign(command)) }
                }
                shouldThrow<IllegalStateException> {
                    store.execute(f.command, A3Hooks(afterBegin = { f.trust.now = 60 }))
                }
                f.trust.now = 10
                store.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                store.setEvidenceReady(false)
                shouldThrow<IllegalStateException> { store.execute(f.command) }
                shouldThrow<IllegalStateException> { store.replace(f.replacement) }
                store.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 1)
            }
        }
    }
}
