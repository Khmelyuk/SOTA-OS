package sotaos.api.cli

import sotaos.application.ports.*
import sotaos.domain.shared.*
import sotaos.persistence.LocalPassphraseAuthenticationProvider
import sotaos.persistence.SqlDelightRepositories
import java.nio.file.Path

internal fun runExitCommand(arguments: Arguments) {
    when (arguments.subcommand) {
        "obligations" -> runExitObligations(arguments)
        "verify" -> runExitVerify(arguments)
        "archive" -> runExitArchive(arguments)
        "status" -> runExitStatus(arguments)
        "leave" -> runExitLeave(arguments)
        else -> error("Use exit leave, exit status, exit obligations, exit archive or exit verify; see help.")
    }
}

private fun runExitLeave(arguments: Arguments) {
    validateExitSigning(arguments)
    val handle = requireNotNull(arguments.options["handle"])
    val core = CoreId(requireNotNull(arguments.options["core"]))
    val destination = Path.of(requireNotNull(arguments.options["out"])).toAbsolutePath().normalize()
    withStore(arguments.databasePath) { store, _ ->
        val repositories = SqlDelightRepositories(store.database)
        val unit = SotaId(arguments.options["unit"] ?: LOCAL_SOTA_UNIT)
        val provider = arguments.options["provider"] ?: LocalPassphraseAuthenticationProvider.PROVIDER_ID
        val session = authenticateIn(repositories, unit, provider, handle)
        val runtime = exitRuntime(arguments, store, SubjectRef.Person(session.person))
        val confirmation = "ВИХОДЖУ З CORE ${core.value}"
        println("Делегації та відносини цього Core буде закрито; невиконані зобов’язання залишаться.")
        println("Дозволені дані буде записано у $destination перед припиненням членства.")
        println("Локальний обліковий запис та ідентичність залишаться. Вихід не видаляє обліковий запис.")
        println("Якщо запис файла не вдасться, перевірте стан через exit status: " +
            "деякі етапи вже могли відбутися.")
        require(readTerminalLine("Для підтвердження введіть: $confirmation\n> ") == confirmation) {
            "Підтвердження не збіглося."
        }
        val invocation = ProtocolInvocation(SubjectRef.Person(session.person),
            "Добровільний вихід; зберігаю відповідальність за невиконані зобов’язання",
            Context("core-exit", description = "core:${core.value}"))
        val receipt = store.withLocalAccess { runtime.leave(invocation, core, destination) }
        println("Членство припинено. Exit: ${receipt.exitId}; SHA-256: ${receipt.exportSha256}")
        println("Перевірте файл через exit verify. Для поточних зобов’язань використайте exit obligations.")
    }
}
