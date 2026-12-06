package sotaos.test.genesis

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Explicit test boundary, no timer determines the ordering. Timeouts only detect a stuck test. */
internal class Q02ControlledTask<T>(action: (() -> Unit) -> T) : AutoCloseable {
    private val reached = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private val executor = Executors.newSingleThreadExecutor()
    val result = executor.submit<T> {
        action {
            reached.countDown()
            check(release.await(30, TimeUnit.SECONDS)) { "Boundary was not released" }
        }
    }

    fun awaitBoundary() { check(reached.await(30, TimeUnit.SECONDS)) { "Boundary was not reached" } }
    fun resume() { release.countDown() }
    override fun close() {
        resume()
        executor.shutdown()
        if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }
}
