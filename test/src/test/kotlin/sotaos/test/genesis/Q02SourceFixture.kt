package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal class Q02SourceFixture : AutoCloseable {
    val archive = Q02ArchiveFixture()
    val source = archive.visibility.data.path
    val stale = Files.copy(source, archive.directory.resolve("before-effect-s.sqlite"))
    val evidence = archive.directory.resolve("trusted-s-observation.json")
    val expected: Q02SourceEvidence
    init {
        archive.prepare() // Original W is lost; X was committed exactly once and S now holds R2.
        expected = pinSourceEvidence(source, evidence)
        archive.resetCopy()
    }

    fun loseSource(restoreOld: Boolean) {
        Files.delete(source)
        if (restoreOld) Files.copy(stale, source, StandardCopyOption.REPLACE_EXISTING)
    }

    fun child(action: String): kotlinx.serialization.json.JsonObject {
        check(!Files.exists(archive.original))
        val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xmx128m", "-cp", checkNotNull(System.getProperty("sota.recovery.testClasspath")),
            "sotaos.test.genesis.Q02SourceProbeKt", source.toString(), archive.restored.toString(),
            archive.independent.toString(), evidence.toString(), action)
            .redirectError(archive.directory.resolve("source-child.err").toFile()).start()
        try {
            check(process.waitFor(30, TimeUnit.SECONDS))
            check(process.exitValue() == 0) { Files.readString(archive.directory.resolve("source-child.err")) }
            val output = process.inputStream.bufferedReader().readText().trim()
            println("Q02 S boundary restart pid=${process.pid()}: $output")
            return Json.parseToJsonElement(output).jsonObject
        } finally {
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS))
            process.inputStream.close()
            process.outputStream.close()
        }
    }

    override fun close() { archive.close() }
}
