package sotaos.api.collective

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import sotaos.application.ports.ActorSigningKeyRecord
import sotaos.domain.shared.Context
import sotaos.domain.shared.EventId
import sotaos.domain.shared.PersonId
import sotaos.domain.shared.SotaId
import sotaos.domain.shared.SubjectRef
import sotaos.domain.sync.SyncRecord
import sotaos.persistence.SqlDelightEventStore
import sotaos.persistence.db.SotaOsDatabase
import sotaos.protocol.JsonSyncRecordCodec
import java.nio.file.Files
import java.nio.file.Path

/** Harness only: the pilot does not expose an automatic evidence import. */
object P08PackagedEvidenceSmoke {
    private val origin = SotaId("local")
    private val scope = Context("p08-source")
    private val codec = JsonSyncRecordCodec()

    @JvmStatic
    fun main(args: Array<String>) {
        when (args.first()) {
            "export" -> export(Path.of(args[1]), EventId(args[2]), Path.of(args[3]))
            "verify" -> verify(Path.of(args[1]), PersonId(args[2]), Files.readString(Path.of(args[3])))
            else -> error("Expected export or verify")
        }
    }

    private fun export(database: Path, eventId: EventId, output: Path) {
        val driver = JdbcSqliteDriver("jdbc:sqlite:${database.toUri()}?mode=ro")
        try {
            val event = requireNotNull(SqlDelightEventStore(SotaOsDatabase(driver)).findById(eventId))
            val source = requireNotNull(event.provenance.sourceEventId)
            Files.writeString(output, codec.encode(SyncRecord(event, origin, setOf(source))))
        } finally {
            driver.close()
        }
    }

    private fun verify(recordPath: Path, person: PersonId, publicKey: String) {
        val record = codec.decode(Files.readString(recordPath))
        val event = record.event
        val key = ActorSigningKeyRecord(SubjectRef.Person(person), "p08-smoke-key", publicKey.trim())
        check(record.origin == origin && record.parents == setOf(event.provenance.sourceEventId))
        repeat(2) { MembershipAcceptanceEvidence.verify(event, origin, scope, key) }
        val missingSignature = event.copy(signature = null)
        check(runCatching {
            MembershipAcceptanceEvidence.verify(missingSignature, origin, scope, key)
        }.exceptionOrNull() is IllegalArgumentException)
        check(runCatching {
            MembershipAcceptanceEvidence.verify(event, origin, Context("unrelated-scope"), key)
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
