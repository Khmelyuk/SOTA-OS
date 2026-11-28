package sotaos.api.exit

import sotaos.application.ports.*
import sotaos.application.services.*
import sotaos.domain.shared.*
import sotaos.persistence.*
import sotaos.security.*
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.*
import java.nio.file.attribute.PosixFilePermissions

/** Trusted local host must authenticate invocation.actor before calling this composition root. */
class P10Runtime(
    store: SqlDelightStore,
    clock: Clock,
    ids: IdGenerator,
    rights: RightsConstraint = RightsConstraintDecorator(listOf(NoAgentActionRule)),
    recorder: ExitEventRecorder = LocalExitEventRecorder(store.database)
) {
    private val exits = SqlDelightExitRepository(store.database, recorder)
    private val scope = SqlDelightExitScopeRepository(store.database)
    val service = ExitService(exits, scope, clock, ids, rights)
    private val inspection = ExitStatusService(exits, scope, rights)
    private val archives = ExitArchiveService(exits, rights)
    private val responsibilities = ExitObligationsService(exits,
        SqlDelightExitInventoryRepository(store.database), rights)
    val governance = ExitGovernanceService(exits, SqlDelightExitInventoryRepository(store.database),
        SqlDelightRepositories(store.database).authorities, clock, rights)

    fun status(invocation: ProtocolInvocation, core: CoreId): ExitStatus = inspection.status(invocation, core)

    fun obligations(invocation: ProtocolInvocation, core: CoreId): List<ExitObligation> =
        responsibilities.obligations(invocation, core)

    /** Re-delivery is separate from exit advancement, even for an unfinished signed exit. */
    fun copyArchive(invocation: ProtocolInvocation, core: CoreId, exitId: String, destination: Path): ExitDocument {
        val document = archives.read(invocation, core, exitId)
        deliverExitDocument(document, destination)
        return document
    }

    /** Verification observes an existing file and never acknowledges delivery or advances exit. */
    fun verifyArchive(invocation: ProtocolInvocation, core: CoreId, exitId: String, file: Path): ExitDocument {
        val document = archives.read(invocation, core, exitId)
        verifyExitDocument(document, file)
        return document
    }

    /** Each stage survives restart. A failed delivery never terminates membership. */
    fun leave(invocation: ProtocolInvocation, core: CoreId, destination: Path): ExitReceipt {
        val process = service.requestExit(invocation, core)
        service.revokeActiveDelegations(invocation, process.id)
        service.closeRelations(invocation, process.id)
        service.settleObligations(invocation, process.id)
        val document = service.exportPortableData(invocation, process.id)
        deliverExitDocument(document, destination)
        return service.terminateParticipation(invocation, process.id, document.sha256)
    }
}

/** Create a private file without replacing an existing path or following its final symlink. */
fun deliverExitDocument(document: ExitDocument, destination: Path) {
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    FileChannel.open(destination, setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
        permissions).use { channel ->
        val bytes = ByteBuffer.wrap(document.json.toByteArray(Charsets.UTF_8))
        while (bytes.hasRemaining()) channel.write(bytes)
        channel.force(true)
    }
    FileChannel.open(destination.toAbsolutePath().parent, StandardOpenOption.READ).use { it.force(true) }
}
