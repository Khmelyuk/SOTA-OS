package sotaos.test.genesis

import java.io.IOException
import java.nio.file.Path
import java.sql.SQLException

internal data class Q02SourceStaged(val outcome: Q02RecoveredReceipt, val result: Q02JournalResult? = null)

/** First-profile local S ordering only. Independent W and trust-source atomicity remain outside this model. */
internal class Q02SourceBoundary(
    private val source: Path,
    private val evidence: Path,
    private val journal: Q02ResultJournal,
    private val trust: A3Trust,
    private val hooks: Q02SourceHooks = Q02SourceHooks()
) {
    fun read(): Q02VisibleRead = verified {
        it.requireRead("No current read permission")
        journal.visible(it::inspect)
    } ?: Q02VisibleRead.AwaitingReconciliation("source-history")

    fun recover(command: A3Command): Q02RecoveredReceipt = verified {
        it.requireRead("No current receipt-read permission")
        replay(it, journal.find("attempt-x", command.digest()), "attempt-x")
    } ?: Q02RecoveredReceipt.Unknown("attempt-x")

    fun execute(command: A3Command, attempt: String): Q02RecoveredReceipt {
        val staged = verified { submit(it, command, attempt) } ?: return Q02RecoveredReceipt.Unknown(attempt)
        // S COMMIT is acknowledged before W gets a complete result; no nested transaction can commit it early.
        return try {
            staged.result?.let { journal.complete(attempt, it) }
            staged.outcome
        } catch (failure: SQLException) {
            hooks.onStorageFailure(failure)
            Q02RecoveredReceipt.Unknown(attempt)
        } catch (_: Q02JournalUnknown) {
            Q02RecoveredReceipt.Unknown(attempt)
        }
    }

    private fun submit(tx: Q02SourceTransaction, command: A3Command, attempt: String): Q02SourceStaged {
        val previous = journal.find(attempt, command.digest())
        if (previous != null) return Q02SourceStaged(replay(tx, previous, attempt))
        tx.verify(command)
        val key = Q02AttemptKey(attempt, command.digest(), tx.generation())
        journal.reserve(attempt, command, key.generation, tx::inspect) // Independent INTENT precedes S effect.
        val receipt = tx.apply(command, key)
        return Q02SourceStaged(Q02RecoveredReceipt.Confirmed(receipt),
            Q02JournalResult(command.digest(), command.intent, command.envelope.capability.resource, receipt,
                key.generation))
    }

    private fun replay(tx: Q02SourceTransaction, decision: Q02AttemptDecision?, attempt: String): Q02RecoveredReceipt {
        tx.requireRead("No current outcome-read permission")
        val unknown = Q02RecoveredReceipt.Unknown(attempt)
        if (journal.visible(tx::inspect) is Q02VisibleRead.AwaitingReconciliation) return unknown
        return when (decision) {
            is Q02AttemptDecision.Applied -> Q02RecoveredReceipt.Confirmed(decision.result.receipt)
            is Q02AttemptDecision.Refused -> Q02RecoveredReceipt.Refused(decision.proof)
            else -> unknown
        }
    }

    private fun <T> verified(action: (Q02SourceTransaction) -> T): T? {
        val expected = observation() ?: return null
        return try {
            hooks.beforeBegin()
            a4Connection(source).use { db -> Q02SourceTransaction.run(db, expected, trust, hooks, action) }
        } catch (failure: SQLException) {
            hooks.onStorageFailure(failure)
            null // BUSY has no blind retry. Missing S is never initialized.
        } catch (_: Q02SourceUnknown) {
            null
        } catch (failure: A3CommitUnknown) {
            hooks.onStorageFailure(failure)
            null // No success or REFUSED is inferred from a COMMIT error; W INTENT remains pending.
        } catch (_: Q02JournalUnknown) {
            null
        }
    }

    private fun observation(): Q02SourceEvidence? = try {
        readSourceEvidence(evidence)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: NoSuchElementException) {
        null
    }
}
