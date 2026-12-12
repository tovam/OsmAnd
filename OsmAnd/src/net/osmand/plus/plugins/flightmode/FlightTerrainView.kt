package net.osmand.plus.plugins.flightmode

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.AttributeSet
import net.osmand.util.DirectionalViewMatrix
import net.osmand.util.ResourceTransaction
import net.osmand.util.PreparedResourceQueue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.LinkedHashMap
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class FlightTerrainView @JvmOverloads constructor(
	context: Context,
	attributes: AttributeSet? = null
) : GLSurfaceView(context, attributes) {

	private var rendererErrorListener: ((String) -> Unit)? = null
	private var renderStatsListener: ((FlightTerrainRenderStats) -> Unit)? = null
	private var pickingFrameListener: ((FlightPickingFrame) -> Unit)? = null
	private var paused = false
	private val retryFrame = Runnable { if (!paused && isAttachedToWindow) requestRender() }
	private val terrainRenderer = TerrainRenderer(
		onError = { message -> post { rendererErrorListener?.invoke(message) } },
		onStats = { stats -> post { renderStatsListener?.invoke(stats) } },
		onPickingFrame = { frame -> post { pickingFrameListener?.invoke(frame) } },
		requestFrame = { post { if (!paused && isAttachedToWindow) requestRender() } },
		requestRetryFrame = { post { if (!paused) { removeCallbacks(retryFrame); postDelayed(retryFrame, 1_000L) } } }
	)

	fun release() {
		// Pending callbacks from a replaced GL surface must not poison its replacement.
		rendererErrorListener = null
		renderStatsListener = null
		pickingFrameListener = null
		onPause()
		terrainRenderer.stopPreparation()
	}

	init {
		setEGLContextClientVersion(2)
		setZOrderMediaOverlay(true)
		setPreserveEGLContextOnPause(true)
		setRenderer(terrainRenderer)
		renderMode = RENDERMODE_WHEN_DIRTY
	}

	override fun onDetachedFromWindow() {
		removeCallbacks(retryFrame)
		super.onDetachedFromWindow()
		terrainRenderer.stopPreparation()
	}

	override fun onPause() {
		if (paused) return
		paused = true
		removeCallbacks(retryFrame)
		// Wait for the GL thread before closing staging: it must not reopen the queue mid-pause.
		super.onPause()
		terrainRenderer.stopPreparation()
	}

	override fun onResume() {
		paused = false
		super.onResume()
		// onDrawFrame reopens staging; the resident GL textures/meshes remain reusable.
		requestRender()
	}

	internal fun updateScene(
		scene: FlightTerrainScene?,
		sample: FlightSample?,
		windowPlacement: FlightWindowPlacement,
		windowLook: FlightWindowLook,
		altitudeOverrideMeters: Float?,
		shadingEnabled: Boolean,
		shadowIntensity: Float,
		satelliteOpacity: Float,
		showSatelliteQualityOverlay: Boolean,
		terrainOpacity: Float,
		nativeMapOpacity: Float,
		spatialPhoto: FlightSpatialPhotoOverlay?,
		onRendererError: (String) -> Unit,
		onRenderStats: (FlightTerrainRenderStats) -> Unit,
		inspection: FlightPhotoInspection? = null,
		onPickingFrame: ((FlightPickingFrame) -> Unit)? = null,
		reliefMapCamera: FlightReliefMapCamera? = null,
		daylightOverride: Boolean = false,
	) {
		rendererErrorListener = onRendererError
		renderStatsListener = onRenderStats
		val enteringPointing = onPickingFrame != null && pickingFrameListener == null
		pickingFrameListener = onPickingFrame
		terrainRenderer.pickingEnabled = onPickingFrame != null
		if (enteringPointing) post {
			terrainRenderer.visiblePickingFrame?.let { pickingFrameListener?.invoke(it) }
		}
		terrainRenderer.update(
			scene,
			sample,
			windowPlacement,
			windowLook,
			altitudeOverrideMeters,
			shadingEnabled,
			shadowIntensity,
			satelliteOpacity,
			showSatelliteQualityOverlay,
			terrainOpacity,
			nativeMapOpacity,
			spatialPhoto,
			inspection,
			reliefMapCamera,
			daylightOverride,
		)
		if (!paused) requestRender()
	}

	private class TerrainRenderer(
		private val onError: (String) -> Unit,
		private val onStats: (FlightTerrainRenderStats) -> Unit,
		private val onPickingFrame: (FlightPickingFrame) -> Unit,
		private val requestFrame: () -> Unit,
		private val requestRetryFrame: () -> Unit
	) : GLSurfaceView.Renderer {
		@Volatile var pickingEnabled = false
		@Volatile var visiblePickingFrame: FlightPickingFrame? = null
			private set
		private var lastPickingFrame: FlightPickingFrame? = null
		private var pickingSourceScene: FlightTerrainScene? = null
		private var pickingRenderMeshes: List<RenderMesh>? = null
		private var pickingScene: FlightTerrainScene? = null

		@Volatile
		private var viewState = RenderViewState()
		private var displayedScene: FlightTerrainScene? = null
		private var retryUploadAfterNanos = 0L
		private var program = 0
		private var shadowProgram = 0
		private var photoProgram = 0
		private var inspectionRenderer: FlightInspectionRenderer? = null
		private var surfaceWidth = 1
		private var surfaceHeight = 1
		private var uploadedGeneration = Long.MIN_VALUE
		private var renderMeshes: List<RenderMesh> = emptyList()
		private val geometryCache = LinkedHashMap<FlightPreparedAssets.GeometryKey, CachedGeometry>(
			MAXIMUM_RENDER_GEOMETRIES + 1,
			0.75f,
			true
		)
		private val textureCache = LinkedHashMap<String, UploadedTexture>(32, 0.75f, true)
		private val pendingTextureUploads = linkedSetOf<String>()
		private var preparation = FlightPreparedAssets(requestFrame)
		private val imageKeys = HashMap<String, FlightPreparedAssets.ImageKey>()
		private var preparationGeneration = Long.MIN_VALUE
		private var preparationPhoto: FlightPreparedAssets.ImageKey? = null
		private var preparationDirty = true
		fun stopPreparation() { preparation.close() }
		private var lastReportedStats: FlightTerrainRenderStats? = null
		private var lastStatsReportNanos = 0L

		private var positionLocation = -1
		private var normalLocation = -1
		private var elevationLocation = -1
		private var textureCoordinateLocation = -1
		private var mvpLocation = -1
		private var depthBiasLocation = -1
		private var lightMvpLocation = -1
		private var cameraLocation = -1
		private var lightLocation = -1
		private var fogDistanceLocation = -1
		private var shadingLocation = -1
		private var skyColorLocation = -1
		private var daylightLocation = -1
		private var satelliteTextureLocation = -1
		private var hasSatelliteTextureLocation = -1
		private var satelliteOpacityLocation = -1
		private var qualityDebugEnabledLocation = -1
		private var qualityDebugColorLocation = -1
		private var terrainOpacityLocation = -1
		private var terrainReadyLocation = -1
		private var nativeMapTextureLocation = -1
		private var hasNativeMapTextureLocation = -1
		private var nativeMapOpacityLocation = -1
		private var shadowTextureLocation = -1
		private var shadowTexelSizeLocation = -1
		private var shadowsEnabledLocation = -1
		private var photoPositionLocation = -1
		private var photoTextureCoordinateLocation = -1
		private var photoMvpLocation = -1
		private var photoTextureLocation = -1
		private var photoOpacityLocation = -1
		private var photoColorRow0Location = -1
		private var photoColorRow1Location = -1
		private var photoColorRow2Location = -1
		private var photoColorRow3Location = -1
		private var photoColorOffsetLocation = -1
		private var photoTexture: UploadedPhotoTexture? = null
		private var maximumTextureEdge = DEFAULT_MAXIMUM_TEXTURE_EDGE

		private var shadowPositionLocation = -1
		private var shadowMvpLocation = -1
		private var shadowFrameBuffer = 0
		private var shadowTexture = 0
		private var shadowDepthBuffer = 0
		private var shadowMapSize = 0
		private var shadowAvailable = false
		private var shadowSceneGeneration = Long.MIN_VALUE
		private var shadowSunEast = Float.NaN
		private var shadowSunNorth = Float.NaN
		private var shadowSunUp = Float.NaN
		private var shadowFocusX = Float.NaN
		private var shadowFocusY = Float.NaN
		private var shadowFocusZ = Float.NaN
		private var shadowLightMvp = FloatArray(16)

		fun update(
			scene: FlightTerrainScene?,
			sample: FlightSample?,
			windowPlacement: FlightWindowPlacement,
			windowLook: FlightWindowLook,
			altitudeOverrideMeters: Float?,
			shadingEnabled: Boolean,
			shadowIntensity: Float,
			satelliteOpacity: Float,
			showSatelliteQualityOverlay: Boolean,
			terrainOpacity: Float,
			nativeMapOpacity: Float,
			spatialPhoto: FlightSpatialPhotoOverlay?,
			inspection: FlightPhotoInspection?,
			reliefMapCamera: FlightReliefMapCamera?,
			daylightOverride: Boolean,
		) {
			// One immutable publication: no frame can mix origins, aircraft and camera revisions.
			this.viewState = RenderViewState(
				scene = scene, sample = sample, inspection = inspection, reliefMapCamera = reliefMapCamera,
				daylightOverride = daylightOverride,
				windowPlacement = windowPlacement.clamped(), windowLook = windowLook.clamped(),
				altitudeOverrideMeters = altitudeOverrideMeters, spatialPhoto = spatialPhoto?.clamped(),
				shadingEnabled = shadingEnabled, shadowIntensity = shadowIntensity.coerceIn(0f, 1f),
				satelliteOpacity = satelliteOpacity.coerceIn(0f, 1f),
				showSatelliteQualityOverlay = showSatelliteQualityOverlay,
				terrainOpacity = terrainOpacity.coerceIn(0f, 1f), nativeMapOpacity = nativeMapOpacity.coerceIn(0f, 1f)
			)
		}

		override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
			// Context loss invalidates every GL name. Clear the default surface even on init failure.
			shadowFrameBuffer = 0
			shadowDepthBuffer = 0
			shadowTexture = 0
			shadowAvailable = false
			clearDefaultFrameBuffer(floatArrayOf(SKY_RED, SKY_GREEN, SKY_BLUE))
			try {
				program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
				// Optional effects must not take the terrain down with them.
				shadowProgram = optionalProgram("Shadows", SHADOW_VERTEX_SHADER, SHADOW_FRAGMENT_SHADER)
				photoProgram = optionalProgram("Photo", PHOTO_VERTEX_SHADER, PHOTO_FRAGMENT_SHADER)
				inspectionRenderer = try { FlightInspectionRenderer() } catch (error: RuntimeException) {
					onError("Photo inspection: ${error.message}")
					null
				}
				positionLocation = GLES20.glGetAttribLocation(program, "aPosition")
				normalLocation = GLES20.glGetAttribLocation(program, "aNormal")
				elevationLocation = GLES20.glGetAttribLocation(program, "aElevation")
				textureCoordinateLocation = GLES20.glGetAttribLocation(program, "aTexCoord")
				mvpLocation = GLES20.glGetUniformLocation(program, "uMvp")
				depthBiasLocation = GLES20.glGetUniformLocation(program, "uDepthBias")
				lightMvpLocation = GLES20.glGetUniformLocation(program, "uLightMvp")
				cameraLocation = GLES20.glGetUniformLocation(program, "uCameraPosition")
				lightLocation = GLES20.glGetUniformLocation(program, "uLightDirection")
				fogDistanceLocation = GLES20.glGetUniformLocation(program, "uFogDistance")
				shadingLocation = GLES20.glGetUniformLocation(program, "uShadingEnabled")
				skyColorLocation = GLES20.glGetUniformLocation(program, "uSkyColor")
				daylightLocation = GLES20.glGetUniformLocation(program, "uDaylight")
				satelliteTextureLocation = GLES20.glGetUniformLocation(program, "uSatelliteTexture")
				hasSatelliteTextureLocation = GLES20.glGetUniformLocation(program, "uHasSatelliteTexture")
				satelliteOpacityLocation = GLES20.glGetUniformLocation(program, "uSatelliteOpacity")
				qualityDebugEnabledLocation = GLES20.glGetUniformLocation(program, "uQualityDebugEnabled")
				qualityDebugColorLocation = GLES20.glGetUniformLocation(program, "uQualityDebugColor")
				terrainOpacityLocation = GLES20.glGetUniformLocation(program, "uTerrainOpacity")
				terrainReadyLocation = GLES20.glGetUniformLocation(program, "uTerrainReady")
				nativeMapTextureLocation = GLES20.glGetUniformLocation(program, "uNativeMapTexture")
				hasNativeMapTextureLocation = GLES20.glGetUniformLocation(program, "uHasNativeMapTexture")
				nativeMapOpacityLocation = GLES20.glGetUniformLocation(program, "uNativeMapOpacity")
				shadowTextureLocation = GLES20.glGetUniformLocation(program, "uShadowMap")
				shadowTexelSizeLocation = GLES20.glGetUniformLocation(program, "uShadowTexelSize")
				shadowsEnabledLocation = GLES20.glGetUniformLocation(program, "uShadowsEnabled")
				photoPositionLocation = GLES20.glGetAttribLocation(photoProgram, "aPosition")
				photoTextureCoordinateLocation = GLES20.glGetAttribLocation(photoProgram, "aTexCoord")
				photoMvpLocation = GLES20.glGetUniformLocation(photoProgram, "uMvp")
				photoTextureLocation = GLES20.glGetUniformLocation(photoProgram, "uPhotoTexture")
				photoOpacityLocation = GLES20.glGetUniformLocation(photoProgram, "uOpacity")
				photoColorRow0Location = GLES20.glGetUniformLocation(photoProgram, "uColorRow0")
				photoColorRow1Location = GLES20.glGetUniformLocation(photoProgram, "uColorRow1")
				photoColorRow2Location = GLES20.glGetUniformLocation(photoProgram, "uColorRow2")
				photoColorRow3Location = GLES20.glGetUniformLocation(photoProgram, "uColorRow3")
				photoColorOffsetLocation = GLES20.glGetUniformLocation(photoProgram, "uColorOffset")
				shadowPositionLocation = GLES20.glGetAttribLocation(shadowProgram, "aPosition")
				shadowMvpLocation = GLES20.glGetUniformLocation(shadowProgram, "uLightMvp")
				shadowAvailable = shadowProgram != 0 && try { createShadowResources() } catch (error: RuntimeException) {
					releaseShadowResources()
					onError("Shadows: ${error.message}")
					false
				}
				GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
				uploadedGeneration = Long.MIN_VALUE
				displayedScene = null
				retryUploadAfterNanos = 0L
				renderMeshes = emptyList()
				geometryCache.clear()
				textureCache.clear()
				pendingTextureUploads.clear()
				preparation.close()
				preparation = FlightPreparedAssets(requestFrame)
				preparationGeneration = Long.MIN_VALUE
				preparationDirty = true
				lastReportedStats = null
				lastStatsReportNanos = 0L
				shadowSceneGeneration = Long.MIN_VALUE
				photoTexture = null
				val textureLimits = IntArray(1)
				GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, textureLimits, 0)
				maximumTextureEdge = textureLimits[0].coerceAtLeast(MINIMUM_TEXTURE_EDGE)
				GLES20.glEnable(GLES20.GL_DEPTH_TEST)
				GLES20.glDepthFunc(GLES20.GL_LEQUAL)
				GLES20.glDisable(GLES20.GL_CULL_FACE)
				GLES20.glDisable(GLES20.GL_DITHER)
				GLES20.glClearColor(SKY_RED, SKY_GREEN, SKY_BLUE, 1f)
			} catch (error: RuntimeException) {
				program = 0
				visiblePickingFrame = null
				onError(error.message ?: "Initialisation OpenGL impossible")
			}
		}

		private fun optionalProgram(label: String, vertex: String, fragment: String): Int = try {
			createProgram(vertex, fragment)
		} catch (error: RuntimeException) {
			onError("$label: ${error.message}")
			0
		}

		override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
			surfaceWidth = width.coerceAtLeast(1)
			surfaceHeight = height.coerceAtLeast(1)
			GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
		}

		override fun onDrawFrame(gl: GL10?) {
			try {
				drawFrame()
			} catch (error: RuntimeException) {
				// Keep the GL thread alive so an explicit retry can replace this surface.
				program = 0
				visiblePickingFrame = null
				clearDefaultFrameBuffer(floatArrayOf(SKY_RED, SKY_GREEN, SKY_BLUE))
				onError(error.message ?: "OpenGL rendering failed")
			}
		}

		private fun drawFrame() {
			if (program == 0) {
				visiblePickingFrame = null
				clearDefaultFrameBuffer(floatArrayOf(SKY_RED, SKY_GREEN, SKY_BLUE))
				return
			}
			val currentViewState = viewState
			var currentScene = currentViewState.scene
			val currentSample = currentViewState.sample
			val shadingEnabled = currentViewState.shadingEnabled
			val shadowIntensity = currentViewState.shadowIntensity
			val satelliteOpacity = currentViewState.satelliteOpacity
			val showSatelliteQualityOverlay = currentViewState.showSatelliteQualityOverlay
			val terrainOpacity = currentViewState.terrainOpacity
			val nativeMapOpacity = currentViewState.nativeMapOpacity
			val currentWindowPlacement = currentViewState.windowPlacement
			// Camera, cabin overlays and the spatial photo must consume the exact same
			// gesture pose. A second renderer-only interpolation made the terrain lag
			// behind the photo and turned continuous drags into visible steps.
			val currentWindowLook = currentViewState.windowLook
			val currentSpatialPhoto = currentViewState.spatialPhoto
			val inspection = currentViewState.inspection
			val mapCamera = currentViewState.reliefMapCamera
			val latitude = mapCamera?.eyeLatitude ?: inspection?.camera?.eyeLatitude ?: currentSample?.latitude ?: currentScene?.centerLatitude ?: 0.0
			val longitude = mapCamera?.eyeLongitude ?: inspection?.camera?.eyeLongitude ?: currentSample?.longitude ?: currentScene?.centerLongitude ?: 0.0
			val sun = if (currentViewState.daylightOverride) FlightSunVector(-0.4f, -0.3f, 0.8660254f)
			else FlightSunPosition.direction(
				currentSample?.timestampMillis ?: System.currentTimeMillis(),
				latitude,
				longitude
			)
			val daylight = ((sun.up + 0.08f) / 0.22f).coerceIn(0f, 1f)
			val sky = skyColor(daylight)
			if (currentScene == null) {
				visiblePickingFrame = null
				clearDefaultFrameBuffer(sky)
				return
			}
			if (preparation.closed) {
				preparation = FlightPreparedAssets(requestFrame)
				preparationDirty = true
			}
			reconcilePreparation(currentScene, currentViewState.spatialPhoto)
			if (uploadedGeneration != currentScene.generation && System.nanoTime() >= retryUploadAfterNanos) {
				try {
					if (replaceRenderMeshes(currentScene)) {
						uploadedGeneration = currentScene.generation
					}
					if (renderMeshes.isNotEmpty() && compatibleOrigin(currentScene, displayedScene)) displayedScene = currentScene
					retryUploadAfterNanos = 0L
				} catch (error: RuntimeException) {
					// Keep every last-good resource and its coordinate origin; retry this revision.
					retryUploadAfterNanos = System.nanoTime() + 1_000_000_000L
					onError(error.message ?: "Terrain GPU upload failed")
					requestRetryFrame()
				}
			}
			if (uploadedGeneration != currentScene.generation) {
				// Workers wake us when data arrives. Only already-ready uploads need another frame.
				if (System.nanoTime() >= retryUploadAfterNanos && currentScene.meshes.any { mesh ->
					val key = FlightPreparedAssets.GeometryKey(mesh.vertices, mesh.indices)
					key !in geometryCache && preparation.isReady(key)
				}) requestFrame()
				currentScene = displayedScene ?: currentScene
			}
			processTextureUploads()
			publishRenderStats()
			if (renderMeshes.isEmpty()) {
				visiblePickingFrame = null
				clearDefaultFrameBuffer(sky)
				requestReadyTextureFrame()
				return
			}

			// The aircraft can move 8 km before retargeting. The old centre may be a valley,
			// so using its elevation can put a low-altitude camera inside the new hillside.
			val ground = FlightTerrainFloor.elevationAt(currentScene.meshes, latitude, longitude) ?: 0f
			val reportedAltitude = currentViewState.altitudeOverrideMeters
				?: currentSample?.altitudeMeters?.toFloat()
				?: DEFAULT_FLIGHT_ALTITUDE_METERS
			val altitude = mapCamera?.eyeAltitudeMeters?.let { max(it, ground + MINIMUM_GROUND_CLEARANCE_METERS) }
				?: inspection?.camera?.eyeAltitudeMeters ?: max(reportedAltitude, ground + MINIMUM_GROUND_CLEARANCE_METERS)
			val coordinates = FlightTerrainCoordinates(
				currentScene.coordinateOriginLatitude,
				currentScene.coordinateOriginLongitude
			)
			val camera = coordinates.toLocal(latitude, longitude, altitude.toDouble())
			val groundFocus = coordinates.toLocal(latitude, longitude, 0.0)
			val lightDirection = coordinates.vectorToLocal(
				latitude,
				longitude,
				sun.east,
				sun.up,
				-sun.north
			)

			// Cast shadows are intentionally local to the aircraft. A single shadow map
			// stretched over the whole 300 km scene had too little precision and exposed
			// its moving projection boundary as a false east/west "night" line.
			val lightMvp = createLightMvp(
				currentScene,
				lightDirection,
				groundFocus[0],
				groundFocus[1],
				groundFocus[2]
			)
			val shadowStrength = if (mapCamera == null && shadingEnabled && shadowAvailable && sun.up > MINIMUM_SHADOW_SUN_UP) {
				shadowIntensity
			} else 0f
			val shadowsActive = shadowStrength > 0f
			if (shadowsActive && shouldUpdateShadowMap(
					currentScene,
					lightDirection,
					groundFocus[0],
					groundFocus[1],
					groundFocus[2]
				)
			) {
				renderShadowMap(lightMvp)
				lightMvp.copyInto(shadowLightMvp)
				shadowSceneGeneration = currentScene.geometryGeneration
				shadowSunEast = lightDirection[0]
				shadowSunNorth = lightDirection[2]
				shadowSunUp = lightDirection[1]
				shadowFocusX = groundFocus[0]
				shadowFocusY = groundFocus[1]
				shadowFocusZ = groundFocus[2]
			}
			clearDefaultFrameBuffer(sky)
			val bearing = currentSample?.bearingDegrees ?: DEFAULT_BEARING_DEGREES
			val geometry = currentWindowPlacement.geometry()
			val viewAzimuth = Math.toRadians(
				(inspection?.camera?.viewAzimuthDegrees ?: currentWindowPlacement.viewAzimuthDegrees(bearing, currentWindowLook)).toDouble()
			)
			val viewElevation = inspection?.camera?.viewElevationDegrees?.let { Math.toRadians(it.toDouble()) }
				?: (geometry.elevationRadians + Math.toRadians(currentWindowLook.pitchDegrees.toDouble()))
					.coerceIn(Math.toRadians(-89.0), Math.toRadians(45.0))
			val horizontalDirection = cos(viewElevation)
			val directionX = (sin(viewAzimuth) * horizontalDirection).toFloat()
			val directionY = sin(viewElevation).toFloat()
			val directionZ = (-cos(viewAzimuth) * horizontalDirection).toFloat()
			val viewDirection = mapCamera?.direction(coordinates, camera) ?: coordinates.vectorToLocal(
				latitude,
				longitude,
				directionX,
				directionY,
				directionZ
			)
			val cameraUp = mapCamera?.up(coordinates) ?: coordinates.vectorToLocal(latitude, longitude, 0f, 1f, 0f)

			// Never form eye + a one-metre direction: at distant scene origins float
			// cancellation quantizes yaw/pitch even when touch input is continuous.
			val view = DirectionalViewMatrix.create(camera, viewDirection, cameraUp)
			val projection = windowProjection(currentWindowPlacement, currentScene.radiusKm)
			inspection?.camera?.let { pose ->
				Matrix.perspectiveM(projection, 0, pose.verticalFieldOfViewDegrees.coerceIn(1f,170f),
					surfaceWidth.toFloat()/surfaceHeight, NEAR_PLANE_METERS,
					max(MINIMUM_FAR_PLANE_METERS,currentScene.radiusKm*2200f))
			}
			mapCamera?.let { pose ->
				Matrix.perspectiveM(projection, 0, pose.fieldOfViewDegrees,
					surfaceWidth.toFloat() / surfaceHeight, max(NEAR_PLANE_METERS, pose.pose.widthMeters.toFloat() * 0.001f),
					max(MINIMUM_FAR_PLANE_METERS, max(currentScene.radiusKm * 2200f, pose.pose.widthMeters.toFloat() * 4f)))
			}
			val mvp = FloatArray(16)
			Matrix.multiplyMM(mvp, 0, projection, 0, view, 0)

			GLES20.glUseProgram(program)
			GLES20.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
			GLES20.glUniformMatrix4fv(
				lightMvpLocation,
				1,
				false,
				if (shadowsActive) shadowLightMvp else lightMvp,
				0
			)
			GLES20.glUniform3f(cameraLocation, camera[0], camera[1], camera[2])
			GLES20.glUniform3f(lightLocation, lightDirection[0], lightDirection[1], lightDirection[2])
			GLES20.glUniform1f(fogDistanceLocation, if (mapCamera != null) 10_000_000f else currentScene.radiusKm * 1_000f * 0.92f)
			// Keep directional relief lighting deliberately subtle. Cast-shadow strength
			// is controlled separately below; using the full shadow slider here used to
			// dim every slope and made the toggle look like a global dark overlay.
			GLES20.glUniform1f(
				shadingLocation,
				if (shadingEnabled) RELIEF_LIGHTING_STRENGTH * shadowIntensity else 0f
			)
			GLES20.glUniform3f(skyColorLocation, sky[0], sky[1], sky[2])
			GLES20.glUniform1f(daylightLocation, if (mapCamera != null) 1f else daylight)
			GLES20.glUniform1f(satelliteOpacityLocation, satelliteOpacity)
			GLES20.glUniform1f(qualityDebugEnabledLocation, if (showSatelliteQualityOverlay) 1f else 0f)
			GLES20.glUniform1f(terrainOpacityLocation, terrainOpacity)
			GLES20.glUniform1f(nativeMapOpacityLocation, nativeMapOpacity)
			GLES20.glUniform1f(shadowsEnabledLocation, shadowStrength)
			GLES20.glUniform2f(
				shadowTexelSizeLocation,
				if (shadowMapSize > 0) 1f / shadowMapSize else 0f,
				if (shadowMapSize > 0) 1f / shadowMapSize else 0f
			)
			GLES20.glUniform1i(satelliteTextureLocation, SATELLITE_TEXTURE_UNIT)
			GLES20.glUniform1i(nativeMapTextureLocation, NATIVE_MAP_TEXTURE_UNIT)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + SHADOW_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (shadowsActive) shadowTexture else 0)
			GLES20.glUniform1i(shadowTextureLocation, SHADOW_TEXTURE_UNIT)
			for (mesh in renderMeshes) drawMesh(mesh)
			GLES20.glDisableVertexAttribArray(positionLocation)
			GLES20.glDisableVertexAttribArray(normalLocation)
			GLES20.glDisableVertexAttribArray(elevationLocation)
			GLES20.glDisableVertexAttribArray(textureCoordinateLocation)
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + SHADOW_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + NATIVE_MAP_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
			drawSpatialPhoto(currentScene, currentSpatialPhoto, mvp)
			inspection?.let { inspectionRenderer?.draw(it, coordinates, camera, mvp) }
			// Retain the exact rendered camera even when the pointing toggle is off. Enabling
			// it can then use visible ground immediately, without waiting for another GL frame.
			if (pickingSourceScene !== currentScene || pickingRenderMeshes !== renderMeshes) {
				pickingSourceScene = currentScene
				pickingRenderMeshes = renderMeshes
				pickingScene = currentScene.copy(meshes = renderMeshes.map { mesh ->
					FlightTerrainMesh(mesh.geometry.tileId, mesh.geometry.sourceVertices, mesh.geometry.sourceIndices,
						refinementLevel = mesh.refinementLevel, terrainAvailable = mesh.terrainAvailable)
				})
			}
			val inverse = FloatArray(16)
			if (Matrix.invertM(inverse, 0, mvp, 0)) {
				val frame = FlightPickingFrame(requireNotNull(pickingScene), camera.map { it.toDouble() }.toDoubleArray(), mvp, inverse)
				visiblePickingFrame = frame
				if (pickingEnabled && lastPickingFrame?.sameView(frame) != true) {
					lastPickingFrame = frame
					onPickingFrame(frame)
				}
			} else visiblePickingFrame = null
			if (!pickingEnabled) lastPickingFrame = null
			requestReadyTextureFrame()
		}

		private fun requestReadyTextureFrame() {
			if (preparationDirty || pendingTextureUploads.any { path ->
				imageKeys[path]?.let(preparation::isReady) == true
			}) requestFrame()
		}

		private fun windowProjection(placement: FlightWindowPlacement, radiusKm: Int): FloatArray {
			val projection = FloatArray(16)
			val aspect = surfaceWidth.toFloat() / surfaceHeight
			val far = max(MINIMUM_FAR_PLANE_METERS, radiusKm * 1_000f * 2.2f)
			val fieldOfView = placement.verticalFieldOfViewDegrees()
			Matrix.perspectiveM(projection, 0, fieldOfView, aspect, NEAR_PLANE_METERS, far)
			return projection
		}

		private fun drawMesh(mesh: RenderMesh) {
			val strideBytes = FlightTerrainMeshBuilder.VERTEX_COMPONENTS * FLOAT_BYTES
			val geometry = mesh.geometry
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, geometry.vertexBufferId)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, geometry.indexBufferId)
			GLES20.glEnableVertexAttribArray(positionLocation)
			GLES20.glVertexAttribPointer(positionLocation, 3, GLES20.GL_FLOAT, false, strideBytes, 0)
			GLES20.glEnableVertexAttribArray(normalLocation)
			GLES20.glVertexAttribPointer(
				normalLocation,
				3,
				GLES20.GL_FLOAT,
				false,
				strideBytes,
				3 * FLOAT_BYTES
			)
			GLES20.glEnableVertexAttribArray(elevationLocation)
			GLES20.glVertexAttribPointer(
				elevationLocation,
				1,
				GLES20.GL_FLOAT,
				false,
				strideBytes,
				6 * FLOAT_BYTES
			)
			GLES20.glEnableVertexAttribArray(textureCoordinateLocation)
			GLES20.glVertexAttribPointer(
				textureCoordinateLocation,
				2,
				GLES20.GL_FLOAT,
				false,
				strideBytes,
				7 * FLOAT_BYTES
			)
			GLES20.glUniform1f(depthBiasLocation, mesh.refinementLevel * REFINEMENT_DEPTH_BIAS)
			val detailedTextureId = mesh.satelliteTexturePath?.let { textureCache[it]?.id } ?: 0
			val standardTextureId = mesh.standardSatelliteTexturePath?.let { textureCache[it]?.id } ?: 0
			val satelliteTextureId = if (detailedTextureId != 0) {
				detailedTextureId
			} else if (mesh.satelliteTextureTier != FlightTerrainTextureTier.OVERVIEW) {
				standardTextureId
			} else 0
			val activeTextureTier = when {
				detailedTextureId != 0 -> mesh.satelliteTextureTier
				standardTextureId != 0 && mesh.satelliteTextureTier != FlightTerrainTextureTier.OVERVIEW ->
					FlightTerrainTextureTier.STANDARD
				else -> FlightTerrainTextureTier.OVERVIEW
			}
			val qualityColor = qualityDebugColor(activeTextureTier)
			GLES20.glUniform3f(
				qualityDebugColorLocation,
				qualityColor[0],
				qualityColor[1],
				qualityColor[2]
			)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + SATELLITE_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, satelliteTextureId)
			GLES20.glUniform1f(hasSatelliteTextureLocation, if (satelliteTextureId != 0) 1f else 0f)
			val nativeMapTextureId = mesh.nativeMapTexturePath?.let { textureCache[it]?.id } ?: 0
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + NATIVE_MAP_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, nativeMapTextureId)
			GLES20.glUniform1f(hasNativeMapTextureLocation, if (nativeMapTextureId != 0) 1f else 0f)
			GLES20.glUniform1f(terrainReadyLocation, if (mesh.terrainAvailable) 1f else 0f)
			GLES20.glDrawElements(GLES20.GL_TRIANGLES, geometry.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
		}

		private fun drawSpatialPhoto(
			scene: FlightTerrainScene,
			photo: FlightSpatialPhotoOverlay?,
			mvp: FloatArray
		) {
			if (photo == null) {
				releasePhotoTexture()
				return
			}
			if (photoProgram == 0 || photo.opacity <= 0f) return
			val texture = ensurePhotoTexture(photoImageKey(photo)) ?: return
			val pose = photo.pose.clampedOrNull() ?: return
			val coordinates = FlightTerrainCoordinates(
				scene.coordinateOriginLatitude,
				scene.coordinateOriginLongitude
			)
			val eyeAltitude = pose.eyeAltitudeMeters ?: DEFAULT_FLIGHT_ALTITUDE_METERS
			val distance = (abs(eyeAltitude) * PHOTO_PLANE_ALTITUDE_FACTOR)
				.coerceIn(MINIMUM_PHOTO_PLANE_DISTANCE_METERS, MAXIMUM_PHOTO_PLANE_DISTANCE_METERS)
			val positions = FlightPhotoProjection(
				pose.copy(eyeAltitudeMeters = eyeAltitude),
				texture.width.toFloat() / texture.height.coerceAtLeast(1),
				photo.scale, photo.offsetXFraction, photo.offsetYFraction, photo.rotationDegrees
			).vertices(coordinates, distance)
			val positionBuffer = directFloatBuffer(positions)
			val textureBuffer = directFloatBuffer(
				floatArrayOf(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f)
			)
			val color = FlightPhotoColorMatrix.values(photo.imageAdjustments)

			GLES20.glUseProgram(photoProgram)
			GLES20.glUniformMatrix4fv(photoMvpLocation, 1, false, mvp, 0)
			GLES20.glUniform1f(photoOpacityLocation, photo.opacity)
			GLES20.glUniform4f(photoColorRow0Location, color[0], color[1], color[2], color[3])
			GLES20.glUniform4f(photoColorRow1Location, color[5], color[6], color[7], color[8])
			GLES20.glUniform4f(photoColorRow2Location, color[10], color[11], color[12], color[13])
			GLES20.glUniform4f(photoColorRow3Location, color[15], color[16], color[17], color[18])
			GLES20.glUniform4f(
				photoColorOffsetLocation,
				color[4] / 255f,
				color[9] / 255f,
				color[14] / 255f,
				color[19] / 255f
			)
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
			GLES20.glEnableVertexAttribArray(photoPositionLocation)
			GLES20.glVertexAttribPointer(photoPositionLocation, 3, GLES20.GL_FLOAT, false, 0, positionBuffer)
			GLES20.glEnableVertexAttribArray(photoTextureCoordinateLocation)
			GLES20.glVertexAttribPointer(photoTextureCoordinateLocation, 2, GLES20.GL_FLOAT, false, 0, textureBuffer)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + PHOTO_TEXTURE_UNIT)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture.id)
			GLES20.glUniform1i(photoTextureLocation, PHOTO_TEXTURE_UNIT)
			GLES20.glEnable(GLES20.GL_DEPTH_TEST)
			GLES20.glDepthMask(false)
			GLES20.glEnable(GLES20.GL_BLEND)
			GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
			GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
			GLES20.glDisable(GLES20.GL_BLEND)
			GLES20.glDepthMask(true)
			GLES20.glEnable(GLES20.GL_DEPTH_TEST)
			GLES20.glDisableVertexAttribArray(photoPositionLocation)
			GLES20.glDisableVertexAttribArray(photoTextureCoordinateLocation)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
			GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
		}

		private fun directFloatBuffer(values: FloatArray) = ByteBuffer
			.allocateDirect(values.size * FLOAT_BYTES)
			.order(ByteOrder.nativeOrder())
			.asFloatBuffer()
			.apply { put(values).position(0) }

		private fun normalized(vector: FloatArray): FloatArray? {
			val length = sqrt(
				vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2]
			)
			if (!length.isFinite() || length < 1e-5f) return null
			return FloatArray(3) { index -> vector[index] / length }
		}

		private fun cross(first: FloatArray, second: FloatArray): FloatArray = floatArrayOf(
			first[1] * second[2] - first[2] * second[1],
			first[2] * second[0] - first[0] * second[2],
			first[0] * second[1] - first[1] * second[0]
		)

		private fun qualityDebugColor(tier: FlightTerrainTextureTier): FloatArray = when (tier) {
			FlightTerrainTextureTier.OVERVIEW -> QUALITY_DEBUG_OVERVIEW
			FlightTerrainTextureTier.STANDARD -> QUALITY_DEBUG_STANDARD
			FlightTerrainTextureTier.HIGH -> QUALITY_DEBUG_HIGH
			FlightTerrainTextureTier.ULTRA -> QUALITY_DEBUG_ULTRA
			FlightTerrainTextureTier.ULTRA_PLUS -> QUALITY_DEBUG_ULTRA_PLUS
			FlightTerrainTextureTier.ULTRA_PLUS_PLUS -> QUALITY_DEBUG_ULTRA_PLUS_PLUS
			FlightTerrainTextureTier.ULTRA_PLUS_PLUS_PLUS -> QUALITY_DEBUG_ULTRA_PLUS_PLUS_PLUS
		}

		private fun clearDefaultFrameBuffer(sky: FloatArray) {
			GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
			GLES20.glViewport(0, 0, surfaceWidth, surfaceHeight)
			GLES20.glClearColor(sky[0], sky[1], sky[2], 1f)
			GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
		}

		private fun createLightMvp(
			scene: FlightTerrainScene,
			lightDirection: FloatArray,
			focusX: Float,
			focusY: Float,
			focusZ: Float
		): FloatArray {
			val extent = (scene.radiusKm * 1_000f * SHADOW_EXTENT_MULTIPLIER)
				.coerceIn(MINIMUM_SHADOW_EXTENT_METERS, MAXIMUM_SHADOW_EXTENT_METERS)
			val distance = extent * SHADOW_LIGHT_DISTANCE_MULTIPLIER
			val lightX = lightDirection[0]
			val lightY = lightDirection[1]
			val lightZ = lightDirection[2]
			val view = FloatArray(16)
			val useAlternateUp = abs(lightY) > 0.92f
			Matrix.setLookAtM(
				view,
				0,
				focusX + lightX * distance,
				focusY + lightY * distance,
				focusZ + lightZ * distance,
				focusX,
				focusY,
				focusZ,
				0f,
				if (useAlternateUp) 0f else 1f,
				if (useAlternateUp) 1f else 0f
			)
			val projection = FloatArray(16)
			Matrix.orthoM(
				projection,
				0,
				-extent,
				extent,
				-extent,
				extent,
				distance - extent * SHADOW_DEPTH_MULTIPLIER,
				distance + extent * SHADOW_DEPTH_MULTIPLIER
			)
			return FloatArray(16).also { Matrix.multiplyMM(it, 0, projection, 0, view, 0) }
		}

		private fun renderShadowMap(lightMvp: FloatArray) {
			GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFrameBuffer)
			GLES20.glViewport(0, 0, shadowMapSize, shadowMapSize)
			GLES20.glClearColor(1f, 1f, 1f, 1f)
			GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
			GLES20.glUseProgram(shadowProgram)
			GLES20.glUniformMatrix4fv(shadowMvpLocation, 1, false, lightMvp, 0)
			GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
			GLES20.glPolygonOffset(SHADOW_POLYGON_OFFSET_FACTOR, SHADOW_POLYGON_OFFSET_UNITS)
			val strideBytes = FlightTerrainMeshBuilder.VERTEX_COMPONENTS * FLOAT_BYTES
			for (mesh in renderMeshes) {
				val geometry = mesh.geometry
				GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, geometry.vertexBufferId)
				GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, geometry.indexBufferId)
				GLES20.glEnableVertexAttribArray(shadowPositionLocation)
				GLES20.glVertexAttribPointer(
					shadowPositionLocation,
					3,
					GLES20.GL_FLOAT,
					false,
					strideBytes,
					0
				)
				GLES20.glDrawElements(
					GLES20.GL_TRIANGLES,
					geometry.indexCount,
					GLES20.GL_UNSIGNED_SHORT,
					0
				)
			}
			GLES20.glDisableVertexAttribArray(shadowPositionLocation)
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
			GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
		}

		private fun shouldUpdateShadowMap(
			scene: FlightTerrainScene,
			lightDirection: FloatArray,
			focusX: Float,
			focusY: Float,
			focusZ: Float
		): Boolean {
			if (shadowSceneGeneration != scene.geometryGeneration || shadowSunEast.isNaN()) return true
			val focusDeltaX = focusX - shadowFocusX
			val focusDeltaY = focusY - shadowFocusY
			val focusDeltaZ = focusZ - shadowFocusZ
			if (focusDeltaX * focusDeltaX + focusDeltaY * focusDeltaY + focusDeltaZ * focusDeltaZ >
				SHADOW_FOCUS_UPDATE_DISTANCE_SQUARED
			) {
				return true
			}
			val eastDelta = lightDirection[0] - shadowSunEast
			val northDelta = lightDirection[2] - shadowSunNorth
			val upDelta = lightDirection[1] - shadowSunUp
			return eastDelta * eastDelta + northDelta * northDelta + upDelta * upDelta >
				SHADOW_DIRECTION_EPSILON_SQUARED
		}

		private fun skyColor(daylight: Float): FloatArray {
			val twilight = ((daylight - 0.05f) / 0.45f).coerceIn(0f, 1f)
			val day = ((daylight - 0.35f) / 0.65f).coerceIn(0f, 1f)
			val red = mix(NIGHT_SKY_RED, TWILIGHT_SKY_RED, twilight)
			val green = mix(NIGHT_SKY_GREEN, TWILIGHT_SKY_GREEN, twilight)
			val blue = mix(NIGHT_SKY_BLUE, TWILIGHT_SKY_BLUE, twilight)
			return floatArrayOf(
				mix(red, SKY_RED, day),
				mix(green, SKY_GREEN, day),
				mix(blue, SKY_BLUE, day)
			)
		}

		private fun mix(from: Float, to: Float, amount: Float): Float = from + (to - from) * amount

		private fun createShadowResources(): Boolean {
			val maximumTextureSize = IntArray(1)
			val maximumRenderBufferSize = IntArray(1)
			GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maximumTextureSize, 0)
			GLES20.glGetIntegerv(GLES20.GL_MAX_RENDERBUFFER_SIZE, maximumRenderBufferSize, 0)
			shadowMapSize = min(
				PREFERRED_SHADOW_MAP_SIZE,
				min(maximumTextureSize[0], maximumRenderBufferSize[0])
			)
			if (shadowMapSize < MINIMUM_SHADOW_MAP_SIZE) return false

			val textureIds = IntArray(1)
			GLES20.glGenTextures(1, textureIds, 0)
			shadowTexture = textureIds[0]
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, shadowTexture)
			GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
			GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
			GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
			GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
			GLES20.glTexImage2D(
				GLES20.GL_TEXTURE_2D,
				0,
				GLES20.GL_RGBA,
				shadowMapSize,
				shadowMapSize,
				0,
				GLES20.GL_RGBA,
				GLES20.GL_UNSIGNED_BYTE,
				null
			)

			val depthIds = IntArray(1)
			GLES20.glGenRenderbuffers(1, depthIds, 0)
			shadowDepthBuffer = depthIds[0]
			GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, shadowDepthBuffer)
			GLES20.glRenderbufferStorage(
				GLES20.GL_RENDERBUFFER,
				GLES20.GL_DEPTH_COMPONENT16,
				shadowMapSize,
				shadowMapSize
			)

			val frameBufferIds = IntArray(1)
			GLES20.glGenFramebuffers(1, frameBufferIds, 0)
			shadowFrameBuffer = frameBufferIds[0]
			GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, shadowFrameBuffer)
			GLES20.glFramebufferTexture2D(
				GLES20.GL_FRAMEBUFFER,
				GLES20.GL_COLOR_ATTACHMENT0,
				GLES20.GL_TEXTURE_2D,
				shadowTexture,
				0
			)
			GLES20.glFramebufferRenderbuffer(
				GLES20.GL_FRAMEBUFFER,
				GLES20.GL_DEPTH_ATTACHMENT,
				GLES20.GL_RENDERBUFFER,
				shadowDepthBuffer
			)
			val complete = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) ==
				GLES20.GL_FRAMEBUFFER_COMPLETE
			GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
			GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, 0)
			GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
			if (!complete) releaseShadowResources()
			return complete
		}

		private fun releaseShadowResources() {
			if (shadowFrameBuffer != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(shadowFrameBuffer), 0)
			if (shadowDepthBuffer != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(shadowDepthBuffer), 0)
			if (shadowTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(shadowTexture), 0)
			shadowFrameBuffer = 0
			shadowDepthBuffer = 0
			shadowTexture = 0
			shadowMapSize = 0
		}

		private fun createTexture(path: String): UploadedTexture? {
			val bitmap = preparation.takeImage(imageKeys[path] ?: return null)?.bitmap ?: return null
			preparationDirty = true
			try {
				val textureIds = IntArray(1)
				GLES20.glGenTextures(1, textureIds, 0)
				val textureId = textureIds[0]
				if (textureId == 0) return null
				GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
				val powerOfTwo = isPowerOfTwo(bitmap.width) && isPowerOfTwo(bitmap.height)
				val useMipmaps = powerOfTwo && max(bitmap.width, bitmap.height) <= MAXIMUM_MIPMAPPED_TEXTURE_EDGE
				GLES20.glTexParameteri(
					GLES20.GL_TEXTURE_2D,
					GLES20.GL_TEXTURE_MIN_FILTER,
					if (useMipmaps) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR
				)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
				GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
				if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
					GLES20.glDeleteTextures(1, textureIds, 0)
					return null
				}
				if (useMipmaps) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
				GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
				val baseBytes = bitmap.width.toLong() * bitmap.height * RGB_565_BYTES_PER_PIXEL
				return UploadedTexture(
					id = textureId,
					bytes = if (useMipmaps) baseBytes * 4L / 3L else baseBytes
				)
			} finally {
				bitmap.recycle()
			}
		}

		private fun photoImageKey(photo: FlightSpatialPhotoOverlay): FlightPreparedAssets.ImageKey {
			val recipe = FlightPhotoDehaze.recipe(photo.imageAdjustments)
			// Bound CPU working memory; never run full-size image processing on the GL thread.
			val edge = if (recipe.amount > 0f) 2048 else MAXIMUM_PHOTO_TEXTURE_EDGE
			return FlightPreparedAssets.ImageKey(photo.localPath, min(maximumTextureEdge, edge), true, recipe)
		}

		private fun ensurePhotoTexture(key: FlightPreparedAssets.ImageKey): UploadedPhotoTexture? {
			photoTexture?.takeIf { it.key == key }?.let { return it }
			// Keep the previous rendering visible while the worker prepares its replacement.
			val uploaded = createPhotoTexture(key) ?: return photoTexture?.takeIf { it.key.path == key.path }
			releasePhotoTexture()
			photoTexture = uploaded
			return uploaded
		}

		private fun createPhotoTexture(key: FlightPreparedAssets.ImageKey): UploadedPhotoTexture? {
			val oriented = preparation.takeImage(key)?.bitmap ?: return null
			preparationDirty = true
			try {
				val textureIds = IntArray(1)
				GLES20.glGenTextures(1, textureIds, 0)
				val textureId = textureIds[0]
				if (textureId == 0) return null
				GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
				GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
				GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, oriented, 0)
				if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
					GLES20.glDeleteTextures(1, textureIds, 0)
					return null
				}
				GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
				return UploadedPhotoTexture(textureId, key, oriented.width, oriented.height)
			} finally {
				oriented.recycle()
			}
		}

		private fun releasePhotoTexture() {
			photoTexture?.id?.takeIf { it != 0 }?.let { id ->
				GLES20.glDeleteTextures(1, intArrayOf(id), 0)
			}
			photoTexture = null
		}

		private fun isPowerOfTwo(value: Int): Boolean = value > 0 && (value and (value - 1)) == 0

		private fun releaseRenderMeshes() {
			val textures = textureCache.values.map { it.id }.filter { it != 0 }.distinct().toIntArray()
			if (textures.isNotEmpty()) GLES20.glDeleteTextures(textures.size, textures, 0)
			geometryCache.values.forEach(::releaseGeometry)
			renderMeshes = emptyList()
			geometryCache.clear()
			textureCache.clear()
			pendingTextureUploads.clear()
		}

		private fun reconcilePreparation(scene: FlightTerrainScene, photo: FlightSpatialPhotoOverlay?) {
			val photoKey = photo?.let(::photoImageKey)
			if (!preparationDirty && preparationGeneration == scene.generation && preparationPhoto == photoKey) return
			preparationDirty = false
			preparationGeneration = scene.generation
			preparationPhoto = photoKey
			val requests = ArrayList<PreparedResourceQueue.Request<FlightPreparedAssets.Key, FlightPreparedAssets.Asset>>()
			// Coarse shapes are first, independently of the requested satellite quality.
			scene.meshes.forEach { mesh ->
				if (FlightPreparedAssets.GeometryKey(mesh.vertices, mesh.indices) !in geometryCache) {
					requests += preparation.geometryRequest(mesh)
				}
			}
			if (photoKey != null && photoTexture?.key != photoKey) {
				requests += preparation.imageRequest(photoKey)
			}
			val wanted = linkedMapOf<String, Int>()
			fun want(path: String?, edge: Int) {
				if (path != null) wanted[path] = max(wanted[path] ?: 0, min(maximumTextureEdge, edge))
			}
			scene.meshes.forEach { mesh ->
				want(mesh.standardSatelliteTexturePath, 256)
				want(mesh.satelliteTexturePath, 256 shl (mesh.satelliteTextureTier.ordinal - 1).coerceIn(0, 5))
				want(mesh.nativeMapTexturePath, 2048)
			}
			imageKeys.keys.retainAll(wanted.keys)
			wanted.forEach { (path, edge) ->
				val key = FlightPreparedAssets.ImageKey(path, edge)
				imageKeys[path] = key
				if (path !in textureCache) requests += preparation.imageRequest(key)
			}
			preparation.reconcile(requests)
		}

		private fun replaceRenderMeshes(scene: FlightTerrainScene): Boolean {
			val meshes = scene.meshes
			val previous = if (compatibleOrigin(scene, displayedScene)) renderMeshes.associateBy { it.geometry.tileId } else emptyMap()
			val deadline = System.nanoTime() + GPU_UPLOAD_BUDGET_NANOS
			var complete = true
			val transaction = ResourceTransaction(geometryCache) { value: CachedGeometry -> releaseGeometry(value) }
			val replacements = try {
				meshes.mapNotNull { mesh ->
				val key = FlightPreparedAssets.GeometryKey(mesh.vertices, mesh.indices)
				val geometry = geometryCache[key] ?: if (System.nanoTime() < deadline) cachedGeometry(mesh) else null
				if (geometry == null) {
					complete = false
					return@mapNotNull previous[mesh.tileId]
				}
				if (geometryCache[key] !== geometry) transaction.stage(key, geometry)
				RenderMesh(
					geometry = geometry,
					refinementLevel = mesh.refinementLevel,
					terrainAvailable = mesh.terrainAvailable,
					satelliteTexturePath = mesh.satelliteTexturePath,
					standardSatelliteTexturePath = mesh.standardSatelliteTexturePath,
					satelliteTextureTier = mesh.satelliteTextureTier,
					nativeMapTexturePath = mesh.nativeMapTexturePath
				)
				}
			} catch (failure: Throwable) {
				transaction.close()
				throw failure
			}
			transaction.commit()
			// A different origin is only made visible after all its candidate meshes are ready.
			if (!compatibleOrigin(scene, displayedScene) && !complete) return false
			// Staged uploads can add occluders without changing the CPU scene revision.
			// Rebuild the shadow map when the actual GPU geometry changes as well.
			if (renderMeshes.size != replacements.size || renderMeshes.indices.any {
					renderMeshes[it].geometry !== replacements[it].geometry
				}) shadowSceneGeneration = Long.MIN_VALUE
			renderMeshes = replacements
			displayedScene = scene
			evictGeometryCache(renderMeshes.mapTo(hashSetOf()) { it.geometry })

			val wantedPaths = renderMeshes.flatMapTo(linkedSetOf()) { mesh ->
				listOfNotNull(
					mesh.standardSatelliteTexturePath,
					mesh.satelliteTexturePath,
					mesh.nativeMapTexturePath
				)
			}
			pendingTextureUploads.retainAll(wantedPaths)
			// Near tiles arrive first. Standard is queued before its detailed replacement,
			// so the screen never waits for a 1024/2048 px upload to gain useful imagery.
			renderMeshes.forEach { mesh ->
				if (mesh.satelliteTextureTier != FlightTerrainTextureTier.OVERVIEW) {
					enqueueTexture(mesh.standardSatelliteTexturePath)
					enqueueTexture(mesh.satelliteTexturePath)
				}
				enqueueTexture(mesh.nativeMapTexturePath)
			}
			// Warm Standard for overview tiles after every visible texture. A later quality
			// change can then switch handles without decoding the complete scene at once.
			renderMeshes.forEach { mesh -> enqueueTexture(mesh.standardSatelliteTexturePath) }
			evictTextureCache(wantedPaths)
			return complete
		}

		private fun compatibleOrigin(a: FlightTerrainScene, b: FlightTerrainScene?): Boolean =
			b == null || (a.coordinateOriginLatitude == b.coordinateOriginLatitude &&
				a.coordinateOriginLongitude == b.coordinateOriginLongitude)

		private fun cachedGeometry(mesh: FlightTerrainMesh): CachedGeometry? {
			val prepared = preparation.takeGeometry(mesh) ?: return null
			preparationDirty = true
			val vertexBuffer = prepared.vertices
			val indexBuffer = prepared.indices
			repeat(16) { if (GLES20.glGetError() == GLES20.GL_NO_ERROR) return@repeat }
			val bufferIds = IntArray(2)
			GLES20.glGenBuffers(bufferIds.size, bufferIds, 0)
			if (bufferIds.any { it == 0 }) {
				val validIds = bufferIds.filter { it != 0 }.toIntArray()
				if (validIds.isNotEmpty()) GLES20.glDeleteBuffers(validIds.size, validIds, 0)
				throw IllegalStateException("Impossible de créer les buffers GPU du relief")
			}
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufferIds[0])
			GLES20.glBufferData(
				GLES20.GL_ARRAY_BUFFER,
				mesh.vertices.size * FLOAT_BYTES,
				vertexBuffer,
				GLES20.GL_STATIC_DRAW
			)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, bufferIds[1])
			GLES20.glBufferData(
				GLES20.GL_ELEMENT_ARRAY_BUFFER,
				mesh.indices.size * SHORT_BYTES,
				indexBuffer,
				GLES20.GL_STATIC_DRAW
			)
			GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
			GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
			val uploadError = GLES20.glGetError()
			if (uploadError != GLES20.GL_NO_ERROR) {
				GLES20.glDeleteBuffers(bufferIds.size, bufferIds, 0)
				throw IllegalStateException("Terrain GPU upload failed: $uploadError")
			}
			return CachedGeometry(
				tileId = mesh.tileId,
				sourceVertices = mesh.vertices,
				sourceIndices = mesh.indices,
				vertexBufferId = bufferIds[0],
				indexBufferId = bufferIds[1],
				indexCount = mesh.indices.size,
				bytes = mesh.vertices.size.toLong() * FLOAT_BYTES + mesh.indices.size.toLong() * SHORT_BYTES
			)
		}

		private fun enqueueTexture(path: String?) {
			if (path != null && path !in textureCache) pendingTextureUploads += path
		}

		private fun processTextureUploads() {
			var uploadedCount = 0
			var uploadedBytes = 0L
			val deadline = System.nanoTime() + GPU_UPLOAD_BUDGET_NANOS
			val iterator = pendingTextureUploads.iterator()
			while (iterator.hasNext() && uploadedCount < MAXIMUM_TEXTURE_UPLOADS_PER_FRAME && System.nanoTime() < deadline) {
				val path = iterator.next()
				if (path in textureCache) {
					iterator.remove()
					continue
				}
				val edge = imageKeys[path]?.edge ?: continue
				val estimatedBytes = edge.toLong() * edge * 2L
				if (uploadedCount > 0 && uploadedBytes + estimatedBytes > MAXIMUM_TEXTURE_UPLOAD_BYTES_PER_FRAME) break
				createTexture(path)?.let { uploaded ->
					iterator.remove()
					textureCache[path] = uploaded
					uploadedBytes += uploaded.bytes
					uploadedCount++
				}
			}
			val protectedPaths = renderMeshes.flatMapTo(hashSetOf()) { mesh ->
				listOfNotNull(
					mesh.satelliteTexturePath,
					mesh.standardSatelliteTexturePath,
					mesh.nativeMapTexturePath
				)
			}
			evictTextureCache(protectedPaths)
		}

		private fun evictGeometryCache(activeGeometry: Set<CachedGeometry>) {
			var totalBytes = geometryCache.values.sumOf { it.bytes }
			while (geometryCache.size > MAXIMUM_RENDER_GEOMETRIES ||
				totalBytes > MAXIMUM_RENDER_GEOMETRY_BYTES
			) {
				val candidate = geometryCache.entries.firstOrNull { it.value !in activeGeometry } ?: break
				geometryCache.remove(candidate.key)?.let { geometry ->
					totalBytes -= geometry.bytes
					releaseGeometry(geometry)
				}
			}
		}

		private fun releaseGeometry(geometry: CachedGeometry) {
			val ids = intArrayOf(geometry.vertexBufferId, geometry.indexBufferId).filter { it != 0 }.toIntArray()
			if (ids.isNotEmpty()) GLES20.glDeleteBuffers(ids.size, ids, 0)
		}

		private fun evictTextureCache(protectedPaths: Set<String>) {
			var totalBytes = textureCache.values.sumOf { it.bytes }
			if (totalBytes <= MAXIMUM_TEXTURE_CACHE_BYTES) return
			val iterator = textureCache.entries.iterator()
			while (iterator.hasNext() && totalBytes > MAXIMUM_TEXTURE_CACHE_BYTES) {
				val entry = iterator.next()
				if (entry.key in protectedPaths) continue
				GLES20.glDeleteTextures(1, intArrayOf(entry.value.id), 0)
				totalBytes -= entry.value.bytes
				iterator.remove()
			}
		}

		private fun publishRenderStats() {
			val stats = FlightTerrainRenderStats(
				visibleMeshes = renderMeshes.size,
				cachedGeometryTiles = geometryCache.size,
				cachedTextures = textureCache.size,
				queuedTextureUploads = pendingTextureUploads.size,
				geometryBytes = geometryCache.values.sumOf { it.bytes },
				textureBytes = textureCache.values.sumOf { it.bytes },
				preparedBytes = preparation.bytes,
				preparationQueue = preparation.pending,
				preparationFailures = preparation.failures
			)
			val now = System.nanoTime()
			val queueJustCompleted = stats.queuedTextureUploads == 0 &&
				(lastReportedStats?.queuedTextureUploads ?: 0) > 0
			if (stats != lastReportedStats &&
				(lastReportedStats == null || queueJustCompleted || now - lastStatsReportNanos >= STATS_REPORT_INTERVAL_NANOS)
			) {
				lastReportedStats = stats
				lastStatsReportNanos = now
				onStats(stats)
			}
		}

		private fun createProgram(vertexSource: String, fragmentSource: String): Int {
			val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
			val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
			val result = GLES20.glCreateProgram()
			GLES20.glAttachShader(result, vertexShader)
			GLES20.glAttachShader(result, fragmentShader)
			GLES20.glLinkProgram(result)
			val status = IntArray(1)
			GLES20.glGetProgramiv(result, GLES20.GL_LINK_STATUS, status, 0)
			GLES20.glDeleteShader(vertexShader)
			GLES20.glDeleteShader(fragmentShader)
			if (status[0] == 0) {
				val message = GLES20.glGetProgramInfoLog(result)
				GLES20.glDeleteProgram(result)
				throw IllegalStateException("Shader terrain non lié: $message")
			}
			return result
		}

		private fun compileShader(type: Int, source: String): Int {
			val shader = GLES20.glCreateShader(type)
			GLES20.glShaderSource(shader, source)
			GLES20.glCompileShader(shader)
			val status = IntArray(1)
			GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
			if (status[0] == 0) {
				val message = GLES20.glGetShaderInfoLog(shader)
				GLES20.glDeleteShader(shader)
				throw IllegalStateException("Shader terrain invalide: $message")
			}
			return shader
		}

		private class CachedGeometry(
			val tileId: TerrainTileId,
			val sourceVertices: FloatArray,
			val sourceIndices: ShortArray,
			val vertexBufferId: Int,
			val indexBufferId: Int,
			val indexCount: Int,
			val bytes: Long
		)

		private data class UploadedTexture(
			val id: Int,
			val bytes: Long
		)

		private data class UploadedPhotoTexture(
			val id: Int,
			val key: FlightPreparedAssets.ImageKey,
			val width: Int,
			val height: Int
		)

		/** Camera and spatial photo are published together so a GL frame cannot mix poses. */
		private data class RenderViewState(
			val windowPlacement: FlightWindowPlacement = FlightWindowPlacement(),
			val windowLook: FlightWindowLook = FlightWindowLook(),
			val altitudeOverrideMeters: Float? = null,
			val spatialPhoto: FlightSpatialPhotoOverlay? = null,
			val scene: FlightTerrainScene? = null,
			val sample: FlightSample? = null,
			val shadingEnabled: Boolean = true,
			val shadowIntensity: Float = 1f,
			val satelliteOpacity: Float = 0.92f,
			val showSatelliteQualityOverlay: Boolean = false,
			val terrainOpacity: Float = 0.70f,
			val nativeMapOpacity: Float = 0.58f,
			val inspection: FlightPhotoInspection? = null,
			val reliefMapCamera: FlightReliefMapCamera? = null,
			val daylightOverride: Boolean = false,
		)

		private data class RenderMesh(
			val geometry: CachedGeometry,
			val refinementLevel: Int,
			val terrainAvailable: Boolean,
			val satelliteTexturePath: String?,
			val standardSatelliteTexturePath: String?,
			val satelliteTextureTier: FlightTerrainTextureTier,
			val nativeMapTexturePath: String?
		)

		companion object {
			private const val FLOAT_BYTES = 4
			private const val SHORT_BYTES = 2
			private const val RGB_565_BYTES_PER_PIXEL = 2L
			private const val MINIMUM_TEXTURE_EDGE = 256
			private const val DEFAULT_MAXIMUM_TEXTURE_EDGE = 2_048
			private const val MAXIMUM_MIPMAPPED_TEXTURE_EDGE = 4_096
			private const val MAXIMUM_PHOTO_TEXTURE_EDGE = 4_096
			private const val MAXIMUM_RENDER_GEOMETRIES = 768
			private const val MAXIMUM_RENDER_GEOMETRY_BYTES = 128L * 1_024L * 1_024L
			private const val MAXIMUM_TEXTURE_CACHE_BYTES = 128L * 1_024L * 1_024L
			private const val GPU_UPLOAD_BUDGET_NANOS = 3_000_000L
			private const val MAXIMUM_TEXTURE_UPLOADS_PER_FRAME = 2
			private const val MAXIMUM_TEXTURE_UPLOAD_BYTES_PER_FRAME = 8L * 1_024L * 1_024L
			private const val STATS_REPORT_INTERVAL_NANOS = 250_000_000L
			private const val SATELLITE_TEXTURE_UNIT = 0
			private const val SHADOW_TEXTURE_UNIT = 1
			private const val NATIVE_MAP_TEXTURE_UNIT = 2
			private const val PHOTO_TEXTURE_UNIT = 3
			private const val PREFERRED_SHADOW_MAP_SIZE = 2_048
			private const val MINIMUM_SHADOW_MAP_SIZE = 512
			private const val MINIMUM_SHADOW_EXTENT_METERS = 20_000f
			private const val MAXIMUM_SHADOW_EXTENT_METERS = 140_000f
			private const val SHADOW_EXTENT_MULTIPLIER = 0.55f
			private const val SHADOW_LIGHT_DISTANCE_MULTIPLIER = 2.6f
			private const val SHADOW_DEPTH_MULTIPLIER = 2.2f
			private const val SHADOW_POLYGON_OFFSET_FACTOR = 2f
			private const val SHADOW_POLYGON_OFFSET_UNITS = 4f
			private const val REFINEMENT_DEPTH_BIAS = 0.00002f
			private const val RELIEF_LIGHTING_STRENGTH = 0.18f
			private const val MINIMUM_SHADOW_SUN_UP = 0.015f
			private const val SHADOW_DIRECTION_EPSILON_SQUARED = 1e-7f
			private const val SHADOW_FOCUS_UPDATE_DISTANCE_SQUARED = 4_000f * 4_000f
			private const val DEFAULT_FLIGHT_ALTITUDE_METERS = 10_000f
			private const val PHOTO_PLANE_ALTITUDE_FACTOR = 1.20f
			private const val MINIMUM_PHOTO_PLANE_DISTANCE_METERS = 600f
			private const val MAXIMUM_PHOTO_PLANE_DISTANCE_METERS = 30_000f
			private const val MINIMUM_GROUND_CLEARANCE_METERS = 60f
			private const val DEFAULT_BEARING_DEGREES = 0f
			private const val NEAR_PLANE_METERS = 10f
			private const val MINIMUM_FAR_PLANE_METERS = 750_000f
			private const val SKY_RED = 0.22f
			private const val SKY_GREEN = 0.48f
			private const val SKY_BLUE = 0.69f
			private const val TWILIGHT_SKY_RED = 0.47f
			private const val TWILIGHT_SKY_GREEN = 0.25f
			private const val TWILIGHT_SKY_BLUE = 0.30f
			private const val NIGHT_SKY_RED = 0.015f
			private const val NIGHT_SKY_GREEN = 0.025f
			private const val NIGHT_SKY_BLUE = 0.065f
			private val QUALITY_DEBUG_OVERVIEW = floatArrayOf(0.28f, 0.33f, 0.40f)
			private val QUALITY_DEBUG_STANDARD = floatArrayOf(0.18f, 0.83f, 0.75f)
			private val QUALITY_DEBUG_HIGH = floatArrayOf(1.00f, 0.78f, 0.25f)
			private val QUALITY_DEBUG_ULTRA = floatArrayOf(1.00f, 0.34f, 0.18f)
			private val QUALITY_DEBUG_ULTRA_PLUS = floatArrayOf(0.70f, 0.34f, 1.00f)
			private val QUALITY_DEBUG_ULTRA_PLUS_PLUS = floatArrayOf(1.00f, 0.31f, 0.76f)
			private val QUALITY_DEBUG_ULTRA_PLUS_PLUS_PLUS = floatArrayOf(0.96f, 0.97f, 0.98f)
			private const val VERTEX_SHADER = """
				uniform mat4 uMvp;
				uniform float uDepthBias;
				uniform mat4 uLightMvp;
				uniform vec3 uCameraPosition;
				uniform vec3 uLightDirection;
				uniform float uFogDistance;
				uniform float uShadingEnabled;
				attribute vec3 aPosition;
				attribute vec3 aNormal;
				attribute float aElevation;
				attribute vec2 aTexCoord;
				varying float vElevation;
				varying float vLight;
				varying float vNdotL;
				varying float vFog;
				varying float vSlope;
				varying vec2 vTexCoord;
				varying vec4 vShadowPosition;
				void main() {
					vec3 normal = normalize(aNormal);
					vNdotL = max(dot(normal, normalize(uLightDirection)), 0.0);
					// Ambient light stays dominant. Terrain occlusion is handled by the
					// shadow map, not by globally blackening every face away from the sun.
					float directional = 0.78 + 0.22 * vNdotL;
					vLight = mix(1.0, directional, uShadingEnabled);
					vElevation = aElevation;
					vSlope = 1.0 - clamp(normal.y, 0.0, 1.0);
					vFog = clamp(distance(aPosition, uCameraPosition) / uFogDistance, 0.0, 1.0);
					vTexCoord = aTexCoord;
					vShadowPosition = uLightMvp * vec4(aPosition, 1.0);
					vec4 clipPosition = uMvp * vec4(aPosition, 1.0);
					clipPosition.z -= uDepthBias * clipPosition.w;
					gl_Position = clipPosition;
				}
			"""

			private const val FRAGMENT_SHADER = """
				#ifdef GL_FRAGMENT_PRECISION_HIGH
				precision highp float;
				#else
				precision mediump float;
				#endif
				uniform vec3 uSkyColor;
				uniform float uDaylight;
				uniform sampler2D uSatelliteTexture;
				uniform float uHasSatelliteTexture;
				uniform float uSatelliteOpacity;
				uniform float uQualityDebugEnabled;
				uniform vec3 uQualityDebugColor;
				uniform float uTerrainOpacity;
				uniform float uTerrainReady;
				uniform sampler2D uNativeMapTexture;
				uniform float uHasNativeMapTexture;
				uniform float uNativeMapOpacity;
				uniform sampler2D uShadowMap;
				uniform vec2 uShadowTexelSize;
				uniform float uShadowsEnabled;
				varying float vElevation;
				varying float vLight;
				varying float vNdotL;
				varying float vFog;
				varying float vSlope;
				varying vec2 vTexCoord;
				varying vec4 vShadowPosition;

				float unpackDepth(vec4 encodedDepth) {
					return encodedDepth.r + encodedDepth.g / 255.0;
				}

				float shadowVisibility() {
					if (uShadowsEnabled <= 0.001) return 1.0;
					vec3 projected = vShadowPosition.xyz / vShadowPosition.w;
					projected = projected * 0.5 + 0.5;
					if (projected.x <= 0.0 || projected.x >= 1.0 ||
						projected.y <= 0.0 || projected.y >= 1.0 ||
						projected.z <= 0.0 || projected.z >= 1.0) return 1.0;
					float bias = mix(0.00042, 0.00008, clamp(vNdotL, 0.0, 1.0));
					float currentDepth = projected.z - bias;
					float visible = 0.0;
					for (int y = -1; y <= 1; y++) {
						for (int x = -1; x <= 1; x++) {
							vec2 offset = vec2(float(x), float(y)) * uShadowTexelSize;
							float storedDepth = unpackDepth(texture2D(uShadowMap, projected.xy + offset));
							visible += step(currentDepth, storedDepth);
						}
					}
					// Full occlusion is black at full intensity; PCF only softens its boundary.
					float realShadow = visible / 9.0;
					float edgeDistance = min(
						min(
							min(projected.x, 1.0 - projected.x),
							min(projected.y, 1.0 - projected.y)
						),
						min(projected.z, 1.0 - projected.z)
					);
					// Fade a wide band around the local map instead of exposing a hard
					// projection edge across the landscape.
					float edgeBlend = smoothstep(0.08, 0.22, edgeDistance);
					return mix(1.0, mix(1.0, realShadow, edgeBlend), clamp(uShadowsEnabled, 0.0, 1.0));
				}

				void main() {
					vec3 water = vec3(0.09, 0.31, 0.46);
					vec3 lowland = vec3(0.22, 0.40, 0.20);
					vec3 upland = vec3(0.43, 0.39, 0.25);
					vec3 rock = vec3(0.46, 0.45, 0.42);
					vec3 snow = vec3(0.88, 0.90, 0.91);
					float highlandAmount = smoothstep(250.0, 1800.0, vElevation);
					vec3 terrain = mix(lowland, upland, highlandAmount);
					terrain = mix(terrain, rock, smoothstep(0.18, 0.62, vSlope));
					terrain = mix(terrain, snow, smoothstep(2400.0, 3400.0, vElevation));
					vec3 procedural = mix(water, terrain, step(0.0, vElevation));
					// Missing MNT tiles remain visible without pretending that unknown land is
					// ocean or vegetation. Satellite imagery can still cover this neutral base.
					procedural = mix(vec3(0.20, 0.23, 0.24), procedural, uTerrainReady);
					vec3 satellite = texture2D(uSatelliteTexture, vTexCoord).rgb;
					float terrainWeight = max(uTerrainOpacity, 0.001);
					float satelliteWeight = uHasSatelliteTexture * uSatelliteOpacity;
					vec3 base = (procedural * terrainWeight + satellite * satelliteWeight) /
						max(terrainWeight + satelliteWeight, 0.001);
					vec3 nativeMap = texture2D(uNativeMapTexture, vTexCoord).rgb;
					base = mix(base, nativeMap, uHasNativeMapTexture * uNativeMapOpacity);
					float castShadow = shadowVisibility();
					vec3 naturalLit = base * vLight * mix(0.08, 1.0, uDaylight);
					float fogAmount = smoothstep(0.68, 1.0, vFog);
					// Apply the shadow after atmospheric blending so fog cannot wash it out.
					vec3 natural = mix(naturalLit, uSkyColor, fogAmount) * castShadow;
					// Diagnostic colours describe what is actually bound on the GPU and must
					// remain readable at night and through distant fog. A tiny normal term
					// preserves the terrain shape.
					vec3 diagnostic = uQualityDebugColor * (0.86 + 0.14 * vNdotL);
					gl_FragColor = vec4(mix(natural, diagnostic, uQualityDebugEnabled), 1.0);
				}
			"""

			private const val SHADOW_VERTEX_SHADER = """
				uniform mat4 uLightMvp;
				attribute vec3 aPosition;
				void main() {
					gl_Position = uLightMvp * vec4(aPosition, 1.0);
				}
			"""

			private const val SHADOW_FRAGMENT_SHADER = """
				#ifdef GL_FRAGMENT_PRECISION_HIGH
				precision highp float;
				#else
				precision mediump float;
				#endif
				vec4 packDepth(float depth) {
					// Two-channel 16-bit packing matches the depth buffer and stays safe
					// on mobile GPUs whose fragment highp silently falls back to mediump.
					vec2 encodedDepth = fract(vec2(1.0, 255.0) * min(depth, 0.99999));
					encodedDepth.x -= encodedDepth.y / 255.0;
					return vec4(encodedDepth, 0.0, 1.0);
				}
				void main() {
					gl_FragColor = packDepth(gl_FragCoord.z);
				}
			"""

			private const val PHOTO_VERTEX_SHADER = """
				uniform mat4 uMvp;
				attribute vec3 aPosition;
				attribute vec2 aTexCoord;
				varying vec2 vTexCoord;
				void main() {
					gl_Position = uMvp * vec4(aPosition, 1.0);
					vTexCoord = aTexCoord;
				}
			"""

			private const val PHOTO_FRAGMENT_SHADER = """
				precision mediump float;
				uniform sampler2D uPhotoTexture;
				uniform float uOpacity;
				uniform vec4 uColorRow0;
				uniform vec4 uColorRow1;
				uniform vec4 uColorRow2;
				uniform vec4 uColorRow3;
				uniform vec4 uColorOffset;
				varying vec2 vTexCoord;
				void main() {
					vec4 source = texture2D(uPhotoTexture, vTexCoord);
					vec4 adjusted = vec4(
						dot(uColorRow0, source),
						dot(uColorRow1, source),
						dot(uColorRow2, source),
						dot(uColorRow3, source)
					) + uColorOffset;
					adjusted = clamp(adjusted, 0.0, 1.0);
					gl_FragColor = vec4(adjusted.rgb, adjusted.a * uOpacity);
				}
			"""
		}
	}
}
