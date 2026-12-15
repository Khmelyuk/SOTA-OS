package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

internal fun outcomeChild(f: Q02OutcomeFixture, mode: String): kotlinx.serialization.json.JsonObject {
    val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-Xmx128m", "-cp", checkNotNull(System.getProperty("sota.recovery.testClasspath")),
        "sotaos.test.genesis.Q02OutcomeProbeKt", f.source.toString(), f.journal.path.toString(),
        f.ledger.toString(), f.evidence.toString(), mode)
        .redirectError(f.directory.resolve("child.err").toFile()).start()
    try {
        check(process.waitFor(30, TimeUnit.SECONDS)) { "Recovery child timed out" }
        check(process.exitValue() == 0) { Files.readString(f.directory.resolve("child.err")) }
        val output = process.inputStream.bufferedReader().readText().trim()
        println("Q02 source outcome restart pid=${process.pid()}: $output")
        return Json.parseToJsonElement(output).jsonObject
    } finally {
        process.destroyForcibly()
        check(process.waitFor(10, TimeUnit.SECONDS))
        process.inputStream.close()
        process.outputStream.close()
    }
}
