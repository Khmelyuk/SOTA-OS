package sotaos.test.genesis

/** Latches in the caller determine ordering; no clock or sleep establishes a boundary. */
internal data class Q02SourceHooks(
    val beforeBegin: () -> Unit = {},
    val afterObservation: () -> Unit = {},
    val beforeCommit: () -> Unit = {},
    val afterLocalCommit: () -> Unit = {},
    val onStorageFailure: (Throwable) -> Unit = {}
)
