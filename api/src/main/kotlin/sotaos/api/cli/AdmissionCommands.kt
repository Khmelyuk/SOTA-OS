package sotaos.api.cli

import sotaos.api.collective.CoreInvitationRequest
import sotaos.api.collective.InvitationPreview
import sotaos.api.collective.P08AdmissionRuntime
import sotaos.application.ports.Clock
import sotaos.application.ports.IdGenerator
import sotaos.domain.collective.RoleId
import sotaos.domain.shared.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.time.Instant
import java.util.UUID

internal fun runAdmissionCommand(args: Arguments) {
    val command = requireNotNull(args.subcommand) {
        "Доступні команди admission: invite, review, accept, withdraw."
    }
    val specific = when (command) {
        "invite" -> setOf("core", "person", "authority", "purpose", "role")
        "review", "accept" -> setOf("id")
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
    val handle = args.admissionValue("handle")
    val unit = SotaId(if ("unit" in args.options) args.admissionValue("unit") else LOCAL_SOTA_UNIT)
    val context = Context(args.admissionValue("context"))
    withStore(path) { store, _ ->
        val runtime = P08AdmissionRuntime(store, unit, context, Clock { Instant.now() },
            IdGenerator { UUID.randomUUID().toString() })
        when (command) {
            "invite" -> inviteInPilot(args, runtime, handle)
            "review" -> displayInvitation(inspectInPilot(args, runtime, handle))
            "accept" -> acceptInPilot(args, runtime, handle)
            "withdraw" -> withdrawInPilot(args, runtime, handle)
        }
    }
}

private fun inviteInPilot(args: Arguments, runtime: P08AdmissionRuntime, handle: String) {
    val request = CoreInvitationRequest(CoreId(args.admissionValue("core")), PersonId(args.admissionValue("person")),
        if ("role" in args.options) RoleId(args.admissionValue("role")) else null,
        AuthorityId(args.admissionValue("authority")), args.admissionValue("purpose"))
    val core = request.core.value
    val person = request.person.value
    val role = request.role?.value ?: "не задано"
    println("Запрошення: Person $person; Core $core; роль: $role")
    println("Мета: ${request.purpose}")
    confirmAdmission("НАДСИЛАЮ ЗАПРОШЕННЯ $person")
    val challenge = runtime.begin(handle)
    val invitation = runtime.invite(challenge, readSecret("Локальна парольна фраза: "), request)
    println("Запрошення записано: ${invitation.auditEvent.value}")
    println("Членство не активовано. Передайте код запрошеному учаснику окремо.")
    println("Адресат може переглянути умови через admission review без підтвердження вступу.")
}

private fun withdrawInPilot(args: Arguments, runtime: P08AdmissionRuntime, handle: String) {
    val code = args.admissionValue("id")
    val authority = AuthorityId(args.admissionValue("authority"))
    println("Відкликається лише запрошення $code, не чинне членство.")
    confirmAdmission("ВІДКЛИКАЮ ЗАПРОШЕННЯ $code")
    val challenge = runtime.begin(handle)
    val proof = readSecret("Локальна парольна фраза: ")
    val record = runtime.withdraw(challenge, proof, EventId(code), authority)
    println("Запрошення відкликано: $code")
    println("Запис відкликання: " + record.value + ". Для змінених умов створіть запрошення з новим кодом.")
}

private fun inspectInPilot(args: Arguments, runtime: P08AdmissionRuntime, handle: String): InvitationPreview {
    val event = EventId(args.admissionValue("id"))
    return runtime.inspectOwnInvitation(runtime.begin(handle), readSecret("Локальна парольна фраза: "), event)
}

private fun displayInvitation(preview: InvitationPreview) {
    val terms = preview.invitation.membership
    val core = displayValue((terms.collective as SubjectRef.Core).id.value)
    println("УМОВИ ВСТУПУ")
    println("Запрошений Person: ${displayValue(terms.subject.value)}; Core: $core")
    val role = displayValue(terms.role?.value ?: "не задано")
    println("Представник: ${displayValue(preview.representative.id.value)}; роль: $role")
    println("Мета: ${displayValue(preview.purpose)}")
    println("Це запрошення очікує вашого рішення. Перегляд не змінює членство.")
    println("Вступ не відновлює відкликані повноваження і не видає нових.")
}

private fun acceptInPilot(args: Arguments, runtime: P08AdmissionRuntime, handle: String) {
    val preview = inspectInPilot(args, runtime, handle)
    val event = preview.invitation.auditEvent.value
    val core = displayValue((preview.invitation.membership.collective as SubjectRef.Core).id.value)
    displayInvitation(preview)
    val phrase = "ПРИЙМАЮ ЗАПРОШЕННЯ $event"
    val answer = readTerminalLine("Щоб вступити, введіть точно: $phrase\n" +
        "Щоб вийти без вступу, введіть НЕ ПРИЙМАЮ.\n> ")
    require(answer != "НЕ ПРИЙМАЮ") {
        "Ви не прийняли запрошення. Членство не змінено. Запрошення можна переглянути знову."
    }
    require(answer == phrase) { "Підтвердження не збіглося; членство не змінено." }
    val membership = runtime.accept(runtime.begin(handle), readSecret("Повторна парольна фраза: "),
        preview.invitation, "Приймаю перевірені умови локального запрошення $event")
    println("Членство активне: Person ${displayValue(membership.subject.value)}; Core $core")
}

private fun confirmAdmission(phrase: String) {
    require(readTerminalLine("Щоб підтвердити, введіть точно: $phrase\n> ") == phrase) {
        "Підтвердження не збіглося; членство не змінено."
    }
}

private fun Arguments.admissionValue(name: String): String =
    requireNotNull(options[name]?.takeIf { value -> value.isNotBlank() && value.all(::displayable) }) {
        "Потрібний коректний параметр --$name."
    }

private fun displayValue(value: String) = value.map { if (displayable(it)) it else '�' }.joinToString("")

private fun displayable(char: Char) = !char.isISOControl() && char.category != CharCategory.FORMAT &&
    char.category != CharCategory.LINE_SEPARATOR && char.category != CharCategory.PARAGRAPH_SEPARATOR
