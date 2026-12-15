package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal class Q02ArchiveFixture : AutoCloseable {
    val visibility = Q02VisibilityFixture()
    val directory = Files.createTempDirectory("sota-q02-archive-")
    val original = visibility.journal.path
    val independent = directory.resolve("independent.sqlite")
    val restored = directory.resolve("restored.sqlite")
    val snapshot: Path
    val archive = Q02ReplayArchive(independent, original, Q02ArchiveOpen.Original)
    val proof = Q02NoEffectProof(Q02AttemptKey("attempt-x", visibility.x.digest(), 1),
        visibility.recoverySource.storeId, "synthetic-enrollment-only")
    init {
        a4Connection(original).use { db -> db.initializeWAuthority(proof); db.initializeWHistory() }
        initializeReplayArchive(independent, original)
        visibility.journalTrust.protect(archive)
        snapshot = Files.copy(original, directory.resolve("snapshot.sqlite"))
    }

    fun prepare(completeResult: Boolean = true, confirmRevocation: Boolean = true) {
        visibility.gateway().use { gate ->
            if (completeResult) check(gate.execute(visibility.x, "attempt-x") == visibility.xReceipt)
            else check(runCatching {
                gate.execute(visibility.x, "attempt-x", afterLocalCommit = { throw Q02BeforeResultStopped() })
            }.exceptionOrNull() is A3CommitUnknown)
        }
        visibility.data.ready(1).use { it.replace(visibility.data.replacement) }
        val request = Q02RevocationRequest("revoke-1", "grant-1", 1, proof.storeId, 1, archive.expected())
        archive.beginRevocation(request)
        if (confirmRevocation) {
            val next = a4Connection(original).use { db -> db.a3Transaction(A3Hooks()) {
                check(db.wHistory() == request.from)
                check(db.journalUpdate("UPDATE w_grants SET revoked=1 WHERE id=? AND version=? AND revoked=0",
                    request.grant, request.version) == 1)
                db.journalUpdate("INSERT INTO w_revocations VALUES (?,?)", request.id, request.binding())
                db.advanceWHistory(request.from)
            } }
            archive.capture(request.from, next, request)
        }
        Files.delete(original) // No original W path or open connection survives into the child.
    }

    fun resetCopy() { Files.copy(snapshot, restored, StandardCopyOption.REPLACE_EXISTING) }

    fun child(action: String): kotlinx.serialization.json.JsonObject {
        check(!Files.exists(original))
        val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx128m", "-cp", checkNotNull(System.getProperty("sota.recovery.testClasspath")),
            "sotaos.test.genesis.Q02ArchiveProbeKt", visibility.data.path.toString(), restored.toString(),
            independent.toString(), action).redirectError(directory.resolve("child.err").toFile()).start()
        try {
            check(process.waitFor(30, TimeUnit.SECONDS)) { "Archive child timed out" }
            check(process.exitValue() == 0) { Files.readString(directory.resolve("child.err")) }
            val output = process.inputStream.bufferedReader().readText().trim()
            println("Q02 lost-W restart pid=${process.pid()}: $output")
            return Json.parseToJsonElement(output).jsonObject
        } finally {
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS))
            process.inputStream.close()
            process.outputStream.close()
        }
    }

    override fun close() {
        visibility.close()
        Files.walk(directory).use { files -> files.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
