package sotaos.test.acceptance

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import sotaos.application.ports.Clock
import sotaos.application.services.ActionNotAuthorizedException
import sotaos.application.services.DecisionKnowledgeService
import sotaos.application.services.SelectedKnowledge
import sotaos.domain.memory.Knowledge
import sotaos.domain.memory.KnowledgeStatus
import sotaos.persistence.SqlDelightDecisionKnowledgeRepository
import sotaos.security.NoAgentActionRule
import sotaos.security.RightsConstraintDecorator

class DecisionKnowledgeIntegrationTest : FunSpec({
    test("local app path persists the exact validated version without backfilling or inheriting authority") {
        ReusePilot().use { p ->
            val a = p.learn(reusable = true)
            val v1 = p.approve(a.candidate)
            val b = p.mission("Reuse local validated knowledge")
            val authority = p.mandate(b)
            val earlier = p.decide(b, authority)
            val selected = p.validationOf(v1)
            val operations = p.knowledgeDecisions()
            val unchanged = p.counts()
            shouldThrow<ActionNotAuthorizedException> {
                operations.decide(p.operator, b.id, a.sourceAuthority.id, "inspect", emptyList(), selected)
            }
            shouldThrow<IllegalArgumentException> {
                operations.decide(p.operator, b.id, authority.id, "inspect", emptyList(), selected.copy(version = 2))
            }
            p.counts() shouldBe unchanged
            val d = operations.decide(p.operator, b.id, authority.id, "inspect", emptyList(), selected)

            val v2 = p.memory().reviseKnowledge(p.operator, v1, a.experience, "Check additional data", "Improvement")
            p.approve(v2)
            p.memory().deprecate(p.operator, v1, "Use newer material for future decisions")
            p.reopen()
            val bindings = SqlDelightDecisionKnowledgeRepository(p.f.store.database)
            bindings.find(earlier.id) shouldBe null
            val saved = requireNotNull(bindings.find(d.id))
            saved.knowledge shouldBe v1.id
            saved.validation shouldBe selected.validation
            saved.version shouldBe 1
            p.repos.knowledge.findById(saved.knowledge)?.status shouldBe KnowledgeStatus.DEPRECATED
            val before = p.counts()
            shouldThrow<IllegalArgumentException> {
                p.knowledgeDecisions().decide(p.operator, b.id, authority.id, "inspect", emptyList(), selected)
            }
            p.counts() shouldBe before
            shouldThrow<Exception> {
                val sql = "INSERT OR REPLACE INTO decision_knowledge SELECT * FROM decision_knowledge"
                p.f.driver.execute(null, sql, 0)
            }
            p.authorities().revoke(p.coreInvocation, authority, "Only mandate B was revoked")
            val revoked = p.counts()
            shouldThrow<ActionNotAuthorizedException> { p.actions().execute(p.operator, d) }
            p.counts() shouldBe revoked
            p.f.count("sync_journal") shouldBe 2L
        }
    }

    test("SQLite rejects history writes atomically and the schema survives") {
        ReusePilot().use { p ->
            val a = p.learn(reusable = true)
            val v1 = p.approve(a.candidate)
            val b = p.mission("Atomic provenance")
            val authority = p.mandate(b)
            val before = p.counts()
            p.f.driver.execute(null, """
                CREATE TRIGGER test_history_failure BEFORE INSERT ON decision_knowledge
                BEGIN SELECT RAISE(ABORT, 'injected history write failure'); END
            """.trimIndent(), 0)
            val selection = p.validationOf(v1)
            val e = shouldThrow<Exception> {
                p.knowledgeDecisions().decide(p.operator, b.id, authority.id, "inspect", emptyList(), selection)
            }
            check(e.message.orEmpty().contains("injected history write failure"))
            p.reopen()
            p.counts() shouldBe before
            p.f.count("decision_knowledge") shouldBe 0L
            p.f.driver.execute(null, "DROP TRIGGER test_history_failure", 0)
            p.knowledgeDecisions().decide(p.operator, b.id, authority.id, "inspect", emptyList(), p.validationOf(v1))
            p.f.count("decision_knowledge") shouldBe 1L
        }
    }
})

private fun ReusePilot.validationOf(value: Knowledge): SelectedKnowledge {
    val event = repos.events.findByActor(reviewer).single {
        it.type == "LOCAL_KNOWLEDGE_VALIDATED" && it.payload["entityId"] == value.id.value
    }
    return SelectedKnowledge(value.id, value.version, event.id)
}

private fun ReusePilot.knowledgeDecisions() = DecisionKnowledgeService(
    actions(), repos.authorities, repos.knowledge, repos.events,
    SqlDelightDecisionKnowledgeRepository(f.store.database),
    RightsConstraintDecorator(listOf(NoAgentActionRule)), Clock { f.now }
)
