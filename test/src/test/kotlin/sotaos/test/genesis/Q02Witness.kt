package sotaos.test.genesis

internal interface Q02Witness {
    fun expected(): Q02WMark
    fun confirm(previous: Q02WMark, next: Q02WMark)
}
