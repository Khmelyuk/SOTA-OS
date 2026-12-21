package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import sotaos.application.ports.Clock
import sotaos.application.ports.IdGenerator
import sotaos.application.services.ActionNotAuthorizedException
import sotaos.application.services.AuthorityService
import sotaos.application.services.MemoryService
import sotaos.application.services.MissionActionService
import sotaos.domain.agency.Mission
import sotaos.domain.agency.Outcome
import sotaos.domain.memory.Experience
import sotaos.domain.memory.Knowledge
import sotaos.domain.memory.KnowledgeStatus
import sotaos.domain.relation.Authority
import sotaos.domain.relation.AuthorityBasis
import sotaos.domain.shared.*
import sotaos.persistence.SqlDelightRepositories
import sotaos.security.NoAgentActionRule
import sotaos.security.RightsConstraintDecorator
import java.util.UUID

class KnowledgeReusePilotTest : FunSpec({
    test("same synthetic input: approved knowledge reduces omissions in the next mission from one to zero") {
        ReusePilot().use { p ->
            val a = p.learn()
            a.sourceMission.id shouldNotBe a.controlMission.id
            a.baselineMissing shouldBe 1
            val validated = p.approve(a.candidate)
            val pin = KnowledgeSelection(validated.id, validated.version)
            p.reopen()

            val missionB = p.mission("Mission B: repeat inventory with the approved checklist")
            val mandateB = p.mandate(missionB)
            missionB.id shouldNotBe a.sourceMission.id
            mandateB.id shouldNotBe a.sourceAuthority.id
            val selected = p.select(pin)
            val decisionB = p.decide(missionB, mandateB)
            val actionB = p.actions().execute(p.operator, decisionB)
            val improved = p.omissions(selected.statement.split(',').toSet())
            improved shouldBe 0
            val result = p.actions().recordResult(
                p.operator, actionB, Outcome.SUCCESS, "Synthetic inventory: missed=$improved"
            )
            result.action shouldBe actionB.id
            actionB.decision shouldBe decisionB.id
            actionB.authority shouldBe mandateB.id
            selected.derivedFromExperience shouldBe listOf(a.experience.id)
            p.reopen()
            p.repos.knowledge.findById(pin.id) shouldBe selected
            p.repos.decisions.findById(decisionB.id) shouldBe decisionB
            p.f.count("result") shouldBe 3L
            // The association is a fixture assertion; Decision itself does NOT persist the Knowledge selection.
        }
    }

    test("the read check does not substitute a new candidate or a different requested version") {
        ReusePilot().use { p ->
            val a = p.learn()
            shouldThrow<IllegalArgumentException> { p.select(KnowledgeSelection(a.candidate.id, 1)) }
            val valid = p.approve(a.candidate)
            val next = p.memory().reviseKnowledge(
                p.operator, valid, a.experience, "index,manifest,log,notes", "New requirement under review"
            )
            p.reopen()
            p.select(KnowledgeSelection(valid.id, 1)) shouldBe valid
            shouldThrow<IllegalArgumentException> { p.select(KnowledgeSelection(valid.id, 2)) }
            shouldThrow<IllegalArgumentException> { p.select(KnowledgeSelection(next.id, 2)) }
            shouldThrow<IllegalArgumentException> {
                p.select(KnowledgeSelection(valid.id, 1), Context("unrelated-domain"))
            }
            p.memory().deprecate(p.operator, valid, "This checklist is no longer current")
            p.reopen()
            shouldThrow<IllegalArgumentException> { p.select(KnowledgeSelection(valid.id, 1)) }
            p.repos.knowledge.findById(next.id)?.status shouldBe KnowledgeStatus.CANDIDATE
        }
    }

    test("validated knowledge grants no authority and cannot rescue a revoked Mission B mandate") {
        ReusePilot().use { p ->
            val a = p.learn()
            val valid = p.approve(a.candidate)
            p.select(KnowledgeSelection(valid.id, valid.version)) shouldBe valid
            val b = p.mission("Mission B: separate authority is required")
            val before = p.counts()
            shouldThrow<ActionNotAuthorizedException> {
                p.actions().decide(p.operator, p.f.actor, b.id, AuthorityId("unissued"), "inspect", emptyList())
            }
            shouldThrow<ActionNotAuthorizedException> { p.decide(b, a.sourceAuthority) }
            p.counts() shouldBe before
            val mandate = p.mandate(b)
            val queued = p.decide(b, mandate)
            p.authorities().revoke(p.coreInvocation, mandate, "fixture: revoked before effect")
            p.reopen()
            val afterRevocation = p.counts()
            shouldThrow<ActionNotAuthorizedException> { p.actions().execute(p.operator, queued) }
            p.counts() shouldBe afterRevocation
        }
    }
})

internal data class KnowledgeSelection(val id: KnowledgeId, val version: Int)

internal data class LearningEvidence(
    val sourceMission: Mission,
    val sourceAuthority: Authority,
    val experience: Experience,
    val candidate: Knowledge,
    val controlMission: Mission,
    val baselineMissing: Int
)

internal class ReusePilot : AutoCloseable {
    val f = SignedActionFixture()
    private val core = SubjectRef.Core(CoreId("core"))
    val coreInvocation = ProtocolInvocation(core, "Test-only bounded mandate", f.context)
    val operator = ProtocolInvocation(f.actor, "Inspect the synthetic document bundle", f.context)
    val reviewer = SubjectRef.Person(PersonId("reviewer"))
    private val rights = RightsConstraintDecorator(listOf(NoAgentActionRule))
    private val clock = Clock { f.now }
    private val ids = IdGenerator { UUID.randomUUID().toString() }
    private val expectedItems = setOf("index", "manifest", "log")
    val repos: SqlDelightRepositories get() = f.repos

    init {
        repos.persons.save(sotaos.domain.identity.Person(reviewer.id, emptyList(), f.now))
    }

    fun reopen() = f.reopen()
    fun counts() = listOf(f.count("decision"), f.count("action"), f.count("result"), f.count("event"))
    fun authorities() = AuthorityService(repos.authorities, clock, ids, rights)

    fun actions() = MissionActionService(
        repos.missions, repos.decisions, repos.actions, repos.results, repos.authorities, repos.events,
        authorities()::isValid, rights, clock, ids
    )

    fun memory() = MemoryService(repos.experiences, repos.knowledge, clock, ids, rights, repos.events)
    fun mission(intent: String) = actions().formMission(coreInvocation, core, intent, Mode.CREATION)

    fun mandate(mission: Mission) = authorities().grant(
        coreInvocation, core, f.actor, Scope(setOf("inspect")), f.context.copy(mission = mission.id),
        AuthorityBasis(note = "Synthetic locally provisioned mandate, not Genesis"),
        Validity(f.now.minusSeconds(1), f.now.plusSeconds(300)), core
    )

    fun decide(mission: Mission, authority: Authority) = actions().decide(
        operator, f.actor, mission.id, authority.id, "inspect", emptyList()
    )

    fun omissions(checked: Set<String>): Int = (expectedItems - checked).size

    fun learn(reusable: Boolean = false): LearningEvidence {
        val a = mission("Mission A: identify a missing inventory check")
        val operation = if (reusable) "learn" else "inspect"
        val authorityA = if (reusable) {
            authorities().grant(coreInvocation, core, f.actor, Scope(setOf("learn")), f.context,
                AuthorityBasis(note = "Domain-level learning only, not permission to inspect"),
                Validity(f.now.minusSeconds(1), f.now.plusSeconds(300)), core)
        } else {
            mandate(a)
        }
        f.key()
        val recorder = f.runtime()
        val decisionA = recorder.decide(operator, f.actor, a.id, authorityA.id, operation, emptyList())
        val actionA = recorder.execute(operator, decisionA)
        val rawRoutine = setOf("index", "log")
        val missed = omissions(rawRoutine)
        val resultA = recorder.recordResult(operator, actionA, Outcome.PARTIAL, "Synthetic inventory: missed=$missed")
        resultA.action shouldBe actionA.id
        val sources = f.journal.records().map { it.event }
        sources.map { it.type } shouldBe listOf("ACTION_EXECUTED", "RESULT_RECORDED")
        sources.last().resultRef shouldBe resultA.id.value
        val experience = memory().createExperience(
            operator, sources, "Missed manifest; add it to the inspection order", "Synthetic inventory"
        )
        experience.outcome shouldBe resultA.id.value
        val candidate = memory().proposeKnowledgeCandidate(operator, experience, "index,manifest,log")
        val control = mission("Control: repeat inventory using the old routine")
        val controlAction = actions().execute(operator, decide(control, mandate(control)))
        val baseline = omissions(rawRoutine)
        actions().recordResult(operator, controlAction, Outcome.PARTIAL, "Synthetic inventory: missed=$baseline")
        return LearningEvidence(a, authorityA, experience, candidate, control, baseline)
    }

    fun approve(k: Knowledge): Knowledge = memory().validateKnowledge(
        ProtocolInvocation(reviewer, "Fixture independent local validation", k.context), k, reviewer
    )

    // Deliberately a test-only adapter, not a new SOTA runtime security or admission rule.
    fun select(pin: KnowledgeSelection, context: Context = f.context): Knowledge {
        val current = requireNotNull(repos.knowledge.findById(pin.id))
        require(current.version == pin.version && current.status == KnowledgeStatus.VALIDATED)
        require(current.context.domain == context.domain)
        return current
    }

    override fun close() = f.close()
}
