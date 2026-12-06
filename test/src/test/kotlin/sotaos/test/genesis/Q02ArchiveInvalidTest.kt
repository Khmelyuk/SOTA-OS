package sotaos.test.genesis

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.nio.file.Files

internal fun FunSpec.q02ArchiveInvalidTests() {
    q02ArchiveOldCheckpointTest()
    val corruptions = mapOf(
        "missing first batch" to "DELETE FROM batches WHERE ordinal=1",
        "missing interior result" to "DELETE FROM batches WHERE ordinal=2",
        "missing final revocation" to "DELETE FROM batches WHERE ordinal=3",
        "reordered batches" to "UPDATE batches SET ordinal=CASE ordinal WHEN 1 THEN 4 ELSE ordinal END",
        "conflicting receipt" to "UPDATE batches SET new_rows=replace(new_rows,'founder-1','imposter') WHERE ordinal=2",
        "wrong starting position" to "UPDATE origin SET position=1",
        "wrong starting root" to "UPDATE origin SET root='old-other-root'",
        "wrong target root" to "UPDATE checkpoint SET root='conflicting-final-root'",
        "wrong store" to "UPDATE origin SET store_id='other-store'",
        "wrong writer generation" to "UPDATE origin SET generation=2"
    )
    corruptions.forEach { (name, sql) ->
        test("Q02 lost W restoration with $name stays Unknown and rolls back partial imported rows") {
            Q02ArchiveFixture().use { f ->
                f.prepare()
                a4Connection(f.independent).use { it.a3Sql(sql) }
                f.resetCopy()
                val before = a4Connection(f.restored).use { it.wHistory() }
                val result = f.child("RENAMED")
                result.field("rebuilt") shouldBe "false"
                result.assertArchiveBlocked()
                a4Connection(f.restored).use { db ->
                    db.wHistory() shouldBe before
                    db.a3Number("SELECT count(*) FROM attempts") shouldBe 0L
                    db.a3Number("SELECT revoked FROM w_grants") shouldBe 0L // Raw old data is never declared current.
                }
            }
        }
    }
    test("Q02 unavailable independent replay archive is not an empty authority and never opens the old copy") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            Files.move(f.independent, f.directory.resolve("unavailable.sqlite"))
            f.resetCopy()
            val result = f.child("RENAMED")
            result.field("rebuilt") shouldBe "false"
            result.assertArchiveBlocked()
            Files.exists(f.independent) shouldBe false
        }
    }
}

private fun FunSpec.q02ArchiveOldCheckpointTest() {
    test("Q02 an old matching checkpoint alone cannot reauthorize the restored W") {
        Q02ArchiveFixture().use { f ->
            f.prepare()
            a4Connection(f.independent).use { db ->
                db.a3Sql("DELETE FROM batches")
                db.a3Sql("DELETE FROM shadow")
                db.a3Sql("UPDATE checkpoint SET position=(SELECT position FROM origin)," +
                    "root=(SELECT root FROM origin),state_hash=(SELECT state_hash FROM origin)," +
                    "archive_root=(SELECT archive_root FROM origin)")
            }
            f.resetCopy()
            val result = f.child("RENAMED")
            result.field("oldPermit") shouldBe "false"
            result.field("rebuilt") shouldBe "false"
            result.assertArchiveBlocked()
        }
    }
}
