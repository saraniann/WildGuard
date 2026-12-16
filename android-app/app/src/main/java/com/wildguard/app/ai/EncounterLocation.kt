package com.wildguard.app.ai

/** The phone's position when an encounter was recorded, not the animal's position. */
data class EncounterLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val fixAgeMillis: Long,
    val approximate: Boolean
)

data class LocationFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val elapsedRealtimeNanos: Long
)

object LocationFixPolicy {
    const val MAX_AGE_MILLIS = 5000L

    fun select(fixes: Collection<LocationFix>, nowNanos: Long,
               precisePermission: Boolean): EncounterLocation? {
        return fixes.asSequence().mapNotNull { fix ->
            if (!fix.latitude.isFinite() || fix.latitude !in -90.0..90.0 ||
                !fix.longitude.isFinite() || fix.longitude !in -180.0..180.0 ||
                !fix.accuracyMeters.isFinite() || fix.accuracyMeters <= 0f ||
                fix.accuracyMeters > 3000f || fix.elapsedRealtimeNanos <= 0L ||
                fix.elapsedRealtimeNanos > nowNanos) return@mapNotNull null
            val age = (nowNanos - fix.elapsedRealtimeNanos) / 1_000_000L
            if (age > MAX_AGE_MILLIS) return@mapNotNull null
            EncounterLocation(fix.latitude, fix.longitude, fix.accuracyMeters, age,
                !precisePermission || fix.accuracyMeters > 100f)
        // Prefer fresh location fixes and use reported accuracy as the tie-breaker.
        }.minWithOrNull(compareBy<EncounterLocation> { it.fixAgeMillis }
            .thenBy { it.accuracyMeters })
    }
}
