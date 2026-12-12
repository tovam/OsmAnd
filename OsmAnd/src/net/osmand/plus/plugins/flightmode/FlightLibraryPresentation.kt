package net.osmand.plus.plugins.flightmode

/** Device-owned alarm state, never inferred from a downloaded plan's automatic flag. */
data class FlightLocalSchedule(val startMillis: Long, val offsetMinutes: Int)

internal fun FlightJourney.toLibrarySummary() =
    FlightJourneySummary(
        id,
        name,
        updatedAtMillis,
        trip.samples.size,
        photos.size,
        simulation,
        flightDateRange(trip.recording(), plan.preparation, trip.samples.isEmpty(), simulation, false)?.startMillis,
        offlineAssets.terrainTileCount,
        offlineAssets.standardSatelliteTileCount,
        plan.preparation?.departureOffsetMinutes ?: 0,
    )

internal val flightDepartureOrder = compareByDescending<FlightJourneySummary> { it.departureMillis }
    .thenBy { it.name }.thenBy { it.id }

internal fun List<FlightLibraryRow>.orderedByFlightDeparture(): List<FlightLibraryRow> =
    sortedWith(compareByDescending<FlightLibraryRow> { it.local?.departureMillis }
        .thenBy { it.name }.thenBy { it.key })

internal enum class FlightLibraryGpsState {
    RECORDING,
    WAITING,
    STALE,
    SIMULATING,
    SIMULATION_PAUSED,
    SCHEDULED,
    SCHEDULE_BLOCKED,
    SCHEDULE_OVERDUE,
    UNCHECKED,
    ERROR,
    OFF,
}

/** All inputs are already in memory. A list row never opens a journal or queries a server. */
internal fun flightLibraryGpsState(
    localId: String?,
    live: FlightLiveState,
    schedules: Map<String, FlightLocalSchedule>,
    schedulesLoaded: Boolean,
    permissionsReady: Boolean,
    elapsedMillis: Long,
    wallMillis: Long,
): FlightLibraryGpsState {
    if (localId == null) return FlightLibraryGpsState.OFF
    if (localId == live.journeyId) {
        if (live.running && live.simulation)
            return if (live.simulationPaused || live.simulationBackgroundPaused)
                FlightLibraryGpsState.SIMULATION_PAUSED
            else FlightLibraryGpsState.SIMULATING
        if (live.error != null) return FlightLibraryGpsState.ERROR
        if (live.running)
            return when (
                FlightLiveSafety.fixHealth(live.latest, live.lastFixElapsed, elapsedMillis)
            ) {
                FlightFixHealth.WAITING -> FlightLibraryGpsState.WAITING
                FlightFixHealth.STALE -> FlightLibraryGpsState.STALE
                FlightFixHealth.FRESH -> FlightLibraryGpsState.RECORDING
            }
    }
    val schedule = schedules[localId]
    return when {
        !schedulesLoaded -> FlightLibraryGpsState.UNCHECKED
        schedule == null -> FlightLibraryGpsState.OFF
        !permissionsReady -> FlightLibraryGpsState.SCHEDULE_BLOCKED
        schedule.startMillis < wallMillis - 60_000L -> FlightLibraryGpsState.SCHEDULE_OVERDUE
        else -> FlightLibraryGpsState.SCHEDULED
    }
}

internal fun FlightLibraryRow.isPlan(): Boolean =
    local?.let { !it.simulation && it.sampleCount == 0 } ?: (remote!!.samples == 0)

/** Offline bands do not change the alarm or the flight detection settings. */
internal fun flightScheduleSettingsDiffer(
    armed: FlightPreparation,
    current: FlightPreparation?,
): Boolean =
    armed.copy(automatic = false, bands = emptyList()) !=
        (current ?: FlightPreparation()).copy(automatic = false, bands = emptyList())

/** Hide every representation of the recorder already shown above the library. */
internal fun FlightLibraryRow.isActiveRecording(live: FlightLiveState, bindings: List<FlightCloudBinding>): Boolean {
    val id = live.journeyId ?: return false
    if (!live.running && live.error == null) return false
    val remoteId = bindings.firstOrNull { it.localId == id }?.remoteId ?: id
    return local?.id == id || (local == null && remote?.id == remoteId)
}
