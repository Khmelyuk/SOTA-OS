package sotaos.test.migration

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.application.ports.*
import sotaos.persistence.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class CrashedWalRecoveryTest : FunSpec({
    for (stage in listOf(ExitStage.EXPORT_READY, ExitStage.COMPLETED)) {
        test("crashed WAL preserves committed P10 $stage when snapshotted with SQLite") {
            HistoricalFixture(HistoricalSchema.RUNTIME_P10).use { fixture ->
                val directory = Files.createTempDirectory("sota-crashed-wal-")
                try { rehearseCrashedWal(fixture, directory, stage) } finally {
                    Files.walk(directory).use { paths ->
                        paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
                    }
                    for (suffix in listOf("-wal", "-shm", "-journal")) {
                        Files.deleteIfExists(Path.of("${fixture.path}$suffix"))
                    }
                }
            }
        }
    }
})

private fun rehearseCrashedWal(fixture: HistoricalFixture, directory: Path, stage: ExitStage) {
    fixture.open().close()
    val before = fixture.sql { it.capture() }
    val catalog = fixture.sql { it.recoveryCatalog() }
    crashP10Child(fixture.path, fixture.pendingId(), stage, directory.resolve("child.log"))
    val wal = Path.of("${fixture.path}-wal")
    Files.isRegularFile(wal) shouldBe true
    (Files.size(wal) > 32L) shouldBe true
    val walDigest = wal.recoveryDigest()
    // Demonstrate why copying only the main file loses confirmed P10 commits.
    val raw = directory.resolve("main-only.db")
    Files.copy(fixture.path, raw)
    raw.recoverySql { it.capture() shouldBe before }
    wal.recoveryDigest() shouldBe walDigest
    val backup = directory.resolve("backup.db")
    val committed = fixture.sql { connection ->
        connection.assertRecoveryIntegrity()
        connection.recoveryCatalog() shouldBe catalog
        val rows = connection.capture()
        (rows != before) shouldBe true
        connection.prepareStatement("VACUUM INTO ?").use {
            it.setString(1, backup.toString())
            it.execute()
        }
        rows
    }
    assertWalHistoryPreserved(before, committed)
    val digest = backup.recoveryDigest()
    val restored = directory.resolve("restored.db")
    Files.copy(backup, restored)
    restored.recoveryDigest() shouldBe digest
    repeat(2) {
        restored.withRecoveryStore { verifyRecoveredSignatures(it) }
        restored.recoverySql {
            it.capture() shouldBe committed
            it.recoveryCatalog() shouldBe catalog
            it.assertRecoveryIntegrity()
        }
    }
    verifyCrashedExit(fixture, restored, directory.resolve("archive.json"), stage)
    val resumed = restored.recoverySql { it.capture() }
    restored.withRecoveryStore { verifyRecoveredSignatures(it) }
    restored.recoverySql { it.capture() shouldBe resumed; it.assertRecoveryIntegrity() }
    backup.recoveryDigest() shouldBe digest
    fixture.sql { it.capture() shouldBe committed }
}

private fun verifyCrashedExit(fixture: HistoricalFixture, restored: Path, archive: Path, stage: ExitStage) {
    restored.withRecoveryStore { store ->
        val runtime = exitRuntime(store)
        val exits = SqlDelightExitRepository(store.database)
        val id = fixture.pendingId()
        exits.find(id)?.stage shouldBe stage
        val prior = requireNotNull(exits.export(fixture.completedId()))
        val document = requireNotNull(exits.export(id))
        runtime.copyArchive(exitInvocation, pendingTarget.core, id, archive) shouldBe document
        runtime.verifyArchive(exitInvocation, pendingTarget.core, id, archive) shouldBe document
        SqlDelightExitScopeRepository(store.database).hasMembership(pendingTarget) shouldBe
            (stage == ExitStage.EXPORT_READY)
        runtime.service.terminateParticipation(exitInvocation, id, document.sha256)
        val finished = restored.recoverySql { it.capture() }
        runtime.service.terminateParticipation(exitInvocation, id, document.sha256)
        restored.recoverySql { it.capture() shouldBe finished }
        exits.transitions(id).map { it.stage } shouldBe ExitStage.entries
        exits.export(fixture.completedId()) shouldBe prior
        SqlDelightExitScopeRepository(store.database).hasMembership(pendingTarget) shouldBe false
        SqlDelightExitInventoryRepository(store.database).obligations(pendingTarget).single().state shouldBe
            ObligationState.RETAINED
        assertUnaffected(store)
        verifyRecoveredSignatures(store)
    }
}

private fun assertWalHistoryPreserved(before: Map<String, HistoricalRows>, after: Map<String, HistoricalRows>) {
    for (table in listOf("event", "exit_transition", "exit_archive", "sync_journal", "verified_sync_record")) {
        after.getValue(table).columns shouldBe before.getValue(table).columns
        after.getValue(table).rows.containsAll(before.getValue(table).rows) shouldBe true
    }
    // The pending exit is historically unsigned; restoration must not turn it into signed sync facts.
    for (table in listOf("sync_journal", "verified_sync_record")) after.getValue(table) shouldBe before.getValue(table)
}

private fun crashP10Child(path: Path, id: String, stage: ExitStage, log: Path) {
    val process = ProcessBuilder(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m", "-cp",
        requireNotNull(System.getProperty("sota.recovery.testClasspath")),
        "sotaos.test.migration.P10WalCrashProbeKt", path.toString(), id, stage.name
    ).redirectErrorStream(true).redirectOutput(log.toFile()).start()
    try {
        check(process.waitFor(30, TimeUnit.SECONDS)) { "P10 WAL crash child timed out" }
        check(process.exitValue() == 74) { "Crash child failed: ${Files.readString(log)}" }
    } finally {
        if (process.isAlive) {
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS)) { "P10 crash child could not be stopped" }
        }
    }
}
