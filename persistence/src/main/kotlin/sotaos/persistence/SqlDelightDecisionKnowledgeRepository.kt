package sotaos.persistence

import app.cash.sqldelight.db.SqlDriver
import sotaos.application.services.DecisionKnowledgeBinding
import sotaos.application.services.DecisionKnowledgeRepository
import sotaos.domain.shared.DecisionId
import sotaos.domain.shared.EventId
import sotaos.domain.shared.KnowledgeId
import sotaos.persistence.db.SotaOsDatabase

class SqlDelightDecisionKnowledgeRepository(database: SotaOsDatabase) : DecisionKnowledgeRepository {
    private val queries = database.schemaQueries

    override fun insert(binding: DecisionKnowledgeBinding) {
        queries.insertDecisionKnowledge(binding.decision.value, binding.knowledge.value,
            binding.version.toLong(), binding.validation.value)
    }

    override fun find(decision: DecisionId): DecisionKnowledgeBinding? =
        queries.selectDecisionKnowledge(decision.value).executeAsOneOrNull()?.let {
            DecisionKnowledgeBinding(DecisionId(it.decision_id), KnowledgeId(it.knowledge_id),
                Math.toIntExact(it.knowledge_version), EventId(it.validation_event_id))
        }
}

internal fun decisionKnowledgeMigrationPlan(): StoreMigrationPlan = StoreMigrationPlan(
    afterStep = mapOf(1L to {}), // No Knowledge link can be inferred for an old Decision.
    installCurrent = { driver ->
        installBaselineRuntimeSchema(driver)
        installDecisionKnowledgeGuards(driver)
    },
    validateCurrent = { driver ->
        // Check the expected target shape without writing or backfilling a Decision.
        SotaOsDatabase(driver).schemaQueries.selectDecisionKnowledge("").executeAsOneOrNull()
    }
)

private fun installDecisionKnowledgeGuards(driver: SqlDriver) {
    for (verb in listOf("UPDATE", "DELETE")) {
        driver.execute(null, """
            CREATE TRIGGER IF NOT EXISTS decision_knowledge_no_$verb
            BEFORE $verb ON decision_knowledge
            BEGIN SELECT RAISE(ABORT, 'decision knowledge history is immutable'); END
        """.trimIndent(), 0)
    }
    driver.execute(null, """
        CREATE TRIGGER IF NOT EXISTS decision_knowledge_no_replace
        BEFORE INSERT ON decision_knowledge
        WHEN EXISTS(SELECT 1 FROM decision_knowledge WHERE decision_id = NEW.decision_id)
        BEGIN SELECT RAISE(ABORT, 'decision knowledge history is immutable'); END
    """.trimIndent(), 0)
}
