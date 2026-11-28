package sotaos.test.migration

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import sotaos.persistence.SqlDelightStore
import java.nio.file.Path
import java.sql.DriverManager

/** Disposable test child: commit real P10 stages, then halt without closing/checkpointing SQLite. */
fun main(args: Array<String>) {
    require(args.size == 3 && args[2] in setOf("EXPORT_READY", "COMPLETED"))
    val path = Path.of(args[0])
    Class.forName("org.sqlite.JDBC")
    // Keep a connection alive even if the runtime releases its own connection between calls.
    DriverManager.getConnection("jdbc:sqlite:$path").use { keeper ->
        keeper.createStatement().use { statement ->
            statement.execute("PRAGMA journal_mode = WAL")
            statement.execute("PRAGMA wal_autocheckpoint = 0")
        }
        val driver = JdbcSqliteDriver("jdbc:sqlite:$path")
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        driver.execute(null, "PRAGMA wal_autocheckpoint = 0", 0)
        driver.execute(null, "PRAGMA synchronous = FULL", 0)
        val runtime = exitRuntime(SqlDelightStore(driver))
        runtime.preparePending(args[1])
        val document = runtime.service.exportPortableData(exitInvocation, args[1])
        if (args[2] == "COMPLETED") {
            runtime.service.terminateParticipation(exitInvocation, args[1], document.sha256)
        }
        Runtime.getRuntime().halt(74)
    }
}
