package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.sql.SQLException

internal fun FunSpec.q02SqliteRecoveryTests() {
    test("A3 SQLite injected precommit failures roll back effect operation and receipt together") {
        val failure = { error("Injected before commit; not a process crash") }
        for (hooks in listOf(A3Hooks(afterEffect = failure), A3Hooks(beforeCommit = failure))) {
            Q02SqliteFixture().use { f ->
                f.ready().use { store ->
                    shouldThrow<IllegalStateException> { store.execute(f.command, hooks) }
                    store.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
                }
                f.ready().use { reopened ->
                    reopened.reconcile(f.command) shouldBe null // Available, explicitly revalidated storage.
                    val receipt = reopened.execute(f.command)
                    reopened.execute(f.command) shouldBe receipt
                    reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
                }
            }
        }
    }

    test("A3 SQLite lost response after real commit reconciles on reopen without a second effect") {
        Q02SqliteFixture().use { f ->
            val store = f.ready()
            var returnedSuccess = false
            shouldThrow<A3CommitUnknown> {
                store.execute(f.command, A3Hooks(afterCommit = { error("Injected lost acknowledgement") }))
                returnedSuccess = true
            }
            returnedSuccess shouldBe false
            store.closed shouldBe true
            f.ready(1).use { reopened ->
                val receipt = checkNotNull(reopened.reconcile(f.command))
                receipt.appointment shouldBe "R1"
                reopened.execute(f.command) shouldBe receipt
                reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
            }
        }
    }

    q02SqliteUnavailableTest()
    q02SqliteRestoreTest()
}

private fun FunSpec.q02SqliteUnavailableTest() {
    test("A3 SQLite inaccessible store after uncertain commit is not an empty operation history") {
        Q02SqliteFixture().use { f ->
            val store = f.ready()
            shouldThrow<A3CommitUnknown> {
                store.execute(f.command, A3Hooks(afterCommit = { error("Injected response loss") }))
            }
            val offline = f.path.resolveSibling("offline.sqlite")
            Files.move(f.path, offline)
            shouldThrow<SQLException> { f.connect() } // rw mode refuses to create a replacement file.
            Files.exists(f.path) shouldBe false
            Files.move(offline, f.path)
            f.connect().use { reopened ->
                shouldThrow<IllegalStateException> { reopened.reconcile(f.command) }
                shouldThrow<IllegalStateException> { reopened.execute(f.command) }
                reopened.revalidate(A3RecoveryProof(1))
                val receipt = checkNotNull(reopened.reconcile(f.command))
                reopened.execute(f.command) shouldBe receipt
                reopened.inspect() shouldBe A3State("R1", 1, 1, 1, 1, 1, 1)
            }
        }
    }
}

private fun FunSpec.q02SqliteRestoreTest() {
    test("A3 SQLite old file restore cannot revive R1 without independent current recovery evidence") {
        Q02SqliteFixture().use { f ->
            val backup = f.backup() // No connection is open; DELETE-journal snapshot, not a live backup.
            f.ready().use { it.replace(f.replacement) }
            f.restore(backup)
            f.connect().use { restored ->
                shouldThrow<IllegalStateException> { restored.execute(f.command) }
                shouldThrow<IllegalStateException> { restored.reconcile(f.command) }
                shouldThrow<IllegalStateException> { restored.revalidate(A3RecoveryProof(1, false)) }
                // The independent fixture witness remembers checkpoint 1; restored file is at 0.
                shouldThrow<IllegalStateException> { restored.revalidate(A3RecoveryProof(1)) }
                shouldThrow<IllegalStateException> { restored.execute(f.command) }
                restored.inspect() shouldBe A3State("R1", 0, 0, 0, 0, 1, 0)
            }
        }
    }
}
