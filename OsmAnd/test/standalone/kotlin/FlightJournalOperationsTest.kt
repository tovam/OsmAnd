package net.osmand.test.junit

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import net.osmand.plus.plugins.flightmode.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic owned values stand in for new media files. No existing file or journal is accessed. */
class FlightJournalOperationsTest {
    @Test
    fun recorderStopWhileBrowsingLibraryFinishesOnceAndDoesNotResetReplayOnResume() {
        val selected = FlightUiState(journeyId = "a", page = FlightPage.HOME, sessionMode = FlightSessionMode.LIVE)
        val stopped = FlightLiveState(journeyId = "a", running = false)
        assertTrue(selected.acceptsRecorderUpdate(stopped))
        assertFalse(selected.acceptsRecorderUpdate(stopped.copy(running = true)))
        assertFalse(selected.acceptsRecorderUpdate(stopped.copy(journeyId = "b")))
        val replay = selected.copy(page = FlightPage.MAP, sessionMode = FlightSessionMode.REPLAY, replayProgress = 0.4f)
        assertFalse(replay.acceptsRecorderUpdate(stopped))
        assertTrue(replay.acceptsRecorderUpdate(stopped.copy(running = true)))
    }

    @Test
    fun saveAcknowledgementKeepsExistingProjectionCursorAndNewerEdits() {
        val samples = List(3) { i -> FlightSample(i, 0, i * 1_000L + 1, 40.0 + i, 2.0, null, null, null, null) }
        val raw = recordedFlightTrip("flight", samples)
        val replay = visibleFlightTrip(raw, listOf(FlightTimeRange(1_001, 1_001)))
        val saved = FlightJourney("id", "flight", 1, 2, FlightPlan(emptyList()), raw, emptyList(), emptyList())
        val source = FlightUiState(journeyId = saved.id, journeyName = saved.name, trip = replay,
            sessionMode = FlightSessionMode.REPLAY, journeyDirty = true, ignoredTimeRanges = replay.ignoredTimeRanges)
        val moved = source.copy(replayProgress = 1f, snapshot = FlightSnapshot(samples.last(), 1f))
        val acknowledged = moved.afterJournalSave(source, saved, saved.toLibrarySummary())
        assertFalse(acknowledged.journeyDirty)
        assertSame(replay, acknowledged.trip)
        assertSame(moved.snapshot, acknowledged.snapshot)
        assertEquals(3, acknowledged.savedJourneys.single().sampleCount)
        val renamed = moved.copy(journeyName = "edited").afterJournalSave(source, saved, saved.toLibrarySummary())
        assertTrue(renamed.journeyDirty)
        assertEquals("edited", renamed.journeyName)
    }

    @Test
    fun gpxDoesNotBorrowPreviousSimulationBatteryPlanOrAlarm() {
        val live = FlightLiveState(journeyId = "other", running = true)
        val preparation = FlightPreparation(automatic = true)
        val before = FlightUiState(simulatedJourney = true, scheduledPreparation = preparation,
            scheduledStartMillis = 42, plan = FlightPlan(listOf(FlightStop("Previous")), preparation = preparation),
            batteryHistory = listOf(FlightBatteryPoint(1, 95f, false)), liveState = live, activeRecording = live)
        val next = before.forImportedTrack("From", "To")
        assertEquals(listOf("From", "To"), next.plan.stops.map { it.name })
        assertNull(next.plan.preparation)
        assertNull(next.scheduledPreparation)
        assertNull(next.scheduledStartMillis)
        assertTrue(next.batteryHistory.isEmpty())
        assertNull(next.liveState.journeyId)
        assertFalse(next.simulatedJourney)
        assertSame(live, next.activeRecording)
    }

    @Test fun duplicateImportWarningCanAbandonNavigationWithoutInventingAnError() {
        val before = FlightUiState(journeyId = "synthetic-A", loadingTrip = true,
            savingPreparation = true, simulationLoading = true, storageUsageLoading = true)
        val after = before.afterAbandonedJournalNavigation()
        assertEquals(before.journeyId, after.journeyId)
        assertSame(before.liveState, after.liveState)
        assertSame(before.localSchedules, after.localSchedules)
        assertNull(after.tripLoadError)
        assertFalse(after.loadingTrip || after.savingPreparation || after.simulationLoading || after.storageUsageLoading)
    }

    @Test fun failedNavigationKeepsTheJournalButDoesNotLeaveInvalidatedSpinners() {
        val before = FlightUiState(journeyId = "synthetic-A", journeyName = "Synthetic flight",
            loadingTrip = true, savingPreparation = true, simulationLoading = true, storageUsageLoading = true,
            ignoredTimeRangesBusy = true)
        val after = before.afterFailedJournalNavigation("synthetic failure")
        assertEquals(before.journeyId, after.journeyId)
        assertEquals(before.journeyName, after.journeyName)
        assertSame(before.photos, after.photos)
        assertFalse(after.loadingTrip)
        assertFalse(after.savingPreparation)
        assertFalse(after.simulationLoading)
        assertFalse(after.storageUsageLoading)
        assertFalse(after.ignoredTimeRangesBusy)
        assertEquals("synthetic failure", after.tripLoadError)
    }

    @Test
    fun normalResultIsPublishedAndNeverDiscarded() = runBlocking {
        val operations = FlightJournalOperations()
        var published = ""
        var discarded = false
        operations.loadOwned(operations.capture(), { "new photo" }, { published = it }, { discarded = true })
        assertEquals("new photo", published)
        assertFalse(discarded)
    }

    @Test
    fun resultAfterLeavingAndReopeningSameFlightIsDiscarded() = runBlocking {
        val operations = FlightJournalOperations()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var published = false
        var discarded = ""
        val token = operations.capture()
        val job = launch {
            operations.loadOwned(token, {
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                "owned copy from A"
            }, { published = true }, { discarded = it })
        }
        started.await()
        operations.invalidate() // A -> B
        operations.invalidate() // B -> A: same ID must not accept the stale result either.
        release.countDown()
        job.join()
        assertFalse(published)
        assertEquals("owned copy from A", discarded)
    }

    @Test
    fun cancellationDuringIoStillDiscardsCompletedCopy() = runBlocking {
        val operations = FlightJournalOperations()
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var published = false
        var discarded = false
        val job = launch {
            operations.loadOwned(operations.capture(), {
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                "owned copy"
            }, { published = true }, { discarded = true })
        }
        started.await()
        job.cancel()
        release.countDown()
        job.join()
        assertFalse(published)
        assertTrue(discarded)
    }

    @Test
    fun failedLoadHasNoInventedResourceToDiscard() = runBlocking {
        val operations = FlightJournalOperations()
        var discarded = false
        try {
            operations.loadOwned<String>(operations.capture(), { error("synthetic failure") }, {}, { discarded = true })
            fail("load must fail")
        } catch (_: IllegalStateException) { }
        assertFalse(discarded)
    }
}
