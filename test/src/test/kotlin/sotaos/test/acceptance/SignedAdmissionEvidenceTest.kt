package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.api.collective.MembershipAcceptanceEvidence
import sotaos.api.collective.P08AdmissionRuntime
import sotaos.application.ports.ActorSigningKeyRecord
import sotaos.application.ports.Clock
import sotaos.application.ports.IdGenerator
import sotaos.domain.shared.Context
import sotaos.domain.shared.LifecycleState
import sotaos.domain.shared.SotaId
import sotaos.domain.shared.SubjectRef
import sotaos.domain.sync.SyncRecord
import sotaos.protocol.JsonSyncRecordCodec
import sotaos.security.Ed25519EventSigner
import sotaos.security.SyncRecordIntegrity
import java.util.UUID

class SignedAdmissionEvidenceTest : FunSpec({
    test("verified source acceptance is evidence, not a substitute for recipient admission") {
        AdmissionFixture().use { source ->
            AdmissionFixture().use { receiver ->
                val signer = Ed25519EventSigner.generate()
                val key = source.registerKey(signer)
                val invitation = source.issue()
                source.accept(source.signed(signer), invitation).state shouldBe LifecycleState.ACTIVE
                source.credentials.reopen()
                val original = source.repos.events.findByActor(key.actor).single()
                original.provenance.sourceEventId shouldBe invitation.auditEvent
                val invitationHash = source.repos.events.findById(invitation.auditEvent)?.contentHash
                original.payload["invitationContentHash"] shouldBe invitationHash
                val wire = SyncRecord(original, source.credentials.unit, setOf(invitation.auditEvent))
                val codec = JsonSyncRecordCodec()
                val received = codec.decode(codec.encode(wire)).event
                val tables = listOf("membership", "authority", "consent", "event", "sync_journal")
                val before = tables.map(receiver::count)
                repeat(2) {
                    MembershipAcceptanceEvidence.verify(received, source.credentials.unit, source.context, key)
                }
                shouldThrow<IllegalArgumentException> { receiver.accept(receiver.runtime(), invitation) }
                tables.map(receiver::count) shouldBe before
                receiver.repos.memberships.findActiveFor(receiver.invitee, receiver.collective) shouldBe null
                val local = receiver.issue()
                receiver.repos.memberships.findActiveFor(receiver.invitee, receiver.collective) shouldBe null
                receiver.accept(receiver.runtime(), local).state shouldBe LifecycleState.ACTIVE
                receiver.count("authority") shouldBe before[1]
                receiver.count("consent") shouldBe before[2]
                receiver.count("sync_journal") shouldBe before[4]
                shouldThrow<IllegalArgumentException> { SyncRecordIntegrity(codec).check(wire) }
            }
        }
    }

    test("missing or mismatched actor key rolls back membership and audit together") {
        AdmissionFixture().use { f ->
            val signer = Ed25519EventSigner.generate()
            val invitation = f.issue()
            shouldThrow<IllegalArgumentException> { f.accept(f.signed(signer), invitation) }
            f.registerKey(signer)
            shouldThrow<IllegalArgumentException> { f.accept(f.signed(Ed25519EventSigner.generate()), invitation) }
            f.repos.memberships.findRecord(invitation.membership) shouldBe invitation.membership
            f.count("event") shouldBe 1L
            f.credentials.reopen()
            f.accept(f.signed(signer), invitation).state shouldBe LifecycleState.ACTIVE
        }
    }

    test("failed signed audit insert leaves pending invitation and fresh retry succeeds") {
        AdmissionFixture().use { f ->
            val signer = Ed25519EventSigner.generate()
            f.registerKey(signer)
            val invitation = f.issue()
            f.credentials.driver.execute(null, "CREATE TRIGGER reject_accept BEFORE INSERT ON event " +
                "WHEN NEW.type = 'MEMBERSHIP_ACCEPTED' BEGIN SELECT RAISE(ABORT, 'test'); END", 0)
            shouldThrow<Exception> { f.accept(f.signed(signer), invitation) }
            f.repos.memberships.findRecord(invitation.membership) shouldBe invitation.membership
            f.count("event") shouldBe 1L
            f.credentials.driver.execute(null, "DROP TRIGGER reject_accept", 0)
            f.credentials.reopen()
            f.accept(f.signed(signer), invitation).state shouldBe LifecycleState.ACTIVE
        }
    }

    test("evidence verifies exact invitation digest and rejects changed data or untrusted key") {
        AdmissionFixture().use { f ->
            val signer = Ed25519EventSigner.generate()
            val key = f.registerKey(signer)
            f.accept(f.signed(signer), f.issue())
            val event = f.repos.events.findByActor(key.actor).single()
            for (changed in listOf(event.copy(signature = null),
                event.copy(payload = event.payload + ("invitationContentHash" to "1".repeat(64))),
                event.copy(payload = event.payload + ("purpose" to "altered")))) {
                shouldThrow<IllegalArgumentException> {
                    MembershipAcceptanceEvidence.verify(changed, f.credentials.unit, f.context, key)
                }
            }
            shouldThrow<IllegalArgumentException> {
                MembershipAcceptanceEvidence.verify(event, SotaId("other"), f.context, key)
            }
            shouldThrow<IllegalArgumentException> {
                MembershipAcceptanceEvidence.verify(event, f.credentials.unit, Context("other"), key)
            }
            shouldThrow<IllegalArgumentException> {
                MembershipAcceptanceEvidence.verify(event, f.credentials.unit, f.context,
                    key.copy(publicKeyBase64 = Ed25519EventSigner.generate().publicKeyEncoded()))
            }
        }
    }
})

private fun AdmissionFixture.registerKey(signer: Ed25519EventSigner): ActorSigningKeyRecord =
    repos.actorSigningKeys.save(ActorSigningKeyRecord(SubjectRef.Person(invitee), "acceptance-test-key",
        signer.publicKeyEncoded()), credentials.now)

private fun AdmissionFixture.signed(signer: Ed25519EventSigner): P08AdmissionRuntime =
    P08AdmissionRuntime(credentials.store, credentials.unit, context, Clock { credentials.now },
        IdGenerator { UUID.randomUUID().toString() }, acceptanceSigner = { signer })
