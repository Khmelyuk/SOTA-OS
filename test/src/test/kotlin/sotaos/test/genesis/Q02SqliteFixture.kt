package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager

/** Only a newly created temporary file; no application store, SQLDelight schema or migration. */
internal class Q02SqliteFixture : AutoCloseable {
    private val directory = Files.createTempDirectory("sota-q02-a3-")
    val path: Path = directory.resolve("authority.sqlite")
    val backend: String
    val trust = A3Trust()
    private val stores = mutableListOf<Q02SqliteStore>()
    private val base = Q02CommandFixture()
    val command = sign(A3Command(base.command().let { it.copy(capability = it.capability.copy(action = "increment")) }))
    val replacement = A3Replacement().also { trust.replacements.add(it) }

    init {
        Class.forName("org.sqlite.JDBC")
        DriverManager.getConnection("jdbc:sqlite:$path").use { db ->
            db.a3Sql("PRAGMA journal_mode = DELETE")
            db.a3Sql("PRAGMA synchronous = FULL")
            check(db.a3Text("PRAGMA journal_mode") == "delete")
            check(db.a3Number("PRAGMA synchronous") == 2L)
            backend = "SQLite ${db.a3Text("SELECT sqlite_version()")}; JDBC ${db.metaData.driverVersion}; " +
                "DELETE journal; synchronous=FULL; java=${System.getProperty("java.version") }"
            schema.forEach { db.a3Sql(it) }
        }
    }

    fun sign(value: A3Command): A3Command = value.also { trust.signed.add(it) }

    fun connect(): Q02SqliteStore {
        // mode=rw is essential: missing storage must NOT create an empty replacement DB.
        val db = DriverManager.getConnection("jdbc:sqlite:file:$path?mode=rw")
        db.a3Sql("PRAGMA foreign_keys = ON")
        db.a3Sql("PRAGMA synchronous = FULL")
        db.a3Sql("PRAGMA busy_timeout = 0")
        check(db.a3Number("PRAGMA foreign_keys") == 1L && db.a3Number("PRAGMA busy_timeout") == 0L)
        check(db.a3Number("PRAGMA synchronous") == 2L && db.a3Text("PRAGMA journal_mode") == "delete")
        return Q02SqliteStore(db, trust).also { stores.add(it) }
    }

    fun ready(checkpoint: Long = 0): Q02SqliteStore = connect().also { it.revalidate(A3RecoveryProof(checkpoint)) }

    fun backup(): Path {
        check(stores.all { it.closed })
        return Files.copy(path, directory.resolve("backup.sqlite"))
    }

    fun restore(backup: Path) {
        check(stores.all { it.closed })
        Files.copy(backup, path, StandardCopyOption.REPLACE_EXISTING)
    }

    override fun close() {
        stores.forEach { it.close() }
        Files.walk(directory).use { files -> files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}

private val schema = listOf(
    """CREATE TABLE authority (
        singleton INTEGER PRIMARY KEY CHECK(singleton=1), holder TEXT NOT NULL, core_kind TEXT NOT NULL,
        core TEXT NOT NULL, agreement TEXT NOT NULL, mandate TEXT NOT NULL, mandate_revision INTEGER NOT NULL,
        appointment TEXT NOT NULL, actor TEXT NOT NULL, action TEXT NOT NULL, resource TEXT NOT NULL,
        context TEXT NOT NULL, valid_from INTEGER NOT NULL, valid_until INTEGER NOT NULL,
        revision INTEGER NOT NULL, evidence_ready INTEGER NOT NULL CHECK(evidence_ready IN (0,1)))""",
    """INSERT INTO authority VALUES
        (1,'holder','Core','collective','agreement-v1','mandate',1,'R1','founder-1',
        'increment','synthetic-resource','Q02',0,60,1,1)""",
    "CREATE TABLE resource (id TEXT PRIMARY KEY, value INTEGER NOT NULL, revision INTEGER NOT NULL)",
    "INSERT INTO resource VALUES ('synthetic-resource',0,0)",
    "CREATE TABLE history_checkpoint (singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER NOT NULL)",
    "INSERT INTO history_checkpoint VALUES (1,0)",
    """CREATE TABLE operations (command_id TEXT PRIMARY KEY, operation_id TEXT NOT NULL UNIQUE,
        intent TEXT NOT NULL UNIQUE, digest TEXT NOT NULL, status TEXT NOT NULL CHECK(status='SUCCESS'))""",
    """CREATE TABLE receipts (command_id TEXT PRIMARY KEY REFERENCES operations(command_id),
        actor TEXT NOT NULL, appointment TEXT NOT NULL, value INTEGER NOT NULL, resource_revision INTEGER NOT NULL)""",
    """CREATE TABLE transitions (revision INTEGER PRIMARY KEY, predecessor TEXT,
        appointment TEXT NOT NULL, actor TEXT NOT NULL)""",
    "INSERT INTO transitions VALUES (1,NULL,'R1','founder-1')"
)

internal fun Connection.a3Sql(sql: String) { createStatement().use { it.execute(sql) } }

internal fun Connection.a3Number(sql: String): Long = createStatement().use { statement ->
    statement.executeQuery(sql).use { rows -> check(rows.next()); rows.getLong(1) }
}

internal fun Connection.a3Text(sql: String): String = createStatement().use { statement ->
    statement.executeQuery(sql).use { rows -> check(rows.next()); rows.getString(1) }
}
