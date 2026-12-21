package sotaos.persistence

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.util.Properties

class DecisionKnowledgeUpgradeTest : FunSpec({
    test("failure after genuine numbered DDL preserves populated v1 and fresh retry migrates it") {
        val fixture = System.getenv("SOTA_SYNTHETIC_RC2_V1")?.let(Path::of)
        val dir = Files.createTempDirectory("sota-numbered-rc2-")
        try {
            val db = dir.resolve("upgrade.db")
            if (fixture != null) {
                Files.copy(fixture, db, StandardCopyOption.REPLACE_EXISTING)
            } else {
                seedV1(db)
            }
            val baseline = profile(db)
            baseline shouldBe Triple(1, 1, 0)
            val current = decisionKnowledgeMigrationPlan()
            val broken = StoreMigrationPlan(current.schema, mapOf(1L to { driver ->
                sotaos.persistence.db.SotaOsDatabase(driver).schemaQueries
                    .selectDecisionKnowledge("not-backfilled").executeAsOneOrNull() shouldBe null
                error("injected after generated migration")
            }), current.installCurrent, current.validateCurrent)
            val e = shouldThrow<IllegalStateException> {
                driver(db).use { SqlDelightStore(it, broken) }
            }
            e.message shouldBe "injected after generated migration"
            profile(db) shouldBe baseline
            repeat(2) {
                driver(db).use { d ->
                    val store = SqlDelightStore(d)
                    store.database.schemaQueries.selectDecisionKnowledge("not-backfilled")
                        .executeAsOneOrNull() shouldBe null
                }
                profile(db) shouldBe Triple(2, 1, 1)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
})

private fun driver(path: Path) = JdbcSqliteDriver("jdbc:sqlite:$path", Properties().apply {
    setProperty("foreign_keys", "true")
})

private fun profile(path: Path): Triple<Int, Int, Int> =
    DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
        connection.createStatement().use { sql ->
            fun scalar(query: String) = sql.executeQuery(query).use { cursor ->
                check(cursor.next())
                cursor.getInt(1)
            }
            Triple(scalar("PRAGMA user_version"), scalar("SELECT count(*) FROM decision"),
                scalar("SELECT count(*) FROM sqlite_master WHERE type='table' AND name='decision_knowledge'"))
        }
    }

private fun seedV1(path: Path) {
    val frozen = Path.of("src/main/sqldelight/databases/1.db")
    Files.copy(frozen, path)
    // Adopt the exact v1 definitions/guards first, without running the schema 2 constructor.
    driver(path).use { d ->
        installBaselineRuntimeSchema(d)
        markStoreVersion(d, 1L)
    }
    // SQLite JDBC disables foreign keys by default for this synthetic legacy fixture only.
    DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
        connection.createStatement().use { sql ->
            sql.executeUpdate("INSERT INTO authority(authority_id,issuer_kind,issuer_id,subject_kind,subject_id," +
                "scope_json,context_json,basis_json,valid_from,accountable_kind,accountable_id,state)" +
                " VALUES('authority','CORE','c','PERSON','p','{}','{}','{}'," +
                "'2001-01-01T00:00:00Z','CORE','c','ACTIVE')")
            sql.executeUpdate("INSERT INTO decision(decision_id,subject_kind,subject_id,intent_ref,options_json," +
                "chosen_option,authority_ref,timestamp) VALUES('old','PERSON','p','mission','[]'," +
                "'inspect','authority','2001-01-01T00:00:00Z')")
        }
    }
}
