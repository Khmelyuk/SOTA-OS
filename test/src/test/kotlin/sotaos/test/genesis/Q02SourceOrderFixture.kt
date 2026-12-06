package sotaos.test.genesis

internal class Q02SourceOrderFixture : AutoCloseable {
    val source = Q02SourceFixture()
    val data = source.archive.visibility.data
    val x = source.archive.visibility.x
    val y = data.sign(x.copy(envelope = x.envelope.copy(id = "ordered-y", operationId = "ordered-op-y",
        appointmentId = "R2"), intent = "ordered-intent-y", expectedRevision = 1))
    private val archive = Q02ReplayArchive(source.archive.independent, source.archive.restored, Q02ArchiveOpen.Restored)
    val journal = Q02ResultJournal(source.archive.restored, Q02JournalTrust(Q02JournalProfile.Protected(archive)))
    init { check(archive.restore()) }

    fun boundary(hooks: Q02SourceHooks = Q02SourceHooks()) =
        Q02SourceBoundary(source.source, source.evidence, journal, data.trust, hooks)

    fun confirmSource() = pinSourceEvidence(source.source, source.evidence)
    override fun close() { source.close() }
}
