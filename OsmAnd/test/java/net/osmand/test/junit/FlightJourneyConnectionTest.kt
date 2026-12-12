package net.osmand.test.junit

import net.osmand.plus.plugins.flightmode.*
import org.junit.Assert.*
import org.junit.Test

class FlightJourneyConnectionTest {
    private fun journey(id: String, from: String, to: String, start: Long, lat: Double): FlightJourney {
        val samples = listOf(
            FlightSample(0, 0, start, lat, 2.0, 110.0, null, null, null),
            FlightSample(1, 0, start + 1_000, lat + 0.1, 2.1, 500.0, null, null, null),
        )
        return FlightJourney(id, id, 100, 100, FlightPlan(listOf(FlightStop(from), FlightStop(to))),
            recordedFlightTrip(id, samples), emptyList(),
            listOf(FlightPhotoAttachment("photo", "synthetic.jpg", "synthetic.jpg", start, 0.5)),
            automaticFlightTimes = false)
    }

    @Test
    fun stopoverSharesOneRouteEntryAndSkipsTheGapWithoutChangingMeasurements() {
        val first = journey("a", "A", "B", 1_000, 40.0)
        val second = journey("b", "B", "C", 9_000, 41.0)
        val merged = requireNotNull(connectFlightJourneys(first, second, "new", 11_000, "", "Departure", "Arrival"))
        assertEquals(listOf("A", "B", "C"), merged.plan.stops.map { it.name })
        assertTrue(merged.plan.isIntermediateStopover(1))
        assertEquals(listOf(0, 0, 1, 1), merged.trip.samples.map { it.legIndex })
        assertEquals(listOf(1_000L, 2_000L, 9_000L, 10_000L), merged.trip.samples.map { it.timestampMillis })
        assertEquals((first.trip.samples + second.trip.samples).map { it.latitude }, merged.trip.samples.map { it.latitude })
        assertEquals(listOf(0.5, 2.5), merged.photos.map { it.matchedSamplePosition })
        assertEquals(2, merged.photos.map { it.id }.distinct().size)
        val replay = replayFlightTrip(merged.trip, merged.ignoredTimeRanges, false)
        assertTrue(replay.samples[2].excludedBefore)
        assertEquals(3_000L, replay.durationMillis) // Two recorded seconds, plus the stopover separator.
    }

    @Test
    fun importedExclusionsCannotHideTheOtherFlightAndSegmentNamesSurvive() {
        val a = journey("a", "A", "B", 1_000, 40.0)
        val b = journey("b", "B", "C", 9_000, 41.0)
        val first = a.copy(trip = a.trip.copy(legs = listOf(a.trip.legs.single().copy(name = "Outbound"))),
            ignoredTimeRanges = listOf(FlightTimeRange(2_000, 20_000)))
        val second = b.copy(trip = b.trip.copy(legs = listOf(b.trip.legs.single().copy(name = "Return"))),
            ignoredTimeRanges = listOf(FlightTimeRange(1, 9_000)))
        val merged = requireNotNull(connectFlightJourneys(first, second, "new", 11_000, "B", "Departure", "Arrival"))
        assertEquals(listOf("Outbound", "Return"), merged.trip.legs.map { it.name })
        assertEquals(listOf(FlightTimeRange(2_000, 9_000)), merged.ignoredTimeRanges)
        val replay = replayFlightTrip(merged.trip, merged.ignoredTimeRanges, false)
        assertEquals(listOf(1_000L, 10_000L), replay.samples.map { it.timestampMillis })
        assertEquals(4, replay.recording().samples.size)
    }

    @Test
    fun refusesOverlappingOrReversedRecordings() {
        val first = journey("a", "A", "B", 1_000, 40.0)
        val second = journey("b", "B", "C", 1_500, 41.0)
        assertNull(connectFlightJourneys(first, second, "new", 11_000, "B", "Departure", "Arrival"))
        assertNull(connectFlightJourneys(second, first, "new", 11_000, "B", "Departure", "Arrival"))
    }

    @Test
    fun libraryDatesAreFixedWidthAndSortByDepartureRatherThanEditTime() {
        val recent = FlightJourneySummary("recent", "Recent", 6L, 3, 0, departureMillis = 2L)
        val older = FlightJourneySummary("older", "Older", 9L, 3, 0, departureMillis = 1L)
        val unknown = older.copy(id = "unknown", departureMillis = null)
        assertEquals(listOf(recent, older, unknown), listOf(unknown, older, recent).sortedWith(flightDepartureOrder))
        assertEquals("02/01/1970", formatFlightLibraryDate(23 * 3_600_000L, 120))
    }

    @Test
    fun mapFollowUsesAltitudeAndDirectionButTopDownKeepsTheSameCoordinates() {
        assertEquals(45.0 to 4.0, flightAircraftMapTarget(45.0, 4.0, 10_000f, 90f, 0f))
        val (north, longitude) = flightAircraftMapTarget(45.0, 4.0, 10_000f, 45f, 0f)
        assertEquals(45.09, north, 0.001)
        assertEquals(4.0, longitude, 0.000001)
        val (latitude, east) = flightAircraftMapTarget(45.0, 4.0, 10_000f, 45f, 90f)
        assertEquals(45.0, latitude, 0.000001)
        assertTrue(east > 4.0)
    }
}
