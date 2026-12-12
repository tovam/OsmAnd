package net.osmand.plus.plugins.flightmode

internal data class FlightViewportRect(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal data class FlightViewportPadding(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Six map controls and one relief toggle must fit even when the scene gets only half the width. */
internal fun flightCockpitSideBySide(width: Float, height: Float, touchTarget: Float): Boolean =
    width > height && width >= 2 * 7 * touchTarget

/** Coalesce by latest request, but deduplicate the resulting padding only after layout. */
internal class FlightViewportRequest {
    private var latest: FlightViewportRect? = null
    private var applied: FlightViewportPadding? = null

    fun request(bounds: FlightViewportRect): Boolean {
        if (bounds == latest) return false
        latest = bounds
        return true
    }

    fun nextPadding(wrapper: FlightViewportRect): FlightViewportPadding? {
        val padding = flightViewportPadding(latest ?: return null, wrapper) ?: return null
        if (padding == applied) return null
        applied = padding
        return padding
    }

    fun clear() {
        latest = null
        applied = null
    }
}

/** Both rectangles use screen coordinates, so system insets are counted exactly once. */
internal fun flightViewportPadding(requested: FlightViewportRect, wrapper: FlightViewportRect): FlightViewportPadding? {
    if (wrapper.right <= wrapper.left || wrapper.bottom <= wrapper.top) return null
    val left = maxOf(requested.left, wrapper.left)
    val top = maxOf(requested.top, wrapper.top)
    val right = minOf(requested.right, wrapper.right)
    val bottom = minOf(requested.bottom, wrapper.bottom)
    if (right <= left || bottom <= top) return null
    return FlightViewportPadding(left - wrapper.left, top - wrapper.top, wrapper.right - right, wrapper.bottom - bottom)
}
