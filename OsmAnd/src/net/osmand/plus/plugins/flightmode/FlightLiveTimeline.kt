package net.osmand.plus.plugins.flightmode

import kotlin.math.*

/**
 * Display-only future. Never give this trip to the recorder, exporter or photo association code.
 */
internal object FlightLiveTimeline {
    fun build(
        plan: FlightPlan,
        recorded: FlightTrip?,
        fix: FlightSample,
        completedFlights: Int? = null,
    ): FlightTrip {
        val measured =
            recorded?.samples.orEmpty().filter { it.timestampMillis < fix.timestampMillis } + fix
        val future = futureSamples(plan, fix, completedFlights, measured.size, sampleDwells = true)
        // Keep the measured prefix intact; only display samples may receive derived bearings.
        return recordedFlightTrip(recorded?.name ?: "", measured + FlightTrackMath.fillMissingBearings(future))
    }

    /** Dashes need only stop boundaries and moving geometry, not bearing searches or trip stats. */
    fun mapDashes(plan: FlightPlan, fix: FlightSample, completedFlights: Int): List<List<FlightSample>> =
        flightRouteDashes(listOf(fix) + futureSamples(plan, fix, completedFlights, 1, sampleDwells = false))

    private fun futureSamples(
        plan: FlightPlan,
        fix: FlightSample,
        completedFlights: Int?,
        firstIndex: Int,
        sampleDwells: Boolean,
    ): List<FlightSample> {
        val remaining = FlightRouteHypothesis.remainingStops(plan, fix).dropWhile { target ->
            target.index != plan.stops.lastIndex && FlightTerrainTilePlanner.distanceKm(fix.latitude, fix.longitude,
                requireNotNull(target.stop.latitude), requireNotNull(target.stop.longitude)) < .2
        }
        if (remaining.isEmpty()) return emptyList()
        val targets =
            remaining.map { target ->
                target to
                    (requireNotNull(target.stop.latitude) to requireNotNull(target.stop.longitude))
            }
        val distances =
            (listOf(fix.latitude to fix.longitude) + targets.map { it.second }).zipWithNext {
                from,
                to ->
                FlightTerrainTilePlanner.distanceKm(from.first, from.second, to.first, to.second)
            }
        val km = distances.sum()
        if (km < 0.2) return emptyList()
        val speed = max(200.0, (fix.speedMetersPerSecond ?: 208f).toDouble() * 3.6)
        val plannedStopovers = stopoverCount(plan, remaining)
        val remainingBlocks = plannedStopovers.toInt() + 1
        val schedule = plan.preparation?.takeIf { it.validSchedule() }?.scheduledFlights()
        val scheduledBlocks = schedule?.let { flights ->
            val index = completedFlights ?: flights.indexOfFirst { it.arrivalMillis > fix.timestampMillis }
            if (index < 0) null else flights.drop(index).take(remainingBlocks).takeIf { it.size == remainingBlocks }
        }
        val scheduledArrival =
            scheduledBlocks?.lastOrNull()?.arrivalMillis ?: plan.preparation?.arrivalMillis ?: 0L
        val totalDuration =
            scheduledArrival.minus(fix.timestampMillis).takeIf { it > 60_000L }
                ?: (km / speed * 3_600_000).toLong().coerceAtLeast(60_000L) +
                    plannedStopovers * STOPOVER_MILLIS
        val requestedDwell = scheduledBlocks?.zipWithNext { a, b -> b.departureMillis - a.arrivalMillis }?.sum()
            ?: plannedStopovers * STOPOVER_MILLIS
        val dwellMillis = requestedDwell.coerceAtMost((totalDuration - 60_000L).coerceAtLeast(0L))
        val defaultDwell = dwellMillis / plannedStopovers.coerceAtLeast(1L)
        val flightDuration = (totalDuration - dwellMillis).coerceAtLeast(60_000L)
        val altitude = fix.altitudeMeters ?: 0.0
        var timestamp = fix.timestampMillis
        val future = mutableListOf<FlightSample>()
        fun waitUntil(departure: Long, point: Pair<Double, Double>, height: Double) {
            if (departure <= timestamp) return
            val duration = departure - timestamp
            val count = if (sampleDwells) sampleCount(duration) else 1
            for (step in 1..count) {
                val time = timestamp + elapsedAtStep(duration, step, count)
                future += futureSample(firstIndex + future.size, fix.legIndex, time, point, height, 0f)
            }
            timestamp = departure
        }
        val firstDeparture = scheduledBlocks?.firstOrNull()?.departureMillis
        if (
            firstDeparture != null &&
                firstDeparture > timestamp &&
                (fix.speedMetersPerSecond ?: 0f) * 3.6 <= 3
        ) {
            waitUntil(firstDeparture, fix.latitude to fix.longitude, altitude)
        }
        var blockStart = 0
        var blockIndex = 0
        while (blockStart < targets.size) {
            val landingTarget =
                (blockStart until targets.size).firstOrNull { targetIndex ->
                    targetIndex == targets.lastIndex ||
                        plan.isIntermediateStopover(targets[targetIndex].first.index)
                } ?: targets.lastIndex
            val blockDistances = distances.subList(blockStart, landingTarget + 1)
            val blockDistance = blockDistances.sum().coerceAtLeast(0.001)
            val blockStartTime = timestamp
            val blockDuration = scheduledBlocks?.getOrNull(blockIndex)?.arrivalMillis
                ?.minus(blockStartTime)?.takeIf { it > 0L }
            val blockInitialAltitude = if (blockStart == 0) altitude else 0.0
            val cruise = max(blockInitialAltitude, min(12_000.0, max(2000.0, blockDistance * 25.0)))
            var before = 0.0
            for (targetIndex in blockStart..landingTarget) {
                val segmentDistance = distances[targetIndex]
                // Anchor each boundary to the block clock. Truncating every 30 s increment
                // separately drifts away from scheduled arrivals and subsequent departures.
                val segmentStart = timestamp
                val segmentDuration = if (blockDuration != null) {
                    val end = if (targetIndex == landingTarget) blockDuration
                        else (blockDuration * (before + segmentDistance) / blockDistance).toLong()
                    blockStartTime + end - segmentStart
                } else (flightDuration * segmentDistance / km).toLong()
                val duration = segmentDuration.coerceAtLeast(1L)
                val count = sampleCount(duration)
                val from =
                    if (targetIndex == 0) fix.latitude to fix.longitude
                    else targets[targetIndex - 1].second
                val to = targets[targetIndex].second
                for (step in 1..count) {
                    val fraction = step.toDouble() / count
                    // Use the stop's exact coordinates so a dwell has zero geographic length.
                    val at = if (step == count) to else FlightTerrainTilePlanner.greatCircleInterpolate(from, to, fraction)
                    val blockProgress =
                        ((before + segmentDistance * fraction) / blockDistance).coerceIn(0.0, 1.0)
                    timestamp = segmentStart + elapsedAtStep(duration, step, count)
                    future +=
                        futureSample(
                            index = firstIndex + future.size,
                            legIndex = fix.legIndex,
                            timestamp = timestamp,
                            point = at,
                            altitude =
                                altitudeForBlock(blockProgress, blockInitialAltitude, cruise),
                            speed = (segmentDistance * 1000 / (duration / 1000.0)).toFloat(),
                        )
                }
                before += segmentDistance
            }
            // A zero-length connection still consumes its own slot in the schedule.
            if (landingTarget != targets.lastIndex) {
                val departure = scheduledBlocks?.getOrNull(blockIndex + 1)?.departureMillis ?: (timestamp + defaultDwell)
                waitUntil(departure, targets[landingTarget].second, 0.0)
            }
            blockStart = landingTarget + 1
            blockIndex++
        }
        if (
            future.isNotEmpty() &&
                scheduledArrival > fix.timestampMillis + 60_000L &&
                scheduledArrival >
                    (future.getOrNull(future.lastIndex - 1)?.timestampMillis ?: fix.timestampMillis)
        ) {
            future[future.lastIndex] = future.last().copy(timestampMillis = scheduledArrival)
        }
        return future
    }

    private fun sampleCount(duration: Long): Int = ceil(duration / 30_000.0).toInt().coerceIn(1, 2000)

    // Distribute the remainder without multiplying a potentially long interval by the step count.
    private fun elapsedAtStep(duration: Long, step: Int, count: Int): Long =
        duration / count * step + duration % count * step / count

    private fun stopoverCount(
        plan: FlightPlan,
        remaining: List<FlightRouteHypothesis.RemainingStop>,
    ): Long = remaining.count { plan.isIntermediateStopover(it.index) }.toLong()

    private fun altitudeForBlock(
        progress: Double,
        initialAltitude: Double,
        cruise: Double,
    ): Double =
        when {
            progress < 0.18 -> initialAltitude + (cruise - initialAltitude) * progress / 0.18
            progress < 0.80 -> cruise
            else -> cruise * (1.0 - progress) / 0.20
        }

    /** Construct anew: future samples must not inherit recorded accuracy or sensor readings. */
    private fun futureSample(
        index: Int,
        legIndex: Int,
        timestamp: Long,
        point: Pair<Double, Double>,
        altitude: Double,
        speed: Float,
    ) =
        FlightSample(
            index = index,
            legIndex = legIndex,
            timestampMillis = timestamp,
            latitude = point.first,
            longitude = point.second,
            altitudeMeters = altitude,
            speedMetersPerSecond = speed,
            bearingDegrees = null,
            horizontalAccuracyMeters = null,
        )

    private const val STOPOVER_MILLIS = 45 * 60_000L

    fun progress(trip: FlightTrip, time: Long): Float {
        val point = trip.samples.firstOrNull() ?: return 0f
        return trip.progressFor(point.copy(timestampMillis = time))
    }

    fun withoutFutureMeasurements(snapshot: FlightSnapshot, lastFixMillis: Long): FlightSnapshot =
        if (snapshot.sample.timestampMillis <= lastFixMillis) snapshot
        else
            snapshot.copy(
                sample =
                    snapshot.sample.copy(
                        horizontalAccuracyMeters = null,
                        hdop = null,
                        satellitesUsed = null,
                        satellitesFound = null,
                        soundDb = null,
                        soundSpectrum = null,
                        vibrationHz = null,
                    )
            )
}

/** Photo associations use measured points, not the progress fraction of the predicted future. */
internal fun FlightUiState.recordedPhotoPositionAtCursor(): Double? =
    if (sessionMode == FlightSessionMode.LIVE) {
        FlightSampleInterpolator.positionAtTimestamp(trip, snapshot?.sample?.timestampMillis, 0L)
    } else FlightSampleInterpolator.positionAtProgress(trip, replayProgress)

internal fun FlightUiState.progressForRecordedPhoto(position: Double?): Float? {
    val timeline = liveTimeline
    return if (sessionMode == FlightSessionMode.LIVE && timeline != null) {
        FlightSampleInterpolator.sampleAt(trip, position)?.let {
            FlightLiveTimeline.progress(timeline, it.timestampMillis)
        }
    } else FlightSampleInterpolator.progressAt(trip, position)
}
