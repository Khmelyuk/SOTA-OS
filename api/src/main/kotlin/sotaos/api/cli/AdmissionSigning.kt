package sotaos.api.cli

import sotaos.api.exit.P10SigningKeys
import sotaos.domain.shared.SubjectRef
import sotaos.persistence.SqlDelightRepositories
import sotaos.persistence.SqlDelightStore
import sotaos.security.EventSigner
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal val ADMISSION_SIGNING_OPTIONS = setOf("signing-keystore", "signing-alias")

internal fun validateAdmissionSigning(args: Arguments) {
    if (ADMISSION_SIGNING_OPTIONS.none(args.options::containsKey)) return
    require(ADMISSION_SIGNING_OPTIONS.all { !args.options[it].isNullOrBlank() }) {
        "Signed admission requires --signing-keystore and --signing-alias."
    }
    val path = Path.of(args.options.getValue("signing-keystore"))
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
        "Use a local signing keystore file, not a symbolic link."
    }
}

internal fun loadAdmissionSigner(args: Arguments, store: SqlDelightStore, actor: SubjectRef.Person):
    ((SubjectRef.Person) -> EventSigner)? {
    val path = args.options["signing-keystore"] ?: return null
    val key = store.withLocalAccess {
        requireNotNull(SqlDelightRepositories(store.database).actorSigningKeys.findByActor(actor)) {
            "Provision the authenticated invitee's public key before signed admission."
        }
    }
    val password = requireNotNull(System.getenv("SOTA_P08_SIGNING_PASSWORD")) {
        "SOTA_P08_SIGNING_PASSWORD is required."
    }.toCharArray()
    val signer = try {
        P10SigningKeys.load(Path.of(path), password, args.options.getValue("signing-alias"), key.publicKeyBase64)
    } finally {
        password.fill('\u0000')
    }
    return { requested ->
        require(requested == actor) { "Signer is bound to the authenticated invitee." }
        signer
    }
}

internal fun validateAdmissionOptions(args: Arguments, command: String): Path {
    val specific = when (command) {
        "invite" -> setOf("core", "person", "authority", "purpose", "role")
        "review" -> setOf("id")
        "accept" -> setOf("id") + ADMISSION_SIGNING_OPTIONS
        "withdraw" -> setOf("id", "authority")
        else -> error("Доступні команди admission: invite, review, accept, withdraw.")
    }
    val common = setOf("handle", "unit", "context", "mode")
    require(args.options.keys.all { it in specific || it in common }) { "Unknown admission option." }
    require(args.options["mode"] == "local-pilot") { "Admission requires --mode local-pilot." }
    val path = requireNotNull(args.databasePath) { "Для пілота вкажіть окрему тестову базу через --db." }
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) > 0) {
        "Потрібна наявна тестова база, а не новий файл чи посилання."
    }
    return path
}
