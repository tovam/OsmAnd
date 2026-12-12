package net.osmand.plus.plugins.flightmode

import kotlin.math.*

/** Offset the sea-level camera target so its centre ray passes through the raised aircraft. */
internal fun flightAircraftMapTarget(
    latitude: Double, longitude: Double, height: Float, elevation: Float, azimuth: Float,
): Pair<Double, Double> {
    // Keep the orthographic cutover in sync with FlightMapProjection::useOrthographic.
    if (!height.isFinite() || !elevation.isFinite() || !azimuth.isFinite() || elevation >= 89.999f)
        return latitude to longitude
    val lat = Math.toRadians(latitude.coerceIn(-85.05112878, 85.05112878))
    val distance = height / tan(Math.toRadians(elevation.coerceAtLeast(5f).toDouble()))
    val projected = distance / (6_378_137.0 * cos(lat))
    val yaw = Math.toRadians(azimuth.toDouble())
    val y = asinh(tan(lat)) + projected * cos(yaw)
    val lon = longitude + Math.toDegrees(projected * sin(yaw))
    return Math.toDegrees(atan(sinh(y))).coerceIn(-85.05112878, 85.05112878) to
        ((lon + 540.0) % 360.0 - 180.0)
}
/** Heading lock always includes position lock and follow; releasing either releases heading too. */
internal fun FlightUiState.withMapFollowing(following: Boolean): FlightUiState = copy(
    mapFollowing = following,
    mapCenterLocked = mapCenterLocked && following,
    mapHeadingLocked = mapHeadingLocked && following,
)

internal fun FlightUiState.withMapCenterLocked(locked: Boolean): FlightUiState = copy(
    mapCenterLocked = locked,
    mapFollowing = locked || mapFollowing,
    mapHeadingLocked = mapHeadingLocked && locked,
)

internal fun FlightUiState.withMapHeadingLocked(locked: Boolean): FlightUiState = copy(
    mapHeadingLocked = locked,
    mapCenterLocked = locked || mapCenterLocked,
    mapFollowing = locked || mapFollowing,
)

/** World-space inputs only: panning/rotating the map must never move the cone's geo anchor. */
internal data class FlightMapViewCone(
    val latitude: Double,
    val longitude: Double,
    val azimuthDegrees: Float,
    val fieldOfViewDegrees: Float,
) {
    fun boundaryBearings(): List<Double> = (0..24).map {
        (azimuthDegrees - fieldOfViewDegrees / 2.0 + fieldOfViewDegrees * it / 24.0 + 360.0) % 360.0
    }
}

internal fun flightMapViewCone(
    sample: FlightSample?, placement: FlightWindowPlacement, look: FlightWindowLook, aspectRatio: Float,
): FlightMapViewCone? {
    sample ?: return null
    if (!sample.latitude.isFinite() || !sample.longitude.isFinite() ||
        sample.latitude !in -90.0..90.0 || sample.longitude !in -180.0..180.0) return null
    val aspect = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val bearing = sample.bearingDegrees?.takeIf { it.isFinite() } ?: 0f
    return FlightMapViewCone(
        sample.latitude, sample.longitude,
        placement.viewAzimuthDegrees(bearing, look),
        placement.horizontalFieldOfViewDegrees(aspect),
    )
}
