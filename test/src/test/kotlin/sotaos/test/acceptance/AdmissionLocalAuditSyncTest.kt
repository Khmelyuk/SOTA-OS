package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.api.collective.P08AdmissionRuntime
import sotaos.api.sync.P09Runtime
import sotaos.application.ports.*
import sotaos.application.sync.*
import sotaos.domain.relation.Authority
import sotaos.domain.relation.AuthorityBasis
import sotaos.domain.shared.*
import sotaos.security.Ed25519EventSigner
import sotaos.security.LocalSyncIdentity
import java.io.IOException
import java.util.UUID

class AdmissionLocalAuditSyncTest : FunSpec({
    listOf(false, true).forEach { signed ->
        test("P09 skips only valid local P08 audit, signed=$signed, without rewriting rows") {
            AdmissionFixture().use { f ->
                f.sync()
                val signer = Ed25519EventSigner.generate()
                val actor = SubjectRef.Person(f.invitee)
                f.repos.actorSigningKeys.save(ActorSigningKeyRecord(actor, "acceptance", signer.publicKeyEncoded()),
                    f.credentials.now)
                val p08 = if (signed) P08AdmissionRuntime(f.credentials.store, f.credentials.unit, f.context,
                    Clock { f.credentials.now }, IdGenerator { UUID.randomUUID().toString() },
                    acceptanceSigner = { signer }) else f.runtime()
                val invitation = f.issue()
                f.accept(p08, invitation).state shouldBe LifecycleState.ACTIVE
                val before = f.repos.events.findByActor(actor).single()
                val parent = f.repos.events.findById(invitation.auditEvent)
                val tableCounts = listOf("membership", "authority", "event", "sync_journal", "verified_sync_record")
                val baseline = tableCounts.map(f::count)
                f.credentials.reopen()
                val afterRestart = f.p09()
                repeat(2) {
                    shouldThrow<IOException> {
                        afterRestart.synchronize(auditPeer, transport { request ->
                            request.batch.records.size shouldBe 0
                            throw IOException("No mutation before transport completes")
                        })
                    }
                }
                tableCounts.map(f::count) shouldBe baseline
                f.repos.events.findById(before.id) shouldBe before
                f.repos.events.findById(invitation.auditEvent) shouldBe parent
            }
        }
    }
    listOf("MEMBERSHIP_INVITED", "UNKNOWN_LOCAL_EVENT").forEach { type ->
        test("P09 still denies unclassified audit or other unsigned records: $type") {
            AdmissionFixture().use { f ->
                val p09 = f.sync()
                val invitation = f.issue()
                val original = requireNotNull(f.repos.events.findById(invitation.auditEvent))
                val bad = original.copy(id = EventId("bad-local"), type = type,
                    payload = original.payload + ("unexpectedField" to "not approved"))
                f.repos.events.append(bad)
                var called = false
                shouldThrow<IllegalArgumentException> {
                    p09.synchronize(auditPeer, transport {
                        called = true
                        error("Must not reach transport")
                    })
                }
                called shouldBe false
                f.count("sync_journal") shouldBe 0L
                f.repos.events.findById(bad.id) shouldBe bad
            }
        }
    }
})

private val auditPeer = SotaId("audit-peer")

private fun AdmissionFixture.p09() = P09Runtime(credentials.store,
    LocalSyncIdentity(credentials.unit, setOf(SubjectRef.Person(invitee))), context,
    Clock { credentials.now }, IdGenerator { UUID.randomUUID().toString() })

private fun AdmissionFixture.sync(): P09Runtime {
    val p09 = p09()
    val auth = AuthorityId("audit-peer-enrollment")
    val actor = SubjectRef.Person(credentials.person)
    val collective = SubjectRef.Core(core)
    repos.authorities.save(Authority(auth, collective, actor,
        Scope(setOf("peer.enroll"), setOf("peer:${auditPeer.value}")), context,
        AuthorityBasis(note = "Explicit test fixture"), Validity(credentials.now.minusSeconds(1), null),
        collective, LifecycleState.ACTIVE))
    val peerActor = SubjectRef.Person(PersonId("peer-author"))
    p09.peerProvisioning.enroll(ProtocolInvocation(actor, "Authorize fixture peer", context), auth,
        PeerTrustPolicy(auditPeer, setOf(peerActor), setOf(context), SyncDirection.entries.toSet(),
            setOf(auditPeer), setOf(credentials.unit)))
    return p09
}

private fun transport(block: (SyncRequest) -> SyncResponse): SyncTransport = object : SyncTransport {
    override fun exchange(peer: SotaId, request: SyncRequest): SyncResponse = block(request)
}
