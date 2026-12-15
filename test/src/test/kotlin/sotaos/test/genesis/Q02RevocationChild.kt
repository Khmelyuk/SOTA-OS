package sotaos.test.genesis

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Each call starts a fresh JVM. Signals, never sleeps, select the crash boundary. */
internal class Q02RevocationChild(private val fixture: Q02RevocationFixture) {
    private var serial = 0

    fun killAt(phase: String, observe: () -> Unit = {}) {
        val response = fixture.directory.resolve("call-${++serial}.response")
        val process = start("REVOKE", phase, response)
        val executor = Executors.newSingleThreadExecutor()
        val reader = process.inputStream.bufferedReader()
        val signal = executor.submit<String?> { reader.readLine() }
        try {
            check(signal.get(30, TimeUnit.SECONDS) == "REVOKE_READY|$phase")
            check(process.isAlive)
            observe()
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() != 0)
            check(!Files.exists(response))
            println("Q02 revoke crash: $phase; pid=${process.pid()}; exit=${process.exitValue()}; no response")
        } finally {
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS))
            signal.cancel(true)
            executor.shutdownNow()
            reader.close()
            process.outputStream.close()
        }
    }

    fun run(action: String): String {
        val response = fixture.directory.resolve("call-${++serial}.response")
        val process = start(action, "NONE", response)
        try {
            check(process.waitFor(30, TimeUnit.SECONDS)) { "Child timeout" }
            check(process.exitValue() == 0) {
                Files.readString(response.resolveSibling(response.fileName.toString() + ".err"))
            }
            return Files.readString(response).also { println("Q02 restart pid=${process.pid()}: $it") }
        } finally {
            process.destroyForcibly()
            check(process.waitFor(10, TimeUnit.SECONDS))
            process.inputStream.close()
            process.outputStream.close()
        }
    }

    private fun start(action: String, phase: String, response: Path): Process = ProcessBuilder(
        Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx128m", "-cp",
        checkNotNull(System.getProperty("sota.recovery.testClasspath")), "sotaos.test.genesis.Q02RevocationProbeKt",
        fixture.source.toString(), fixture.journal.toString(), fixture.ledger.toString(), action, phase,
        response.toString()
    ).redirectError(response.resolveSibling(response.fileName.toString() + ".err").toFile()).start()
}
