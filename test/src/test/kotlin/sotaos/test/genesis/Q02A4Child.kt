package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Bounded signal waits are failure deadlines, not scheduling sleeps. */
internal class Q02A4Child(private val fixture: Q02SqliteFixture) {
    fun killAt(phase: String) {
        val errors = fixture.path.resolveSibling("$phase.stderr")
        val process = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m", "-cp",
            checkNotNull(System.getProperty("sota.recovery.testClasspath")),
            "sotaos.test.genesis.Q02A4CrashProbeKt", fixture.path.toString(), phase
        ).redirectError(errors.toFile()).start()
        val executor = Executors.newSingleThreadExecutor()
        val reader = process.inputStream.bufferedReader()
        val signal = executor.submit<String?> { reader.readLine() }
        try {
            val observed = signal.get(30, TimeUnit.SECONDS)
            check(observed == "A4_READY|$phase|${fixture.command.digest()}") {
                "Unexpected child signal $observed; stderr=${Files.readString(errors)}"
            }
            check(process.isAlive)
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS)) { "Child did not terminate" }
            check(process.exitValue() != 0)
            // destroyForcibly closes the Java process pipe; observe the caller's separate response sink instead.
            check(!Files.exists(fixture.path.resolveSibling("$phase.response")))
            println("$observed; forcibly terminated JVM exit=${process.exitValue()}; ${fixture.backend}")
        } finally {
            process.destroyForcibly()
            val terminated = process.waitFor(10, TimeUnit.SECONDS)
            signal.cancel(true)
            executor.shutdownNow()
            reader.close()
            process.outputStream.close()
            check(terminated) { "Child survived cleanup" }
        }
    }
}
