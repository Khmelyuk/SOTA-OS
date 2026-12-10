package sotaos.test.genesis

/** Deliberately outside W/S snapshots: synthetic trusted service, not a cryptographic or durable deployment. */
internal class Q02IndependentWitness(initial: Q02WMark) : Q02Witness {
    @Volatile private var head = initial
    @Volatile var available = true
    @Volatile var policyConfirmed = true
    @Volatile var presentedOldMark: Q02WMark? = null
    var responseSerial = 0L
        private set

    @Synchronized override fun expected(): Q02WMark {
        responseSerial++ // A newly issued response is not evidence that its prefix is complete.
        if (!available || !policyConfirmed || (presentedOldMark ?: head) != head) throw Q02JournalUnknown()
        return head
    }

    @Synchronized override fun confirm(previous: Q02WMark, next: Q02WMark) {
        if (expected() != previous || next.position < previous.position) throw Q02JournalUnknown()
        head = next // Only called after a guarded W transaction has durably committed.
    }
}
