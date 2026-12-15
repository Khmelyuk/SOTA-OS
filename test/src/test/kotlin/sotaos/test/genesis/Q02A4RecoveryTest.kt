package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.sql.SQLException

internal fun FunSpec.q02A4RecoveryTests() {
    test("A4 reader lock causes SQLITE_BUSY at COMMIT after BEGIN and prepared rows without retry") {
        Q02SqliteFixture().use { f ->
            val writer = f.ready()
            val phases = mutableListOf<String>()
            a4Connection(f.path).use { reader ->
                reader.a3Sql("BEGIN")
                reader.a3Number("SELECT value FROM resource") shouldBe 0L // Retains a SHARED lock until ROLLBACK.
                val hooks = A3Hooks(
                    afterBegin = { phases.add("begun") },
                    afterValidation = { phases.add("validated") },
                    beforeCommit = {
                        writer.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
                        reader.a3Number("SELECT count(*) FROM operations") shouldBe 0L
                        phases.add("prepared") // The next statement in a3Transaction is COMMIT itself.
                    },
                    afterCommit = { phases.add("committed") }
                )
                val failure = shouldThrow<A3CommitUnknown> {
                    writer.execute(f.command, hooks)
                    phases.add("returned-success")
                }
                (failure.cause as SQLException).errorCode shouldBe 5 // Actual SQLite SQLITE_BUSY, not injected.
                phases shouldBe listOf("begun", "validated", "prepared")
                writer.closed shouldBe true // Unknown path closes the connection; no COMMIT or command retry.
                reader.a3Sql("ROLLBACK")
            }
            f.ready().use { reopened ->
                reopened.reconcile(f.command) shouldBe null
                reopened.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
            }
            println("A4 COMMIT SQLITE_BUSY=5; phases=$phases; reopened effect/operation/receipt=0/0/0")
        }
    }
    q02A4SameAppointmentRestoreTest()
}

private fun FunSpec.q02A4SameAppointmentRestoreTest() {
    test("A4 restored file with current R2 still lacks later history and cannot pass recovery gate") {
        Q02SqliteFixture().use { f ->
            f.ready().use { it.replace(f.replacement) }
            val backup = f.backup() // Closed database at R2, checkpoint 1, before its first action.
            val command = f.sign(f.command.copy(envelope = f.command.envelope.copy(
                id = "command-r2", operationId = "operation-r2", appointmentId = "R2"
            )))
            val expected = A3Receipt("command-r2", "operation-r2", "founder-1", "R2", 1, 1)
            f.ready(1).use { it.execute(command) shouldBe expected }
            val restoredPath = f.path.resolveSibling("restored.sqlite")
            Files.copy(backup, restoredPath) // Separate file; keep the authoritative checkpoint-2 file intact.
            Q02SqliteStore(a4Connection(restoredPath), f.trust).use { restored ->
                restored.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1)
                shouldThrow<IllegalStateException> { restored.execute(command) }
                shouldThrow<IllegalStateException> { restored.reconcile(command) }
                // Local checkpoint and current appointment do not supply independent completeness evidence.
                shouldThrow<IllegalStateException> { restored.revalidate(A3RecoveryProof(1, false)) }
                // Synthetic independent witness remembers checkpoint 2; authenticity/freshness remain A2/A4 inputs.
                shouldThrow<IllegalStateException> { restored.revalidate(A3RecoveryProof(2)) }
                shouldThrow<IllegalStateException> { restored.execute(command) }
                shouldThrow<IllegalStateException> { restored.reconcile(command) }
                restored.inspect() shouldBe A3State("R2", 0, 0, 0, 0, 2, 1)
            }
            f.ready(2).use { current ->
                current.reconcile(command) shouldBe expected
                current.inspect() shouldBe A3State("R2", 1, 1, 1, 1, 2, 2)
            }
            println("A4 same R2: restored checkpoint=1; current checkpoint=2; recovery gate closed; no replay")
        }
    }
}
