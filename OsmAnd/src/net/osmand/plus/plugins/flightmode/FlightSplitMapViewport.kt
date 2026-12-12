package net.osmand.plus.plugins.flightmode

import android.graphics.PointF
import android.graphics.Rect
import android.view.View
import net.osmand.plus.activities.MapActivity
import net.osmand.plus.helpers.MapDisplayPositionManager

/**
 * Temporarily constrains the activity's single native map to a screen-space rectangle.
 *
 * The map wrapper is a FrameLayout, so its padding changes the actual renderer child
 * bounds.  The map target remains in the centre of that child; this class deliberately
 * does not move the geographic centre, zoom, rotation, or elevation angle.
 */
class FlightSplitMapViewport(
	private val mapActivity: MapActivity,
	private val mapWrapper: View,
	private val mapDisplayPositionManager: MapDisplayPositionManager
) {

	private data class Padding(val left: Int, val top: Int, val right: Int, val bottom: Int)

	private var savedPadding: Padding? = null
	private var savedMapRatio: PointF? = null
	private var savedMapRatioWasCustom = false
	private val viewport = FlightViewportRequest()
	private var disposed = false
	private var applyScheduled = false
	private val applyBounds = Runnable {
		applyScheduled = false
		if (!disposed && mapWrapper.isLaidOut) applyPendingBounds()
	}
	private val wrapperLayout = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
		if (l != oldL || t != oldT || r != oldR || b != oldB) scheduleApply()
	}

	/**
	 * Requests a new visible map rectangle in screen coordinates. The request is applied
	 * after the current layout pass so renderer dimensions and touch coordinates settle
	 * together. Repeated requests before that pass coalesce to the last rectangle.
	 */
	fun updateBounds(screenBounds: Rect) {
		if (disposed || screenBounds.isEmpty) return
		captureOriginalStateIfNeeded()
		if (viewport.request(FlightViewportRect(screenBounds.left, screenBounds.top, screenBounds.right, screenBounds.bottom))) {
			scheduleApply()
		}
	}

	/** Restores the padding and display ratio captured by the first update request. */
	fun restore() {
		if (disposed) return
		mapWrapper.removeOnLayoutChangeListener(wrapperLayout)
		mapWrapper.removeCallbacks(applyBounds)
		applyScheduled = false
		viewport.clear()

		val padding = savedPadding
		val ratio = savedMapRatio
		if (padding == null || ratio == null) return

		mapActivity.setMapViewPaddings(padding.left, padding.top, padding.right, padding.bottom)
		if (savedMapRatioWasCustom) {
			mapDisplayPositionManager.setCustomMapRatio(ratio.x, ratio.y)
		} else {
			mapDisplayPositionManager.restoreMapRatio()
		}
		mapActivity.refreshMap()
		savedPadding = null
		savedMapRatio = null
		savedMapRatioWasCustom = false
	}

	/** Restores state and prevents any already queued layout callback from applying. */
	fun dispose() {
		if (disposed) return
		restore()
		disposed = true
	}

	private fun captureOriginalStateIfNeeded() {
		if (savedPadding != null) return
		mapWrapper.addOnLayoutChangeListener(wrapperLayout)
		savedPadding = Padding(
			mapWrapper.paddingLeft,
			mapWrapper.paddingTop,
			mapWrapper.paddingRight,
			mapWrapper.paddingBottom
		)
		val ratio = mapDisplayPositionManager.mapRatio
		savedMapRatio = PointF(ratio.x, ratio.y)
		savedMapRatioWasCustom = mapDisplayPositionManager.hasCustomMapRatio()
	}

	private fun scheduleApply() {
		if (!disposed && !applyScheduled) applyScheduled = mapWrapper.post(applyBounds)
	}

	private fun applyPendingBounds() {
		val location = IntArray(2)
		mapWrapper.getLocationOnScreen(location)
		val wrapper = FlightViewportRect(
			location[0],
			location[1],
			location[0] + mapWrapper.width,
			location[1] + mapWrapper.height
		)
		val padding = viewport.nextPadding(wrapper) ?: return
		mapActivity.setMapViewPaddings(padding.left, padding.top, padding.right, padding.bottom)
		// Padding makes the renderer child equal to the requested rectangle. Keep the
		// native map target centred in that child without changing its geo anchor.
		mapDisplayPositionManager.setCustomMapRatio(0.5f, 0.5f)
		mapActivity.refreshMap()
	}
}
