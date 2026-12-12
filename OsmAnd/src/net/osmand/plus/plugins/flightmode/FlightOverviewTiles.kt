package net.osmand.plus.plugins.flightmode

import kotlin.math.*

/** Fixed z4 backdrop or bounded visible detail. Wrap at the date line, never enumerate a disk cache. */
internal fun flightOverviewTiles(latitude: Double, longitude: Double, sideMeters: Double, zoom: Int = 4): List<TerrainTileId> {
    if (!latitude.isFinite() || !longitude.isFinite() || !sideMeters.isFinite() || sideMeters <= 0) return emptyList()
    require(zoom in 4..20)
    val n = 1 shl zoom
    val lat = latitude.coerceIn(-85.0511, 85.0511)
    val halfLatitude = Math.toDegrees(sideMeters / (2 * 6_371_008.8))
    val halfLongitude = (halfLatitude / cos(Math.toRadians(lat)).coerceAtLeast(0.001)).coerceAtMost(180.0)
    val centerX = FlightTerrainTilePlanner.longitudeToTileX(longitude, zoom)
    val fromX = floor(centerX - halfLongitude / 360 * n).toInt()
    val toX = floor(centerX + halfLongitude / 360 * n).toInt()
    val fromY = floor(FlightTerrainTilePlanner.latitudeToTileY((lat + halfLatitude).coerceAtMost(85.0511), zoom)).toInt().coerceIn(0, n - 1)
    val toY = floor(FlightTerrainTilePlanner.latitudeToTileY((lat - halfLatitude).coerceAtLeast(-85.0511), zoom)).toInt().coerceIn(0, n - 1)
    // Bound the work before allocating tile IDs. A tiny overview does not need thousands of files.
    if (zoom > 4 && (toX - fromX + 1L) * (toY - fromY + 1L) > 256L)
        return flightOverviewTiles(latitude, longitude, sideMeters, zoom - 1)
    val ids = linkedSetOf<TerrainTileId>()
    for (y in fromY..toY) for (x in fromX..minOf(toX, fromX + n - 1))
        ids += TerrainTileId(zoom, Math.floorMod(x, n), y)
    val centerY = FlightTerrainTilePlanner.latitudeToTileY(lat, zoom)
    if (zoom > 4) return ids.toList()
    return ids.sortedBy {
        val dx = abs(it.x + 0.5 - centerX) % n
        minOf(dx, n - dx).pow(2) + (it.y + 0.5 - centerY).pow(2)
    }
}

/** Sample only once per trace, including both sides of each visible break. */
internal fun flightOverviewTrack(samples: List<FlightSample>, limit: Int = 1200): List<FlightSample> {
    require(limit > 0)
    if (samples.size <= limit) return samples
    val step = ceil(samples.size.toDouble() / limit).toInt()
    return samples.filterIndexed { index, point ->
        index % step == 0 || index == samples.lastIndex || point.excludedBefore || samples[index + 1].excludedBefore
    }
}
