package sotaos.test.genesis

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.sql.SQLException

internal fun FunSpec.q02RevocationGuardTests() {
    test("Q02 failed independent INTENT COMMIT never starts W mutation") {
        Q02RevocationFixture().use { f ->
            a4Connection(f.ledger).use { reader ->
                reader.a3Sql("BEGIN")
                reader.a3Number("SELECT count(*) FROM revocations") shouldBe 0L // Retain SHARED read lock.
                val failure = shouldThrow<A3CommitUnknown> { f.service.revoke(f.request) }
                (failure.cause as SQLException).errorCode shouldBe 5 // BEGIN IMMEDIATE succeeded, COMMIT was busy.
                f.revoked() shouldBe 0L
                f.changes() shouldBe 0L
                reader.a3Sql("ROLLBACK")
            }
            f.result() shouldBe null
            f.rawMark() shouldBe f.initial
        }
    }
    test("Q02 durable profile refuses legacy revocation path without an independent INTENT") {
        Q02RevocationFixture().use { f ->
            val trust = Q02JournalTrust(Q02JournalProfile.Protected(f.witness))
            a4Connection(f.journal).use { db ->
                shouldThrow<IllegalStateException> { Q02WAuthority(db).revoke(trust) }
            }
            f.result() shouldBe null
            f.revoked() shouldBe 0L
            f.changes() shouldBe 0L
        }
    }
    test("Q02 confirmed revocation result is immutable and a conflicting result cannot move the checkpoint") {
        Q02RevocationFixture().use { f ->
            val result = checkNotNull(f.service.revoke(f.request))
            shouldThrow<IllegalStateException> { f.witness.finish(result.copy(receipt = "other")) }
            a4Connection(f.ledger).use { db ->
                shouldThrow<SQLException> { db.a3Sql("UPDATE revocations SET status='INTENT'") }
                shouldThrow<SQLException> { db.a3Sql("DELETE FROM revocations") }
            }
            f.result() shouldBe result
            f.rawMark() shouldBe result.next
            f.changes() shouldBe 1L
        }
    }
    q02RevocationBindingTests()
}

private fun FunSpec.q02RevocationBindingTests() {
    val variants: Map<String, (Q02RevocationRequest) -> Q02RevocationRequest> = mapOf(
        "grant identity" to { it.copy(grant = "different-grant") },
        "grant version" to { it.copy(version = 2) },
        "store identity" to { it.copy(store = "different-store") },
        "writer generation" to { it.copy(generation = 2) },
        "source position" to { it.copy(from = it.from.copy(position = 1)) },
        "source history root" to { it.copy(from = it.from.copy(root = "different-root")) },
        "source state hash" to { it.copy(from = it.from.copy(stateHash = "different-state")) }
    )
    variants.forEach { (name, changed) ->
        test("Q02 revocation ID cannot be reused with a changed $name") {
            Q02RevocationFixture().use { f ->
                f.witness.reserve(f.request) shouldBe true
                shouldThrow<IllegalStateException> { f.service.revoke(changed(f.request)) }
                f.witness.reserve(f.request) shouldBe false
                f.result() shouldBe Q02RevocationRecord(f.request)
                shouldThrow<Q02JournalUnknown> { f.witness.expected() }
                f.revoked() shouldBe 0L
                f.changes() shouldBe 0L
            }
        }
    }
}
