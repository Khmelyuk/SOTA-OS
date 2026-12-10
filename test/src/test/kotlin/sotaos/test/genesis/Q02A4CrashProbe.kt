package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.sql.Connection
import java.sql.DriverManager

/** Child JVM used only with a disposable A3 fixture. The parent kills it while stdin is blocked. */
fun main(args: Array<String>) {
    require(args.size == 2)
    val path = Path.of(args[0])
    require(Files.isRegularFile(path) && path.fileName.toString() == "authority.sqlite")
    require(path.parent.fileName.toString().startsWith("sota-q02-a3-"))
    val phase = args[1]
    require(phase in setOf("BEFORE_COMMIT", "AFTER_COMMIT"))
    val envelope = Q02CommandFixture().command()
    val command = A3Command(envelope.copy(capability = envelope.capability.copy(action = "increment")))
    val trust = A3Trust().also { it.signed.add(command) }
    Q02SqliteStore(a4Connection(path), trust).use { store ->
        store.revalidate(A3RecoveryProof(0)) // Synthetic A2 evidence, not a production recovery protocol.
        val stop = {
            check(store.inspect() == A3State("R1", 1, 1, 1, 1, 1, 1))
            if (phase == "BEFORE_COMMIT") check(Files.exists(Path.of("$path-journal")))
            println("A4_READY|$phase|${command.digest()}")
            System.out.flush()
            // No exception injection, shutdown hook or graceful close at the tested crash boundary.
            System.`in`.read()
            error("Parent must kill the child, never release this barrier")
        }
        val hooks = if (phase == "BEFORE_COMMIT") A3Hooks(beforeCommit = stop) else A3Hooks(afterCommit = stop)
        val receipt = store.execute(command, hooks)
        Files.writeString(path.resolveSibling("$phase.response"), receipt.toString(), StandardOpenOption.CREATE_NEW)
    }
}

internal fun a4Connection(path: Path): Connection {
    Class.forName("org.sqlite.JDBC")
    val db = DriverManager.getConnection("jdbc:sqlite:file:$path?mode=rw")
    try {
        db.a3Sql("PRAGMA foreign_keys = ON")
        db.a3Sql("PRAGMA synchronous = FULL")
        db.a3Sql("PRAGMA busy_timeout = 0")
        check(db.a3Text("PRAGMA journal_mode") == "delete" && db.a3Number("PRAGMA synchronous") == 2L)
        check(db.a3Number("PRAGMA foreign_keys") == 1L && db.a3Number("PRAGMA busy_timeout") == 0L)
        return db
    } catch (failure: Throwable) {
        db.close()
        throw failure
    }
}
