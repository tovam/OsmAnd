package net.osmand.plus.plugins.flightmode

/**
 * A local copy remembers the exact server revision it was based on, independently of other copies.
 */
internal data class FlightCloudBinding(
    val localId: String,
    val remoteId: String,
    val revision: String,
    val localUpdatedAt: Long,
    val allLocalPhotosIncluded: Boolean = false,
)

internal data class FlightLibraryRow(
    val local: FlightJourneySummary?,
    val remote: FlightCloudEntry?,
    val binding: FlightCloudBinding?,
) {
    val key
        get() = local?.let { "local:${it.id}" } ?: "remote:${remote!!.id}"

    val name
        get() = local?.name ?: remote!!.name

    /**
     * The ID used for a journey's first upload stays stable across phones once it has a cloud
     * binding. A never-uploaded journal uses its local ID because that is its future server ID.
     */
    val logicalCloudId: String?
        get() = remote?.id ?: binding?.remoteId ?: local?.id

    fun canOpenLocal(state: FlightUiState, localRemovalInProgress: Boolean = false): Boolean =
        local != null && !state.loadingTrip && !localRemovalInProgress

    fun matchesLocation(filter: Int): Boolean =
        filter == 0 || (filter == 1 && local != null) || (filter == 2 && remote != null)

    fun versionState(localDirty: Boolean, serverVerified: Boolean): FlightVersionState {
        if (!serverVerified) return FlightVersionState.UNVERIFIED
        if (remote == null) return FlightVersionState.NOT_SENT
        if (local == null) return FlightVersionState.SERVER_ONLY
        val remoteChanged = binding?.revision != remote.revision
        // A recorder append can precede the next metadata save. Compare counts only against the
        // bound revision: a different server revision may itself explain the difference.
        val localChanged = localDirty || binding?.localUpdatedAt != local.updatedAtMillis ||
            (!remoteChanged && local.sampleCount != remote.samples)
        return when {
            remoteChanged && localChanged -> FlightVersionState.BOTH_CHANGED
            remoteChanged -> FlightVersionState.SERVER_CHANGED
            localChanged -> FlightVersionState.LOCAL_CHANGED
            binding?.allLocalPhotosIncluded != true -> FlightVersionState.PARTIAL
            else -> FlightVersionState.SENT
        }
    }
}

internal fun shortFlightJourneyId(id: String): String =
    if (id.length <= 12) id else "${id.take(8)}…${id.takeLast(4)}"

internal enum class FlightVersionState {
    UNVERIFIED,
    NOT_SENT,
    SERVER_ONLY,
    BOTH_CHANGED,
    SERVER_CHANGED,
    LOCAL_CHANGED,
    PARTIAL,
    SENT,
}

internal fun flightCloudRows(
    local: List<FlightJourneySummary>,
    remote: List<FlightCloudEntry>,
    bindings: List<FlightCloudBinding>,
): List<FlightLibraryRow> {
    val used = mutableSetOf<String>()
    val bindingsByLocalId = bindings.associateBy { it.localId }
    val remoteById = remote.associateBy { it.id }
    val rows =
        local.map { journal ->
            val binding = bindingsByLocalId[journal.id]
            val entry = remoteById[binding?.remoteId ?: journal.id]
            // A recorded server version must also appear in Past, even if this phone still has its
            // plan.
            if (entry != null && (entry.samples == 0) == (journal.sampleCount == 0))
                used += entry.id
            FlightLibraryRow(journal, entry, binding)
        } + remote.filterNot { it.id in used }.map { FlightLibraryRow(null, it, null) }
    return rows.sortedByDescending { it.local?.updatedAtMillis ?: it.remote!!.updatedAt }
}

/** A completed disk write must not acknowledge edits made after its snapshot was captured. */
internal fun FlightUiState.hasSameJournalContentAs(
    source: FlightUiState,
    includeTrip: Boolean = true,
    includeMeasurements: Boolean = true,
): Boolean =
    journeyId == source.journeyId &&
        journeyName == source.journeyName &&
        plan == source.plan &&
        photos == source.photos &&
        flightSpans == source.flightSpans &&
        ignoredTimeRanges == source.ignoredTimeRanges &&
        automaticFlightTimes == source.automaticFlightTimes && restoredTimeRanges == source.restoredTimeRanges &&
        (!includeMeasurements || batteryHistory == source.batteryHistory) &&
        (!includeTrip || trip?.recording() == source.trip?.recording())

/** Offline downloads do not change the cloud payload; edits and new recorded fixes do. */
internal fun FlightJourney.hasSameCloudContentAs(other: FlightJourney): Boolean =
    id == other.id && name == other.name && createdAtMillis == other.createdAtMillis &&
        plan == other.plan && trip == other.trip && flightSpans == other.flightSpans &&
        ignoredTimeRanges == other.ignoredTimeRanges &&
        automaticFlightTimes == other.automaticFlightTimes && restoredTimeRanges == other.restoredTimeRanges &&
        photos == other.photos && batteryHistory == other.batteryHistory && simulation == other.simulation

/** The device alarm registry is authoritative, even before its journal flag is autosaved. */
internal fun canRemovePublishedFlight(
    journey: FlightJourney,
    publishedUpdatedAt: Long,
    publishedPhotoIds: Set<String>,
    recording: Boolean,
    scheduledOnDevice: Boolean,
): Boolean = !recording && !scheduledOnDevice && journey.plan.preparation?.automatic != true &&
    journey.updatedAtMillis == publishedUpdatedAt && publishedPhotoIds.containsAll(journey.photos.map { it.id })
