package sotaos.api.cli

import kotlinx.serialization.json.JsonPrimitive
import sotaos.application.ports.ExitObligation
import sotaos.domain.shared.*
import sotaos.persistence.LocalPassphraseAuthenticationProvider
import sotaos.persistence.SqlDelightRepositories
import java.nio.file.Files

internal fun runExitObligations(arguments: Arguments) {
    validateExitObligations(arguments)
    val core = CoreId(arguments.options.getValue("core"))
    withStore(arguments.databasePath) { store, _ ->
        val session = authenticateIn(SqlDelightRepositories(store.database),
            SotaId(arguments.options["unit"] ?: LOCAL_SOTA_UNIT),
            arguments.options["provider"] ?: LocalPassphraseAuthenticationProvider.PROVIDER_ID,
            arguments.options.getValue("handle"))
        val actor = SubjectRef.Person(session.person)
        val invocation = ProtocolInvocation(actor, "Перегляд власних зобов’язань",
            Context("core-exit", description = "core:${core.value}"))
        val runtime = exitRuntime(arguments, store, actor)
        val obligations = store.withLocalAccess { runtime.obligations(invocation, core) }
        println(formatExitObligations(core, obligations))
    }
}

internal fun validateExitObligations(arguments: Arguments) {
    require(arguments.options.keys.all { it in setOf("handle", "core", "unit", "provider") }) {
        "exit obligations accepts only --handle, --core, --unit, --provider and --db."
    }
    require(!arguments.options["handle"].isNullOrBlank() && !arguments.options["core"].isNullOrBlank()) {
        "Use exit obligations --handle HANDLE --core CORE_ID --db PATH."
    }
    val path = requireNotNull(arguments.databasePath) { "exit obligations requires an explicit existing --db path." }
    require(Files.isRegularFile(path) && Files.size(path) > 0) { "exit obligations requires an existing database." }
}

internal fun formatExitObligations(core: CoreId, obligations: List<ExitObligation>): String = buildString {
    appendLine("Core: ${JsonPrimitive(core.value)}")
    if (obligations.isEmpty()) appendLine("Записів про власні зобов’язання в цьому Core немає.")
    obligations.forEach { obligation ->
        appendLine("Obligation: ${JsonPrimitive(obligation.id)}; state: ${obligation.state}")
        appendLine("Опис: ${JsonPrimitive(obligation.description)}")
        obligation.resolution?.let { appendLine("Запис про збереження або виконання: ${JsonPrimitive(it)}") }
    }
    append("Поточний локальний облік; архів виходу залишається історичним знімком. ")
    append("Зобов’язання та стан виходу не змінено.")
}
