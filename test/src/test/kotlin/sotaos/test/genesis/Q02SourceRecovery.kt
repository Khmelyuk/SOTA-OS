package sotaos.test.genesis

import java.io.IOException
import java.nio.file.Path
import java.sql.SQLException

private data class Q02RecoveryRequest(
    val command: A3Command, val key: Q02AttemptKey, val actor: String,
    val beforeFinalize: () -> Unit, val afterJournalCommit: () -> Unit
)

/** Reopens S and W. No execute/apply call, retained worker proof, inferred absence or new receipt. */
internal class Q02SourceRecovery(
    private val source: Path,
    private val evidence: Path,
    private val journal: Q02ResultJournal,
    private val trust: A3Trust
) {
    fun reconcile(
        command: A3Command,
        key: Q02AttemptKey,
        actor: String = "reconciler",
        beforeFinalize: () -> Unit = {},
        afterJournalCommit: () -> Unit = {}
    ): Q02RecoveredReceipt = try {
        val expected = readSourceEvidence(evidence)
        val request = Q02RecoveryRequest(command, key, actor, beforeFinalize, afterJournalCommit)
        a4Connection(source).use { db ->
            Q02SourceTransaction.run(db, expected, trust) { finish(it, request) }
        }
    } catch (_: SQLException) {
        Q02RecoveredReceipt.Unknown(key.attempt)
    } catch (_: IOException) {
        Q02RecoveredReceipt.Unknown(key.attempt)
    } catch (_: IllegalStateException) {
        Q02RecoveredReceipt.Unknown(key.attempt)
    } catch (_: IllegalArgumentException) {
        Q02RecoveredReceipt.Unknown(key.attempt)
    } catch (_: NoSuchElementException) {
        Q02RecoveredReceipt.Unknown(key.attempt)
    }

    private fun finish(tx: Q02SourceTransaction, request: Q02RecoveryRequest): Q02RecoveredReceipt {
        tx.verify(request.command)
        tx.requireRead("Current read right required")
        val found = tx.reconstruct(request.command, request.key)
            ?: return Q02RecoveredReceipt.Unknown(request.key.attempt)
        request.beforeFinalize()
        val recorded = journal.recoverVerified(request.key, found.decision, request.afterJournalCommit) {
            it.authorizeSourceOutcome(found, request.key, request.actor, trust)
        }
        return when (recorded) {
            is Q02AttemptDecision.Applied -> Q02RecoveredReceipt.Confirmed(recorded.result.receipt)
            is Q02AttemptDecision.Refused -> Q02RecoveredReceipt.Refused(recorded.proof)
            is Q02AttemptDecision.Pending -> Q02RecoveredReceipt.Unknown(request.key.attempt)
        }
    }
}
