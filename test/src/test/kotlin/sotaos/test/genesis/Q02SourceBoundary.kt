package sotaos.test.genesis

import java.io.IOException
import java.nio.file.Path
import java.sql.SQLException

/** First-profile fixture gate. No concurrent writer is modeled between observation and the A3 transaction. */
internal class Q02SourceBoundary(
    private val source: Path,
    private val evidence: Path,
    private val journal: Q02ResultJournal,
    private val trust: A3Trust
) {
    fun read(): Q02VisibleRead = verified { it.read() } ?: Q02VisibleRead.AwaitingReconciliation("source-history")

    fun recover(command: A3Command): Q02RecoveredReceipt = verified { it.recover("attempt-x", command.digest()) }
        ?: Q02RecoveredReceipt.Unknown("attempt-x")

    fun execute(command: A3Command, attempt: String): Q02RecoveredReceipt =
        verified { Q02RecoveredReceipt.Confirmed(it.execute(command, attempt)) }
            ?: Q02RecoveredReceipt.Unknown(attempt)

    private fun <T> verified(action: (Q02VisibilityGateway) -> T): T? {
        val expected = observation() ?: return null
        return try {
            a4Connection(source).use { db ->
                val matches = db.a3Transaction(A3Hooks()) { db.sourceEvidence() == expected }
                if (matches) {
                    val store = Q02SqliteStore(db, trust)
                    store.revalidate(A3RecoveryProof(expected.position))
                    Q02VisibilityGateway(store, journal, trust).use(action)
                } else null
            }
        } catch (_: SQLException) {
            null // mode=rw never initializes missing S. Unavailable is not evidence of absence of an effect.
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
