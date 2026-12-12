package net.osmand.plus.plugins.flightmode

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

object FlightTrackMath {

	fun bearingBetween(from: FlightSample, to: FlightSample): Float? = bearingBetween(
		from.latitude,
		from.longitude,
		to.latitude,
		to.longitude
	)

	fun bearingBetween(fromLatitude: Double, fromLongitude: Double, toLatitude: Double, toLongitude: Double): Float? {
		if (kotlin.math.abs(fromLatitude - toLatitude) < 1e-9 &&
			kotlin.math.abs(fromLongitude - toLongitude) < 1e-9
		) return null
		val latitude1 = Math.toRadians(fromLatitude)
		val latitude2 = Math.toRadians(toLatitude)
		var longitudeDeltaDegrees = toLongitude - fromLongitude
		if (longitudeDeltaDegrees > 180.0) longitudeDeltaDegrees -= 360.0
		if (longitudeDeltaDegrees < -180.0) longitudeDeltaDegrees += 360.0
		val longitudeDelta = Math.toRadians(longitudeDeltaDegrees)
		val y = sin(longitudeDelta) * cos(latitude2)
		val x = cos(latitude1) * sin(latitude2) -
			sin(latitude1) * cos(latitude2) * cos(longitudeDelta)
		return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
	}

	fun fillMissingBearings(samples: List<FlightSample>): List<FlightSample> {
		if (samples.size < 2) return samples
		// Resolve a stationary run once. A stop at a gate may have thousands of identical fixes.
		val result = ArrayList<FlightSample>(samples.size)
		var start = 0
		while (start < samples.size) {
			val first = samples[start]
			if (first.bearingDegrees != null && (start + 1 == samples.size || !samePosition(first, samples[start + 1]))) {
				result += first
				start++
				continue
			}
			var end = start + 1
			while (end < samples.size && samples[end].legIndex == first.legIndex &&
				!samples[end].excludedBefore && samePosition(first, samples[end])) end++
			val next = samples.getOrNull(end)?.takeIf { it.legIndex == first.legIndex && !it.excludedBefore }
			val previous = samples.getOrNull(start - 1)?.takeIf { it.legIndex == first.legIndex && !first.excludedBefore }
			val missing = next?.let { bearingBetween(first, it) } ?: previous?.let { bearingBetween(it, first) }
			for (i in start until end) {
				val point = samples[i]
				result += if (point.bearingDegrees != null || missing == null) point else point.copy(bearingDegrees = missing)
			}
			start = end
		}
		return result
	}

	private fun samePosition(first: FlightSample, second: FlightSample): Boolean =
		kotlin.math.abs(first.latitude - second.latitude) < 1e-9 &&
			kotlin.math.abs(first.longitude - second.longitude) < 1e-9
}
