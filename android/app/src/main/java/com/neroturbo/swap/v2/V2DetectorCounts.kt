package com.neroturbo.swap.v2

/** Counts completed detector outcomes, not necessarily successfully encoded frames. */
internal class V2DetectorCounts {
    enum class Outcome { NO_FACE, MISSING_LANDMARKS, INVALID_GEOMETRY, USABLE_FACE }
    private var noFace = 0L
    private var missingLandmarks = 0L
    private var invalidGeometry = 0L
    private var usable = 0L
    private var recovered = 0L
    /** A subset of missing-landmark calls, not an additional detector call. */
    fun recordRecovered() { recovered++ }
    fun record(outcome: Outcome) {
        when (outcome) {
            Outcome.NO_FACE -> noFace++
            Outcome.MISSING_LANDMARKS -> missingLandmarks++
            Outcome.INVALID_GEOMETRY -> invalidGeometry++
            Outcome.USABLE_FACE -> usable++
        }
    }
    fun snapshot(): Map<String, Long> = mapOf(
        "callsCompleted" to noFace + missingLandmarks + invalidGeometry + usable,
        "noFace" to noFace, "missingLandmarks" to missingLandmarks,
        "invalidGeometry" to invalidGeometry, "usableFace" to usable, "recoveredPartial" to recovered
    )
}
