package net.osmand.test.junit

import net.osmand.plus.plugins.flightmode.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic state only: selecting the metadata path must never depend on recorder log contents. */
class FlightRecordingMetadataPersistenceTest {
    private val fixes = List(3) { i ->
        FlightSample(i, 0, (i + 1) * 1_000L, 40.0 + i, 2.0, null, null, null, 3f)
    }
    private val battery = listOf(FlightBatteryPoint(1_000, 99f, false), FlightBatteryPoint(3_000, 98f, false))
    private val journal = FlightJourney("test", "Original", 1, 2, FlightPlan(emptyList()),
        recordedFlightTrip("test", fixes.take(2)), emptyList(), emptyList(), batteryHistory = battery.take(1))

    @Test
    fun restartReconcilesLaggingSnapshotOnceWithoutDuplicatingFixesOrPersistingInferredBearings() {
        val decoded = journal.copy(trip = journal.trip.copy(samples = FlightTrackMath.fillMissingBearings(journal.trip.samples)))
        assertNotNull(decoded.trip.samples.first().bearingDegrees)
        val merged = requireNotNull(mergeFlightRecording(decoded, fixes, battery))
        assertEquals(fixes, merged.trip.samples)
        assertEquals(battery, merged.batteryHistory)
        assertEquals(merged, mergeFlightRecording(merged, fixes, battery))
    }

    @Test
    fun missingTruncatedAndUnrelatedLogsCannotReplaceJournalMeasurements() {
        assertNull(mergeFlightRecording(journal, emptyList(), emptyList()))
        assertNull(mergeFlightRecording(journal, fixes.take(1), battery))
        assertNull(mergeFlightRecording(journal, fixes, emptyList()))
        val unrelated = fixes.toMutableList().apply { set(1, this[1].copy(latitude = 3.0)) }
        assertNull(mergeFlightRecording(journal, unrelated, battery))
        assertNull(mergeFlightRecording(journal, fixes, battery.reversed()))
        assertEquals(fixes.take(2), journal.trip.samples)
    }

    @Test
    fun fullyHiddenRecordingIsRepeatedInANewJournalWithoutMeasurementsPhotosOrAlarm() {
        val visible = visibleFlightTrip(journal.trip, listOf(FlightTimeRange(1_000, 2_000)))
        assertTrue(visible.samples.isEmpty())
        val state = FlightUiState(journeyId = journal.id, journeyName = journal.name,
            plan = journal.plan.copy(preparation = FlightPreparation(automatic = true)),
            trip = visible, sessionMode = FlightSessionMode.REPLAY, batteryHistory = battery,
            photos = listOf(FlightPhotoAttachment("photo", "test.jpg", "test.jpg", 1_500, 0.5)),
            ignoredTimeRanges = visible.ignoredTimeRanges)
        assertTrue(state.needsNewRecordingJournal(FlightTrackingPhase.WAITING))
        val repeat = state.newRecordingJournal("repeat", 4_000)
        assertEquals("repeat", repeat.id)
        assertFalse(requireNotNull(repeat.plan.preparation).automatic)
        assertTrue(repeat.trip.samples.isEmpty() && repeat.photos.isEmpty() && repeat.batteryHistory.isEmpty())
        assertTrue(repeat.ignoredTimeRanges.isEmpty())
        assertEquals(2, state.trip?.recording()?.samples?.size)
        assertFalse(state.copy(previewingPlan = true, trip = journal.trip)
            .needsNewRecordingJournal(FlightTrackingPhase.WAITING))
    }

    @Test
    fun metadataOnlySaveIsLimitedToTheMatchingActiveRealRecorder() {
        val active = FlightLiveState(journeyId = "active-flight", running = true)

        assertTrue(canSaveActiveRecordingMetadata(active, "active-flight"))
        assertFalse(canSaveActiveRecordingMetadata(active, "other-flight"))
        assertFalse(canSaveActiveRecordingMetadata(active.copy(running = false), "active-flight"))
        assertFalse(canSaveActiveRecordingMetadata(active.copy(simulation = true), "active-flight"))
    }
}
