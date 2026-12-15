package sotaos.test.genesis

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Controlled local worker interruption, NOT an OS-process crash or a physical fencing mechanism. */
internal class Q02PausedExecution(action: (() -> Unit) -> A3Receipt) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val committed = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private val abort = AtomicBoolean(false)
    val result = executor.submit<A3Receipt> {
        action {
            committed.countDown()
            check(release.await(30, TimeUnit.SECONDS)) { "Missing test release signal" }
            if (abort.get()) throw Q02BeforeResultStopped()
        }
    }

    fun awaitCommit() { check(committed.await(30, TimeUnit.SECONDS)) { "Local COMMIT signal missing" } }

    fun resume() { release.countDown() }

    fun stopBeforeResult() { abort.set(true); release.countDown() }

    override fun close() {
        stopBeforeResult()
        executor.shutdown()
        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS)) { "Fixture worker did not stop" }
        }
    }
}
