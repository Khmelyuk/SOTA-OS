package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.api.exit.P10Runtime
import sotaos.application.ports.Clock
import sotaos.application.ports.ExitStage
import sotaos.application.ports.IdGenerator
import sotaos.application.services.AuthorityLineage
import sotaos.domain.shared.*
import java.util.UUID

class ParticipationReadmissionTest : FunSpec({
    test("fresh admission preserves Person and exit history without restoring the withdrawn Core grant") {
        AdmissionFixture().use { f ->
            val creds = f.credentials
            val invitation = f.issue()
            val first = f.accept(f.runtime(), invitation)
            val oldGrant = f.repos.authorities.save(f.root.copy(
                id = AuthorityId("old-participant-grant"),
                subject = SubjectRef.Person(f.invitee),
                scope = Scope(setOf("review-fixture"))
            ))
            AuthorityLineage(f.repos.authorities).isValid(oldGrant, oldGrant.scope, creds.now) shouldBe true
            val invocation = ProtocolInvocation(SubjectRef.Person(f.invitee), "Leave the test Core", f.context)
            fun exitRuntime() = P10Runtime(
                creds.store, Clock { creds.now }, IdGenerator { UUID.randomUUID().toString() }
            )
            val exit = exitRuntime().service
            val id = exit.requestExit(invocation, f.core).id
            exit.revokeActiveDelegations(invocation, id)
            exit.closeRelations(invocation, id)
            exit.settleObligations(invocation, id)
            val archive = exit.exportPortableData(invocation, id)
            exit.terminateParticipation(invocation, id, archive.sha256)

            creds.reopen()
            creds.now = creds.now.plusSeconds(1)
            f.repos.memberships.findActiveFor(f.invitee, f.collective) shouldBe null
            shouldThrow<IllegalArgumentException> { f.accept(f.runtime(), invitation) }

            val newInvitation = f.issue()
            (newInvitation.auditEvent != invitation.auditEvent) shouldBe true
            f.repos.memberships.findActiveFor(f.invitee, f.collective) shouldBe null
            creds.reopen()
            val second = f.accept(f.runtime(), newInvitation)
            second.subject shouldBe first.subject
            second.start.isAfter(first.start) shouldBe true

            creds.reopen()
            val status = exitRuntime().status(invocation, f.core)
            status.membershipActive shouldBe true
            val completed = status.history.single()
            completed.process.id shouldBe id
            completed.process.stage shouldBe ExitStage.COMPLETED
            completed.archiveSha256 shouldBe archive.sha256
            f.repos.authorities.findById(oldGrant.id)?.state shouldBe LifecycleState.REVOKED
            f.count("authority") shouldBe 2L // The representative's grant and the withdrawn grant, nothing new.
            f.root.state shouldBe LifecycleState.ACTIVE
            AuthorityLineage(f.repos.authorities).isValid(oldGrant, oldGrant.scope, creds.now) shouldBe false
        }
    }
})
