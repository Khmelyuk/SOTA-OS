package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.api.exit.P10Runtime
import sotaos.api.exit.SignedP10Runtime
import sotaos.application.ports.*
import sotaos.domain.shared.*
import sotaos.security.Ed25519EventSigner
import sotaos.security.LocalSyncIdentity
import java.nio.file.Files
import java.util.UUID

class ExitObligationsTest : FunSpec({
    test("own obligations are sorted and readable before exit without creating history") {
        ExitFixture().use { f ->
            for (id in listOf("z-duty", "a-duty")) {
                f.inventory.addObligation(ExitObligation(id, f.target, "Outstanding $id", ObligationState.OPEN))
            }
            f.reopen()
            val before = Files.readAllBytes(f.path).toList()
            repeat(2) {
                val obligations = f.runtime.obligations(f.invocation, f.core)
                obligations.map { it.id } shouldBe listOf("a-duty", "obligation-chosen", "z-duty")
                obligations.all { it.target == f.target && it.state == ObligationState.OPEN } shouldBe true
            }
            f.exits.findByTarget(f.target) shouldBe emptyList()
            Files.readAllBytes(f.path).toList() shouldBe before
        }
    }
    test("current fulfillment after exit is visible after restart without rewriting the frozen archive") {
        ExitFixture().use { f ->
            val id = f.prepare()
            val document = f.runtime.service.exportPortableData(f.invocation, id)
            f.runtime.service.terminateParticipation(f.invocation, id, document.sha256)
            f.reopen()
            val retained = Files.readAllBytes(f.path).toList()
            f.runtime.obligations(f.invocation, f.core).single().state shouldBe ObligationState.RETAINED
            f.runtime.obligations(f.invocation, f.core).single().resolution shouldBe f.invocation.purpose
            Files.readAllBytes(f.path).toList() shouldBe retained
            val operator = f.invocation.copy(actor = SubjectRef.Person(PersonId("operator")))
            val authority = f.authority(f.core).copy(id = AuthorityId("settlement-authority"), subject = operator.actor,
                context = requireNotNull(operator.context),
                scope = Scope(setOf("exit.settle"), setOf("core:${f.core.value}", "obligation:obligation-chosen")))
            f.repos.authorities.save(authority)
            f.runtime.governance.fulfillObligation(operator, f.target,
                "obligation-chosen", "evidence-ref", authority.id)
            f.reopen()
            val fulfilled = Files.readAllBytes(f.path).toList()
            repeat(2) {
                f.runtime.obligations(f.invocation, f.core).single().state shouldBe ObligationState.FULFILLED
                f.runtime.obligations(f.invocation, f.core).single().resolution shouldBe "evidence-ref"
            }
            f.exits.export(id) shouldBe document
            f.exits.find(id)?.stage shouldBe ExitStage.COMPLETED
            f.scope.hasMembership(f.target) shouldBe false
            f.runtime.obligations(f.invocation, f.other).single().state shouldBe ObligationState.OPEN
            Files.readAllBytes(f.path).toList() shouldBe fulfilled
        }
    }
    test("obligations are isolated by both authenticated Person and selected Core") {
        ExitFixture().use { f ->
            val before = Files.readAllBytes(f.path).toList()
            f.runtime.obligations(f.invocation, f.core).map { it.id } shouldBe listOf("obligation-chosen")
            f.runtime.obligations(f.invocation, f.other).map { it.id } shouldBe listOf("obligation-other")
            val stranger = f.invocation.copy(actor = SubjectRef.Person(PersonId("stranger")))
            f.runtime.obligations(stranger, f.core) shouldBe emptyList()
            f.runtime.obligations(f.invocation, CoreId("unknown")) shouldBe emptyList()
            Files.readAllBytes(f.path).toList() shouldBe before
        }
    }
    test("current scoped read policy applies after completion and non-Person actors are denied") {
        ExitFixture().use { f ->
            val id = f.prepare()
            val document = f.runtime.service.exportPortableData(f.invocation, id)
            f.runtime.service.terminateParticipation(f.invocation, id, document.sha256)
            val before = Files.readAllBytes(f.path).toList()
            val denied = P10Runtime(f.store, Clock { f.now }, IdGenerator { error("No new IDs") },
                RightsConstraint {
                    it.operation shouldBe "obligations"
                    it.scope shouldBe Scope(setOf("obligations"), setOf("core:${f.core.value}"))
                    throw RightsConstraintViolation("DENY", "test read policy")
                })
            shouldThrow<RightsConstraintViolation> { denied.obligations(f.invocation, f.core) }
            for (actor in listOf(SubjectRef.Core(f.core), SubjectRef.Sota(SotaId("unit")),
                SubjectRef.Agent(AgentId("tool")))) {
                shouldThrow<IllegalArgumentException> {
                    f.runtime.obligations(f.invocation.copy(actor = actor), f.core)
                }
            }
            Files.readAllBytes(f.path).toList() shouldBe before
        }
    }
    test("retired signing key does not block own inventory or introduce unsigned history") {
        ExitFixture().use { f ->
            val signer = Ed25519EventSigner.generate()
            f.repos.actorSigningKeys.save(ActorSigningKeyRecord(f.invocation.actor, "obligations-key",
                signer.publicKeyEncoded()), f.now)
            val signed = SignedP10Runtime(f.store, LocalSyncIdentity(SotaId("source"), setOf(f.invocation.actor)),
                Context("governance"), Clock { f.now }, IdGenerator { UUID.randomUUID().toString() }, { signer })
            val id = signed.exit.service.requestExit(f.invocation, f.core).id
            f.repos.actorSigningKeys.revoke(f.invocation.actor, "obligations-key", f.now.plusSeconds(1))
            f.reopen()
            val before = Files.readAllBytes(f.path).toList()
            f.runtime.obligations(f.invocation, f.core).single().state shouldBe ObligationState.OPEN
            f.exits.transitions(id).size shouldBe 1
            Files.readAllBytes(f.path).toList() shouldBe before
        }
    }
})
