package sotaos.api.cli

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.sql.SQLException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StoreForeignKeysTest : FunSpec({
    test("CLI enables foreign keys on successive connections and after reopening the file") {
        withForeignKeyDatabase { path ->
            repeat(2) { opening ->
                withStore(path) { store, _ ->
                    repeat(2) { statement ->
                        val id = "identity-$opening-$statement"
                        store.database.schemaQueries.insertIdentity(id, "parent", id, "[]")
                        observedForeignKeys(path, id) shouldBe 1
                    }
                }
            }
            withStore(path) { store, _ ->
                store.database.schemaQueries.selectIdentitiesByPerson("parent").executeAsList().size shouldBe 4
            }
        }
    }

    for (transactional in listOf(false, true)) {
        test("CLI rejects missing parents with transactional=$transactional even after reopening") {
            withForeignKeyDatabase { path ->
                repeat(2) { opening ->
                    withStore(path) { store, _ ->
                        val queries = store.database.schemaQueries
                        val invalid = { queries.insertIdentity("orphan-$opening", "missing", "orphan", "[]") }
                        val failure = shouldThrow<SQLException> {
                            if (transactional) store.database.transaction { invalid() } else invalid()
                        }
                        failure.errorCode shouldBe 19
                        failure.message.orEmpty() shouldContain "FOREIGN KEY constraint failed"
                        queries.selectIdentitiesByPerson("missing").executeAsList() shouldBe emptyList()
                        val valid = { queries.insertIdentity("valid-$opening", "parent", "valid", "[]") }
                        if (transactional) store.database.transaction { valid() } else valid()
                        observedForeignKeys(path, "valid-$opening") shouldBe 1
                    }
                }
                withStore(path) { store, _ ->
                    store.database.schemaQueries.selectIdentitiesByPerson("parent").executeAsList().size shouldBe 2
                    store.database.schemaQueries.selectIdentitiesByPerson("missing")
                        .executeAsList() shouldBe emptyList()
                }
            }
        }
    }

    test("CLI applies foreign keys to a connection opened on another worker thread") {
        withForeignKeyDatabase { path ->
            withStore(path) { store, _ ->
                store.database.schemaQueries.insertIdentity("main", "parent", "main", "[]")
                val executor = Executors.newSingleThreadExecutor()
                try {
                    val callerThread = Thread.currentThread()
                    executor.submit {
                        (Thread.currentThread() !== callerThread) shouldBe true
                        val queries = store.database.schemaQueries
                        val failure = shouldThrow<SQLException> {
                            queries.insertIdentity("worker-orphan", "missing", "orphan", "[]")
                        }
                        failure.message.orEmpty() shouldContain "FOREIGN KEY constraint failed"
                        queries.insertIdentity("worker", "parent", "worker", "[]")
                    }.get(10, TimeUnit.SECONDS)
                } finally {
                    executor.shutdownNow()
                    executor.awaitTermination(10, TimeUnit.SECONDS) shouldBe true
                }
            }
            observedForeignKeys(path, "main") shouldBe 1
            observedForeignKeys(path, "worker") shouldBe 1
            withStore(path) { store, _ ->
                store.database.schemaQueries.selectIdentitiesByPerson("parent").executeAsList().size shouldBe 2
                store.database.schemaQueries.selectIdentitiesByPerson("missing").executeAsList() shouldBe emptyList()
            }
        }
    }
})

private fun withForeignKeyDatabase(block: (Path) -> Unit) {
    val directory = Files.createTempDirectory("sota-cli-foreign-keys-")
    val path = directory.resolve("isolated.sqlite")
    try {
        withStore(path) { store, _ ->
            store.database.schemaQueries.insertPerson("parent", "2026-12-08T00:00:00Z")
        }
        // Test-only observation: the trigger runs on the actual CLI writer connection.
        // This setup connection neither enables FK for the writer nor inserts application data.
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("CREATE TABLE fk_observation (identity_id TEXT PRIMARY KEY, enabled INTEGER)")
                statement.execute(
                    """
                    CREATE TRIGGER observe_writer_fk AFTER INSERT ON identity BEGIN
                        INSERT INTO fk_observation SELECT NEW.identity_id, foreign_keys FROM pragma_foreign_keys;
                    END
                    """.trimIndent()
                )
            }
        }
        block(path)
    } finally {
        Files.walk(directory).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }
}

private fun observedForeignKeys(path: Path, identity: String): Int =
    DriverManager.getConnection("jdbc:sqlite:file:$path?mode=ro").use { connection ->
        connection.prepareStatement("SELECT enabled FROM fk_observation WHERE identity_id = ?").use { statement ->
            statement.setString(1, identity)
            statement.executeQuery().use { rows ->
                rows.next() shouldBe true
                rows.getInt(1)
            }
        }
    }
