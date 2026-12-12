package net.osmand.plus.plugins.flightmode

/** Joins two local recordings without rebasing their clocks or filling the unsampled stopover. */
internal fun connectFlightJourneys(
    first: FlightJourney,
    second: FlightJourney,
    newId: String,
    now: Long,
    stopoverName: String,
    departureLabel: String,
    arrivalLabel: String,
): FlightJourney? {
    if (first.id == second.id || first.simulation || second.simulation) return null
    val a = first.trip.recording()
    val b = second.trip.recording()
    fun dated(trip: FlightTrip) = trip.samples.isNotEmpty() &&
        trip.samples.all { it.timestampMillis > 0L } &&
        trip.samples.asSequence().zipWithNext().all { (left, right) -> left.timestampMillis <= right.timestampMillis }
    if (!dated(a) || !dated(b)) return null
    val landing = a.samples.last()
    val takeoff = b.samples.first()
    if (landing.timestampMillis > takeoff.timestampMillis) return null

    fun withEndpoints(journey: FlightJourney): List<FlightStop> = when (journey.plan.stops.size) {
        0 -> listOf(FlightStop(departureLabel), FlightStop(arrivalLabel))
        1 -> listOf(FlightStop(departureLabel), journey.plan.stops.single())
        else -> journey.plan.stops
    }
    val before = withEndpoints(first)
    val after = withEndpoints(second)
    val incoming = before.last()
    val outgoing = after.first()
    val connection = listOf(incoming, outgoing).firstOrNull { it.latitude != null && it.longitude != null }
    val label = stopoverName.trim().ifEmpty {
        listOf(incoming.name, outgoing.name).map(String::trim).firstOrNull {
            it.isNotEmpty() && it != departureLabel && it != arrivalLabel
        }.orEmpty()
    }
    val stops = before.dropLast(1) + FlightStop(label, connection?.latitude ?: landing.latitude,
        connection?.longitude ?: landing.longitude) + after.drop(1)
    if (!validEditableFlightStops(stops)) return null

    val points = ArrayList<FlightSample>(a.samples.size + b.samples.size)
    val legs = mutableListOf<FlightLeg>()
    fun addLegs(trip: FlightTrip) {
        val legNames = trip.legs.associate { it.index to it.name }
        val offset = points.size
        var start = points.size
        var distance = 0.0
        fun finish() {
            val name = legNames[trip.samples[start - offset].legIndex].orEmpty()
            legs += FlightLeg(legs.size, name, start, points.lastIndex, distance,
                points[start].timestampMillis, points.last().timestampMillis)
            start = points.size
            distance = 0.0
        }
        trip.samples.forEachIndexed { index, sample ->
            val prior = trip.samples.getOrNull(index - 1)
            if (prior != null) {
                if (prior.legIndex != sample.legIndex) finish()
                else distance += FlightTerrainTilePlanner.distanceKm(prior.latitude, prior.longitude, sample.latitude, sample.longitude) * 1000
            }
            points += sample.copy(index = points.size, legIndex = legs.size, excludedBefore = false)
        }
        finish()
    }
    addLegs(a)
    addLegs(b)
    val name = listOf(before.first().name, label, after.last().name).filter(String::isNotBlank).joinToString(" → ")
    val trip = FlightTrip(name, points, legs, points.last().timestampMillis > points.first().timestampMillis,
        legs.sumOf { it.distanceMeters }, "Joined flight recordings")
    val usedPhotoIds = mutableSetOf<String>()
    fun appendPhotos(photos: List<FlightPhotoAttachment>, shift: Int): List<FlightPhotoAttachment> = photos.map { photo ->
        var id = photo.id
        while (!usedPhotoIds.add(id)) id = java.util.UUID.randomUUID().toString()
        photo.copy(id = id, matchedSamplePosition = photo.matchedSamplePosition?.plus(shift),
            windowAlignment = photo.windowAlignment?.let { alignment ->
                alignment.copy(spatialPose = alignment.spatialPose?.let { it.copy(samplePosition = it.samplePosition + shift) })
            })
    }
    fun progress(time: Long) = trip.progressFor(points.first().copy(timestampMillis = time))
    fun spans(journey: FlightJourney, source: FlightTrip): List<FlightSpan> =
        journey.flightSpans.map { FlightSpan(progress(source.timestampAtProgress(it.startProgress)), progress(source.timestampAtProgress(it.endProgress))) }
    fun assets(left: FlightOfflineAssets, right: FlightOfflineAssets) = FlightOfflineAssets(
        (left.terrainTiles + right.terrainTiles).distinct(), (left.standardSatelliteTiles + right.standardSatelliteTiles).distinct(),
    )
    fun exclusions(journey: FlightJourney, source: FlightTrip): List<FlightTimeRange> {
        // An imported exclusion can extend beyond its recording. It must not hide another leg.
        val automatic = if (journey.automaticFlightTimes)
            FlightAutomaticTimes.excluded(source, journey.plan.preparation ?: FlightPreparation()) else emptyList()
        return (journey.ignoredTimeRanges + subtractFlightTimeRanges(automatic, journey.restoredTimeRanges))
            .mapNotNull { range ->
                val start = maxOf(range.startMillis, source.samples.first().timestampMillis)
                val end = minOf(range.endMillis, source.samples.last().timestampMillis)
                if (start <= end) FlightTimeRange(start, end) else null
            }
    }
    val between = if (takeoff.timestampMillis - landing.timestampMillis > 1L)
        listOf(FlightTimeRange(landing.timestampMillis + 1, takeoff.timestampMillis - 1)) else emptyList()
    val preparation = (first.plan.preparation ?: FlightPreparation()).copy(
        departureMillis = a.samples.first().timestampMillis, arrivalMillis = b.samples.last().timestampMillis,
        arrivalOffsetMinutes = second.plan.preparation?.scheduledFlights()?.lastOrNull()?.arrivalOffsetMinutes ?: 0,
        automatic = false, additionalFlights = emptyList(),
    )
    return FlightJourney(newId, name, now, now, first.plan.copy(stops = stops, preparation = preparation), trip,
        spans(first, a) + spans(second, b), appendPhotos(first.photos, 0) + appendPhotos(second.photos, a.samples.size),
        assets(first.offlineAssets, second.offlineAssets),
        (first.batteryHistory + second.batteryHistory).sortedBy { it.timeMillis },
        assets(first.offlineRequest, second.offlineRequest),
        ignoredTimeRanges = normalizedFlightTimeRanges(exclusions(first, a) + exclusions(second, b) + between),
        automaticFlightTimes = false,
    )
}
