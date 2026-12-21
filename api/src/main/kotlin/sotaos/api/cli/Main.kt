package sotaos.api.cli

import java.nio.file.Path

fun main(args: Array<String>) {
    val parsed = parseArguments(args)
    require("config" !in parsed.options || parsed.command == "sync") { "--config is supported only for sync." }
    when (parsed.command) {
        "help", "--help", "-h" -> printHelp()
        "init" -> withStore(parsed.databasePath) { _, path ->
            println("SOTA OS database ready: $path")
        }
        "demo" -> runDemo(parsed)
        "consent" -> runConsentCommand(parsed)
        "auth" -> runAuthCommand(parsed)
        "exit" -> runExitCommand(parsed)
        "admission" -> runAdmissionCommand(parsed)
        "sync" -> runSyncCommand(parsed)
        "research" -> runResearchCommand(parsed)
        else -> {
            System.err.println("Unknown command: ${parsed.command}")
            printHelp()
            kotlin.system.exitProcess(2)
        }
    }
}

private fun runDemo(parsed: Arguments) {
    val learning = parsed.subcommand == "learning"
    require(parsed.subcommand == null || learning) { "Supported demo variant: learning" }
    require(!learning || parsed.databasePath != null) { "Pass an explicit disposable path via --db." }
    withStore(parsed.databasePath) { store, path ->
        runCoreLoopDemo(store.database, withLearning = learning)
        println("Core Loop demo completed and stored locally.")
        println("Database: $path")
    }
}

internal data class Arguments(
    val command: String,
    val subcommand: String?,
    val databasePath: Path?,
    val options: Map<String, String>,
    val configurationPath: Path? = null
)

private fun parseArguments(args: Array<String>): Arguments {
    var command = "help"
    var subcommand: String? = null
    var databasePath: Path? = null
    val options = linkedMapOf<String, String>()
    var index = 0
    while (index < args.size) {
        val argument = args[index]
        when {
            argument == "--db" -> {
                require(index + 1 < args.size) { "--db requires a file path." }
                databasePath = Path.of(args[index + 1]).toAbsolutePath().normalize()
                index += 2
            }
            argument.startsWith("--") -> {
                require(index + 1 < args.size) { "$argument requires a value." }
                options[argument.removePrefix("--")] = args[index + 1]
                index += 2
            }
            else -> {
                when {
                    command == "help" -> command = argument
                    subcommand == null -> subcommand = argument
                    else -> error("Unexpected argument: $argument")
                }
                index += 1
            }
        }
    }
    return Arguments(command, subcommand, databasePath, options)
}

private fun printHelp() = println(HELP_TEXT)

private val HELP_TEXT = """
        SOTA OS local CLI

        Usage:
          ./gradlew :api:run --args="help"
          ./gradlew :api:run --args="init [--db /path/to/sota-os.db]"
          ./gradlew :api:run --args="demo [--db /path/to/sota-os.db]"
          ./gradlew :api:run --args="auth create --handle HANDLE [--unit UNIT] [--db PATH]"
          ./gradlew :api:run --args="auth enroll --person PERSON_ID --handle HANDLE [--unit UNIT] [--db PATH]"
          ./gradlew :api:run --args="consent grant --handle HANDLE --recipient PERSON_ID --purpose TEXT --context DOMAIN --action ACTION [--provider ID] [--mission ID] [--valid-until ISO_INSTANT] [--db PATH]"
          ./gradlew :api:run --args="consent revoke --handle HANDLE --id CONSENT_ID [--provider ID] [--db PATH]"
          ./gradlew :api:run --args="consent list --handle HANDLE [--provider ID] [--db PATH]"

        Commands:
          init   Create the local database schema if the database is new.
          demo   Run one authorized end-to-end Core Loop and persist its records.
          demo learning --db PATH   Rehearse local decision provenance on a disposable database.
          consent grant   Display specific consent terms and record only after exact typed confirmation.
          consent revoke Revoke a previously granted consent after exact typed confirmation.
          consent list   List consent records belonging to a Person.
          auth rotate    Replace own local passphrase: --handle HANDLE [--unit UNIT] [--db PATH].
          auth revoke    Revoke own local credential: --handle HANDLE [--unit UNIT] [--db PATH].
          auth create    Create a Person, local identity, and local passphrase.
          auth enroll    Bootstrap a local passphrase for an existing Person identity.
          exit leave --handle HANDLE --core CORE_ID --out PATH [--db PATH]
                 Export allowed data and terminate your membership in one Core.
                 Signed mode: --signing-keystore PATH --signing-alias ALIAS --node ID
                 --governance-context DOMAIN --db PATH; password: SOTA_P10_SIGNING_PASSWORD.
          exit status --handle HANDLE --core CORE_ID --db PATH [--unit UNIT] [--provider ID]
                 Authenticate and inspect your local exit progress and archive digest without advancing exit.
          exit obligations --handle HANDLE --core CORE_ID --db PATH [--unit UNIT] [--provider ID]
                 Inspect your current local obligations, including after exit, without changing their state.
          exit archive --handle HANDLE --core CORE_ID --id EXIT_ID --out NEW_PATH --db PATH
                 Copy your existing frozen archive to a new private file without advancing exit or signing.
          exit verify --handle HANDLE --core CORE_ID --id EXIT_ID --file PATH --db PATH
                 Verify an existing file against your frozen archive without advancing exit or signing.
          admission invite --mode local-pilot --db PATH --handle HANDLE --context DOMAIN
                 --core ID --person ID --authority ID --purpose TEXT [--unit ID] [--role ID]
          admission review --mode local-pilot --db PATH --handle HANDLE --context DOMAIN
                 --id INVITATION_EVENT_ID [--unit ID]
                 Переглянути власне запрошення, не змінюючи членства.
          admission accept --mode local-pilot --db PATH --handle HANDLE --context DOMAIN
                 --id INVITATION_EVENT_ID [--unit ID]
                 Optional: --signing-keystore PATH --signing-alias ALIAS (SOTA_P08_SIGNING_PASSWORD).
                 Local pilot only. A prior representative mandate and explicit acceptance are required.
          admission withdraw --mode local-pilot --db PATH --handle HANDLE --context DOMAIN
                 --id INVITATION_EVENT_ID --authority WITHDRAW_AUTHORITY_ID [--unit ID]
                 Відкликати лише своє запрошення, яке ще очікує рішення.
          sync serve --db PATH --node ID --actor PERSON_ID --governance-context DOMAIN
                 --keystore PATH --port PORT [--bind ADDRESS]
                 Serve an already provisioned node over HTTPS (loopback by default).
          sync once --db PATH --node ID --actor PERSON_ID --governance-context DOMAIN
                 --peer ID --endpoint HTTPS_URL --truststore PATH
                 Exchange one batch with an explicitly trusted peer.
                 TLS password: SOTA_P09_TLS_PASSWORD; outbound token: SOTA_P09_PEER_TOKEN.
          sync run --db PATH --node ID --actor PERSON_ID --governance-context DOMAIN
                 --keystore PATH --port PORT --peer ID --endpoint HTTPS_URL --truststore PATH
                 [--bind ADDRESS] [--interval-seconds N] [--max-backoff-seconds N]
                 [--status-interval-seconds N] [--metrics-format json]
                 Serve HTTPS and retry background sync in one process.
          sync check --config PATH
                 Validate sync run configuration and local TLS/secret material without opening a listener or SQLite.
                 Secrets may use SOTA_P09_TLS_PASSWORD_FILE and SOTA_P09_PEER_TOKEN_FILE.
          sync run|serve|once --config PATH
                 Load versioned non-secret node settings; no CLI overrides. Secrets remain in environment.
                 Optional config field reload-config=true reloads scheduling at each status interval.
          sync compare --config CURRENT --candidate STAGED
                 Compare locally valid TLS bundles. No replacement or peer verification.
                 Optional candidate password: SOTA_P09_CANDIDATE_TLS_PASSWORD or its _FILE source.
          research setup --handle HANDLE [--db PATH]
                 Create a new local research Core and a 24-hour research authority after confirmation.
          research import|search|argument|report|draft|approve|fetch-moltbook|revoke
                 --handle HANDLE --authority ID [--db PATH]. See agent/README.md for file formats.
          help   Show this help.

        The default database path is ${'$'}XDG_DATA_HOME/sota-os/sota-os.db,
        or ~/.local/share/sota-os/sota-os.db when XDG_DATA_HOME is unset.
        """.trimIndent()
