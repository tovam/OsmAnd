package net.osmand.test.junit

import net.osmand.plus.plugins.flightmode.*
import org.junit.Assert.*
import org.junit.Test

class FlightSplitViewportTest {
    @Test fun pixel8CockpitReservesSpaceForBothTheMapAndItsControls() {
        // Approximate safe areas after system bars. Account for workspace chrome and larger text.
        for (header in listOf(48, 62, 78)) {
            val mapHeight = 352 - header - 48 - 48
            assertTrue(flightCockpitSideBySide(855f, (352 - header - 48).toFloat(), 48f))
            assertTrue(mapHeight >= 2 * 48 + 48) // overview and bottom motion controls
            assertFalse(flightCockpitSideBySide(412f, (855 - header - 48).toFloat(), 48f))
        }
        assertFalse(flightCockpitSideBySide(640f, 312f, 48f))
        assertTrue(flightCockpitSideBySide(672f, 312f, 48f))
    }

    @Test fun lastLayoutRequestWinsEvenWhenItReturnsToTheAppliedBounds() {
        val viewport = FlightViewportRequest()
        val full = FlightViewportRect(0, 0, 100, 100)
        assertTrue(viewport.request(full))
        assertEquals(FlightViewportPadding(0, 0, 0, 0), viewport.nextPadding(full))
        assertTrue(viewport.request(full.copy(top = 50)))
        assertTrue(viewport.request(full))
        assertNull(viewport.nextPadding(full))
        assertEquals(FlightViewportPadding(0, 0, 0, 20), viewport.nextPadding(full.copy(bottom = 120)))
    }

    @Test fun deferredLayoutCanRecoverFromEmptyWrapperButNotReapplyAfterRestore() {
        val viewport = FlightViewportRequest()
        val full = FlightViewportRect(0, 0, 100, 100)
        val split = full.copy(top = 50)
        viewport.request(split)
        assertNull(viewport.nextPadding(full.copy(bottom = 0)))
        assertEquals(FlightViewportPadding(0, 50, 0, 0), viewport.nextPadding(full))
        viewport.clear()
        assertNull(viewport.nextPadding(full))
        assertTrue(viewport.request(split))
        assertEquals(FlightViewportPadding(0, 50, 0, 0), viewport.nextPadding(full))
    }

    @Test fun viewportAccountsForSystemInsetsAndFooterExactlyOnce() {
        assertEquals(FlightViewportPadding(0, 1216, 0, 200), flightViewportPadding(
            FlightViewportRect(0, 1240, 1080, 2200), FlightViewportRect(0, 24, 1080, 2400)))
    }
    @Test fun landscapeAndWindowOffsetsUseTheSameCoordinateFrame() {
        assertEquals(FlightViewportPadding(0, 500, 0, 80), flightViewportPadding(
            FlightViewportRect(120, 540, 2400, 960), FlightViewportRect(120, 40, 2400, 1040)))
    }
    @Test fun outsideOrEmptyViewportNeverCollapsesTheMap() {
        val wrapper = FlightViewportRect(0, 0, 100, 100)
        assertNull(flightViewportPadding(FlightViewportRect(0, 101, 100, 200), wrapper))
        assertNull(flightViewportPadding(FlightViewportRect(50, 50, 50, 80), wrapper))
        assertEquals(FlightViewportPadding(0, 0, 0, 0), flightViewportPadding(FlightViewportRect(-10, -10, 110, 110), wrapper))
    }
    @Test fun mixedWorkspaceIsAvailableInEveryModeWithoutLibraryOrPreparationActions() {
        FlightSessionMode.entries.forEach { mode ->
            assertTrue(FlightWorkspaceNavigation.allows(mode, FlightPage.MIXED))
            assertEquals(FlightPage.MAP, FlightWorkspaceNavigation.backPage(FlightPage.MIXED, mode))
            assertEquals(1, FlightWorkspaceNavigation.pages(mode).count { it == FlightPage.MIXED })
        }
    }
}
