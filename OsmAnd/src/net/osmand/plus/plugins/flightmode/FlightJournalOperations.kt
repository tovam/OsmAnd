package net.osmand.plus.plugins.flightmode

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** UI-thread session identity survives a first save, but not leaving/replacing the selected flight. */
internal class FlightJournalOperations {
    private var generation = 0L

    fun capture(): Long = generation
    fun isCurrent(token: Long): Boolean = token == generation
    fun invalidate() { generation++ }

    /** Keep ownership of a completed IO result even when cancellation wins on the return to Main. */
    suspend fun <T : Any> loadOwned(
        token: Long,
        load: () -> T,
        publish: (T) -> Unit,
        discard: (T) -> Unit,
    ) {
        var result: T? = null
        var published = false
        try {
            withContext(Dispatchers.IO) { result = load() }
            if (isCurrent(token)) {
                publish(requireNotNull(result))
                published = true
            }
        } finally {
            val owned = result
            if (!published && owned != null) withContext(NonCancellable + Dispatchers.IO) { discard(owned) }
        }
    }
}

/** A replacement that did not happen must release flags owned by invalidated operations. */
internal fun FlightUiState.afterAbandonedJournalNavigation(): FlightUiState = copy(
    loadingTrip = false,
    savingPreparation = false,
    simulationLoading = false,
    storageUsageLoading = false,
    ignoredTimeRangesBusy = false,
)

internal fun FlightUiState.afterFailedJournalNavigation(message: String): FlightUiState =
    afterAbandonedJournalNavigation().copy(tripLoadError = message)

/** Only the matching real recorder owns a durable append-only measurement log. */
internal fun canSaveActiveRecordingMetadata(live: FlightLiveState, journeyId: String): Boolean =
    live.running && !live.simulation && live.journeyId == journeyId

/** A stopped StateFlow value is sticky. Consume it once when leaving live mode, not on every resume. */
internal fun FlightUiState.acceptsRecorderUpdate(live: FlightLiveState): Boolean =
    journeyId != null && journeyId == live.journeyId && !previewingPlan &&
        if (live.running) page !in listOf(FlightPage.HOME, FlightPage.PLANS, FlightPage.JOURNEYS, FlightPage.PREPARE)
        else sessionMode == FlightSessionMode.LIVE

/** A filtered replay may hide every sample. Only a plan preview is disposable. */
internal fun FlightUiState.needsNewRecordingJournal(phase: FlightTrackingPhase): Boolean =
    FlightWorkPolicy.needsNewRecordingJournal(
        simulatedJourney, !previewingPlan && !trip?.recording()?.samples.isNullOrEmpty(), phase,
    )

/** Repeat the route and reuse its cached tiles, never its samples, attachments or device alarm. */
internal fun FlightUiState.newRecordingJournal(id: String, now: Long): FlightJourney {
    val name = if (simulatedJourney) FlightJourneyNaming.route(plan)
        else FlightJourneyNaming.updated(journeyName, plan, plan)
    return FlightJourney(
        id, name, now, now, plan.copy(preparation = plan.preparation?.copy(automatic = false)),
        recordedFlightTrip(name, emptyList()), emptyList(), emptyList(), offlineAssets,
    )
}

/** A plain GPX has no associated plan, schedule, recorder or battery measurements. */
internal fun FlightUiState.forImportedTrack(departure: String, arrival: String): FlightUiState = copy(
    plan = FlightPlan(listOf(FlightStop(departure), FlightStop(arrival))),
    batteryHistory = emptyList(), liveState = FlightLiveState(), simulatedJourney = false,
    scheduledPreparation = null, scheduledStartMillis = null, scheduleError = null,
    savingPreparation = false, simulationLoading = false, simulationError = null,
)

/** Only acknowledge the snapshot that finished writing. The replay engine owns its projection. */
internal fun FlightUiState.afterJournalSave(
    source: FlightUiState,
    saved: FlightJourney,
    summary: FlightJourneySummary,
): FlightUiState {
    val live = source.sessionMode == FlightSessionMode.LIVE
    val changed = !hasSameJournalContentAs(source, includeTrip = !source.previewingPlan && !live,
        includeMeasurements = !live)
    return copy(
        journeyName = if (journeyName == source.journeyName) saved.name else journeyName,
        journeyCreatedAtMillis = saved.createdAtMillis,
        offlineAssets = saved.offlineAssets, journeyDirty = changed, journeySaveError = null,
        savedJourneys = (savedJourneys.filterNot { it.id == saved.id } + summary)
            .sortedByDescending { it.updatedAtMillis },
    )
}

/**
 * A recorder log starts at sample zero. Its snapshot in the journal can lag behind, but must
 * never describe a different trace. Refuse a damaged or unrelated log before writing either file.
 * Journal decoding may have filled in missing bearings, which are not original measurements.
 */
internal fun mergeFlightRecording(
    journey: FlightJourney,
    samples: List<FlightSample>,
    battery: List<FlightBatteryPoint>,
): FlightJourney? {
    val snapshot = journey.trip.recording().samples
    if (snapshot.size > samples.size || journey.batteryHistory.size > battery.size) return null
    for (i in snapshot.indices) {
        val measured = samples[i]
        val stored = snapshot[i]
        if (measured != stored && !(measured.bearingDegrees == null && stored.copy(bearingDegrees = null) == measured))
            return null
    }
    if (journey.batteryHistory.indices.any { journey.batteryHistory[it] != battery[it] }) return null
    return journey.copy(
        trip = if (samples.isEmpty()) journey.trip else recordedFlightTrip(journey.name, samples),
        batteryHistory = battery,
    )
}
