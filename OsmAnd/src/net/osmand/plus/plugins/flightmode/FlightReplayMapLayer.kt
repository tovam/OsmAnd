package net.osmand.plus.plugins.flightmode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import net.osmand.core.jni.FlightVectorLineBridge
import net.osmand.core.jni.MapMarker
import net.osmand.core.jni.MapMarkerBuilder
import net.osmand.core.jni.MapMarkersCollection
import net.osmand.core.jni.Model3D
import net.osmand.core.jni.PointI
import net.osmand.core.jni.QListFloat
import net.osmand.core.jni.QVectorPointI
import net.osmand.core.jni.VectorLine
import net.osmand.core.jni.VectorLineBuilder
import net.osmand.core.jni.VectorLinesCollection
import net.osmand.PlatformUtil
import net.osmand.data.LatLon
import net.osmand.data.RotatedTileBox
import net.osmand.plus.utils.NativeUtilities
import net.osmand.plus.views.OsmandMapTileView
import net.osmand.plus.views.layers.base.OsmandMapLayer
import net.osmand.plus.views.layers.geometry.GeometryWayDrawer
import net.osmand.util.MapUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Renderer-native flight geometry.
 *
 * Positions and absolute altitudes are sent to OsmAnd's OpenGL renderer, so the trace, samples and
 * aircraft remain attached to the 3D world while the camera pans, zooms or tilts. A Canvas path is
 * kept solely as a visible fallback when the native renderer is unavailable.
 */
class FlightReplayMapLayer(context: Context) : OsmandMapLayer(context) {

	private data class LayerState(
		val trip: FlightTrip? = null,
		val sample: FlightSample? = null,
		val showPoints: Boolean = false,
		val photos: List<FlightPhotoAttachment> = emptyList(),
		val recorded: Boolean = true,
		val routePaths: List<FlightRoutePath> = emptyList(),
	)

	@Volatile
	private var state = LayerState()
	private var routeGeometryDirty = true
	private var tubeBridgeAvailable = true
	private var pointGeometryDirty = true
	private var photoGeometryDirty = true

	private var nativeTrip: FlightTrip? = null
	private var nativeHeights = FloatArray(0)
	private var routeLinesCollection: VectorLinesCollection? = null
	private data class RouteStroke(
		val core: VectorLine,
		val tube: VectorLine,
		val tubeEnabled: Boolean,
		val color: Int
	)
	private val routeStrokes = mutableListOf<RouteStroke>()
	private var hypothesisCollection: VectorLinesCollection? = null
    private val hypothesisLines = mutableListOf<VectorLine>()
	private var hypothesisPlan: FlightPlan? = null
	private var hypothesisSample: FlightSample? = null
	private var hypothesisCompletedFlights = 0
	private var hypothesisDirty = true

	fun updateHypothesis(plan: FlightPlan?, sample: FlightSample?, completedFlights: Int) {
		if (hypothesisPlan == plan && hypothesisSample == sample && hypothesisCompletedFlights == completedFlights) return
		hypothesisPlan = plan
		hypothesisSample = sample
		hypothesisCompletedFlights = completedFlights
		hypothesisDirty = true
		view?.refreshMap()
	}

    private fun rebuildHypothesis() {
        hypothesisDirty = false
        val plan = hypothesisPlan
        val sample = hypothesisSample
        if (plan == null || sample == null) {
            hypothesisLines.forEach { it.setIsHidden(true) }
            return
        }
        val dashes = FlightLiveTimeline.mapDashes(plan, sample, hypothesisCompletedFlights)
        val collection = hypothesisCollection ?: VectorLinesCollection(true).also { hypothesisCollection = it }
        val lineScale = GeometryWayDrawer.getVectorLineScale(application)
        dashes.forEachIndexed { index, dash ->
            val points = QVectorPointI().apply { dash.forEach { add(point31(it)) } }
            val heights = QListFloat().apply { dash.forEach { add((it.altitudeMeters ?: 0.0).toFloat() + VISUAL_CLEARANCE_METERS) } }
            val line = hypothesisLines.getOrNull(index) ?: buildNativeStroke(collection, 9180 + index, pointsOrder + 3,
                TUBE_CORE_WIDTH_DP * lineScale, TUBE_CORE_COLOR, points, heights).also {
                enableFlightTube(it)
                hypothesisLines.add(it)
            }
            updateNativeStroke(line, (TUBE_CORE_WIDTH_DP * lineScale).toDouble(), points, heights)
        }
        for (index in dashes.size until hypothesisLines.size) hypothesisLines[index].setIsHidden(true)
    }

	private var pointMarkersCollection: MapMarkersCollection? = null
	private val recordedPointMarkers = mutableListOf<MapMarker>()
	private var recordedPointImage: net.osmand.core.jni.SingleSkImage? = null
	private var recordedPointImageDensity = Float.NaN
	private var photoMarkersCollection: MapMarkersCollection? = null
	private var aircraftLinesCollection: VectorLinesCollection? = null
	private var aircraftTether: VectorLine? = null
	private var tetherSample: FlightSample? = null
	private var tetherAltitudeMeters = Float.NaN
	private var aircraftMarkerCollection: MapMarkersCollection? = null
	private var aircraftMarker: MapMarker? = null
	private var aircraftMarkerSizePx = 0
	private var aircraftModel: Model3D? = null
	private var aircraftModelRequested = false
	private var aircraftGroundAltitudeMeters = Float.NaN
	private val fallbackAircraftBitmap: Bitmap? by lazy(LazyThreadSafetyMode.NONE) {
		runCatching {
			context.assets.open(AIRCRAFT_FALLBACK_BITMAP_ASSET).use { stream ->
				BitmapFactory.decodeStream(stream)
			}
		}.getOrNull()
	}
	private val fallbackRouteSleevePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = TUBE_SLEEVE_COLOR
		style = Paint.Style.STROKE
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
	}
	private val fallbackRoutePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = TUBE_CORE_COLOR
		style = Paint.Style.STROKE
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
	}
	private val fallbackGapSleevePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = GAP_SLEEVE_COLOR
		style = Paint.Style.STROKE
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
	}
	private val fallbackGapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
		color = GPS_GAP_COLOR
		style = Paint.Style.STROKE
		strokeCap = Paint.Cap.ROUND
		strokeJoin = Paint.Join.ROUND
	}
	private val fallbackPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = POINT_COLOR }
	private val fallbackPhotoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PHOTO_COLOR }
	private val fallbackAircraftPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

	fun update(
		trip: FlightTrip?,
		sample: FlightSample?,
		showPoints: Boolean,
		photos: List<FlightPhotoAttachment>,
		recorded: Boolean = true,
	) {
		val previous = state
		if (previous.trip === trip && previous.sample == sample && previous.showPoints == showPoints &&
			previous.photos == photos && previous.recorded == recorded
		) return
		val routePaths = if (previous.trip === trip && previous.recorded == recorded) {
			previous.routePaths
		} else {
			flightRoutePaths(trip?.samples.orEmpty(), recorded = recorded)
		}
		state = LayerState(trip, sample, showPoints, photos, recorded, routePaths)
		if (previous.trip !== trip || previous.recorded != recorded) {
			routeGeometryDirty = true
			pointGeometryDirty = true
			photoGeometryDirty = true
		}
		if (previous.showPoints != showPoints) pointGeometryDirty = true
		if (previous.photos != photos) photoGeometryDirty = true
		view?.refreshMap()
	}

	override fun initLayer(view: OsmandMapTileView) {
		super.initLayer(view)
		setPointsOrder(REPLAY_POINTS_Z_ORDER)
	}

	private fun requestAircraftModel() {
		if (aircraftModelRequested) return
		aircraftModelRequested = true
		if (!FlightAircraftModelProvider.ensureInstalled(application)) return

		val loadedImmediately = application.model3dHelper.getModel(FlightAircraftModelProvider.MODEL_KEY) { model ->
			if (model != null && aircraftModel !== model && view?.isLayerExists(this) == true) {
				aircraftModel = model
				clearAircraftMarkerCollection()
				view?.refreshMap()
			}
			true
		}
		if (loadedImmediately != null) {
			aircraftModel = loadedImmediately
			clearAircraftMarkerCollection()
		}
	}

	override fun onPrepareBufferImage(
		canvas: Canvas,
		tileBox: RotatedTileBox,
		settings: DrawSettings
	) {
		super.onPrepareBufferImage(canvas, tileBox, settings)
		val current = state
		val renderer = mapRenderer
		if (renderer == null) {
			drawCanvasFallback(canvas, tileBox, current)
			return
		}
		// Model3dHelper rejects requests made while the GL renderer is still initializing.
		if (current.sample != null && !aircraftModelRequested) requestAircraftModel()
		if (mapRendererChanged) {
			hypothesisDirty=true
			clearNativeCollections()
			routeGeometryDirty = true
			pointGeometryDirty = true
			photoGeometryDirty = true
			mapRendererChanged = false
		}
		if (routeGeometryDirty) rebuildRoute(current.trip, current.routePaths)
		if (hypothesisDirty) rebuildHypothesis()
		if (pointGeometryDirty) rebuildRecordedPoints(current.trip, current.showPoints)
		if (photoGeometryDirty) rebuildPhotoMarkers(current.trip, current.photos)
		val groundAltitudeMeters = current.sample?.let { sample ->
			renderer.getLocationHeightInMeters(point31(sample))
				.takeIf { it > NativeUtilities.MIN_ALTITUDE_VALUE }
		} ?: 0f
		val altitude = current.sample?.let { visualHeightForSample(current.trip, it) }
		updateAircraftMarker(
			trip = current.trip,
			sample = current.sample,
			altitude = altitude,
			iconSizePx = aircraftIconSizePixels(tileBox)
		)
		updateAircraftTether(current.sample, altitude, groundAltitudeMeters)

		routeLinesCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
		hypothesisCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
		pointMarkersCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
		photoMarkersCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
		aircraftLinesCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
		aircraftMarkerCollection?.let { if (!renderer.hasSymbolsProvider(it)) renderer.addSymbolsProvider(it) }
	}

	private fun drawCanvasFallback(canvas: Canvas, tileBox: RotatedTileBox, current: LayerState) {
		val trip = current.trip ?: return
		val samples = trip.samples
		if (samples.isEmpty()) return
		val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
		fallbackRouteSleevePaint.strokeWidth = (TUBE_SLEEVE_WIDTH_DP * density).toFloat()
		fallbackRoutePaint.strokeWidth = (TUBE_CORE_WIDTH_DP * density).toFloat()
		fallbackGapSleevePaint.strokeWidth = (TUBE_SLEEVE_WIDTH_DP * density).toFloat()
		fallbackGapPaint.strokeWidth = (TUBE_CORE_WIDTH_DP * density).toFloat()
		current.routePaths.forEach { segment ->
			if (segment.vertices.size < 2) return@forEach
			val path = Path()
			segment.vertices.forEachIndexed { pathIndex, vertex ->
				val sample = vertex.sample
				val x = tileBox.getPixXFromLatLon(sample.latitude, sample.longitude)
				val y = tileBox.getPixYFromLatLon(sample.latitude, sample.longitude)
				if (pathIndex == 0) path.moveTo(x, y) else path.lineTo(x, y)
			}
			canvas.drawPath(path, if (segment.isGap) fallbackGapSleevePaint else fallbackRouteSleevePaint)
			canvas.drawPath(path, if (segment.isGap) fallbackGapPaint else fallbackRoutePaint)
		}

		if (current.showPoints) {
			val step = ceil(samples.size / MAXIMUM_NATIVE_POINTS.toDouble()).toInt().coerceAtLeast(1)
			val radius = POINT_BITMAP_DP * density * 0.42f
			for (index in samples.indices step step) {
				val sample = samples[index]
				canvas.drawCircle(
					tileBox.getPixXFromLatLon(sample.latitude, sample.longitude),
					tileBox.getPixYFromLatLon(sample.latitude, sample.longitude),
					radius,
					fallbackPointPaint
				)
			}
		}

		val photoRadius = POINT_BITMAP_DP * density * 0.42f
		current.photos.forEach { photo ->
			val sample = FlightSampleInterpolator.sampleAt(trip, photo.matchedSamplePosition) ?: return@forEach
			canvas.drawCircle(
				tileBox.getPixXFromLatLon(sample.latitude, sample.longitude),
				tileBox.getPixYFromLatLon(sample.latitude, sample.longitude),
				photoRadius,
				fallbackPhotoPaint
			)
		}

		val sample = current.sample ?: return
		val bitmap = fallbackAircraftBitmap ?: return
		val size = aircraftIconSizePixels(tileBox).toFloat()
		val x = tileBox.getPixXFromLatLon(sample.latitude, sample.longitude)
		val y = tileBox.getPixYFromLatLon(sample.latitude, sample.longitude)
		val direction = sample.bearingDegrees ?: estimateBearing(trip, sample) ?: 0f
		canvas.save()
		canvas.rotate(direction + tileBox.rotate, x, y)
		canvas.drawBitmap(bitmap, null, RectF(x - size / 2f, y - size / 2f, x + size / 2f, y + size / 2f), fallbackAircraftPaint)
		canvas.restore()
	}

	private fun rebuildRoute(trip: FlightTrip?, routePaths: List<FlightRoutePath>) {
		nativeTrip = trip
		nativeHeights = trip?.samples?.let(::resolveVisualHeights) ?: FloatArray(0)
		val samples = trip?.samples.orEmpty()
		if (samples.size < 2) {
			routeStrokes.forEach { stroke ->
				stroke.core.setIsHidden(true)
				stroke.tube.setIsHidden(true)
			}
			routeGeometryDirty = false
			return
		}

		// The renderer observes VectorLine mutations inside this collection. Keeping the provider
		// alive lets a live trip grow without removing the visible path before its replacement is
		// compiled, which previously made it blink independently of the point markers.
		val collection = routeLinesCollection ?: VectorLinesCollection(true).also {
			routeLinesCollection = it
		}
		val lineScale = GeometryWayDrawer.getVectorLineScale(application).toDouble()
		val segments = routePaths.filter { it.vertices.size >= 2 }
		val usedStrokes = mutableSetOf<RouteStroke>()
		val colorIndexes = mutableMapOf<Int, Int>()
		val strokesByColor = routeStrokes.groupBy { it.color }
		for (segment in segments) {
			val color = if (segment.isGap) GPS_GAP_COLOR else TUBE_CORE_COLOR
			val points = QVectorPointI()
			val heights = QListFloat()
			for (vertex in segment.vertices) {
				points.add(point31(vertex.sample))
				val lower = vertex.sourcePosition.toInt().coerceIn(0, nativeHeights.lastIndex)
				val upper = (lower + 1).coerceAtMost(nativeHeights.lastIndex)
				val fraction = (vertex.sourcePosition - lower).toFloat()
				heights.add(nativeHeights[lower] + (nativeHeights[upper] - nativeHeights[lower]) * fraction)
			}

			val colorIndex = colorIndexes.getOrDefault(color, 0)
			colorIndexes[color] = colorIndex + 1
			val stroke = strokesByColor[color]?.getOrNull(colorIndex)
				?: createRouteStroke(collection, routeStrokes.size, lineScale, color, points, heights)
					.also { routeStrokes.add(it) }
			updateNativeStroke(stroke.core, TUBE_CORE_WIDTH_DP * lineScale, points, heights)
			updateNativeStroke(stroke.tube, TUBE_CORE_WIDTH_DP * lineScale, points, heights)
			// The native tube is a closed cylinder. The elevated flat line remains only for cores
			// without the bridge; drawing it over an enabled tube makes the path look flat at a
			// grazing camera angle.
			stroke.core.setIsHidden(stroke.tubeEnabled)
			stroke.tube.setIsHidden(!stroke.tubeEnabled)
			usedStrokes += stroke
		}
		routeStrokes.filterNot { it in usedStrokes }.forEach { stroke ->
			stroke.core.setIsHidden(true)
			stroke.tube.setIsHidden(true)
		}
		routeGeometryDirty = false
	}

	private fun buildNativeStroke(
		collection: VectorLinesCollection,
		lineId: Int,
		baseOrder: Int,
		width: Double,
		color: Int,
		points: QVectorPointI,
		heights: QListFloat
	): VectorLine {
		val line = VectorLineBuilder()
			.setBaseOrder(baseOrder)
			.setIsHidden(false)
			.setLineId(lineId)
			.setLineWidth(width)
			.setPoints(points)
			.setHeights(heights)
			.setElevationScaleFactor(1f)
			.setElevatedLineVisibility(true)
			.setSurfaceLineVisibility(false)
			.setOutlineWidth(0.0)
			.setNearOutlineColor(NativeUtilities.createFColorARGB(Color.TRANSPARENT))
			.setFarOutlineColor(NativeUtilities.createFColorARGB(Color.TRANSPARENT))
			.setFillColor(NativeUtilities.createFColorARGB(color))
			.setEndCapStyle(VectorLine.EndCapStyle.ROUND.swigValue())
			.setJointStyle(VectorLine.JointStyle.ROUND.swigValue())
			.setApproximationEnabled(false)
			.buildAndAddToCollection(collection)
		return line
	}

	private fun createRouteStroke(
		collection: VectorLinesCollection,
		strokeIndex: Int,
		lineScale: Double,
		color: Int,
		points: QVectorPointI,
		heights: QListFloat
	): RouteStroke {
		val core = buildNativeStroke(collection, strokeIndex * 2 + 1, pointsOrder + 2,
			TUBE_CORE_WIDTH_DP * lineScale, color, points, heights)
		val tube = buildNativeStroke(collection, strokeIndex * 2 + 2, pointsOrder + 1,
			TUBE_CORE_WIDTH_DP * lineScale, color, points, heights)
		return RouteStroke(core, tube, enableFlightTube(tube), color)
	}

	private fun enableFlightTube(line: VectorLine): Boolean {
		if (!tubeBridgeAvailable) return false
		return try {
			FlightVectorLineBridge.enableTube(line)
			true
		} catch (error: LinkageError) {
			// An older native library must not erase every flight line or abort map drawing.
			tubeBridgeAvailable = false
			PlatformUtil.getLog(FlightReplayMapLayer::class.java).warn(
				"Flight tube bridge unavailable; retaining native elevated lines", error
			)
			false
		}
	}

	private fun updateNativeStroke(
		line: VectorLine,
		width: Double,
		points: QVectorPointI,
		heights: QListFloat
	) {
		line.setLineWidth(width)
		line.setPoints(points)
		line.setHeights(heights)
		line.setElevationScaleFactor(1f)
		line.setIsHidden(false)
	}

	private fun rebuildRecordedPoints(trip: FlightTrip?, showPoints: Boolean) {
		val samples = trip?.samples.orEmpty()
		if (!showPoints || samples.isEmpty()) {
			recordedPointMarkers.forEach { it.setIsHidden(true) }
			pointGeometryDirty = false
			return
		}
		if (nativeTrip !== trip || nativeHeights.size != samples.size) {
			nativeTrip = trip
			nativeHeights = resolveVisualHeights(samples)
		}

		// Unlike a replacement collection, MapMarker mutations keep the already-visible dots
		// resident while the latest live fix is added.
		val collection = pointMarkersCollection ?: MapMarkersCollection().also {
			pointMarkersCollection = it
		}
		val step = ceil(samples.size / MAXIMUM_NATIVE_POINTS.toDouble()).toInt().coerceAtLeast(1)
		val indices = samples.indices step step
		val updatePlan = flightNativeTrackUpdatePlan(
			existingRouteStrokes = 0,
			requiredRouteStrokes = 0,
			existingPointMarkers = recordedPointMarkers.size,
			requiredPointMarkers = indices.count(),
			pointsVisible = true
		)
		for ((markerIndex, sampleIndex) in indices.withIndex()) {
			val marker = recordedPointMarkers.getOrNull(markerIndex) ?: MapMarkerBuilder()
				.setMarkerId(markerIndex + 1)
				.setBaseOrder(pointsOrder)
				.setPosition(point31(samples[sampleIndex]))
				.setHeight(nativeHeights[sampleIndex])
				.setElevationScaleFactor(1f)
				.setIsHidden(false)
				.setIsAccuracyCircleSupported(false)
				.setPinIconHorisontalAlignment(MapMarker.PinIconHorisontalAlignment.CenterHorizontal)
				.setPinIconVerticalAlignment(MapMarker.PinIconVerticalAlignment.CenterVertical)
				.setPinIcon(recordedPointImage())
				.buildAndAddToCollection(collection)
				.also { recordedPointMarkers.add(it) }
			marker.setPosition(point31(samples[sampleIndex]))
			marker.setHeight(nativeHeights[sampleIndex])
			marker.setIsHidden(false)
		}
		for (markerIndex in recordedPointMarkers.size - updatePlan.pointMarkersToHide until recordedPointMarkers.size) {
			recordedPointMarkers[markerIndex].setIsHidden(true)
		}
		pointGeometryDirty = false
	}

	private fun recordedPointImage(): net.osmand.core.jni.SingleSkImage {
		val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
		val image = recordedPointImage
		if (image != null && density == recordedPointImageDensity) return image
		return NativeUtilities.createSkImageFromBitmap(createPointBitmap()).also {
			recordedPointImage = it
			recordedPointImageDensity = density
		}
	}

	private fun rebuildPhotoMarkers(trip: FlightTrip?, photos: List<FlightPhotoAttachment>) {
		clearPhotoCollection()
		val samples = trip?.samples.orEmpty()
		if (samples.isEmpty() || photos.isEmpty()) {
			photoGeometryDirty = false
			return
		}
		if (nativeTrip !== trip || nativeHeights.size != samples.size) {
			nativeTrip = trip
			nativeHeights = resolveVisualHeights(samples)
		}
		val icon = NativeUtilities.createSkImageFromBitmap(createPointBitmap(PHOTO_COLOR))
		val collection = MapMarkersCollection()
		var markerId = PHOTO_MARKER_ID_START
		photos.forEach { photo ->
			val sample = FlightSampleInterpolator.sampleAt(trip, photo.matchedSamplePosition) ?: return@forEach
			MapMarkerBuilder()
				.setMarkerId(markerId++)
				.setBaseOrder(pointsOrder - 2)
				.setPosition(point31(sample))
				.setHeight(visualHeightForSample(trip, sample))
				.setElevationScaleFactor(1f)
				.setIsHidden(false)
				.setIsAccuracyCircleSupported(false)
				.setPinIconHorisontalAlignment(MapMarker.PinIconHorisontalAlignment.CenterHorizontal)
				.setPinIconVerticalAlignment(MapMarker.PinIconVerticalAlignment.CenterVertical)
				.setPinIcon(icon)
				.buildAndAddToCollection(collection)
		}
		if (markerId > PHOTO_MARKER_ID_START) photoMarkersCollection = collection
		photoGeometryDirty = false
	}

	private fun updateAircraftTether(
		sample: FlightSample?,
		altitude: Float?,
		groundAltitudeMeters: Float
	) {
		if (sample == null || altitude == null || altitude <= groundAltitudeMeters + MINIMUM_TETHER_HEIGHT_METERS) {
			if (tetherSample != null) aircraftTether?.setIsHidden(true)
			tetherSample = null
			return
		}
		if (tetherSample == sample && tetherAltitudeMeters == altitude && !aircraftGroundChanged(groundAltitudeMeters)) return
		// Keep the provider attached across fixes. Removing it blanks the line while the next
		// geometry is being prepared. A single tube also avoids two overlapping flat ribbons.
		val collection = aircraftLinesCollection ?: VectorLinesCollection(true).also { aircraftLinesCollection = it }
		val center = LatLon(sample.latitude, sample.longitude)
		// Distinct map coordinates survive native 2D clipping even for a vertical segment.
		val points = QVectorPointI().apply {
			add(point31(destination(center, TETHER_HORIZONTAL_OFFSET_METERS, 90.0)))
			add(point31(center))
		}
		val heights = QListFloat().apply {
			add(groundAltitudeMeters + TETHER_GROUND_CLEARANCE_METERS)
			add(altitude)
		}
		val width = TETHER_WIDTH_DP * GeometryWayDrawer.getVectorLineScale(application)
		val tether = aircraftTether
		if (tether == null) {
			aircraftTether = buildNativeStroke(collection, AIRCRAFT_LINE_ID_START, pointsOrder - 4,
				width, TETHER_COLOR, points, heights).also { enableFlightTube(it) }
		} else {
			updateNativeStroke(tether, width, points, heights)
		}
		tetherSample = sample
		tetherAltitudeMeters = altitude
		aircraftGroundAltitudeMeters = groundAltitudeMeters
	}

	private fun updateAircraftMarker(
		trip: FlightTrip?,
		sample: FlightSample?,
		altitude: Float?,
		iconSizePx: Int
	) {
		if (sample == null || altitude == null) {
			aircraftMarker?.setIsHidden(true)
			return
		}
		val model = aircraftModel ?: return
		val direction = sample.bearingDegrees ?: estimateBearing(trip, sample) ?: 0f
		if (aircraftMarker == null || aircraftMarkerSizePx != iconSizePx) {
			clearAircraftMarkerCollection()
			val collection = aircraftMarkerCollection ?: MapMarkersCollection().also {
				aircraftMarkerCollection = it
			}
			aircraftMarker = MapMarkerBuilder()
				.setMarkerId(AIRCRAFT_MARKER_ID)
				.setBaseOrder(pointsOrder - 8)
				.setPosition(point31(sample))
				.setHeight(altitude)
				.setElevationScaleFactor(1f)
				.setIsHidden(false)
				.setIsAccuracyCircleSupported(false)
				.setPinIconHorisontalAlignment(MapMarker.PinIconHorisontalAlignment.CenterHorizontal)
				.setPinIconVerticalAlignment(MapMarker.PinIconVerticalAlignment.CenterVertical)
				.setModel3D(model)
				.setModel3DMaxSizeInPixels(iconSizePx)
				.buildAndAddToCollection(collection)
			aircraftMarkerSizePx = iconSizePx
		}
		val marker = aircraftMarker ?: return
		marker.setPosition(point31(sample))
		marker.setHeight(altitude)
		// OsmAnd's model convention points along +X; this OBJ's nose points along +Z.
		marker.setModel3DDirection(direction + AIRCRAFT_MODEL_DIRECTION_OFFSET_DEGREES)
		marker.setIsHidden(false)
	}

	private fun aircraftIconSizePixels(tileBox: RotatedTileBox): Int {
		val currentTileBox = view?.currentRotatedTileBox?.takeIf { it.pixWidth > 1 && it.pixHeight > 1 } ?: tileBox
		val zoomProgress = ((currentTileBox.fullZoom - AIRCRAFT_MINIMUM_ZOOM) /
			(AIRCRAFT_MAXIMUM_ZOOM - AIRCRAFT_MINIMUM_ZOOM)).coerceIn(0.0, 1.0)
		val sizeDp = AIRCRAFT_MINIMUM_ICON_DP +
			(AIRCRAFT_MAXIMUM_ICON_DP - AIRCRAFT_MINIMUM_ICON_DP) * zoomProgress
		val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
		val rawSizePx = (sizeDp * density).roundToInt()
		val quantumPx = (AIRCRAFT_ICON_SIZE_QUANTUM_DP * density).roundToInt().coerceAtLeast(4)
		return (((rawSizePx + quantumPx / 2) / quantumPx) * quantumPx)
			.coerceAtLeast(AIRCRAFT_MINIMUM_BITMAP_PIXELS)
	}

	private fun aircraftGroundChanged(newGroundAltitudeMeters: Float): Boolean {
		val previous = aircraftGroundAltitudeMeters
		return !previous.isFinite() || abs(newGroundAltitudeMeters - previous) >= GROUND_REBUILD_DELTA_METERS
	}

	private fun destination(origin: LatLon, distanceMeters: Double, bearingDegrees: Double): LatLon =
		MapUtils.rhumbDestinationPoint(origin, distanceMeters, bearingDegrees)

	private fun resolveVisualHeights(samples: List<FlightSample>): FloatArray {
		val heights = FloatArray(samples.size) { Float.NaN }
		samples.forEachIndexed { index, sample ->
			sample.altitudeMeters?.takeIf(::isUsableAltitude)?.let {
				heights[index] = it.toFloat() + VISUAL_CLEARANCE_METERS
			}
		}
		for (range in contiguousLegRanges(samples)) {
			val known = range.filter { !heights[it].isNaN() }
			if (known.isEmpty()) {
				val denominator = (range.last - range.first).coerceAtLeast(1).toFloat()
				for (index in range) {
					val progress = (index - range.first) / denominator
					heights[index] = estimatedFlightAltitude(progress) + VISUAL_CLEARANCE_METERS
				}
				continue
			}

			val firstKnown = known.first()
			for (index in range.first until firstKnown) heights[index] = heights[firstKnown]
			for (knownIndex in 0 until known.lastIndex) {
				val from = known[knownIndex]
				val to = known[knownIndex + 1]
				val distance = (to - from).coerceAtLeast(1).toFloat()
				for (index in from + 1 until to) {
					val progress = (index - from) / distance
					heights[index] = heights[from] + (heights[to] - heights[from]) * progress
				}
			}
			val lastKnown = known.last()
			for (index in lastKnown + 1..range.last) heights[index] = heights[lastKnown]
		}
		return heights
	}

	internal fun visualHeightForSample(trip: FlightTrip?, sample: FlightSample): Float {
		sample.altitudeMeters?.takeIf(::isUsableAltitude)?.let {
			return it.toFloat() + VISUAL_CLEARANCE_METERS
		}
		val samples = trip?.samples.orEmpty()
		if (samples.isNotEmpty()) {
			if (nativeTrip !== trip || nativeHeights.size != samples.size) {
				nativeTrip = trip
				nativeHeights = resolveVisualHeights(samples)
			}
			return nativeHeights.getOrElse(findSamplePosition(samples, sample)) {
				DEFAULT_UNKNOWN_ALTITUDE_METERS
			}
		}
		return DEFAULT_UNKNOWN_ALTITUDE_METERS
	}

	private fun contiguousLegRanges(samples: List<FlightSample>): List<IntRange> {
		if (samples.isEmpty()) return emptyList()
		val ranges = mutableListOf<IntRange>()
		var start = 0
		for (index in 1 until samples.size) {
			if (samples[index].legIndex != samples[index - 1].legIndex) {
				ranges.add(start until index)
				start = index
			}
		}
		ranges.add(start..samples.lastIndex)
		return ranges
	}

	private fun point31(sample: FlightSample): PointI = PointI(
		MapUtils.get31TileNumberX(sample.longitude),
		MapUtils.get31TileNumberY(sample.latitude)
	)

	private fun point31(location: LatLon): PointI = PointI(
		MapUtils.get31TileNumberX(location.longitude),
		MapUtils.get31TileNumberY(location.latitude)
	)

	private fun createPointBitmap(pointColor: Int = POINT_COLOR): Bitmap {
		val scale = context.resources.displayMetrics.density.coerceAtLeast(1f)
		val size = (POINT_BITMAP_DP * scale).toInt().coerceAtLeast(10)
		return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
			val canvas = Canvas(bitmap)
			val center = size / 2f
			val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 4, 10, 14) }
			val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pointColor }
			canvas.drawCircle(center, center, size * 0.46f, halo)
			canvas.drawCircle(center, center, size * 0.28f, fill)
		}
	}

	private fun estimatedFlightAltitude(progress: Float): Float {
		val arc = sin(progress.coerceIn(0f, 1f) * PI).toFloat().coerceAtLeast(0f)
		return UNKNOWN_ENDPOINT_ALTITUDE_METERS + arc * UNKNOWN_CRUISE_ALTITUDE_METERS
	}

	private fun isUsableAltitude(value: Double): Boolean =
		!value.isNaN() && !value.isInfinite() && value in MIN_ALTITUDE_METERS..MAX_ALTITUDE_METERS

	private fun estimateBearing(trip: FlightTrip?, sample: FlightSample): Float? {
		val samples = trip?.samples ?: return null
		if (samples.size < 2) return null
		val index = findSamplePosition(samples, sample)
		val next = (index + 1..samples.lastIndex)
			.firstOrNull { position ->
				samples[position].legIndex == samples[index].legIndex &&
					!samePosition(samples[index], samples[position])
			}
			?.let(samples::get)
		val previous = (index - 1 downTo 0)
			.firstOrNull { position ->
				samples[position].legIndex == samples[index].legIndex &&
					!samePosition(samples[index], samples[position])
			}
			?.let(samples::get)
		val from = if (next != null) samples[index] else previous ?: return null
		val to = next ?: samples[index]
		return FlightTrackMath.bearingBetween(from, to)
	}

	private fun findSamplePosition(samples: List<FlightSample>, sample: FlightSample): Int {
		var index = sample.index.coerceIn(0, samples.lastIndex)
		if (samples[index].index != sample.index) {
			index = samples.indexOfFirst { it.index >= sample.index }.takeIf { it >= 0 } ?: index
		}
		return index
	}

	private fun samePosition(first: FlightSample, second: FlightSample): Boolean =
		kotlin.math.abs(first.latitude - second.latitude) < 1e-7 &&
			kotlin.math.abs(first.longitude - second.longitude) < 1e-7

	private fun clearRouteCollection() {
		val renderer = mapRenderer
		routeLinesCollection?.let { renderer?.removeSymbolsProvider(it) }
		routeLinesCollection = null
		routeStrokes.clear()
	}

	private fun clearPointCollection() {
		val renderer = mapRenderer
		pointMarkersCollection?.let { renderer?.removeSymbolsProvider(it) }
		pointMarkersCollection = null
		recordedPointMarkers.clear()
		recordedPointImage = null
		recordedPointImageDensity = Float.NaN
	}

	private fun clearPhotoCollection() {
		val renderer = mapRenderer
		photoMarkersCollection?.let { renderer?.removeSymbolsProvider(it) }
		photoMarkersCollection = null
	}

	private fun clearAircraftCollection() {
		clearAircraftLinesCollection()
		clearAircraftMarkerCollection()
	}

	private fun clearAircraftMarkerCollection() {
		val renderer = mapRenderer
		aircraftMarkerCollection?.let { renderer?.removeSymbolsProvider(it) }
		aircraftMarkerCollection = null
		aircraftMarker = null
		aircraftMarkerSizePx = 0
	}

	private fun clearAircraftLinesCollection() {
		val renderer = mapRenderer
		aircraftLinesCollection?.let { renderer?.removeSymbolsProvider(it) }
		aircraftLinesCollection = null
		aircraftTether = null
		tetherSample = null
		tetherAltitudeMeters = Float.NaN
	}

	private fun clearNativeCollections() {
		hypothesisCollection?.let { mapRenderer?.removeSymbolsProvider(it) }; hypothesisCollection=null; hypothesisLines.clear()
		clearRouteCollection()
		clearPointCollection()
		clearPhotoCollection()
		clearAircraftCollection()
		nativeTrip = null
		nativeHeights = FloatArray(0)
		aircraftGroundAltitudeMeters = Float.NaN
	}

	override fun cleanupResources() {
		clearNativeCollections()
		super.cleanupResources()
	}

	override fun onDraw(canvas: Canvas, tileBox: RotatedTileBox, settings: DrawSettings) = Unit

	// The fallback uses RotatedTileBox screen coordinates, like FlightViewConeLayer.
	// Asking the host to rotate the Canvas too would rotate the entire track twice.
	override fun drawInScreenPixels(): Boolean = true

	companion object {
		private const val MAXIMUM_NATIVE_POINTS = 1_200
		private const val TUBE_SLEEVE_WIDTH_DP = 9.6
		private const val TUBE_CORE_WIDTH_DP = 9.6
		private const val POINT_BITMAP_DP = 10f
		private const val AIRCRAFT_FALLBACK_BITMAP_ASSET = "flightmode/aircraft/flight_airliner_black.png"
		private const val AIRCRAFT_MINIMUM_ZOOM = 3.0
		private const val AIRCRAFT_MAXIMUM_ZOOM = 20.0
		private const val AIRCRAFT_MINIMUM_ICON_DP = 42.0 / 3.0
		private const val AIRCRAFT_MAXIMUM_ICON_DP = 110.0 / 3.0
		private const val AIRCRAFT_ICON_SIZE_QUANTUM_DP = 4.0 / 3.0
		private const val AIRCRAFT_MINIMUM_BITMAP_PIXELS = 16
		private const val AIRCRAFT_MODEL_DIRECTION_OFFSET_DEGREES = -90f
		private const val TETHER_WIDTH_DP = 8.2
		private const val TETHER_HORIZONTAL_OFFSET_METERS = 0.10
		private const val TETHER_GROUND_CLEARANCE_METERS = 1.5f
		private const val MINIMUM_TETHER_HEIGHT_METERS = 8f
		private const val GROUND_REBUILD_DELTA_METERS = 1f
		private const val VISUAL_CLEARANCE_METERS = 12f
		private const val DEFAULT_UNKNOWN_ALTITUDE_METERS = 1_000f
		private const val UNKNOWN_ENDPOINT_ALTITUDE_METERS = 250f
		private const val UNKNOWN_CRUISE_ALTITUDE_METERS = 9_750f
		private const val MIN_ALTITUDE_METERS = -500.0
		private const val MAX_ALTITUDE_METERS = 30_000.0
		private const val REPLAY_POINTS_Z_ORDER = 998.5f
		private const val AIRCRAFT_LINE_ID_START = 2_000_000_000
		private const val AIRCRAFT_MARKER_ID = 1_999_999_999
		private const val PHOTO_MARKER_ID_START = 1_900_000_000
		private val TUBE_SLEEVE_COLOR = Color.argb(230, 6, 15, 20)
		private val TUBE_CORE_COLOR = Color.BLACK
		private val GPS_GAP_COLOR = Color.rgb(255, 72, 72)
		private val GAP_SLEEVE_COLOR = Color.argb(230, 64, 0, 0)
		private val POINT_COLOR = Color.rgb(255, 145, 58)
		private val PHOTO_COLOR = Color.rgb(123, 224, 163)
		private val TETHER_COLOR = Color.rgb(255, 58, 58)
	}
}
