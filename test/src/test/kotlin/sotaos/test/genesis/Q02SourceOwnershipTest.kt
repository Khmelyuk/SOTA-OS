package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.SQLException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal fun FunSpec.q02SourceOwnershipTests() {
    test("Q02 nested entry cannot commit or roll back a caller-owned S transaction") {
        Q02SourceOrderFixture().use { f ->
            a4Connection(f.source.source).use { owner ->
                owner.a3Sql("BEGIN IMMEDIATE")
                Q02SqliteQueries(owner).advanceCheckpoint()
                shouldThrow<SQLException> {
                    Q02SourceTransaction.run(owner, f.source.expected, f.data.trust) { it.inspect() }
                }
                owner.a3Number("SELECT revision FROM history_checkpoint") shouldBe 3L
                a4Connection(f.source.source).use {
                    it.a3Number("SELECT revision FROM history_checkpoint") shouldBe 2L
                }
                owner.a3Sql("ROLLBACK") // Caller still owns it; the failed nested BEGIN did not finish it.
                owner.sourceEvidence() shouldBe f.source.expected
            }
        }
    }
    test("Q02 S transaction capability rejects foreign thread and use after scope completion") {
        Q02SourceOrderFixture().use { f ->
            val escaped = AtomicReference<Q02SourceTransaction>()
            Q02ControlledTask { pause ->
                a4Connection(f.source.source).use { db ->
                    Q02SourceTransaction.run(db, f.source.expected, f.data.trust) { tx ->
                        escaped.set(tx)
                        pause()
                        tx.inspect()
                    }
                }
            }.use { worker ->
                worker.awaitBoundary()
                shouldThrow<IllegalStateException> { escaped.get().inspect() }.message shouldBe
                "Inactive or foreign S scope"
                worker.resume()
                worker.result.get(30, TimeUnit.SECONDS).value shouldBe 1L
            }
            shouldThrow<IllegalStateException> { escaped.get().inspect() }.message shouldBe
                "Inactive or foreign S scope"
            a4Connection(f.source.source).use { it.sourceEvidence() } shouldBe f.source.expected
        }
    }
}
