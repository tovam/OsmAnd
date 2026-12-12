package net.osmand.plus.plugins.flightmode

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.util.LruCache
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.osmand.plus.R
import net.osmand.plus.media.MediaMetadataUtils
import net.osmand.plus.views.OsmandMapTileView
import java.text.SimpleDateFormat
import java.io.File
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

private val FlightBackground = Color(0xFF0A0F13)
private val FlightPanel = Color(0xF211181E)
private val FlightPanelStrong = Color(0xFF11181E)
private val FlightHudPanel = Color(0xB80A0F13)
private val FlightLine = Color(0xFF2A3842)
private val FlightMuted = Color(0xFFA5B0B8)
private val FlightText = Color(0xFFF4F7F8)
private val FlightOrange = Color(0xFFFF8B38)
private val FlightBlue = Color(0xFF5DD8FF)
private val FlightGreen = Color(0xFF7BE0A3)
private val FlightWarning = Color(0xFFFFCC66)
private val FlightQualityOverview = Color(0xFF475566)
private val FlightQualityStandard = Color(0xFF2ED4BF)
private val FlightQualityHigh = Color(0xFFFFC740)
private val FlightQualityUltra = Color(0xFFFF572E)
private val FlightQualityUltraPlus = Color(0xFFB357FF)
private val FlightQualityUltraPlusPlus = Color(0xFFFF4FC3)
private val FlightQualityUltraPlusPlusPlus = Color(0xFFF4F7F8)
private const val MAXIMUM_PHOTO_PREVIEW_PIXELS = 1_600

private val PHOTO_TIME_COMPARATOR = compareBy<FlightPhotoAttachment>(
	{ it.timestampMillis == null },
	{ it.timestampMillis ?: Long.MAX_VALUE },
	{ it.fileName.lowercase() }
)

private data class PhotoPreviewState(val loading: Boolean = true, val bitmap: Bitmap? = null)

private enum class WindowPanel { FLIGHT, VIEW }

@Composable
fun FlightModeScreen(
	state: FlightUiState,
	mapView: OsmandMapTileView? = null,
	onClose: () -> Unit,
	onPageChange: (FlightPage) -> Unit,
	onImportTrip: () -> Unit,
	onSelectInternalTrack: () -> Unit,
	onStartLive: () -> Unit,
	onUpdateStop: (Int, String) -> Unit,
	onSelectCity: (Int, FlightCitySuggestion) -> Unit,
	onDismissCitySuggestions: (Int) -> Unit,
	onAddStop: () -> Unit,
	onRemoveStop: (Int) -> Unit,
	onUpdatePlan: (FlightPlan) -> Unit,
	onSeekReplay: (Float) -> Unit,
	onSetReplayTimelineWindowFraction: (Float) -> Unit,
	onToggleReplay: () -> Unit,
	onAdvanceReplay: (Long) -> Unit,
	onMapState: (FlightTrip?, FlightSample?, Boolean, List<FlightPhotoAttachment>) -> Unit,
	onSetWindowAltitudeOverride: (Float?) -> Unit,
	onMoveWindow: (Float, Float) -> Unit,
	onSaveWindowPlacement: () -> Unit,
	onSetWindowSide: (FlightCabinSide) -> Unit,
	onMoveWindowLook: (Float, Float) -> Unit,
	onRecenterWindowLook: () -> Unit,
	onSetWindowZoom: (Float) -> Unit,
	onChangeWindowZoom: (Float) -> Unit,
	onSetCabinTransparent: (Boolean) -> Unit,
	onSetCabinHidden: (Boolean) -> Unit,
	onRetryTerrain: () -> Unit,
	onTerrainRendererError: (String) -> Unit,
	onTerrainRenderStats: (FlightTerrainRenderStats) -> Unit,
	onSetMapFollowing: (Boolean) -> Unit,
	onSetMapCenterLocked: (Boolean) -> Unit = {},
	onSetMapHeadingLocked: (Boolean) -> Unit = {},
	onSetMixedTerrainMap: (Boolean) -> Unit = {},
	onReturnLive: () -> Unit = {},
	onShowTrackPoints: (Boolean) -> Unit,
	onMarkFlightStart: () -> Unit,
	onMarkFlightEnd: () -> Unit,
	onCancelFlightStart: () -> Unit,
	onRemoveFlightSpan: (Int) -> Unit,
	onSetIgnoredTimeRanges: (List<FlightTimeRange>, Boolean, List<FlightTimeRange>) -> Unit = { _, _, _ -> },
	onSetSatelliteQuality: (FlightSatelliteQuality) -> Unit,
	onSetTerrainFineZoom: (Int) -> Unit,
	onSetTerrainMiddleZoom: (Int) -> Unit,
	onSetSatelliteQualityOverlay: (Boolean) -> Unit,
	onSetRecordingPolicy: (FlightRecordingPolicy) -> Unit,
	onSetPhotoSources: (Boolean?, Boolean?, Boolean?, Boolean?) -> Unit,
	onPhotoAction: () -> Unit,
	onValidatePhotos: () -> Unit,
	onDiscardPhotos: () -> Unit,
	onSelectPhoto: (String) -> Unit,
	onAssociatePhotoAutomatically: (String) -> Unit,
	onAssociatePhotoAtCurrentReplay: (String) -> Unit,
	onClearPhotoAssociation: (String) -> Unit,
	onRotatePhoto: (String, Float) -> Unit,
	onSetPhotoImageAdjustments: (String, FlightPhotoImageAdjustments) -> Unit,
	onSetPhotoCalibration: (String, FlightPhotoCalibration) -> Unit,
	onPreparePhotoCalibration: (String) -> Unit,
    onInspectStorageCleanup: () -> Unit = {}, onCleanUnusedStorage: () -> Unit = {},
    onCorrectPhotoTimes: (Set<String>, Int, Int) -> Unit = { _, _, _ -> },
    onUndoPhotoTimeCorrection: () -> Unit = {},
    onRequestPointingTerrain: (Double, Double) -> Unit,
	onOpenPhotoOnMap: (String) -> Unit,
	onOpenPhotoInWindow: (String) -> Unit,
	onSetWindowPhotoOpacity: (Float) -> Unit,
	onSetWindowGestureTarget: (FlightWindowGestureTarget) -> Unit,
	onTransformWindowPhoto: (Float, Float, Float) -> Unit,
	onTransformLinkedWindowView: (Float, Float, Float, Float) -> Unit,
	onInitializeWindowPhotoViewport: (String, Float) -> Unit,
	onResetWindowPhotoTransform: () -> Unit,
	onClearWindowPhotoOverlay: () -> Unit,
	onUpdateJourneyName: (String) -> Unit,
	onSaveJourney: () -> Unit,
	onExportJourney: () -> Unit,
	onOpenJourney: (String) -> Unit,
	onOpenDuplicateJourney: () -> Unit,
	onContinueDuplicateImport: () -> Unit,
	onDismissDuplicateImport: () -> Unit,
	onSavePreparation: (Boolean) -> Unit = {},
	onNewPreparation: (Boolean) -> Unit = {},
	onStartNewLive: () -> Unit = {},
	onPreloadPreparation: (FlightOfflineQuote) -> Unit = {},
	onCancelPreparationDownload: () -> Unit = {},
	onRehearsePreparation: () -> Unit = {},
	onPreparationPermissions: () -> Unit = {},
	onStopLive: () -> Unit = {},
	onWebSharing: (Boolean) -> Unit = {},
	onToggleLiveMicrophone: () -> Unit = {},
	onLocalJourneyRemoved: (String) -> Unit = {},
	onConfirmJournalNavigation: () -> Unit = {},
	onCancelJournalNavigation: () -> Unit = {},
	onClearTripLoadError: () -> Unit = {},
	onDisarmPreparation: () -> Unit = {},
	onOfflineSimulation: (Boolean) -> Unit = {},
	onSimulateLive: () -> Unit = {},
	onOpenJourneyDetails: (String) -> Unit = onOpenJourney,
	onConnectJourneys: (String, String, String) -> Unit = { _, _, _ -> },
	onImportPhotos: () -> Unit = onPhotoAction,
	onSplitMapBounds: (android.graphics.Rect?) -> Unit = {},
	onMapSatelliteBlend: (Float) -> Unit = {},
	onCenterAircraft: ((FlightSample) -> Unit)? = null,
	onPhotoEditorVisibilityChanged: (Boolean) -> Unit = {},
	onSetWindowLook: (FlightWindowLook) -> Unit = {}
) {
	val favorites = rememberFlightFavorites()
	val cloudContext = LocalContext.current.applicationContext
	val cloudScope = rememberCoroutineScope()
	val cloud = remember(cloudContext) { FlightCloudController(cloudContext, cloudScope) }
	var showCloudLibrary by remember { mutableStateOf(false) }
	var cloudSelectedKey by remember { mutableStateOf<String?>(null) }
	var preparationSection by remember(state.journeyId) { mutableStateOf(0) }
	var satelliteBlend by rememberSaveable { mutableStateOf(0f) }
	FlightResumedEffect(satelliteBlend, state.page, state.mixedTerrainMap) {
		onMapSatelliteBlend(if (state.page in listOf(FlightPage.MAP, FlightPage.MIXED)) satelliteBlend else 0f)
	}
	val openCloud: (String?) -> Unit = { cloudSelectedKey = it; showCloudLibrary = true }
	LaunchedEffect(cloud) { cloud.initialize() }
	DisposableEffect(cloud) { onDispose { cloud.close() } }
	LaunchedEffect(state.savedJourneys) { cloud.acceptLocalSummaries(state.savedJourneys) }
	FlightResumedEffect(state.page, state.offlineSimulation) {
		if (!state.offlineSimulation && state.page in listOf(FlightPage.HOME, FlightPage.PLANS, FlightPage.JOURNEYS)) cloud.refreshIfStale()
	}
	CompositionLocalProvider(LocalFlightFavorites provides favorites, LocalFlightCloudUi provides FlightCloudUi(cloud, openCloud, onSaveJourney),
		LocalFlightOfflineAction provides onOfflineSimulation,
		LocalFlightCameraAction provides onPhotoAction,
		LocalFlightCenterAircraft provides onCenterAircraft,
		LocalFlightMapBlend provides FlightMapBlend(satelliteBlend) { satelliteBlend = it }) {
	MaterialTheme(
		colorScheme = darkColorScheme(
			primary = FlightOrange,
			secondary = FlightBlue,
			background = FlightBackground,
			surface = FlightPanelStrong,
			onBackground = FlightText,
			onSurface = FlightText
		)
	) {
		val safeDrawingInsets = WindowInsets.safeDrawing
		var includeFutureProfile by rememberSaveable(state.journeyId) { mutableStateOf(true) }
		var daylightOverride by rememberSaveable(state.journeyId) { mutableStateOf(false) }
		var routeEditor by remember(state.journeyId) { mutableStateOf<Boolean?>(null) }
        var previousLiveStops by remember(state.journeyId) { mutableStateOf<List<FlightStop>?>(null) }
        val onTilePrecision: (Boolean, Int) -> Unit = { satellite, zoom ->
            val preparation = state.plan.preparation ?: FlightPreparation()
            val bands = preparation.bands.map { band ->
                if (satellite) band.copy(satelliteZoom = zoom) else band.copy(terrainZoom = zoom)
            }
            onUpdatePlan(state.plan.copy(preparation = preparation.copy(bands = bands)))
        }
		routeEditor?.let { addStopover ->
			FlightRouteEditor(state.plan, addStopover, { stops ->
				if (state.sessionMode == FlightSessionMode.LIVE) previousLiveStops = state.plan.stops
				onUpdatePlan(state.plan.copy(stops = stops))
				routeEditor = null
			}, { routeEditor = null })
		}
		if (showCloudLibrary) FlightCloudScreen(state, { showCloudLibrary = false }, onOpenJourney, onSaveJourney,
			cloud, cloudSelectedKey, when (state.page) { FlightPage.PLANS -> 1; FlightPage.JOURNEYS -> 2; else -> 0 }, onLocalJourneyRemoved,
			initialSettings = cloudSelectedKey == null)
		FlightResumedEffect(state.replayPlaying, state.replaySpeed) {
			while (state.replayPlaying) {
				delay(100)
				onAdvanceReplay(100)
			}
		}
		val mapSample = state.snapshot?.sample
		val mapPhotos = remember(state.photos, state.pendingPhotos) {
			(state.photos + state.pendingPhotos).sortedWith(PHOTO_TIME_COMPARATOR)
		}
		FlightResumedEffect(
			state.trip,
			mapSample,
			state.showTrackPoints,
			mapPhotos,
			state.sessionMode,
			state.plan.takeIf { state.sessionMode == FlightSessionMode.LIVE },
			state.liveState.latest,
			state.liveState.tracking.completedFlights,
			state.page,
			state.mapFollowing,
			state.mapCenterLocked,
			state.mapHeadingLocked,
			state.mixedTerrainMap
		) {
			onMapState(
				state.trip,
				mapSample,
				state.showTrackPoints,
				mapPhotos
			)
		}
		FlightResumedEffect(state.page, state.terrainScene, state.terrainStatus.phase) {
			val terrainPage = state.page in listOf(FlightPage.WINDOW, FlightPage.MIXED)
			val idle = state.terrainStatus.phase == FlightTerrainPhase.IDLE ||
				state.terrainStatus.phase == FlightTerrainPhase.READY
			val missingScene = terrainPage && state.terrainScene == null && idle
			if (missingScene) {
				onRetryTerrain()
			}
		}

		Box(
			modifier = Modifier
				.fillMaxSize()
				.background(if (state.page in listOf(FlightPage.MAP, FlightPage.MIXED)) Color.Transparent else FlightBackground)
				.drawBehind {
					if (state.page in listOf(FlightPage.MAP, FlightPage.MIXED)) {
						val topInset = safeDrawingInsets.getTop(this).toFloat()
						val bottomInset = safeDrawingInsets.getBottom(this).toFloat()
						if (topInset > 0f) {
							drawRect(FlightPanelStrong, size = Size(size.width, topInset))
						}
						if (bottomInset > 0f) {
							drawRect(
								FlightPanelStrong,
								topLeft = Offset(0f, size.height - bottomInset),
								size = Size(size.width, bottomInset)
							)
						}
					}
				}
				.windowInsetsPadding(safeDrawingInsets)
		) {
			Column(Modifier.fillMaxSize()) {
			if (state.page !in listOf(FlightPage.HOME,FlightPage.PLANS,FlightPage.JOURNEYS,FlightPage.PREPARE)) {
				Row(Modifier.fillMaxWidth().heightIn(min = 34.dp).background(FlightPanelStrong).padding(horizontal = 4.dp),
					verticalAlignment=Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					CompactAction(stringResource(R.string.flight_back_library), FlightMuted,
						{ onPageChange(FlightWorkspaceNavigation.libraryPage(state.sessionMode)) })
					Column(Modifier.weight(1f).padding(vertical = 2.dp)) {
						Text(state.journeyName,color=FlightText,fontSize=11.sp,lineHeight=13.sp,maxLines=1, overflow=TextOverflow.Ellipsis)
						Box(Modifier.heightIn(max = dimensionResource(R.dimen.ui_touch_target)).verticalScroll(rememberScrollState())) {
							FlightDateCaption(state)
						}
					}
					if(state.page != FlightPage.DETAIL) CompactAction(stringResource(R.string.flight_detail_title), FlightMuted,
						{ onPageChange(FlightPage.DETAIL) })
				}
				val recorder = state.liveState
				if (!recorder.running && recorder.journeyId != null && recorder.journeyId == state.journeyId) {
					recorder.error?.let { error ->
						Text(stringResource(R.string.flight_live_recording_failed, error),
							color=FlightWarning, fontSize=12.sp,
							modifier = Modifier.fillMaxWidth().background(FlightPanelStrong)
								.heightIn(max = dimensionResource(R.dimen.ui_touch_target)).verticalScroll(rememberScrollState()).padding(6.dp))
					}
				}
			}
			Box(Modifier.weight(1f).fillMaxWidth()) {
			when (state.page) {
				FlightPage.HOME, FlightPage.PLANS, FlightPage.JOURNEYS -> FlightWorkspaceHome(state, onPageChange,
					onOpenJourney, onOpenJourneyDetails, { onNewPreparation(false) }, onStartNewLive,
					onImportTrip, onSelectInternalTrack, onClose, openCloud, onConnectJourneys)
				FlightPage.DETAIL -> FlightDetailScreen(state, { page ->
					if (page == FlightPage.MAP && state.liveState.running) onReturnLive()
					onPageChange(page)
				}, { section -> preparationSection = section; onPageChange(FlightPage.PREPARE) },
					onSaveJourney, onExportJourney, onUpdateJourneyName, onStartLive, onStopLive,
					onDisarmPreparation, onSimulateLive, onOfflineSimulation, onSetRecordingPolicy, { onNewPreparation(true) },
					onSetIgnoredTimeRanges, { routeEditor = it })
				FlightPage.LIVE -> FlightLiveScreen(state, onStopLive, onToggleLiveMicrophone, onPhotoAction,
					onSetRecordingPolicy, onWebSharing, { routeEditor = it })
				FlightPage.PREPARE -> key(state.journeyId) { FlightPlanningScreen(state,onUpdatePlan,
					onSavePreparation,onPreloadPreparation,onCancelPreparationDownload,onRehearsePreparation,
					onStartLive,onPreparationPermissions,
					{ onPageChange(FlightPage.PLANS) },
					onUpdateStop, onSelectCity, onDismissCitySuggestions,
					onDisarmPreparation, { onPageChange(FlightPage.DETAIL) }, preparationSection,
					{ FlightBottomNavigation(state, onPageChange) }, { onPageChange(FlightPage.JOURNAL) }, { routeEditor = true }) }
				FlightPage.MAP -> MapScreen(
					onMapBounds = onSplitMapBounds,
					state = state,
					includeFutureProfile = includeFutureProfile,
					onIncludeFutureProfile = { includeFutureProfile = it },
					onEditLiveRoute = { routeEditor = false },
					onAddStopover = { routeEditor = true },
                    onUndoLiveRoute = previousLiveStops?.let { stops -> {
                        onUpdatePlan(state.plan.copy(stops = stops)); previousLiveStops = null
                    } },
					mapView = mapView,
					onClose = onClose,
					onPageChange = onPageChange,
					onSeekReplay = onSeekReplay,
					onSetReplayTimelineWindowFraction = onSetReplayTimelineWindowFraction,
					onToggleReplay = onToggleReplay,
					onSetMapFollowing = onSetMapFollowing,
					onSetMapCenterLocked = onSetMapCenterLocked,
					onSetMapHeadingLocked = onSetMapHeadingLocked,
					onShowTrackPoints = onShowTrackPoints,
					onReturnLive = onReturnLive,
					onMarkFlightStart = onMarkFlightStart,
					onMarkFlightEnd = onMarkFlightEnd,
					onCancelFlightStart = onCancelFlightStart,
					onRemoveFlightSpan = onRemoveFlightSpan
				)
				FlightPage.WINDOW -> WindowScreen(
					state = state,
					daylightOverride = daylightOverride,
					onDaylightOverride = { daylightOverride = it },
					includeFutureProfile = includeFutureProfile,
					onIncludeFutureProfile = { includeFutureProfile = it },
					onClose = onClose,
					onPageChange = onPageChange,
					onSetAltitudeOverride = onSetWindowAltitudeOverride,
					onSeekReplay = onSeekReplay,
					onSetReplayTimelineWindowFraction = onSetReplayTimelineWindowFraction,
					onToggleReplay = onToggleReplay,
					onReturnLive = onReturnLive,
					onSetSide = onSetWindowSide,
					onMoveLook = onMoveWindowLook,
					onSetLook = onSetWindowLook,
					onRecenterLook = onRecenterWindowLook,
					onChangeZoom = onChangeWindowZoom,
					onSetZoom = onSetWindowZoom,
					onSetCabinTransparent = onSetCabinTransparent,
					onSetCabinHidden = onSetCabinHidden,
					onSetSatelliteQuality = onSetSatelliteQuality,
                    onUpdatePlan = onUpdatePlan,
					onSetTerrainFineZoom = onSetTerrainFineZoom,
					onSetTerrainMiddleZoom = onSetTerrainMiddleZoom,
					onSetSatelliteQualityOverlay = onSetSatelliteQualityOverlay,
					onSetShadowsEnabled = { enabled -> onUpdatePlan(state.plan.copy(shadowsEnabled = enabled)) },
					onSetShadowIntensity = { intensity ->
						onUpdatePlan(state.plan.copy(shadowIntensity = intensity.coerceIn(0f, 1f)))
					},
					onSetPhotoOpacity = onSetWindowPhotoOpacity,
					onSetGestureTarget = onSetWindowGestureTarget,
					onTransformPhoto = onTransformWindowPhoto,
					onTransformLinkedView = onTransformLinkedWindowView,
					onInitializePhotoViewport = onInitializeWindowPhotoViewport,
					onRotatePhoto = onRotatePhoto,
					onResetPhotoTransform = onResetWindowPhotoTransform,
					onClearPhoto = onClearWindowPhotoOverlay,
					onRetryTerrain = onRetryTerrain,
					onTerrainRendererError = onTerrainRendererError,
					onTerrainRenderStats = onTerrainRenderStats
				)
				FlightPage.MIXED -> FlightMixedScreen(state, mapView, onPageChange,
					{ onSetMapFollowing(false) }, onSplitMapBounds, onMoveWindowLook, onChangeWindowZoom,
					onRecenterWindowLook, onRetryTerrain, onTerrainRendererError, onTerrainRenderStats,
					{ onSetMapFollowing(!state.mapFollowing) }, { onSetMapCenterLocked(!state.mapCenterLocked) },
					onSetMapHeadingLocked, onRequestPointingTerrain, onSetMixedTerrainMap, daylightOverride, { daylightOverride = it })
				FlightPage.WINDOW_SETUP -> WindowSetupScreen(
					state = state,
					onBack = { onPageChange(FlightPage.WINDOW) },
					onMoveWindow = onMoveWindow,
					onSaveWindowPlacement = onSaveWindowPlacement,
					onSetSide = onSetWindowSide
				)
				FlightPage.SATELLITE -> FlightTilesScreen(
					state = state,
					onPageChange = onPageChange,
					onPreload = onPreloadPreparation,
					onPausePreload = onCancelPreparationDownload,
                    onPrecision = onTilePrecision
				)
				FlightPage.SENSORS -> SensorsScreen(
					state = state,
					onClose = onClose,
					onPageChange = onPageChange,
					onSetPolicy = onSetRecordingPolicy,
					onToggleMicrophone = onToggleLiveMicrophone
				)
				FlightPage.PHOTO -> PhotoScreen(
					state = state,
					onClose = onClose,
					onPageChange = onPageChange,
					onSetSources = onSetPhotoSources,
						onPhotoAction = onPhotoAction,
						onImportPhotos = onImportPhotos,
					onValidatePhotos = onValidatePhotos,
					onDiscardPhotos = onDiscardPhotos,
					onSelectPhoto = onSelectPhoto,
					onAssociatePhotoAutomatically = onAssociatePhotoAutomatically,
					onAssociatePhotoAtCurrentReplay = onAssociatePhotoAtCurrentReplay,
					onClearPhotoAssociation = onClearPhotoAssociation,
					onRotatePhoto = onRotatePhoto,
					onOpenPhotoOnMap = onOpenPhotoOnMap,
					onOpenPhotoInWindow = onOpenPhotoInWindow,
					onSetPhotoCalibration = onSetPhotoCalibration,
					onSetPhotoImageAdjustments = onSetPhotoImageAdjustments,
					onPreparePhotoCalibration = onPreparePhotoCalibration,
					onPhotoEditorVisibilityChanged = onPhotoEditorVisibilityChanged,
                    onRequestPointingTerrain = onRequestPointingTerrain, onRetryTerrain = onRetryTerrain,
                    onCorrectPhotoTimes = onCorrectPhotoTimes, onUndoPhotoTimeCorrection = onUndoPhotoTimeCorrection
				)
				FlightPage.JOURNAL -> FlightStorageScreen(state, onPageChange, onPreloadPreparation, onCancelPreparationDownload, onTilePrecision, onInspectStorageCleanup, onCleanUnusedStorage)
			}

            }
            if (state.page in FlightWorkspaceNavigation.pages(state.sessionMode)) {
                FlightBottomNavigation(state, onPageChange,
                    overlay = state.page in listOf(FlightPage.MAP, FlightPage.MIXED), minimalChrome = true)
            }
            }
            if (state.loadingTrip) {
				Box(
					modifier = Modifier.fillMaxSize().background(Color(0xD900000000)).clickable { },
					contentAlignment = Alignment.Center
				) {
					Column(
						modifier = Modifier.padding(20.dp).widthIn(max = 320.dp)
							.background(FlightPanelStrong, RoundedCornerShape(12.dp))
							.border(1.dp, FlightLine, RoundedCornerShape(12.dp)).padding(20.dp),
						horizontalAlignment = Alignment.CenterHorizontally
					) {
						CircularProgressIndicator(color = FlightOrange, strokeWidth = 3.dp)
						Spacer(Modifier.height(14.dp))
						Text(stringResource(if (state.savingJourney) R.string.flight_local_saving else R.string.flight_library_opening),
							color = FlightText, fontSize = 13.sp, textAlign = TextAlign.Center)
						if (state.savingJourney && state.recordingForSelectedFlight().running) {
							Text(stringResource(R.string.flight_local_saving_metadata), color = FlightMuted,
								fontSize = 11.sp, textAlign = TextAlign.Center)
						}
					}
				}
			}

			state.duplicateJourneyWarning?.let { journey ->
				DuplicateJourneyWarning(
					journey = journey,
					onOpenExisting = onOpenDuplicateJourney,
					onContinueImport = onContinueDuplicateImport,
					onCancel = onDismissDuplicateImport
				)
			}
			if (state.confirmJourneyNavigation) androidx.compose.material3.AlertDialog(
				onDismissRequest = onCancelJournalNavigation,
				title = { Text(stringResource(R.string.flight_local_pending_photos)) },
				text = { Text(stringResource(R.string.flight_local_pending_photos_hint, state.pendingPhotos.size)) },
				confirmButton = { androidx.compose.material3.TextButton(onClick = onConfirmJournalNavigation) { Text(stringResource(R.string.flight_local_keep_continue)) } },
				dismissButton = { androidx.compose.material3.TextButton(onClick = onCancelJournalNavigation) { Text(stringResource(R.string.flight_local_stay)) } }
			)
			state.tripLoadError?.let { error -> androidx.compose.material3.AlertDialog(
				onDismissRequest = onClearTripLoadError,
				title = { Text(stringResource(R.string.flight_local_open_failed)) },
				text = { Text(error) },
				confirmButton = { androidx.compose.material3.TextButton(onClick = onClearTripLoadError) { Text(stringResource(R.string.shared_string_close)) } }
			) }
		}
	}
	}
}

@Composable
private fun DuplicateJourneyWarning(
	journey: FlightJourneySummary,
	onOpenExisting: () -> Unit,
	onContinueImport: () -> Unit,
	onCancel: () -> Unit
) {
	Box(
		modifier = Modifier.fillMaxSize()
			.background(Color(0xF20A0F13))
			.clickable(onClick = {}),
		contentAlignment = Alignment.Center
	) {
		Column(
			modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)
				.background(FlightPanelStrong)
				.border(2.dp, Color(0xFFFF5A52)).verticalScroll(rememberScrollState())
		) {
			Text(
				text = stringResource(R.string.flight_mode_duplicate_gpx_title),
				color = Color.White,
				fontSize = 18.sp,
				fontWeight = FontWeight.Black,
				modifier = Modifier.fillMaxWidth().background(Color(0xFFB4231C)).padding(14.dp)
			)
			Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
				Text(
					text = stringResource(R.string.flight_mode_duplicate_gpx_message),
					color = FlightText,
					fontSize = 13.sp,
					fontWeight = FontWeight.SemiBold
				)
				Spacer(Modifier.height(9.dp))
				Text(journey.name, color = FlightOrange, fontSize = 16.sp, fontWeight = FontWeight.Bold)
				Text(
					text = stringResource(
						R.string.flight_mode_duplicate_gpx_details,
						journey.sampleCount,
						journey.photoCount,
						formatDateTime(journey.updatedAtMillis)
					),
					color = FlightMuted,
					fontSize = 10.sp
				)
				Spacer(Modifier.height(12.dp))
				FlatButton(
					text = stringResource(R.string.flight_mode_duplicate_open_existing),
					modifier = Modifier.fillMaxWidth(),
					accent = true,
					onClick = onOpenExisting
				)
				Spacer(Modifier.height(7.dp))
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
					FlatButton(
						text = stringResource(R.string.flight_mode_cancel),
						modifier = Modifier.weight(1f),
						accent = false,
						onClick = onCancel
					)
					FlatButton(
						text = stringResource(R.string.flight_mode_duplicate_import_anyway),
						modifier = Modifier.weight(1f),
						accent = false,
						onClick = onContinueImport
					)
				}
			}
		}
	}
}

@Composable
private fun PrepareScreen(
	state: FlightUiState,
	onClose: () -> Unit,
	onImportTrip: () -> Unit,
	onSelectInternalTrack: () -> Unit,
	onStartLive: () -> Unit,
	onUpdateStop: (Int, String) -> Unit,
	onSelectCity: (Int, FlightCitySuggestion) -> Unit,
	onDismissCitySuggestions: (Int) -> Unit,
	onAddStop: () -> Unit,
	onRemoveStop: (Int) -> Unit,
	onUpdatePlan: (FlightPlan) -> Unit,
	onOpenJourney: (String) -> Unit
) {
	val focusManager = LocalFocusManager.current
	val focusRequesters = remember(state.plan.stops.size) {
		List(state.plan.stops.size) { FocusRequester() }
	}
	Column(Modifier.fillMaxSize().background(FlightBackground)) {
		FlightTopBar(stringResource(R.string.flight_mode_prepare), FlightSessionMode.PREPARE, onClose)
		LazyColumn(Modifier.weight(1f)) {
			if (state.savedJourneys.isNotEmpty()) {
				item { SectionTitle(stringResource(R.string.flight_mode_saved_journeys, state.savedJourneys.size)) }
				itemsIndexed(state.savedJourneys) { _, journey ->
					SavedJourneyRow(journey = journey, onOpen = onOpenJourney)
				}
				item { Spacer(Modifier.height(8.dp)) }
			}
			item { SectionTitle(stringResource(R.string.flight_mode_route)) }
			itemsIndexed(state.plan.stops) { index, stop ->
				val submitCity: () -> Unit = {
					val suggestion = state.citySuggestions.firstOrNull()
						.takeIf { state.citySearchStopIndex == index }
					if (suggestion != null) {
						onSelectCity(index, suggestion)
					} else {
						onDismissCitySuggestions(index)
					}
					if (index < state.plan.stops.lastIndex) {
						focusRequesters[index + 1].requestFocus()
					} else {
						focusManager.clearFocus()
					}
				}
				FlightStopRow(
					index = index,
					count = state.plan.stops.size,
					name = stop.name,
					focusRequester = focusRequesters[index],
					searchActive = state.citySearchStopIndex == index,
					searchLoading = state.citySearchStopIndex == index && state.citySearchLoading,
					suggestions = if (state.citySearchStopIndex == index) state.citySuggestions else emptyList(),
					onNameChange = { onUpdateStop(index, it) },
					onSubmit = submitCity,
					onSuggestionSelected = { suggestion ->
						onSelectCity(index, suggestion)
						if (index < state.plan.stops.lastIndex) {
							focusRequesters[index + 1].requestFocus()
						} else {
							focusManager.clearFocus()
						}
					},
					onDismissSuggestions = { onDismissCitySuggestions(index) },
					onRemove = { onRemoveStop(index) }
				)
			}
			item {
				FlatTextAction(
					text = stringResource(R.string.flight_mode_add_stop),
					modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
					onClick = onAddStop
				)
			}
			item { SectionTitle(stringResource(R.string.flight_mode_expected_profile)) }
			item {
				FlightProfileView(
					profile = state.profile,
					progress = null,
					modifier = Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 12.dp)
				)
				Text(
					text = stringResource(R.string.flight_mode_profile_stopover_hint),
					color = FlightMuted,
					fontSize = 12.sp,
					modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
				)
			}
			item { SectionTitle(stringResource(R.string.flight_mode_preload)) }
			item {
				DenseSettingRow(
					title = stringResource(R.string.flight_mode_terrain_corridor, state.plan.terrainCorridorKm),
					value = "600 km de large"
				)
				DenseSettingRow(
					title = stringResource(R.string.flight_mode_satellite_radius, state.plan.detailedSatelliteRadiusKm),
					value = "autour de l’avion"
				)
				SwitchSettingRow(
					title = stringResource(R.string.flight_mode_shadows),
					checked = state.plan.shadowsEnabled,
					onChecked = { onUpdatePlan(state.plan.copy(shadowsEnabled = it)) }
				)
				SwitchSettingRow(
					title = stringResource(R.string.flight_mode_resume),
					checked = state.plan.resumeAfterRestart,
					onChecked = { onUpdatePlan(state.plan.copy(resumeAfterRestart = it)) }
				)
				TerrainPreloadStatus(state.offlinePreloadStatus)
				Text(
					text = stringResource(R.string.flight_mode_terrain_attribution),
					color = FlightMuted,
					fontSize = 10.sp,
					modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
				)
			}
			state.tripLoadError?.let { error ->
				item {
					Text(error, color = FlightWarning, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
				}
			}
			item { Spacer(Modifier.height(12.dp)) }
		}
		Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine).padding(10.dp)) {
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				FlatButton(
					text = stringResource(R.string.flight_mode_load_osmand_track),
					modifier = Modifier.weight(1f),
					accent = false,
					onClick = onSelectInternalTrack
				)
				FlatButton(
					text = stringResource(R.string.flight_mode_load_gpx_file),
					modifier = Modifier.weight(1f),
					accent = false,
					onClick = onImportTrip
				)
			}
			Spacer(Modifier.height(8.dp))
			FlatButton(
				text = stringResource(R.string.flight_mode_start_live),
				modifier = Modifier.fillMaxWidth(),
				accent = true,
				onClick = onStartLive
			)
		}
	}
}

/** Use the space left by insets and workspace navigation, not the device orientation. */
@Composable
internal fun FlightCockpitPanes(
	scene: @Composable ColumnScope.() -> Unit,
	panelVisible: Boolean = true,
	panelBackground: Color = FlightPanelStrong,
	panel: @Composable ColumnScope.() -> Unit
) {
	BoxWithConstraints(Modifier.fillMaxSize()) {
		val halfHeight = maxHeight / 2
		// Each pane needs room for the map toolbar and the relief toggle.
		if (flightCockpitSideBySide(maxWidth.value, maxHeight.value, dimensionResource(R.dimen.ui_touch_target).value)) {
			Row(Modifier.fillMaxSize()) {
				Column(Modifier.weight(1f).fillMaxHeight(), content = scene)
				if (panelVisible) Column(Modifier.weight(1f).fillMaxHeight().background(panelBackground), content = panel)
			}
		} else {
			Column(Modifier.fillMaxSize()) {
				Column(Modifier.weight(1f).fillMaxWidth(), content = scene)
				if (panelVisible) Column(Modifier.heightIn(max = halfHeight).fillMaxWidth().background(panelBackground), content = panel)
			}
		}
	}
}

@Composable
private fun MapScreen(
	state: FlightUiState,
	includeFutureProfile: Boolean,
	onIncludeFutureProfile: (Boolean) -> Unit,
	onEditLiveRoute: () -> Unit,
	onAddStopover: () -> Unit,
    onUndoLiveRoute: (() -> Unit)?,
	mapView: OsmandMapTileView?,
	onClose: () -> Unit,
	onMapBounds: (android.graphics.Rect?) -> Unit,
	onPageChange: (FlightPage) -> Unit,
	onSeekReplay: (Float) -> Unit,
	onSetReplayTimelineWindowFraction: (Float) -> Unit,
	onToggleReplay: () -> Unit,
	onSetMapFollowing: (Boolean) -> Unit,
	onSetMapCenterLocked: (Boolean) -> Unit,
	onSetMapHeadingLocked: (Boolean) -> Unit,
	onShowTrackPoints: (Boolean) -> Unit,
	onReturnLive: () -> Unit,
	onMarkFlightStart: () -> Unit,
	onMarkFlightEnd: () -> Unit,
	onCancelFlightStart: () -> Unit,
	onRemoveFlightSpan: (Int) -> Unit
) {
	val altitudeProfile = rememberAltitudeProfile(state, includeFutureProfile)
	var controlsVisible by rememberSaveable { mutableStateOf(true) }
	var editRanges by remember { mutableStateOf(false) }
	FlightCockpitPanes(panelVisible = controlsVisible, scene = {
		FlightTopBar(routeTitle(state), state.sessionMode, onClose, overlay = true)
		FlightMapPanel(state, mapView, { onSetMapFollowing(false) }, onMapBounds,
			modifier = Modifier.weight(1f).fillMaxWidth(), onFollow = { onSetMapFollowing(!state.mapFollowing) },
			onLockCenter = { onSetMapCenterLocked(!state.mapCenterLocked) },
			onSetHeadingLocked = onSetMapHeadingLocked,
			controlsVisible = controlsVisible, onToggleControls = { controlsVisible = !controlsVisible })
	}) {
		FlightBottomPanel(state, altitudeProfile, includeFutureProfile,
			onIncludeFutureProfile, onSeekReplay, onSetReplayTimelineWindowFraction, onToggleReplay, onReturnLive) {
			CompactAction(stringResource(R.string.flight_map_points_short),
				if (state.showTrackPoints) FlightOrange else FlightMuted, { onShowTrackPoints(!state.showTrackPoints) })
			if (state.sessionMode == FlightSessionMode.LIVE) {
				CompactAction(stringResource(R.string.flight_add_stopover), FlightBlue, onAddStopover)
				CompactAction(stringResource(R.string.flight_edit_itinerary), FlightBlue, onEditLiveRoute)
				onUndoLiveRoute?.let { CompactAction(stringResource(R.string.flight_route_undo), FlightMuted, it) }
			} else CompactAction(stringResource(R.string.flight_range_edit_short), FlightMuted, { editRanges = true })
		}
	}
	if (editRanges) AlertDialog(onDismissRequest = { editRanges = false },
		title = { Text(stringResource(R.string.flight_range_edit_short)) },
		text = { FlightRangeEditor(state, onMarkFlightStart, onMarkFlightEnd, onCancelFlightStart, onRemoveFlightSpan) },
		confirmButton = { TextButton(onClick = { editRanges = false }) { Text(stringResource(R.string.shared_string_close)) } })
}

/** Shared instruments and replay controls in Map and Window. */
@Composable
private fun FlightBottomPanel(
	state: FlightUiState, profile: FlightAltitudeProfile, includeFuture: Boolean,
	onIncludeFuture: (Boolean) -> Unit, onSeek: (Float) -> Unit, onWindowFraction: (Float) -> Unit,
	onToggle: () -> Unit, onReturnLive: () -> Unit, altitudeOverride: Float? = null,
	accessories: @Composable () -> Unit = {},
	actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
	val sample = state.snapshot?.sample
	val photos = remember(state.trip, profile, state.photos, state.pendingPhotos, state.sessionMode) {
		(state.photos + state.pendingPhotos).mapNotNull { photo ->
			if (state.sessionMode == FlightSessionMode.LIVE) profile.photoProgress(state.trip, photo.matchedSamplePosition)
			else state.progressForRecordedPhoto(photo.matchedSamplePosition)
		}.filter(Float::isFinite).distinct().sorted()
	}
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong)) {
		// The scrubber owns vertical drag gestures for fine seeking; keep it outside the scroll area.
		Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
			Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
				CompactMetric(stringResource(R.string.flight_mode_altitude_short),
					(altitudeOverride?.toDouble() ?: sample?.altitudeMeters)?.let(::formatFlightAltitude) ?: "—", Modifier.weight(1.1f))
				CompactMetric(stringResource(R.string.flight_mode_speed_short),
					sample?.speedMetersPerSecond?.takeIf(Float::isFinite)?.let { "%.0f km/h".format(it * 3.6f) } ?: "—", Modifier.weight(1.2f))
				CompactMetric(stringResource(R.string.flight_live_bearing),
					sample?.bearingDegrees?.takeIf(Float::isFinite)?.let { "%03d°".format(Math.floorMod(it.roundToInt(), 360)) } ?: "—", Modifier.weight(.7f))
			}
			if (state.sessionMode == FlightSessionMode.LIVE) FlightLiveFixNotice(state.liveState)
			if (state.snapshot?.dataGap == true) Text(stringResource(R.string.flight_replay_estimated_position),
				color = FlightWarning, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 4.dp))
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
					actions()
					if (state.sessionMode == FlightSessionMode.LIVE) AltitudeProfileSelector(includeFuture, onIncludeFuture)
				}
				if (state.sessionMode == FlightSessionMode.LIVE) LiveTimelineAction(state, onReturnLive)
			}
			FlightProfileView(profile.profile, profile.gaps, profile.gapTrip,
				progress = profile.progress(sample?.timestampMillis, state.replayProgress),
				futureStartProgress = flightProfileFutureStart(profile.trip, state.liveState.latest?.timestampMillis),
				flightSpans = state.flightSpans, pendingStartProgress = state.pendingFlightStartProgress,
				photoProgress = photos, modifier = Modifier.fillMaxWidth().height(54.dp))
			accessories()
		}
		if (!(state.liveTimeline ?: state.trip)?.samples.isNullOrEmpty())
			ReplayBar(state.copy(trip = state.liveTimeline ?: state.trip), onSeek, onWindowFraction, onToggle)
	}
}


@Composable
private fun FlightRangeEditor(
	state: FlightUiState,
	onMarkStart: () -> Unit,
	onMarkEnd: () -> Unit,
	onCancelStart: () -> Unit,
	onRemoveSpan: (Int) -> Unit
) {
	Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
		Text(
			text = if (state.flightSpans.isEmpty()) {
				stringResource(R.string.flight_mode_no_flight_defined).uppercase()
			} else if (state.flightSpans.size == 1) {
				stringResource(R.string.flight_mode_one_flight_defined).uppercase()
			} else {
				stringResource(R.string.flight_mode_many_flights_defined, state.flightSpans.size).uppercase()
			},
			color = if (state.flightSpans.isEmpty()) FlightMuted else FlightGreen,
			fontSize = 12.sp,
			fontWeight = FontWeight.Bold
		)
		val percent = (state.replayProgress * 100).roundToInt()
		val pending = state.pendingFlightStartProgress != null
		TextButton(onClick = if (pending) onMarkEnd else onMarkStart, modifier = Modifier.fillMaxWidth()) {
			Text(stringResource(if (pending) R.string.flight_mode_mark_end else R.string.flight_mode_mark_start, percent))
		}
		if (pending) TextButton(onClick = onCancelStart, modifier = Modifier.fillMaxWidth()) {
			Text(stringResource(R.string.flight_mode_cancel), color = FlightMuted)
		}
		for (index in state.flightSpans.indices.reversed()) {
			TextButton(onClick = { onRemoveSpan(index) }, modifier = Modifier.fillMaxWidth()) {
				Text(stringResource(R.string.flight_mode_flight_number_remove, index + 1), color = FlightBlue)
			}
		}
	}
}

@Composable
private fun CompactAction(text: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
	Box(
		modifier.heightIn(min = dimensionResource(R.dimen.ui_touch_target)).border(1.dp, color).clickable(onClick = onClick).padding(horizontal = 7.dp),
		contentAlignment = Alignment.Center
	) {
		Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
	}
}

@Composable
private fun LiveTimelineAction(state: FlightUiState, onReturnLive: () -> Unit) {
	val future = (state.snapshot?.sample?.timestampMillis ?: 0L) > (state.liveState.latest?.timestampMillis ?: Long.MAX_VALUE)
	val label = if (!state.browsingLiveTimeline) stringResource(R.string.flight_mode_live)
		else stringResource(if (future) R.string.flight_timeline_future_short else R.string.flight_timeline_past_short) + " · " + stringResource(R.string.flight_mode_live) + " ↩"
	Box(Modifier.heightIn(min = dimensionResource(R.dimen.ui_touch_target)).widthIn(max = 148.dp).clickable(enabled = state.browsingLiveTimeline,
		onClickLabel = stringResource(R.string.flight_return_live), onClick = onReturnLive).padding(horizontal = 8.dp),
		contentAlignment = Alignment.Center) {
		Text(label, color = if (state.browsingLiveTimeline) FlightBlue else FlightGreen,
			fontSize = 11.sp, textAlign = TextAlign.Center)
	}
}

@Composable
private fun WindowScreen(
	state: FlightUiState,
	daylightOverride: Boolean,
	onDaylightOverride: (Boolean) -> Unit,
	includeFutureProfile: Boolean,
	onIncludeFutureProfile: (Boolean) -> Unit,
	onClose: () -> Unit,
	onPageChange: (FlightPage) -> Unit,
	onSetAltitudeOverride: (Float?) -> Unit,
	onSeekReplay: (Float) -> Unit,
	onSetReplayTimelineWindowFraction: (Float) -> Unit,
	onToggleReplay: () -> Unit,
	onReturnLive: () -> Unit,
	onSetSide: (FlightCabinSide) -> Unit,
	onMoveLook: (Float, Float) -> Unit,
	onSetLook: (FlightWindowLook) -> Unit,
	onRecenterLook: () -> Unit,
	onChangeZoom: (Float) -> Unit,
	onSetZoom: (Float) -> Unit,
	onSetCabinTransparent: (Boolean) -> Unit,
	onSetCabinHidden: (Boolean) -> Unit,
    onUpdatePlan: (FlightPlan) -> Unit,
	onSetSatelliteQuality: (FlightSatelliteQuality) -> Unit,
	onSetTerrainFineZoom: (Int) -> Unit,
	onSetTerrainMiddleZoom: (Int) -> Unit,
	onSetSatelliteQualityOverlay: (Boolean) -> Unit,
	onSetShadowsEnabled: (Boolean) -> Unit,
	onSetShadowIntensity: (Float) -> Unit,
	onSetPhotoOpacity: (Float) -> Unit,
	onSetGestureTarget: (FlightWindowGestureTarget) -> Unit,
	onTransformPhoto: (Float, Float, Float) -> Unit,
	onTransformLinkedView: (Float, Float, Float, Float) -> Unit,
	onInitializePhotoViewport: (String, Float) -> Unit,
	onRotatePhoto: (String, Float) -> Unit,
	onResetPhotoTransform: () -> Unit,
	onClearPhoto: () -> Unit,
	onRetryTerrain: () -> Unit,
	onTerrainRendererError: (String) -> Unit,
	onTerrainRenderStats: (FlightTerrainRenderStats) -> Unit
) {
    var advancedPrecision by rememberSaveable(state.journeyId) { mutableStateOf(false) }

	var panel by remember(state.sessionMode) {
		mutableStateOf(WindowPanel.FLIGHT)
	}
	var showTerrainDiagnostics by rememberSaveable { mutableStateOf(false) }
	val altitudeProfile = rememberAltitudeProfile(state, includeFutureProfile)
	val overlayPhoto = state.windowPhotoOverlay.photoId?.let { photoId ->
		(state.photos + state.pendingPhotos).firstOrNull { it.id == photoId }
	}
    var sensorAiming by rememberSaveable(state.journeyId) { mutableStateOf(false) }
	var controlsVisible by rememberSaveable { mutableStateOf(true) }
	val accessories: @Composable () -> Unit = {
		overlayPhoto?.let { photo ->
			WindowPhotoOverlayControls(photo, state.windowPhotoOverlay, state.windowPlacement.verticalFieldOfViewDegrees(),
				onSetPhotoOpacity, onSetGestureTarget, onResetPhotoTransform, onClearPhoto)
		}
		if (showTerrainDiagnostics) TerrainStatusOverlay(
			status = state.terrainRendererRecovery.error?.let { state.terrainStatus.copy(phase = FlightTerrainPhase.ERROR, message = it) }
				?: state.terrainStatus,
			scene = state.terrainScene, sample = state.snapshot?.sample,
			renderStats = state.terrainRenderStats, onRetry = onRetryTerrain
		)
		FlightStorageStatusStrip(state)
	}
	FlightCockpitPanes(panelVisible = controlsVisible, scene = {
		FlightTopBar(stringResource(R.string.flight_mode_window), state.sessionMode, onClose)
		Box(Modifier.weight(1f).fillMaxWidth()) {
			FlightWindowScene(
				placement = state.windowPlacement,
				look = state.windowLook,
				trip = state.trip,
				sample = state.snapshot?.sample,
				scene = state.terrainScene,
				terrainStatus = state.terrainStatus,
				rendererRecovery = state.terrainRendererRecovery,
				altitudeOverrideMeters = state.windowAltitudeOverrideMeters,
				shadingEnabled = state.plan.shadowsEnabled,
				daylightOverride = daylightOverride,
				onDaylightOverride = onDaylightOverride,
				shadowIntensity = state.plan.shadowIntensity,
				satelliteOpacity = state.satelliteOpacity,
				satelliteQuality = state.plan.satelliteQuality,
				showSatelliteQualityOverlay = state.showSatelliteQualityOverlay,
				photo = overlayPhoto,
				photoOverlay = state.windowPhotoOverlay,
				onSetSide = { side -> sensorAiming = false; onSetSide(side) },
				onMoveLook = { yaw, pitch -> sensorAiming = false; onMoveLook(yaw, pitch) },
				onRecenterLook = { sensorAiming = false; onRecenterLook() },
				onChangeZoom = onChangeZoom,
				onTransformPhoto = onTransformPhoto,
				onTransformLinkedView = { a, b, c, d -> sensorAiming = false; onTransformLinkedView(a, b, c, d) },
				onInitializePhotoViewport = onInitializePhotoViewport,
				onRotatePhoto = onRotatePhoto,
				onSetShadowsEnabled = onSetShadowsEnabled,
				onRetryTerrain = onRetryTerrain,
				onRendererError = onTerrainRendererError,
				onRenderStats = onTerrainRenderStats,
				modifier = Modifier.fillMaxSize()
			)
			Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
				key(state.journeyId) {
					FlightWindowMotionControls(state.windowLook, state.windowPlacement, state.snapshot?.sample?.bearingDegrees,
						sensorAiming, { sensorAiming = it }, { target -> if (sensorAiming) onSetLook(target) },
						Modifier.weight(1f).horizontalScroll(rememberScrollState()).background(FlightHudPanel))
				}
				Box(Modifier.background(FlightHudPanel)) {
					MapControl(R.drawable.ic_action_arrow_down_16,
						stringResource(if (controlsVisible) R.string.flight_controls_hide else R.string.flight_controls_show),
						rotation = if (controlsVisible) 0f else 180f) { controlsVisible = !controlsVisible }
				}
			}
		}
	}) {
		if (panel == WindowPanel.VIEW) WindowPanelSelector(panel = panel, onSelect = { panel = it })
		when (panel) {
			WindowPanel.FLIGHT -> FlightBottomPanel(state, altitudeProfile, includeFutureProfile,
				onIncludeFutureProfile, onSeekReplay, onSetReplayTimelineWindowFraction, onToggleReplay, onReturnLive,
				altitudeOverride = state.windowAltitudeOverrideMeters, accessories = accessories) {
				WindowPanelSelector(panel = panel, onSelect = { panel = it })
			}
			WindowPanel.VIEW -> {
				LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
					item {
						CompactToggleRow(stringResource(R.string.flight_terrain_diagnostics), showTerrainDiagnostics) {
							showTerrainDiagnostics = it
						}
					}
                    item { FlightPrecisionSelector(state.plan, onUpdatePlan, advancedPrecision, { advancedPrecision = it }) }
					item { accessories() }
                    if (advancedPrecision) {
					item {
						SatelliteQualitySelector(
							quality = state.plan.satelliteQuality,
							radiusKm = state.plan.terrainCorridorKm,
							baseZoom = state.terrainScene?.zoom,
							latitude = state.snapshot?.sample?.latitude
								?: state.plan.stops.firstOrNull { it.latitude != null }?.latitude,
							onSetQuality = onSetSatelliteQuality
						)
					}
					item {
						TerrainElevationZoomSelector(
							latitude = state.snapshot?.sample?.latitude
								?: state.plan.stops.firstOrNull { it.latitude != null }?.latitude,
							fineZoom = state.plan.terrainFineZoom,
							middleZoom = state.plan.terrainMiddleZoom,
							baseZoom = state.terrainScene?.zoom,
							onSetFineZoom = onSetTerrainFineZoom,
							onSetMiddleZoom = onSetTerrainMiddleZoom
						)
					}
					item {
						SatelliteQualityOverlayControl(
							show = state.showSatelliteQualityOverlay,
							onSetShow = onSetSatelliteQualityOverlay
						)
					}
                    }
					item {
						WindowSunControls(
							enabled = state.plan.shadowsEnabled,
							intensity = state.plan.shadowIntensity,
							onSetEnabled = onSetShadowsEnabled,
							onSetIntensity = onSetShadowIntensity
						)
					}
					item {
						AltitudeOverrideControls(
							reportedAltitudeMeters = state.snapshot?.sample?.altitudeMeters?.toFloat(),
							overrideAltitudeMeters = state.windowAltitudeOverrideMeters,
							onSetOverride = onSetAltitudeOverride
						)
					}
					item {
						WindowViewControls(
							placement = state.windowPlacement,
							onOpenSetup = { onPageChange(FlightPage.WINDOW_SETUP) },
							onSetZoom = onSetZoom,
							onSetCabinTransparent = onSetCabinTransparent,
							onSetCabinHidden = onSetCabinHidden
						)
					}
				}
			}
		}
	}
}

@Composable
private fun WindowPanelSelector(panel: WindowPanel, onSelect: (WindowPanel) -> Unit) {
	var expanded by remember { mutableStateOf(false) }
	Box {
		TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
			Text(stringResource(if (panel == WindowPanel.FLIGHT) R.string.flight_mode_route_replay else R.string.flight_mode_display) + " ▾", fontSize = 11.sp)
		}
		DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
			listOf(WindowPanel.FLIGHT to R.string.flight_mode_route_replay, WindowPanel.VIEW to R.string.flight_mode_display).forEach { (item, label) ->
				DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { expanded = false; onSelect(item) })
			}
		}
	}
}

@Composable
private fun CompactMetric(label: String, value: String, modifier: Modifier) {
	Column(modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.Center) {
		Text(label, color = FlightMuted, fontSize = 10.sp, lineHeight = 12.sp)
		Text(value, color = FlightText, fontSize = 14.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
	}
}

@Composable
private fun WindowSetupScreen(
	state: FlightUiState,
	onBack: () -> Unit,
	onMoveWindow: (Float, Float) -> Unit,
	onSaveWindowPlacement: () -> Unit,
	onSetSide: (FlightCabinSide) -> Unit
) {
	val placement = state.windowPlacement
	val finishSetup = {
		onSaveWindowPlacement()
		onBack()
	}
	Column(Modifier.fillMaxSize().background(FlightBackground)) {
		FlightBackTopBar(stringResource(R.string.flight_mode_window_setup), finishSetup)
		Text(
			stringResource(R.string.flight_mode_window_setup_help),
			color = FlightMuted,
			fontSize = 12.sp,
			modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
			textAlign = TextAlign.Center
		)
		CabinSideSelector(placement.side, onSetSide)
		WindowPlacementDiagram(
			placement = placement,
			onMoveWindow = onMoveWindow,
			onDragFinished = onSaveWindowPlacement,
			modifier = Modifier.weight(1f).fillMaxWidth()
		)
		Text(
			windowPlacementText(placement),
			color = FlightBlue,
			fontSize = 13.sp,
			fontFamily = FontFamily.Monospace,
			modifier = Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)
				.padding(horizontal = 12.dp, vertical = 10.dp),
			textAlign = TextAlign.Center
		)
		FlatButton(
			text = stringResource(R.string.flight_mode_done),
			modifier = Modifier.fillMaxWidth().padding(12.dp),
			accent = true,
			onClick = finishSetup
		)
	}
}

@Composable
internal fun SatelliteQualitySelector(
	quality: FlightSatelliteQuality,
	radiusKm: Int,
	baseZoom: Int?,
	latitude: Double?,
	onSetQuality: (FlightSatelliteQuality) -> Unit
) {
	Column(
		Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)
			.padding(horizontal = 9.dp, vertical = 5.dp),
		verticalArrangement = Arrangement.spacedBy(3.dp)
	) {
		Row(
			Modifier.fillMaxWidth().heightIn(min = 40.dp).horizontalScroll(rememberScrollState()),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(4.dp)
		) {
			Text(
				stringResource(R.string.flight_mode_satellite_quality).uppercase(),
				color = FlightMuted,
				fontSize = 12.sp,
				fontWeight = FontWeight.Bold,
				modifier = Modifier.width(96.dp)
			)
			FlightSatelliteQuality.values().forEach { item ->
				val selected = item == quality
				Box(
					Modifier.width(90.dp).heightIn(min = 40.dp)
						.background(if (selected) FlightBlue.copy(alpha = 0.16f) else Color.Transparent)
						.border(1.dp, if (selected) FlightBlue else FlightLine)
						.clickable { onSetQuality(item) },
					contentAlignment = Alignment.Center
				) {
					Text(
						when (item) {
							FlightSatelliteQuality.STANDARD -> stringResource(R.string.flight_mode_satellite_quality_standard)
							FlightSatelliteQuality.HIGH -> stringResource(R.string.flight_mode_satellite_quality_high)
							FlightSatelliteQuality.ULTRA -> stringResource(R.string.flight_mode_satellite_quality_ultra)
							FlightSatelliteQuality.ULTRA_PLUS -> stringResource(R.string.flight_mode_satellite_quality_ultra_plus)
							FlightSatelliteQuality.ULTRA_PLUS_PLUS -> stringResource(R.string.flight_mode_satellite_quality_ultra_plus_plus)
							FlightSatelliteQuality.ULTRA_PLUS_PLUS_PLUS -> stringResource(R.string.flight_mode_satellite_quality_ultra_plus_plus_plus)
						},
						color = if (selected) FlightBlue else FlightText,
						fontSize = 12.sp,
						fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
					)
				}
			}
		}
		Text(
			stringResource(R.string.flight_mode_satellite_quality_help),
			color = FlightMuted,
			fontSize = 11.sp,
			lineHeight = 14.sp
		)
		if (baseZoom != null) {
			val representativeLatitude = latitude?.takeIf(Double::isFinite) ?: 45.0
			val metersPerPixel = FlightSatelliteQuality.values().map { item ->
				FlightTerrainTilePlanner.groundResolutionMeters(
					representativeLatitude,
					baseZoom + item.zoomDelta
				).roundToInt()
			}
			Text(
				stringResource(
					R.string.flight_mode_satellite_ground_resolution,
					baseZoom,
					metersPerPixel[0],
					metersPerPixel[1],
					metersPerPixel[2],
					metersPerPixel[3],
					metersPerPixel[4],
					metersPerPixel[5]
				),
				color = FlightMuted,
				fontSize = 11.sp,
				lineHeight = 14.sp
			)
		}
		Text(
			text = satelliteQualityRingsText(quality, radiusKm),
			color = FlightBlue,
			fontSize = 11.sp,
			lineHeight = 14.sp
		)
		Text(
			stringResource(R.string.flight_mode_satellite_gaze_help),
			color = FlightMuted,
			fontSize = 11.sp,
			lineHeight = 14.sp
		)
	}
}

@Composable
private fun satelliteQualityRingsText(quality: FlightSatelliteQuality, radiusKm: Int): String {
	val radius = radiusKm.coerceAtLeast(1)
	fun at(fraction: Double): Int = (radius * fraction).roundToInt()
	return when (quality) {
		FlightSatelliteQuality.STANDARD -> stringResource(
			R.string.flight_mode_satellite_rings_standard,
			radius,
			at(0.65)
		)
		FlightSatelliteQuality.HIGH -> stringResource(
			R.string.flight_mode_satellite_rings_high,
			radius,
			at(0.20),
			at(0.62)
		)
		FlightSatelliteQuality.ULTRA -> stringResource(
			R.string.flight_mode_satellite_rings_ultra,
			radius,
			at(0.067),
			at(0.235),
			at(0.57)
		)
		FlightSatelliteQuality.ULTRA_PLUS -> stringResource(
			R.string.flight_mode_satellite_rings_ultra_plus,
			radius,
			at(0.03),
			at(0.18),
			at(0.36),
			at(0.68)
		)
		FlightSatelliteQuality.ULTRA_PLUS_PLUS -> stringResource(
			R.string.flight_mode_satellite_rings_ultra_plus_plus,
			radius,
			at(0.014),
			at(0.045),
			at(0.18),
			at(0.36),
			at(0.68)
		)
		FlightSatelliteQuality.ULTRA_PLUS_PLUS_PLUS -> stringResource(
			R.string.flight_mode_satellite_rings_ultra_plus_plus_plus,
			radius,
			at(0.007),
			at(0.020),
			at(0.055),
			at(0.18),
			at(0.36),
			at(0.68)
		)
	}
}

@Composable
private fun TerrainElevationZoomSelector(
	latitude: Double?,
	fineZoom: Int,
	middleZoom: Int,
	baseZoom: Int?,
	onSetFineZoom: (Int) -> Unit,
	onSetMiddleZoom: (Int) -> Unit
) {
	val representativeLatitude = latitude?.takeIf(Double::isFinite) ?: 45.0
	Column(
		Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)
			.padding(horizontal = 9.dp, vertical = 6.dp),
		verticalArrangement = Arrangement.spacedBy(4.dp)
	) {
		Text(
			stringResource(R.string.flight_mode_terrain_detail_title).uppercase(),
			color = FlightText,
			fontSize = 12.sp,
			fontWeight = FontWeight.Bold
		)
		Text(
			stringResource(R.string.flight_mode_terrain_zoom_help),
			color = FlightMuted,
			fontSize = 11.sp,
			lineHeight = 14.sp
		)
		TerrainElevationZoomRow(
			label = stringResource(R.string.flight_mode_terrain_fine_zone),
			zoom = fineZoom,
			gridQuads = FlightTerrainRefinementPolicy.FINE_GRID_QUADS,
			latitude = representativeLatitude,
			onSetZoom = onSetFineZoom
		)
		TerrainElevationZoomRow(
			label = stringResource(R.string.flight_mode_terrain_middle_zone),
			zoom = middleZoom,
			gridQuads = FlightTerrainRefinementPolicy.MIDDLE_GRID_QUADS,
			latitude = representativeLatitude,
			onSetZoom = onSetMiddleZoom
		)
		if (baseZoom == null) {
			Text(stringResource(R.string.flight_mode_terrain_far_waiting), color = FlightMuted, fontSize = 11.sp)
		} else {
			TerrainElevationDetails(
				label = stringResource(R.string.flight_mode_terrain_far_zone),
				zoom = baseZoom,
				gridQuads = FlightTerrainMeshBuilder.DEFAULT_GRID_QUADS,
				latitude = representativeLatitude
			)
		}
	}
}

@Composable
private fun TerrainElevationZoomRow(
	label: String,
	zoom: Int,
	gridQuads: Int,
	latitude: Double,
	onSetZoom: (Int) -> Unit
) {
	Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
		Row(
			Modifier.fillMaxWidth().heightIn(min = 40.dp).horizontalScroll(rememberScrollState()),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(4.dp)
		) {
			Text(label, color = FlightText, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(140.dp))
			(FlightPlan.MIN_TERRAIN_DETAIL_ZOOM..FlightPlan.MAX_TERRAIN_DETAIL_ZOOM).forEach { candidate ->
				val selected = candidate == zoom
				Box(
					Modifier.width(48.dp).heightIn(min = 40.dp)
						.background(if (selected) FlightOrange.copy(alpha = 0.16f) else Color.Transparent)
						.border(1.dp, if (selected) FlightOrange else FlightLine)
						.clickable { onSetZoom(candidate) },
					contentAlignment = Alignment.Center
				) {
					Text(
						"z$candidate",
						color = if (selected) FlightOrange else FlightText,
						fontSize = 12.sp,
						fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
					)
				}
			}
		}
		TerrainElevationDetails(label = null, zoom = zoom, gridQuads = gridQuads, latitude = latitude)
	}
}

@Composable
private fun TerrainElevationDetails(label: String?, zoom: Int, gridQuads: Int, latitude: Double) {
	val sourceSpacingMeters = FlightTerrainTilePlanner.groundResolutionMeters(latitude, zoom)
	val tileWidthKilometers = sourceSpacingMeters * 256.0 / 1_000.0
	val meshSpacingMeters = sourceSpacingMeters * 256.0 / gridQuads
	val squares = gridQuads * gridQuads
	val vertices = (gridQuads + 1) * (gridQuads + 1)
	val triangles = squares * 2
	Column(Modifier.fillMaxWidth()) {
		if (label != null) {
			Text(label, color = FlightText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
		}
		Text(
			stringResource(
				R.string.flight_mode_terrain_zone_details,
				zoom,
				tileWidthKilometers,
				sourceSpacingMeters.roundToInt(),
				gridQuads,
				squares,
				vertices,
				triangles,
				meshSpacingMeters.roundToInt()
			),
			color = FlightMuted,
			fontSize = 11.sp,
			lineHeight = 14.sp
		)
	}
}

@Composable
private fun SatelliteQualityOverlayControl(show: Boolean, onSetShow: (Boolean) -> Unit) {
	Row(
		Modifier.fillMaxWidth().height(34.dp).background(FlightPanelStrong).border(1.dp, FlightLine)
			.padding(horizontal = 10.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Column(Modifier.weight(1f)) {
			Text(
				stringResource(R.string.flight_mode_show_loaded_quality),
				color = if (show) FlightBlue else FlightText,
				fontSize = 12.sp,
				fontWeight = FontWeight.Bold,
				maxLines = 1
			)
			Text(
				stringResource(R.string.flight_mode_show_loaded_quality_help),
				color = FlightMuted,
				fontSize = 11.sp,
				maxLines = 1
			)
		}
		Switch(checked = show, onCheckedChange = onSetShow)
	}
}

@Composable
private fun SatelliteQualityLegend(modifier: Modifier = Modifier) {
	Column(
		modifier.background(Color(0xD90A0F13)).border(1.dp, FlightLine)
			.padding(horizontal = 5.dp, vertical = 4.dp),
		verticalArrangement = Arrangement.spacedBy(3.dp)
	) {
		listOf(
			FlightQualityUltraPlusPlusPlus to stringResource(R.string.flight_mode_satellite_quality_ultra_plus_plus_plus),
			FlightQualityUltraPlusPlus to stringResource(R.string.flight_mode_satellite_quality_ultra_plus_plus),
			FlightQualityUltraPlus to stringResource(R.string.flight_mode_satellite_quality_ultra_plus),
			FlightQualityUltra to stringResource(R.string.flight_mode_satellite_quality_ultra),
			FlightQualityHigh to stringResource(R.string.flight_mode_satellite_quality_high),
			FlightQualityStandard to stringResource(R.string.flight_mode_satellite_quality_standard),
			FlightQualityOverview to stringResource(R.string.flight_mode_satellite_quality_overview)
		).forEach { (color, label) ->
			Row(verticalAlignment = Alignment.CenterVertically) {
				Box(Modifier.size(8.dp).background(color))
				Text(label, color = FlightText, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp))
			}
		}
	}
}

@Composable
private fun SensorsScreen(
	state: FlightUiState,
	onClose: () -> Unit,
	onPageChange: (FlightPage) -> Unit,
	onSetPolicy: (FlightRecordingPolicy) -> Unit,
	onToggleMicrophone: () -> Unit
) {
	val sample = state.snapshot?.sample
	Column(Modifier.fillMaxSize().background(FlightBackground)) {
		FlightTopBar(stringResource(R.string.flight_mode_sensors), state.sessionMode, onClose)
		LazyColumn(Modifier.weight(1f)) {
			item { SectionTitle("POSITION") }
			item {
				SensorReadout(sample)
			}
			item { SectionTitle("ENVIRONNEMENT") }
			if (state.recordingForSelectedFlight().running) item {
				val microphone = state.recordingForSelectedFlight().microphone
				CompactAction(stringResource(if (microphone) R.string.flight_live_mic_off else R.string.flight_live_mic_on),
					if (microphone) FlightOrange else FlightMuted, onToggleMicrophone,
					Modifier.padding(horizontal = 8.dp))
			}
			item { Column(Modifier.padding(horizontal=8.dp)) { FlightBatteryChart(state.batteryHistory) } }
			item {
				EnvironmentSensorRow(
					title = stringResource(R.string.flight_mode_sound),
					value = sample?.soundDb?.let { "%.1f dB".format(it) }
				)
				SpectrumStrip(sample?.soundSpectrum)
				EnvironmentSensorRow(
					title = stringResource(R.string.flight_mode_vibration),
					value = sample?.vibrationHz?.let { "%.1f Hz".format(it) }
				)
			}
			item {
				SectionTitle(
					if (state.sessionMode == FlightSessionMode.LIVE) stringResource(R.string.flight_mode_recording)
					else stringResource(R.string.flight_mode_recording_finished)
				)
			}
			item {
				if (state.sessionMode == FlightSessionMode.LIVE) {
					FlightRecordingPolicyControls(state.liveState.policy, onSetPolicy, state.liveState)
				} else {
					Text(
						stringResource(R.string.flight_mode_recording_read_only),
						color = FlightMuted,
						fontSize = 11.sp,
						modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
					)
				}
			}
		}
	}
}

@Composable
private fun PhotoScreen(
	state: FlightUiState,
	onClose: () -> Unit,
	onPageChange: (FlightPage) -> Unit,
	onSetSources: (Boolean?, Boolean?, Boolean?, Boolean?) -> Unit,
	onPhotoAction: () -> Unit,
	onImportPhotos: () -> Unit,
	onValidatePhotos: () -> Unit,
	onDiscardPhotos: () -> Unit,
	onSelectPhoto: (String) -> Unit,
	onAssociatePhotoAutomatically: (String) -> Unit,
	onAssociatePhotoAtCurrentReplay: (String) -> Unit,
	onClearPhotoAssociation: (String) -> Unit,
	onRotatePhoto: (String, Float) -> Unit,
	onOpenPhotoOnMap: (String) -> Unit,
	onOpenPhotoInWindow: (String) -> Unit,
	onSetPhotoCalibration: (String, FlightPhotoCalibration) -> Unit,
	onSetPhotoImageAdjustments: (String, FlightPhotoImageAdjustments) -> Unit,
	onPreparePhotoCalibration: (String) -> Unit,
	onPhotoEditorVisibilityChanged: (Boolean) -> Unit,
    onRequestPointingTerrain: (Double, Double) -> Unit, onRetryTerrain: () -> Unit,
    onCorrectPhotoTimes: (Set<String>, Int, Int) -> Unit, onUndoPhotoTimeCorrection: () -> Unit
) {
    var timeDialog by rememberSaveable(state.journeyId) { mutableStateOf(false) }
    if (timeDialog) FlightPhotoTimeDialog(state.photos + state.pendingPhotos,
        onDismiss = { timeDialog = false }, onApply = { previous, target, ids ->
            onCorrectPhotoTimes(ids, previous, target); timeDialog = false
        })
	var editorId by remember { mutableStateOf<String?>(null) }
	var editorPointingMode by remember { mutableStateOf(false) }
	var fullScreenPhotoId by remember { mutableStateOf<String?>(null) }
	val favorites = LocalFlightFavorites.current
	var favoritesOnly by rememberSaveable(state.journeyId) { mutableStateOf(false) }
	val all = remember(state.photos, state.pendingPhotos) { state.photos + state.pendingPhotos }
	val pending = remember(state.pendingPhotos) { state.pendingPhotos.sortedWith(PHOTO_TIME_COMPARATOR) }
	val visiblePhotos = remember(state.photos, favoritesOnly, favorites.favorites.photos) {
		state.photos.filter { !favoritesOnly || it.id in favorites.favorites.photos }.sortedWith(PHOTO_TIME_COMPARATOR)
	}
	val previews = remember(state.journeyId) {
		// Scoped to this library, bounded by bytes; eviction never recycles a displayed bitmap.
		object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
			override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
		}
	}
	val editorPhoto = all.firstOrNull { it.id == editorId }
	LaunchedEffect(editorId, editorPhoto?.matchedSamplePosition, editorPhoto?.calibration?.fit, editorPhoto?.windowAlignment) { editorId?.let(onPreparePhotoCalibration) }
	val fullScreenPhoto = all.firstOrNull { it.id == fullScreenPhotoId }
	val editorVisible = editorPhoto != null && fullScreenPhoto == null
	FlightVisibilityEffect(editorVisible) { resumed -> onPhotoEditorVisibilityChanged(resumed && editorVisible) }
	Column(Modifier.fillMaxSize().background(FlightBackground)) {
		FlightTopBar(stringResource(R.string.flight_mode_photo), state.sessionMode, onClose)
		FlightStorageStatusStrip(state)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.flight_mode_attached_photos, state.photos.size), color = FlightMuted,
                fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            FlightFavoriteButton(favoritesOnly, favorites.ready, { favoritesOnly = !favoritesOnly }, filter = true)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.sessionMode == FlightSessionMode.LIVE) {
                CompactAction(stringResource(R.string.flight_mode_take_photo), FlightBlue, onPhotoAction)
            }
            CompactAction(stringResource(R.string.flight_mode_add_gallery_photos), FlightBlue, onImportPhotos)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (all.isNotEmpty()) TextButton(onClick = { timeDialog = true }) { Text(stringResource(R.string.flight_photo_time_batch)) }
            if (state.photoTimeUndoAvailable) TextButton(onClick = onUndoPhotoTimeCorrection) { Text(stringResource(R.string.flight_photo_time_undo)) }
        }
		LazyColumn(Modifier.weight(1f)) {
			state.journeyMessage?.let { message ->
				item { Text(message, color = FlightGreen, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
			}
			if (state.sessionMode == FlightSessionMode.LIVE) {
				item {
					Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
						CompactAction(stringResource(R.string.flight_mode_main_camera), if (state.photoMainCamera) FlightGreen else FlightMuted, { onSetSources(!state.photoMainCamera, null, null, null) })
						CompactAction(stringResource(R.string.flight_mode_selfie), if (state.photoSelfie) FlightGreen else FlightMuted, { onSetSources(null, !state.photoSelfie, null, null) })
						CompactAction(stringResource(R.string.flight_mode_current_map), if (state.photoMap) FlightGreen else FlightMuted, { onSetSources(null, null, !state.photoMap, null) })
						CompactAction(stringResource(R.string.flight_mode_current_3d), if (state.photoScene3d) FlightGreen else FlightMuted, { onSetSources(null, null, null, !state.photoScene3d) })
					}
				}
			}
			if (state.pendingPhotos.isNotEmpty()) {
				item { SectionTitle(stringResource(R.string.flight_mode_photos_to_confirm, state.pendingPhotos.size)) }
				itemsIndexed(pending, key = { _, p -> p.id }) { _, photo ->
					PhotoLibraryEntry(photo, state.trip, previews) { editorPointingMode = false; editorId = photo.id; onSelectPhoto(photo.id) }
				}
				item { Row(Modifier.fillMaxWidth()) {
					CompactAction(stringResource(R.string.flight_mode_cancel), FlightMuted, onDiscardPhotos, Modifier.weight(1f))
					CompactAction(stringResource(R.string.flight_mode_confirm_photos), FlightGreen, onValidatePhotos, Modifier.weight(1f))
				} }
			}
			if (favoritesOnly && favorites.ready && visiblePhotos.isEmpty()) item {
				Text(stringResource(R.string.flight_favorites_empty), color = FlightMuted, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
			}
			itemsIndexed(visiblePhotos, key = { _, p -> p.id }) { _, photo ->
				PhotoLibraryEntry(photo, state.trip, previews) { editorPointingMode = false; editorId = photo.id; onSelectPhoto(photo.id) }
			}
		}
	}
	all.firstOrNull { it.id == editorId }?.let { photo ->
		if (fullScreenPhoto == null) FlightPhotoEditor(photo, state, { editorId = null },
			{ onSetPhotoCalibration(photo.id, it) },
			{ onAssociatePhotoAutomatically(photo.id) }, { onAssociatePhotoAtCurrentReplay(photo.id) },
			{ fullScreenPhotoId = photo.id }, { editorId = null; onOpenPhotoInWindow(photo.id) },
			{ editorId = null; onOpenPhotoOnMap(photo.id) }, { onClearPhotoAssociation(photo.id) },
			{ onSetPhotoImageAdjustments(photo.id, it) }, startInPointingMode = editorPointingMode, onRequestPointingTerrain = onRequestPointingTerrain, onRetryTerrain = onRetryTerrain)
	}
	fullScreenPhoto?.let { photo ->
		androidx.compose.ui.window.Dialog(onDismissRequest = { fullScreenPhotoId = null },
			properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
			FlightPhotoFullscreen(photo, { fullScreenPhotoId = null }, { onRotatePhoto(photo.id, it) }, {
				editorId = photo.id
				editorPointingMode = true
				fullScreenPhotoId = null
			})
		}
	}
}

@Composable
private fun PhotoLibraryEntry(photo: FlightPhotoAttachment, trip: FlightTrip?, previews: LruCache<String, Bitmap>, onOpen: () -> Unit) {
	val favorites = LocalFlightFavorites.current
	val bitmap by produceState<Bitmap?>(previews.get(photo.localPath), photo.localPath, previews) {
		value = withContext(Dispatchers.IO) {
			previews.get(photo.localPath) ?: runCatching { decodePhotoPreview(File(photo.localPath), 192) }.getOrNull()
				?.also { previews.put(photo.localPath, it) }
		}
	}
	val adjustments = photo.effectiveImageAdjustments()
	val corrected = rememberDehazedPhoto(bitmap, adjustments)
	val sample = FlightSampleInterpolator.sampleAt(trip, photo.matchedSamplePosition)
	Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onOpen).padding(6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Box(Modifier.size(58.dp, 44.dp).clipToBounds().background(Color.Black)) {
			corrected.bitmap?.let { Image(it.asImageBitmap(), photo.fileName, contentScale = ContentScale.Crop,
				colorFilter = photoColorFilter(adjustments),
				modifier = Modifier.fillMaxSize().graphicsLayer(rotationZ = photo.rotationDegrees)) }
		}
		Column(Modifier.weight(1f)) {
			Text(photo.fileName, color = FlightText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
			val date = photo.timestampMillis?.let(::formatDateTime)
				?: sample?.timestampMillis?.takeIf { it > 0 }?.let {
					stringResource(R.string.flight_mode_photo_date_inferred_short, formatDateTime(it))
				} ?: stringResource(R.string.flight_mode_photo_without_date)
			Text(date, color = FlightMuted, fontSize = 12.sp)
			Text(photo.matchedSamplePosition?.let { stringResource(R.string.flight_mode_photo_matched_point, formatVirtualPoint(it)) }
				?: stringResource(R.string.flight_mode_photo_not_matched),
				color = if (sample != null) FlightGreen else FlightWarning, fontSize = 12.sp)
		}
		FlightFavoriteButton(photo.id in favorites.favorites.photos, favorites.ready, { favorites.togglePhoto(photo.id) })
		val pairCount = photo.calibration.points.count { it.x != null && it.latitude != null }
		Text(stringResource(if (pairCount <= 1) R.string.flight_cal_single_pair else R.string.flight_cal_pairs, pairCount),
			color = if (pairCount == 0) FlightMuted.copy(alpha = 0.5f) else FlightBlue, fontSize = 12.sp)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).background(FlightLine))
}

@Composable
private fun FlightPhotoFullscreen(
	photo: FlightPhotoAttachment,
	onClose: () -> Unit,
	onRotate: (Float) -> Unit,
	onOpenPointing: () -> Unit
) {
	val preview by produceState(initialValue = PhotoPreviewState(), key1 = photo.localPath) {
		val loaded = withContext(Dispatchers.IO) { decodePhotoPreview(File(photo.localPath)) }
		value = PhotoPreviewState(loading = false, bitmap = loaded)
	}
	val adjustments = photo.effectiveImageAdjustments()
	val corrected = rememberDehazedPhoto(preview.bitmap, adjustments)
	Box(
		Modifier.fillMaxSize().background(Color(0xFA000000)).clickable(enabled = true, onClick = {}),
		contentAlignment = Alignment.Center
	) {
		corrected.bitmap?.let { bitmap ->
			Image(
				bitmap = bitmap.asImageBitmap(),
				contentDescription = photo.fileName,
				contentScale = ContentScale.Fit,
				colorFilter = photoColorFilter(adjustments),
				modifier = Modifier.fillMaxSize().padding(top = 50.dp, bottom = 54.dp)
					.pointerInput(photo.id) {
						detectTransformGestures { _, _, _, rotationDegrees ->
							if (abs(rotationDegrees) >= 0.01f) onRotate(rotationDegrees)
						}
					}
					.graphicsLayer(rotationZ = photo.rotationDegrees.toFloat())
			)
		} ?: Text(
			stringResource(
				if (preview.loading) R.string.flight_mode_photo_preview_loading
				else R.string.flight_mode_photo_preview_unavailable
			),
			color = if (preview.loading) FlightMuted else FlightWarning
		)
		Row(
			Modifier.align(Alignment.TopCenter).fillMaxWidth().height(48.dp).background(FlightHudPanel)
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Text(photo.fileName, color = FlightText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
			CompactAction(stringResource(R.string.flight_photo_pointing_tab), FlightBlue, onOpenPointing)
			CompactAction(stringResource(R.string.flight_mode_close).uppercase(), FlightText, onClose)
		}
		Row(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(50.dp).background(FlightHudPanel)
				.padding(horizontal = 10.dp, vertical = 8.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.Center
		) {
			Text(
				stringResource(R.string.flight_mode_photo_rotate_gesture, photo.rotationDegrees),
				color = FlightBlue,
				fontSize = 10.sp,
				fontWeight = FontWeight.Bold
			)
		}
	}
}

@Composable
internal fun FlightPhotoMetadata(photo: FlightPhotoAttachment, sample: FlightSample?, trip: FlightTrip?) {
	val fileSize = remember(photo.localPath) { runCatching { File(photo.localPath).length() }.getOrDefault(0L) }
	val matchedTimestamp = sample?.timestampMillis?.takeIf { it > 0L }
	Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
		Text(
			stringResource(R.string.flight_mode_photo_details).uppercase(),
			color = FlightBlue,
			fontSize = 12.sp,
			fontWeight = FontWeight.Bold,
			modifier = Modifier.padding(vertical = 4.dp)
		)
		PhotoMetadataLine(stringResource(R.string.flight_mode_photo_file), photo.fileName)
		photo.capture?.let { capture ->
			Text(stringResource(R.string.flight_photo_capture_sensors), color=FlightBlue, fontSize=12.sp)
			capture.fix?.let { fix ->
				Text("%.6f, %.6f · %s m".format(Locale.ROOT,fix.latitude,fix.longitude,
					fix.altitudeMeters?.let { "%.0f".format(it) } ?: "—"), color=FlightText,fontSize=12.sp)
				Text(stringResource(R.string.flight_photo_fix_age)+" : %.2f s".format(
					(capture.shutterMillis-fix.timestampMillis).coerceAtLeast(0)/1000.0),color=FlightMuted,fontSize=11.sp)
			}
			capture.magneticMicroTesla?.let { values ->
					Text(stringResource(R.string.flight_photo_magnetic),color=FlightMuted,fontSize=11.sp)
					Text(values.joinToString(" / ") { "%.1f".format(it) },color=FlightText,fontSize=12.sp)
			}
		}
		PhotoMetadataLine(
			stringResource(R.string.flight_mode_photo_date),
			when {
				photo.timestampMillis != null -> formatDateTime(photo.timestampMillis)
				matchedTimestamp != null -> stringResource(
					R.string.flight_mode_photo_date_inferred,
					formatDateTime(matchedTimestamp)
				)
				sample != null -> stringResource(R.string.flight_mode_photo_matched_without_time)
				else -> stringResource(R.string.flight_mode_photo_without_date)
			}
		)
		if (photo.timestampMillis == null && matchedTimestamp != null) {
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_photo_date_source),
				stringResource(R.string.flight_mode_photo_date_source_association)
			)
		} else photo.timestampSource?.let { source ->
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_photo_date_source),
				stringResource(
					when (source) {
						FlightPhotoTimestampSource.EXIF -> R.string.flight_mode_photo_date_source_exif
						FlightPhotoTimestampSource.MEDIA_CAPTURE -> R.string.flight_mode_photo_date_source_media
						FlightPhotoTimestampSource.FILE_NAME -> R.string.flight_mode_photo_date_source_filename
						FlightPhotoTimestampSource.FILE_MODIFIED -> R.string.flight_mode_photo_date_source_modified
						FlightPhotoTimestampSource.FILE_ADDED -> R.string.flight_mode_photo_date_source_added
						FlightPhotoTimestampSource.LIVE_CAPTURE -> R.string.flight_mode_photo_date_source_live
					}
				)
			)
		}
		PhotoMetadataLine(stringResource(R.string.flight_mode_photo_file_size), formatStorageBytes(fileSize))
		if (sample == null) {
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_photo_position),
				stringResource(R.string.flight_mode_photo_not_matched),
				warning = true
			)
		} else {
			val progress = FlightSampleInterpolator.progressAt(trip, photo.matchedSamplePosition)
				?.times(100f)?.roundToInt() ?: 0
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_photo_timeline),
				stringResource(
					R.string.flight_mode_photo_timeline_value,
					formatVirtualPoint(photo.matchedSamplePosition ?: sample.index.toDouble()),
					progress
				)
			)
			if (photo.timestampMillis != null && sample.timestampMillis > 0L) {
				PhotoMetadataLine(
					stringResource(R.string.flight_mode_photo_time_offset),
					formatDuration(abs(photo.timestampMillis - sample.timestampMillis))
				)
			}
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_photo_position),
				String.format(Locale.US, "%.6f, %.6f", sample.latitude, sample.longitude)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_altitude),
				sample.altitudeMeters?.let { "%.0f m".format(it) } ?: stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_speed),
				sample.speedMetersPerSecond?.let { "%.0f km/h".format(it * 3.6f) } ?: stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_heading),
				sample.bearingDegrees?.let { "%03.0f°".format(it) } ?: stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_accuracy),
				sample.horizontalAccuracyMeters?.let { "±%.0f m".format(it) } ?: stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_satellites),
				if (sample.satellitesUsed != null) "${sample.satellitesUsed}/${sample.satellitesFound ?: 0}"
				else stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_sound),
				sample.soundDb?.let { "%.1f dB".format(it) } ?: stringResource(R.string.flight_mode_missing)
			)
			PhotoMetadataLine(
				stringResource(R.string.flight_mode_vibration),
				sample.vibrationHz?.let { "%.1f Hz".format(it) } ?: stringResource(R.string.flight_mode_missing)
			)
		}
	}
}

@Composable
private fun PhotoMetadataLine(label: String, value: String, warning: Boolean = false) {
	Row(
		Modifier.fillMaxWidth().height(27.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(label.uppercase(), color = FlightMuted, fontSize = 12.sp, modifier = Modifier.width(92.dp), maxLines = 1)
		Text(
			value,
			color = if (warning) FlightWarning else FlightText,
			fontSize = 12.sp,
			fontFamily = FontFamily.Monospace,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f)
		)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).background(FlightLine.copy(alpha = 0.55f)))
}

internal fun decodePhotoPreview(file: File, maximumPixels: Int = MAXIMUM_PHOTO_PREVIEW_PIXELS): Bitmap? {
	val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
	BitmapFactory.decodeFile(file.absolutePath, bounds)
	if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
	var sampleSize = 1
	while (max(bounds.outWidth, bounds.outHeight) / sampleSize > maximumPixels) sampleSize *= 2
	val decoded = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sampleSize })
		?: return null
	return runCatching {
		FlightPhotoPerspective.uprightBitmap(decoded, MediaMetadataUtils.getExifOrientation(file))
	}.getOrNull()?.also { rotated ->
		if (rotated !== decoded) decoded.recycle()
	} ?: decoded
}

@Composable
private fun FlightStorageScreen(state: FlightUiState, onPageChange: (FlightPage) -> Unit,
    onPreload: (FlightOfflineQuote) -> Unit, onPausePreload: () -> Unit,
    onPrecision: (Boolean, Int) -> Unit,
    onInspectCleanup: () -> Unit, onCleanUnused: () -> Unit) {
    var confirmCleanup by remember { mutableStateOf(false) }
    if (confirmCleanup && state.storageCleanup != null) AlertDialog(
        onDismissRequest = { confirmCleanup = false },
        title = { Text(stringResource(R.string.flight_storage_clean_confirm_title)) },
        text = { Text(stringResource(R.string.flight_storage_clean_confirm, state.storageCleanup.files,
            formatStorageBytes(state.storageCleanup.bytes))) },
        confirmButton = { TextButton(onClick = { confirmCleanup = false; onCleanUnused() }) { Text(stringResource(R.string.flight_storage_clean)) } },
        dismissButton = { TextButton(onClick = { confirmCleanup = false }) { Text(stringResource(R.string.shared_string_cancel)) } })
    var showFiles by remember { mutableStateOf(false) }
    if (showFiles) FlightTileFilesDialog(state, { showFiles = false }, onPreload, onPausePreload, onPrecision)
    Column(Modifier.fillMaxSize().background(FlightBackground)) {
        TextButton(onClick = { onPageChange(FlightPage.DETAIL) }) {
            Text(stringResource(R.string.flight_detail_title), fontSize = 12.sp)
        }
        TextButton(onClick = { showFiles = true }) {
            Text(stringResource(R.string.flight_files_title), fontSize = 12.sp)
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Text(stringResource(R.string.flight_storage_protection_help), color = FlightText, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onInspectCleanup, enabled = !state.storageCleanupBusy) { Text(stringResource(R.string.flight_storage_scan)) }
                if (state.storageCleanup?.files?.let { it > 0 } == true) TextButton(
                    onClick = { confirmCleanup = true }, enabled = !state.storageCleanupBusy) { Text(stringResource(R.string.flight_storage_clean)) }
            }
            if (state.storageCleanupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.storageCleanup?.let { summary -> Text(stringResource(R.string.flight_storage_reclaimable,
                formatStorageBytes(summary.bytes), summary.files, formatStorageBytes(summary.protectedBytes)), color = FlightText, fontSize = 12.sp) }
            state.storageCleanupError?.let { Text(it, color = FlightWarning, fontSize = 12.sp) }
            state.journeyMessage?.let { Text(it, color = FlightText, fontSize = 12.sp) }
        }
        LazyColumn(Modifier.weight(1f)) {
            item {
                if (state.storageUsageLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.flight_mode_storage_calculating), color = FlightMuted, fontSize = 12.sp)
                }
                state.storageUsage?.let { FlightStorageUsageTable(it) }
            }
        }
    }
}

@Composable
private fun FlightStorageUsageTable(usage: FlightStorageUsage) {
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)) {
		StorageHeader(stringResource(R.string.flight_mode_storage_current), formatStorageBytes(usage.currentJourneyBytes))
		StorageRow(stringResource(R.string.flight_mode_storage_track_data), usage.currentJournalBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_current_photos), usage.currentPhotosBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_current_terrain), usage.currentTerrainBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_current_satellite), usage.currentSatelliteStandardBytes)
		StorageHeader(stringResource(R.string.flight_mode_storage_shared), formatStorageBytes(usage.totalBytes))
		StorageRow(stringResource(R.string.flight_mode_storage_all_journals), usage.allJournalBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_all_photos), usage.allPhotosBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_terrain), usage.terrainBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_satellite_sources), usage.satelliteSourceBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_satellite_render), usage.satelliteRenderBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_osmand_map_render), usage.nativeMapRenderBytes)
		StorageRow(stringResource(R.string.flight_mode_storage_graphics), usage.graphicsBytes)
		if (usage.otherBytes > 0L) StorageRow(stringResource(R.string.flight_mode_storage_other), usage.otherBytes)
		Row(
			Modifier.fillMaxWidth().height(34.dp).background(Color(0xFF152029)).padding(horizontal = 12.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Text(stringResource(R.string.flight_mode_storage_total).uppercase(), color = FlightText, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
			Text(formatStorageBytes(usage.totalBytes), color = FlightGreen, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
		}
	}
}

@Composable
private fun StorageHeader(label: String, value: String) {
	Row(
		Modifier.fillMaxWidth().height(29.dp).background(Color(0xFF0D1419)).padding(horizontal = 12.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(label.uppercase(), color = FlightOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
		Text(value, color = FlightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
	}
}

@Composable
private fun StorageRow(label: String, bytes: Long) {
	Row(
		Modifier.fillMaxWidth().height(27.dp).padding(horizontal = 12.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(label, color = FlightMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
		Text(formatStorageBytes(bytes), color = FlightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
	}
}

internal fun formatStorageBytes(bytes: Long): String {
	if (bytes < 1_024L) return "$bytes o"
	val kib = bytes / 1_024.0
	if (kib < 1_024.0) return "%.1f Ko".format(Locale.ROOT, kib)
	val mib = kib / 1_024.0
	if (mib < 1_024.0) return "%.1f Mo".format(Locale.ROOT, mib)
	return "%.2f Go".format(Locale.ROOT, mib / 1_024.0)
}

@Composable
private fun SavedJourneyRow(journey: FlightJourneySummary, onOpen: (String) -> Unit) {
	val favorites = LocalFlightFavorites.current
	val cloud = LocalFlightCloudUi.current?.controller
	val binding = cloud?.bindings?.firstOrNull { it.localId == journey.id }
	val row = FlightLibraryRow(journey, cloud?.remote?.firstOrNull { it.id == (binding?.remoteId ?: journey.id) }, binding)
	Column(Modifier.fillMaxWidth().clickable { onOpen(journey.id) }) {
		Row(
			Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			FlightFavoriteButton(favorites.favorites.contains(row), favorites.ready, { favorites.toggleJourney(row) })
			Column(Modifier.weight(1f)) {
				Text(
					journey.name,
					color = FlightText,
					fontSize = 13.sp,
					maxLines = 1,
					overflow = TextOverflow.Ellipsis
				)
				Text(formatDateTime(journey.updatedAtMillis), color = FlightMuted, fontSize = 12.sp)
			}
			Text(
				"${journey.sampleCount} pts · ${journey.photoCount} photos",
				color = FlightBlue,
				fontSize = 12.sp
			)
		}
		Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 12.dp).background(FlightLine))
	}
}

@Composable
private fun FlightTopBar(title: String, mode: FlightSessionMode, onClose: () -> Unit, overlay: Boolean = false) {
	Row(
		modifier = Modifier.fillMaxWidth().heightIn(min = 38.dp)
			.background(if (overlay) FlightHudPanel else FlightPanelStrong)
			.border(1.dp, FlightLine),
		verticalAlignment = Alignment.CenterVertically
	) {
		Box(
			modifier = Modifier.size(dimensionResource(R.dimen.ui_touch_target)).clickable(onClick = onClose),
			contentAlignment = Alignment.Center
		) {
			androidx.compose.material3.Icon(
				painter = painterResource(R.drawable.ic_action_close),
				contentDescription = stringResource(R.string.flight_mode_close),
				tint = FlightText,
				modifier = Modifier.size(22.dp)
			)
		}
		Text(
			text = title,
			color = FlightText,
			fontSize = 14.sp,
			fontWeight = FontWeight.SemiBold,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = Modifier.weight(1f)
		)
		Text(
			text = when (mode) {
				FlightSessionMode.LIVE -> stringResource(R.string.flight_mode_live).uppercase()
				FlightSessionMode.REPLAY -> stringResource(R.string.flight_mode_replay).uppercase()
				FlightSessionMode.PREPARE -> stringResource(R.string.flight_workspace_plan).uppercase()
			},
			color = when (mode) {
				FlightSessionMode.LIVE -> FlightGreen
				FlightSessionMode.REPLAY -> FlightBlue
				FlightSessionMode.PREPARE -> FlightOrange
			},
			fontSize = 10.sp,
			fontWeight = FontWeight.Bold,
			letterSpacing = 1.sp,
			modifier = Modifier.padding(horizontal = 13.dp)
		)
	}
}

@Composable
private fun ReplayBar(
	state: FlightUiState,
	onSeek: (Float) -> Unit,
	onSetWindowFraction: (Float) -> Unit,
	onToggle: () -> Unit
) {
	val trip = state.trip
	val sample = state.snapshot?.sample
	val minimumWindowFraction = minimumFlightTimelineWindowFraction(trip)
	val windowFraction = state.replayTimelineWindowFraction.coerceIn(minimumWindowFraction, 1f)
	val timelineWindow = flightTimelineWindow(state.replayProgress, windowFraction)
	val currentProgress = rememberUpdatedState(state.replayProgress)
	val currentWindowFraction = rememberUpdatedState(windowFraction)
	val currentMinimumWindowFraction = rememberUpdatedState(minimumWindowFraction)
	val currentOnSeek = rememberUpdatedState(onSeek)
	val currentOnSetWindowFraction = rememberUpdatedState(onSetWindowFraction)
	var activeFineScrubDivisor by remember { mutableStateOf(1f) }
	val density = LocalDensity.current
	val overviewTapHeightPx = with(density) { 9.dp.toPx() }
	val fineScrubDistancePx = with(density) { 44.dp.toPx() }
	val stepMillis = if (trip?.hasUsableTimestamps == true) 10_000L else 1_000L
	val stepLabel = stringResource(if (trip?.hasUsableTimestamps == true) R.string.flight_step_ten_seconds else R.string.flight_step_one_point)
	val tripDurationMillis = trip?.durationMillis
	val windowLabel = when {
		windowFraction >= 0.9999f -> "trajet entier"
		tripDurationMillis != null -> formatDuration((tripDurationMillis * windowFraction).toLong().coerceAtLeast(1_000L))
		else -> "${(trip?.samples?.lastIndex?.times(windowFraction) ?: 0f).roundToInt().coerceAtLeast(1)} pts"
	}

	val target = dimensionResource(R.dimen.ui_touch_target)
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine).padding(horizontal = 5.dp)) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			val playLabel = stringResource(if (state.replayPlaying) R.string.shared_string_pause else R.string.recording_context_menu_play)
			Box(
				Modifier.size(target).background(FlightOrange).semantics { contentDescription = playLabel }.clickable(onClick = onToggle),
				contentAlignment = Alignment.Center
			) {
				Text(if (state.replayPlaying) "Ⅱ" else "▶", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
			}
			ReplayStepButton("−$stepLabel") {
				onSeek(stepFlightReplayProgress(trip, state.replayProgress, -stepMillis))
			}
			ReplayStepButton("+$stepLabel") {
				onSeek(stepFlightReplayProgress(trip, state.replayProgress, stepMillis))
			}
			Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
				Text(
					sample?.timestampMillis?.takeIf { it > 0 }?.let(::formatClock) ?: "point ${sample?.index?.plus(1) ?: 0}",
					color = FlightText, fontSize = 12.sp, lineHeight = 14.sp
				)
				Text("${(state.replayProgress * 100).toInt()} %", color = FlightBlue, fontSize = 12.sp, lineHeight = 14.sp)
			}
		}
		Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp)) {
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
				horizontalArrangement = Arrangement.SpaceBetween) {
				Text(windowLabel, color = FlightMuted, fontSize = 11.sp, lineHeight = 14.sp,
					modifier = Modifier.padding(end = 6.dp))
				Text(
					if (activeFineScrubDivisor > 1f) "précision ×${activeFineScrubDivisor.toInt()}" else "pincer · glisser ↑ = fin",
					color = if (activeFineScrubDivisor > 1f) FlightOrange else FlightMuted,
					fontSize = 11.sp, lineHeight = 14.sp
				)
			}
			val timelineLabel = stringResource(R.string.flight_mode_route_replay)
			Canvas(
				modifier = Modifier.fillMaxWidth().height(target).semantics {
					contentDescription = timelineLabel
					progressBarRangeInfo = ProgressBarRangeInfo(state.replayProgress, 0f..1f)
					setProgress { value ->
						onSeek(value.coerceIn(0f, 1f))
						true
					}
				}.pointerInput(Unit) {
					awaitEachGesture {
						val down = awaitFirstDown(requireUnconsumed = false)
						var gestureProgress = currentProgress.value
						var gestureWindowFraction = currentWindowFraction.value
						var movement = 0f
						var transformed = false
						while (true) {
							val event = awaitPointerEvent()
							val pressed = event.changes.filter { it.pressed }
							if (pressed.isEmpty()) {
								if (!transformed && size.width > 0) {
									val positionFraction = (down.position.x / size.width).coerceIn(0f, 1f)
									gestureProgress = if (down.position.y <= overviewTapHeightPx) {
										positionFraction
									} else {
										flightTimelineWindow(gestureProgress, gestureWindowFraction)
											.progressAt(positionFraction)
									}
									currentOnSeek.value(gestureProgress)
								}
								activeFineScrubDivisor = 1f
								break
							}

							if (pressed.size >= 2) {
								val first = pressed[0]
								val second = pressed[1]
								val currentDistance = (first.position - second.position).getDistance()
								val previousDistance = (first.previousPosition - second.previousPosition).getDistance()
								if (currentDistance > 0f && previousDistance > 0f) {
									val zoomFactor = currentDistance / previousDistance
									if (zoomFactor.isFinite() && zoomFactor > 0f) {
										gestureWindowFraction = (gestureWindowFraction / zoomFactor)
											.coerceIn(currentMinimumWindowFraction.value, 1f)
										currentOnSetWindowFraction.value(gestureWindowFraction)
									}
								}
								val panX = ((first.position.x - first.previousPosition.x) +
									(second.position.x - second.previousPosition.x)) / 2f
								if (size.width > 0 && panX != 0f) {
									gestureProgress = flightReplayProgressAfterDrag(
										gestureProgress,
										gestureWindowFraction,
										panX / size.width,
										1f
									)
									currentOnSeek.value(gestureProgress)
								}
								transformed = true
								pressed.forEach { it.consume() }
							} else {
								val change = pressed.first()
								val delta = change.position - change.previousPosition
								movement += delta.getDistance()
								if (movement >= viewConfiguration.touchSlop) transformed = true
								if (transformed && size.width > 0) {
									val divisor = when {
										change.position.y < -fineScrubDistancePx -> 100f
										change.position.y < 0f -> 10f
										else -> 1f
									}
									activeFineScrubDivisor = divisor
									val dragWindowFraction = if (down.position.y <= overviewTapHeightPx) 1f else gestureWindowFraction
									gestureProgress = flightReplayProgressAfterDrag(
										gestureProgress,
										dragWindowFraction,
										delta.x / size.width,
										divisor
									)
									currentOnSeek.value(gestureProgress)
									change.consume()
								}
							}
						}
					}
				}
			) {
				val overviewHeight = 5.dp.toPx()
				val overviewTop = 1.dp.toPx()
				drawRoundRect(
					color = FlightLine,
					topLeft = Offset(0f, overviewTop),
					size = Size(size.width, overviewHeight),
					cornerRadius = CornerRadius(overviewHeight / 2f)
				)
				drawRect(
					color = FlightBlue.copy(alpha = 0.58f),
					topLeft = Offset(timelineWindow.startProgress * size.width, overviewTop),
					size = Size(max(2f, timelineWindow.fraction * size.width), overviewHeight)
				)
				drawCircle(
					color = FlightOrange,
					radius = 2.5.dp.toPx(),
					center = Offset(state.replayProgress * size.width, overviewTop + overviewHeight / 2f)
				)

				val mainY = (overviewTapHeightPx + size.height) / 2f
				drawLine(FlightLine, Offset(0f, mainY), Offset(size.width, mainY), 5.dp.toPx(), StrokeCap.Round)
				for (index in 0..8) {
					val x = size.width * index / 8f
					drawLine(FlightMuted.copy(alpha = 0.35f), Offset(x, mainY - 4.dp.toPx()), Offset(x, mainY + 4.dp.toPx()), 1.dp.toPx())
				}
				state.flightSpans.forEach { rawSpan ->
					val span = rawSpan.normalized()
					val visibleStart = max(span.startProgress, timelineWindow.startProgress)
					val visibleEnd = min(span.endProgress, timelineWindow.endProgress)
					if (visibleEnd >= visibleStart && timelineWindow.fraction > 0f) {
						val startX = (visibleStart - timelineWindow.startProgress) / timelineWindow.fraction * size.width
						val endX = (visibleEnd - timelineWindow.startProgress) / timelineWindow.fraction * size.width
						drawLine(FlightBlue.copy(alpha = 0.55f), Offset(startX, mainY), Offset(endX, mainY), 5.dp.toPx(), StrokeCap.Round)
					}
				}
				trip?.samples?.filter { it.excludedBefore }?.forEach { point ->
                    val boundary = trip.progressFor(point)
                    if (boundary in timelineWindow.startProgress..timelineWindow.endProgress) {
                        val x = (boundary - timelineWindow.startProgress) / timelineWindow.fraction * size.width
                        drawLine(Color(0xFF0A0F13), Offset(x - 2.dp.toPx(), mainY - 5.dp.toPx()), Offset(x + 2.dp.toPx(), mainY + 5.dp.toPx()), 3.dp.toPx())
                        drawLine(FlightMuted, Offset(x - 2.dp.toPx(), mainY - 5.dp.toPx()), Offset(x + 2.dp.toPx(), mainY + 5.dp.toPx()), 1.dp.toPx())
                    }
                }
				val localProgress = if (timelineWindow.fraction > 0f) {
					((state.replayProgress - timelineWindow.startProgress) / timelineWindow.fraction).coerceIn(0f, 1f)
				} else 0f
				val cursorWidth = 6.dp.toPx()
				val cursorX = (localProgress * size.width).coerceIn(cursorWidth / 2, max(cursorWidth / 2, size.width - cursorWidth / 2))
				drawRoundRect(Color.Black, Offset(cursorX - cursorWidth / 2 - 1.dp.toPx(), 7.dp.toPx()),
					Size(cursorWidth + 2.dp.toPx(), size.height - 8.dp.toPx()), CornerRadius(2.dp.toPx()))
				drawRoundRect(FlightOrange, Offset(cursorX - cursorWidth / 2, 8.dp.toPx()),
					Size(cursorWidth, size.height - 10.dp.toPx()), CornerRadius(1.dp.toPx()))
			}
		}
	}
}

@Composable
private fun ReplayStepButton(text: String, onClick: () -> Unit) {
	Box(
		Modifier.padding(start = 3.dp).widthIn(min = 48.dp).heightIn(min = dimensionResource(R.dimen.ui_touch_target))
			.clickable(onClick = onClick).padding(horizontal = 4.dp),
		contentAlignment = Alignment.Center
	) {
		Text(text, color = FlightBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FlightBottomNavigation(state: FlightUiState, onSelected: (FlightPage) -> Unit, overlay: Boolean = false, minimalChrome: Boolean = false) {
	val selected = state.page
	val pages = FlightWorkspaceNavigation.pages(state.sessionMode).map { page ->
		page to stringResource(when (page) {
			FlightPage.HOME -> R.string.flight_workspace_home
			FlightPage.PREPARE -> R.string.flight_workspace_plan
			FlightPage.LIVE -> R.string.flight_live_title
			FlightPage.MAP -> R.string.flight_mode_map
			FlightPage.WINDOW -> R.string.flight_mode_window
			FlightPage.MIXED -> R.string.flight_mode_mixed
			FlightPage.SATELLITE -> R.string.flight_mode_cached_tiles_short
			FlightPage.SENSORS -> R.string.flight_mode_sensors
			FlightPage.PHOTO -> R.string.flight_mode_photo
			FlightPage.JOURNAL -> R.string.flight_library_journal
			else -> R.string.flight_mode_journeys
		})
	}
	Column {
	val context=LocalContext.current
	val live=state.recordingForSelectedFlight()
	if(!minimalChrome && live.simulation && !live.running && live.tracking.phase in listOf(FlightTrackingPhase.LANDED,FlightTrackingPhase.STOPPED))
		Text(stringResource(if(live.tracking.phase==FlightTrackingPhase.LANDED)R.string.flight_immersion_landed else R.string.flight_immersion_stopped),
			color=FlightGreen,fontSize=11.sp,modifier=Modifier.fillMaxWidth().background(FlightPanelStrong).padding(4.dp))
	if(!minimalChrome && selected !in listOf(FlightPage.MAP, FlightPage.WINDOW, FlightPage.MIXED) && state.sessionMode==FlightSessionMode.LIVE) {
		Row(Modifier.fillMaxWidth().background(FlightPanelStrong),verticalAlignment=Alignment.CenterVertically) {
			if(live.simulation) {
				Text(stringResource(R.string.flight_immersion_title),color=FlightOrange,fontSize=10.sp)
				TextButton(onClick={FlightRecordingService.simulationControl(context,live.simulationRate,!live.simulationPaused,live.journeyId)}) {
					Text(if(live.simulationPaused) "▶" else "Ⅱ",fontSize=12.sp)
				}
				TextButton(onClick={
					val rates=listOf(1,10,60,300)
					FlightRecordingService.simulationControl(context,rates[(rates.indexOf(live.simulationRate)+1)%rates.size],live.simulationPaused,live.journeyId)
				}) { Text("×${live.simulationRate}",fontSize=11.sp) }
			}
			FlightLiveRecordingSummary(live, Modifier.weight(1f)) { onSelected(FlightPage.LIVE) }
			if (live.running && live.microphone) {
				CompactAction(stringResource(R.string.flight_live_mic_off), FlightOrange,
					{ FlightRecordingService.microphone(context, false, live.journeyId) })
			}
		}

	}
	if (!minimalChrome && state.offlineSimulation && !live.simulation) {
		val offlineAction=LocalFlightOfflineAction.current
		Row(Modifier.fillMaxWidth().background(FlightPanelStrong).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
			Column(Modifier.weight(1f).padding(vertical=4.dp)) {
				Text(stringResource(if(state.offlineSimulation)R.string.flight_test_offline else R.string.flight_test_online),
					color=if(state.offlineSimulation)FlightOrange else FlightMuted,fontSize=10.sp)
				if(state.offlineSimulation && state.terrainStatus.requestedTiles>0) Text(
					stringResource(R.string.flight_test_loaded,state.terrainStatus.availableTiles,state.terrainStatus.requestedTiles,
						state.terrainStatus.satelliteTiles),color=FlightMuted,fontSize=9.sp)
			}
			TextButton(onClick={offlineAction(false)}) {
				Text(stringResource(R.string.flight_detail_end_offline_test),fontSize=11.sp)
			}
		}
	}
	Row(
		Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState())
			.background(if (overlay) FlightHudPanel else FlightPanelStrong)
			.border(1.dp, FlightLine)
	) {
		pages.forEach { (page, label) ->
            val requester = remember { BringIntoViewRequester() }
            LaunchedEffect(selected) {
                if (selected == page) {
                    androidx.compose.runtime.withFrameNanos { }
                    requester.bringIntoView()
                }
            }
			Box(
				modifier = Modifier.widthIn(min = 64.dp).fillMaxHeight().bringIntoViewRequester(requester).clickable(
					enabled = page !in listOf(FlightPage.MAP, FlightPage.WINDOW, FlightPage.MIXED) || state.snapshot != null ||
						(state.sessionMode==FlightSessionMode.PREPARE && FlightOfflinePreparation.canSimulate(state.plan))
				) { onSelected(page) },
				contentAlignment = Alignment.Center
			) {
				if (selected == page) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp).background(FlightOrange))
				Text(
					label,
					color = if (selected == page) FlightText else FlightMuted,
					fontSize = 12.sp,
					fontWeight = if (selected == page) FontWeight.Bold else FontWeight.Normal,
					maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp)
				)
			}
		}
	}
}
}

internal val LocalFlightOfflineAction = staticCompositionLocalOf<(Boolean) -> Unit> { {} }
internal val LocalFlightCameraAction = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
private fun FlightStopRow(
	index: Int,
	count: Int,
	name: String,
	focusRequester: FocusRequester,
	searchActive: Boolean,
	searchLoading: Boolean,
	suggestions: List<FlightCitySuggestion>,
	onNameChange: (String) -> Unit,
	onSubmit: () -> Unit,
	onSuggestionSelected: (FlightCitySuggestion) -> Unit,
	onDismissSuggestions: () -> Unit,
	onRemove: () -> Unit
) {
	var focused by remember(index) { mutableStateOf(false) }
	val showSuggestions = focused && searchActive && name.trim().length >= 2
	val placeholder = stringResource(R.string.flight_mode_city_placeholder)
	Row(
		modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Box(Modifier.width(28.dp).fillMaxHeight()) {
			if (index > 0) Box(Modifier.align(Alignment.TopCenter).width(2.dp).height(22.dp).background(FlightOrange))
			if (index < count - 1) Box(Modifier.align(Alignment.BottomCenter).width(2.dp).height(22.dp).background(FlightOrange))
			Box(
				Modifier.align(Alignment.Center).size(if (index == 0 || index == count - 1) 12.dp else 9.dp)
					.background(if (index == 0 || index == count - 1) FlightOrange else FlightBackground, RoundedCornerShape(50))
					.border(2.dp, FlightOrange, RoundedCornerShape(50))
			)
		}
		Box(Modifier.weight(1f)) {
			BasicTextField(
				value = name,
				onValueChange = onNameChange,
				singleLine = true,
				textStyle = TextStyle(color = FlightText, fontSize = 16.sp),
				cursorBrush = Brush.verticalGradient(listOf(FlightOrange, FlightOrange)),
				keyboardOptions = KeyboardOptions(
					imeAction = if (index < count - 1) ImeAction.Next else ImeAction.Done
				),
				keyboardActions = KeyboardActions(
					onNext = { onSubmit() },
					onDone = { onSubmit() }
				),
				decorationBox = { innerTextField ->
					if (name.isBlank()) {
						Text(placeholder, color = FlightMuted, fontSize = 16.sp)
					}
					innerTextField()
				},
				modifier = Modifier
					.fillMaxWidth()
					.focusRequester(focusRequester)
					.onFocusChanged {
						if (focused && !it.isFocused) onDismissSuggestions()
						focused = it.isFocused
					}
					.padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 12.dp)
			)
			DropdownMenu(
				expanded = showSuggestions,
				onDismissRequest = onDismissSuggestions,
				modifier = Modifier.widthIn(min = 240.dp, max = 330.dp).background(FlightPanelStrong),
				properties = PopupProperties(focusable = false)
			) {
				when {
					searchLoading -> {
						Row(
							Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp)
						) {
							CircularProgressIndicator(color = FlightOrange, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
							Text(stringResource(R.string.flight_mode_city_searching), color = FlightMuted, fontSize = 12.sp)
						}
					}
					suggestions.isEmpty() -> {
						Text(
							stringResource(R.string.flight_mode_city_no_result),
							color = FlightMuted,
							fontSize = 12.sp,
							modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
						)
					}
					else -> suggestions.forEach { suggestion ->
						Column(
							Modifier.fillMaxWidth().clickable { onSuggestionSelected(suggestion) }
								.padding(horizontal = 14.dp, vertical = 9.dp)
						) {
							Text(suggestion.name, color = FlightText, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text(
								citySuggestionSubtitle(suggestion),
								color = FlightMuted,
								fontSize = 11.sp,
								maxLines = 1,
								overflow = TextOverflow.Ellipsis
							)
						}
					}
				}
			}
		}
		if (count > 2 && index > 0 && index < count - 1) {
			Text("×", color = FlightMuted, fontSize = 22.sp, modifier = Modifier.size(36.dp).clickable(onClick = onRemove), textAlign = TextAlign.Center)
		}
	}
	Box(Modifier.fillMaxWidth().height(1.dp)) {
		Box(Modifier.fillMaxSize().padding(start = 52.dp).background(FlightLine))
		if (index < count - 1) {
			Box(
				Modifier.padding(start = 29.dp).width(2.dp).fillMaxHeight().background(FlightOrange)
			)
		}
	}
}

@Composable
private fun citySuggestionSubtitle(suggestion: FlightCitySuggestion): String {
	val kind = when (suggestion.subType) {
		"city" -> stringResource(R.string.flight_mode_city_type_city)
		"town" -> stringResource(R.string.flight_mode_city_type_town)
		"village" -> stringResource(R.string.flight_mode_city_type_village)
		else -> stringResource(R.string.flight_mode_city_type_place)
	}
	return listOfNotNull(kind, suggestion.regionName).joinToString(" · ")
}

@Composable
private fun SectionTitle(text: String) {
	Text(
		text = text.uppercase(),
		color = FlightOrange,
		fontSize = 10.sp,
		fontWeight = FontWeight.Bold,
		letterSpacing = 1.1.sp,
		modifier = Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine).padding(horizontal = 16.dp, vertical = 8.dp)
	)
}

@Composable
private fun DenseSettingRow(title: String, value: String) {
	Row(
		Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp).border(width = 0.dp, color = Color.Transparent),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(title, color = FlightText, fontSize = 14.sp, modifier = Modifier.weight(1f))
		Text(value, color = FlightMuted, fontSize = 12.sp)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 16.dp).background(FlightLine))
}

@Composable
private fun SwitchSettingRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
	Row(
		Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(title, color = FlightText, fontSize = 14.sp, modifier = Modifier.weight(1f))
		Switch(checked = checked, onCheckedChange = onChecked)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 16.dp).background(FlightLine))
}

@Composable
private fun TerrainPreloadStatus(status: FlightTerrainStatus) {
	val working = status.phase == FlightTerrainPhase.PLANNING ||
		status.phase == FlightTerrainPhase.DOWNLOADING ||
		status.phase == FlightTerrainPhase.BUILDING
	Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				Text(stringResource(R.string.flight_mode_terrain_source), color = FlightText, fontSize = 13.sp)
				Text(terrainStatusText(status), color = if (status.phase == FlightTerrainPhase.ERROR) FlightWarning else FlightMuted, fontSize = 11.sp)
			}
		}
		if (working && status.requestedTiles > 0) {
			LinearProgressIndicator(
				progress = { status.progress },
				modifier = Modifier.fillMaxWidth().height(3.dp),
				color = FlightOrange,
				trackColor = FlightLine
			)
		}
		Text(
			stringResource(R.string.flight_mode_preload_explanation),
			color = FlightMuted,
			fontSize = 12.sp,
			modifier = Modifier.padding(top = 5.dp)
		)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 16.dp).background(FlightLine))
}

@Composable
private fun FlatButton(text: String, modifier: Modifier, accent: Boolean, onClick: () -> Unit) {
	Box(
		modifier = modifier.heightIn(min = dimensionResource(R.dimen.ui_touch_target))
			.background(if (accent) FlightOrange else Color.Transparent)
			.border(1.dp, if (accent) FlightOrange else FlightLine)
			.clickable(onClick = onClick),
		contentAlignment = Alignment.Center
	) {
		Text(text, color = if (accent) Color.Black else FlightText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
	}
}

@Composable
private fun FlatTextAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Text(
		text = "+  $text",
		color = FlightBlue,
		fontSize = 13.sp,
		fontWeight = FontWeight.Medium,
		modifier = modifier.clickable(onClick = onClick).padding(vertical = 8.dp)
	)
}

@Composable
private fun rememberAltitudeProfile(state: FlightUiState, includeFuture: Boolean): FlightAltitudeProfile =
	remember(state.trip, state.liveTimeline, state.profile, state.sessionMode, includeFuture) {
		selectFlightAltitudeProfile(state.trip, state.liveTimeline, state.profile,
			state.sessionMode == FlightSessionMode.LIVE, includeFuture)
	}

@Composable
private fun AltitudeProfileSelector(includeFuture: Boolean, onChange: (Boolean) -> Unit) {
	CompactAction(stringResource(if (includeFuture) R.string.flight_profile_full else R.string.flight_profile_measured),
		FlightBlue, { onChange(!includeFuture) })
}

@Composable
private fun FlightProfileView(
	profile: FlightProfile,
	gpsGaps: List<FlightGpsGap> = emptyList(),
	gapTrip: FlightTrip? = null,
	progress: Float?,
	futureStartProgress: Float? = null,
	flightSpans: List<FlightSpan> = emptyList(),
	pendingStartProgress: Float? = null,
	photoProgress: List<Float> = emptyList(),
	modifier: Modifier = Modifier
) {
	val density = LocalDensity.current
	Canvas(modifier) {
		if (profile.points.isEmpty()) return@Canvas
		val left = 8.dp.toPx()
		val right = size.width - 8.dp.toPx()
		val top = 9.dp.toPx()
		val bottom = size.height - if (profile.recorded) 8.dp.toPx() else 25.dp.toPx()
		val chartHeight = bottom - top
		val maxAltitude = max(1f, profile.points.maxOf { it.altitudeMeters })
		flightSpans.forEach { rawSpan ->
			val span = rawSpan.normalized()
			val startX = left + (right - left) * span.startProgress
			val endX = left + (right - left) * span.endProgress
			drawRect(
				color = FlightOrange.copy(alpha = 0.14f),
				topLeft = Offset(startX, top),
				size = Size((endX - startX).coerceAtLeast(1f), chartHeight)
			)
			drawLine(FlightOrange.copy(alpha = 0.8f), Offset(startX, top), Offset(startX, bottom), 1.dp.toPx())
			drawLine(FlightOrange.copy(alpha = 0.8f), Offset(endX, top), Offset(endX, bottom), 1.dp.toPx())
		}
		if (pendingStartProgress != null && progress != null) {
			val start = minOf(pendingStartProgress, progress).coerceIn(0f, 1f)
			val end = maxOf(pendingStartProgress, progress).coerceIn(0f, 1f)
			drawRect(
				color = FlightWarning.copy(alpha = 0.10f),
				topLeft = Offset(left + (right - left) * start, top),
				size = Size((right - left) * (end - start), chartHeight)
			)
		}

		for (i in 0..3) {
			val y = top + chartHeight * i / 3f
			drawLine(FlightLine.copy(alpha = 0.7f), Offset(left, y), Offset(right, y), 1.dp.toPx())
		}
		profile.legs.forEach { leg ->
			val lineColor = if (profile.recorded) FlightBlue else if (leg.index % 2 == 0) FlightOrange else FlightBlue
			val (measured, future) = splitFlightProfilePoints(leg.points, futureStartProgress)
			listOf(measured, future).forEachIndexed { sectionIndex, points ->
				val path = Path()
				points.forEachIndexed { pointIndex, point ->
					val x = left + (right - left) * point.progress
					val y = bottom - chartHeight * (point.altitudeMeters / maxAltitude)
					if (pointIndex == 0) path.moveTo(x, y) else path.lineTo(x, y)
				}
				drawPath(path, lineColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round,
					pathEffect = if (sectionIndex == 1) androidx.compose.ui.graphics.PathEffect.dashPathEffect(
						floatArrayOf(2.dp.toPx(), 4.dp.toPx())) else null))
			}
			if (!profile.recorded && leg.index < profile.legs.lastIndex) {
				val stopX = left + (right - left) * leg.endProgress
				drawLine(FlightWarning.copy(alpha = 0.65f), Offset(stopX, top), Offset(stopX, bottom), 1.dp.toPx())
				drawCircle(FlightWarning, radius = 3.dp.toPx(), center = Offset(stopX, bottom))
			}
		}
		gpsGaps.forEach { gap ->
			val fromProgress = gapTrip?.progressFor(gap.from) ?: return@forEach
			val toProgress = gapTrip.progressFor(gap.to)
			val fromX = left + (right - left) * fromProgress
			val toX = left + (right - left) * toProgress
			val fromY = bottom - chartHeight * ((gap.from.altitudeMeters?.toFloat() ?: 0f) / maxAltitude)
			val toY = bottom - chartHeight * ((gap.to.altitudeMeters?.toFloat() ?: 0f) / maxAltitude)
			drawLine(Color(0xFFFF5A52), Offset(fromX, fromY), Offset(toX, toY), 3.dp.toPx(), cap = StrokeCap.Round)
		}
		photoProgress.forEach { position ->
			val x = left + (right - left) * position.coerceIn(0f, 1f)
			drawLine(FlightGreen.copy(alpha = 0.8f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
			drawCircle(FlightGreen, radius = 2.dp.toPx(), center = Offset(x, top))
		}
		progress?.let {
			val x = left + (right - left) * it.coerceIn(0f, 1f)
			drawLine(Color.Black, Offset(x, top), Offset(x, bottom), 6.dp.toPx())
			drawLine(FlightOrange, Offset(x, top), Offset(x, bottom), 4.dp.toPx())
		}

		if (profile.recorded) return@Canvas
		val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = android.graphics.Color.rgb(190, 201, 208)
			textSize = with(density) { 10.sp.toPx() }
		}
		drawIntoCanvas { canvas ->
			val labels = buildList {
				profile.legs.firstOrNull()?.let { add(it.startProgress to it.from.name) }
				profile.legs.forEach { add(it.endProgress to it.to.name) }
			}.filter { it.second.isNotBlank() }
			labels.forEachIndexed { index, (position, label) ->
				val measured = labelPaint.measureText(label)
				val desiredX = left + (right - left) * position - when (index) {
					0 -> 0f
					labels.lastIndex -> measured
					else -> measured / 2f
				}
				canvas.nativeCanvas.drawText(label, desiredX.coerceIn(left, max(left, right - measured)), size.height - 5.dp.toPx(), labelPaint)
			}
		}
	}
}

@Composable
internal fun FlightWindowScene(
	placement: FlightWindowPlacement,
	look: FlightWindowLook,
	trip: FlightTrip?,
	sample: FlightSample?,
	scene: FlightTerrainScene?,
	terrainStatus: FlightTerrainStatus,
	rendererRecovery: FlightRendererRecovery,
	altitudeOverrideMeters: Float?,
	shadingEnabled: Boolean,
	daylightOverride: Boolean,
	onDaylightOverride: (Boolean) -> Unit,
	shadowIntensity: Float,
	satelliteOpacity: Float,
	satelliteQuality: FlightSatelliteQuality,
	showSatelliteQualityOverlay: Boolean,
	photo: FlightPhotoAttachment?,
	photoOverlay: FlightWindowPhotoOverlay,
	onSetSide: (FlightCabinSide) -> Unit,
	onMoveLook: (Float, Float) -> Unit,
	onRecenterLook: () -> Unit,
	onChangeZoom: (Float) -> Unit,
	onTransformPhoto: (Float, Float, Float) -> Unit,
	onTransformLinkedView: (Float, Float, Float, Float) -> Unit,
	onInitializePhotoViewport: (String, Float) -> Unit,
	onRotatePhoto: (String, Float) -> Unit,
	onSetShadowsEnabled: (Boolean) -> Unit,
	onRetryTerrain: () -> Unit,
	onRendererError: (String) -> Unit,
	onRenderStats: (FlightTerrainRenderStats) -> Unit,
	gesturesOnly: Boolean = false,
	modifier: Modifier = Modifier,
	pointing: FlightPointingState? = null,
	onTerrainTap: ((Offset) -> Unit)? = null
) {
	val latestPlacement by rememberUpdatedState(placement)
	val latestMoveLook by rememberUpdatedState(onMoveLook)
	val latestChangeZoom by rememberUpdatedState(onChangeZoom)
	val latestPhotoOverlay by rememberUpdatedState(photoOverlay)
	val latestTransformPhoto by rememberUpdatedState(onTransformPhoto)
	val latestTransformLinkedView by rememberUpdatedState(onTransformLinkedView)
	val latestRotatePhoto by rememberUpdatedState(onRotatePhoto)
	val latestTerrainTap by rememberUpdatedState(onTerrainTap)
	var sceneAspectRatio by remember { mutableStateOf(0f) }
	val activePhoto = photo?.takeIf { photoOverlay.photoId == it.id }
	val latestActivePhotoId by rememberUpdatedState(activePhoto?.id)
	val spatialPhotoPose = activePhoto?.windowAlignment?.spatialPose
	LaunchedEffect(activePhoto?.id, spatialPhotoPose, sceneAspectRatio) {
		if (activePhoto != null && spatialPhotoPose != null &&
			spatialPhotoPose.referenceAspectRatio == null && sceneAspectRatio > 0f
		) {
			onInitializePhotoViewport(activePhoto.id, sceneAspectRatio)
		}
	}
	val spatialPhoto = activePhoto?.let { currentPhoto ->
		spatialPhotoPose?.takeIf { it.referenceAspectRatio != null }?.let { pose ->
			FlightSpatialPhotoOverlay(
				id = currentPhoto.id,
				localPath = currentPhoto.localPath,
				pose = pose,
				opacity = photoOverlay.opacity,
				scale = photoOverlay.scale,
				offsetXFraction = photoOverlay.offsetXFraction,
				offsetYFraction = photoOverlay.offsetYFraction,
				rotationDegrees = currentPhoto.rotationDegrees,
				imageAdjustments = currentPhoto.effectiveImageAdjustments()
			).clamped()
		}
	}
	Box(modifier.background(FlightBackground).onSizeChanged { size ->
		sceneAspectRatio = size.width.toFloat() / size.height.coerceAtLeast(1)
	}) {
		// The zero-slop scene gesture detector must not intercept drags in the scrolling toolbar.
		val sceneGestures = Modifier.fillMaxSize()
			.pointerInput(onTerrainTap != null) {
				detectFineFlightTransforms(onTap = if (onTerrainTap != null) { at ->
					latestTerrainTap?.invoke(Offset(at.x / size.width.coerceAtLeast(1), at.y / size.height.coerceAtLeast(1)))
				} else null) { _, pan, zoom, rotationDegrees ->
					val photoPresent = latestPhotoOverlay.photoId != null
					when {
						photoPresent && latestPhotoOverlay.gestureTarget == FlightWindowGestureTarget.PHOTO -> {
							latestTransformPhoto(
								pan.x / size.width.coerceAtLeast(1),
								pan.y / size.height.coerceAtLeast(1),
								zoom
							)
							if (abs(rotationDegrees) >= 0.01f) {
								latestActivePhotoId?.let { latestRotatePhoto(it, rotationDegrees) }
							}
						}
						photoPresent && latestPhotoOverlay.gestureTarget == FlightWindowGestureTarget.LINKED -> {
							latestTransformLinkedView(
								pan.x / size.width.coerceAtLeast(1),
								pan.y / size.height.coerceAtLeast(1),
								zoom,
								size.width.toFloat() / size.height.coerceAtLeast(1)
							)
						}
						else -> {
							if (pan != Offset.Zero) {
								val horizontalFov = latestPlacement.horizontalFieldOfViewDegrees(
									size.width.toFloat() / size.height.coerceAtLeast(1)
								)
								val verticalFov = latestPlacement.verticalFieldOfViewDegrees()
								latestMoveLook(
									-pan.x / size.width.coerceAtLeast(1) * horizontalFov,
									pan.y / size.height.coerceAtLeast(1) * verticalFov
								)
							}
							if (abs(zoom - 1f) > 0.002f) latestChangeZoom(zoom)
						}
					}
				}
			}
		FlightTerrainSurface(
			rendererRevision = rendererRecovery.revision,
			scene = scene,
			sample = sample,
			windowPlacement = placement,
			windowLook = look,
			altitudeOverrideMeters = altitudeOverrideMeters,
			shadingEnabled = shadingEnabled,
			daylightOverride = daylightOverride,
			shadowIntensity = shadowIntensity,
			satelliteOpacity = satelliteOpacity,
			showSatelliteQualityOverlay = showSatelliteQualityOverlay,
			// Hublot keeps the Terrarium geometry, while the dedicated cached-tile page
			// owns the coloured 2D relief visualization.
			terrainOpacity = 0f,
			nativeMapOpacity = 0f,
			spatialPhoto = spatialPhoto,
			onRendererError = onRendererError,
			onRenderStats = onRenderStats,
			modifier = Modifier.fillMaxSize(),
			onPickingFrame = pointing?.let { it::acceptFrame }
		)
		Box(sceneGestures)
		if (pointing != null) FlightTerrainPointingOverlay(pointing, Modifier.fillMaxSize())
		if (showSatelliteQualityOverlay) {
			SatelliteQualityLegend(
				modifier = Modifier.align(Alignment.CenterStart).padding(start = 7.dp)
			)
		}
		if (!placement.cabinHidden) {
			FlightCabinWindowOverlay(placement, look, Modifier.fillMaxSize())
		}
		val aperture = FlightWindowAperture.project(placement, look, sceneAspectRatio)
		val message = when {
			rendererRecovery.error != null -> stringResource(R.string.flight_window_renderer_failed, rendererRecovery.error)
			sample == null -> stringResource(R.string.flight_window_waiting_position)
			scene == null && terrainStatus.phase != FlightTerrainPhase.ERROR -> stringResource(R.string.flight_window_loading_scene)
			!placement.cabinHidden && !placement.cabinTransparent && !aperture.visible -> stringResource(R.string.flight_window_looking_at_cabin)
			else -> null
		}
		if (message != null) {
			Column(Modifier.align(Alignment.Center).background(Color(0xE611181E)).padding(8.dp),
				horizontalAlignment = Alignment.CenterHorizontally) {
				Text(message, color = FlightText, fontSize = 12.sp, textAlign = TextAlign.Center,
					maxLines = 5, overflow = TextOverflow.Ellipsis)
				if (rendererRecovery.error != null) TextButton(onClick = onRetryTerrain) {
					Text(stringResource(R.string.flight_window_retry_renderer))
				} else if (sample != null && scene != null && !aperture.visible) {
					TextButton(onClick = onRecenterLook) { Text(stringResource(R.string.flight_mode_recenter_short)) }
				}
			}
		}
		FlightCompassOverlay(placement, look, sample, altitudeOverrideMeters, Modifier.fillMaxSize())
		FlightAircraftForwardOverlay(placement, look, sample, Modifier.fillMaxSize())
		if (!gesturesOnly) Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(6.dp)) {
			WindowQuickControls(
				placement = placement,
				look = look,
				shadowsEnabled = shadingEnabled,
				onSetSide = onSetSide,
				onRecenter = onRecenterLook,
				onSetShadowsEnabled = onSetShadowsEnabled,
				daylightOverride = daylightOverride,
				onDaylightOverride = onDaylightOverride,
				modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
			)
			if (sample != null) AndroidView(
				modifier = Modifier.size(dimensionResource(R.dimen.ui_touch_target) * 2),
				factory = { context -> FlightWindowOverviewView(context) },
				update = { overview ->
					overview.update(
						trip = trip,
						sample = sample,
						viewAzimuthDegrees = placement.viewAzimuthDegrees(sample.bearingDegrees ?: 0f, look),
						viewConeDegrees = placement.horizontalFieldOfViewDegrees(sceneAspectRatio),
						quality = scene?.satelliteQuality ?: satelliteQuality,
						baseZoom = scene?.zoom ?: terrainStatus.zoom?.takeIf { it > 0 },
						cacheKey = "$satelliteQuality:${scene?.generation ?: terrainStatus.zoom}:${terrainStatus.satelliteTiles}"
					)
				}
			)
		}
	}
}

@Composable
private fun WindowQuickControls(
	placement: FlightWindowPlacement,
	look: FlightWindowLook,
	shadowsEnabled: Boolean,
	onSetSide: (FlightCabinSide) -> Unit,
	onRecenter: () -> Unit,
	onSetShadowsEnabled: (Boolean) -> Unit,
	daylightOverride: Boolean,
	onDaylightOverride: (Boolean) -> Unit,
	modifier: Modifier = Modifier
) {
	val target = dimensionResource(R.dimen.ui_touch_target)
	Row(
		modifier.background(Color(0xD90A0F13)).border(1.dp, FlightLine).padding(3.dp),
		horizontalArrangement = Arrangement.spacedBy(3.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		listOf(
			FlightCabinSide.LEFT to stringResource(R.string.flight_mode_side_left_short).uppercase(),
			FlightCabinSide.RIGHT to stringResource(R.string.flight_mode_side_right_short).uppercase()
		).forEach { (side, label) ->
			Box(
				Modifier.heightIn(min = target).widthIn(min = target)
					.background(if (placement.side == side) FlightOrange else Color.Transparent)
					.border(1.dp, if (placement.side == side) FlightOrange else FlightLine)
					.clickable { onSetSide(side) },
				contentAlignment = Alignment.Center
			) {
				Text(label, color = if (placement.side == side) Color.Black else FlightText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
			}
		}
		Box(
			Modifier.heightIn(min = target).border(1.dp, if (look == FlightWindowLook()) FlightLine else FlightBlue)
				.clickable(onClick = onRecenter).padding(horizontal = 8.dp),
			contentAlignment = Alignment.Center
		) {
			Text(stringResource(R.string.flight_mode_recenter_short).uppercase(), color = if (look == FlightWindowLook()) FlightMuted else FlightBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
		}
		val shadowsLabel = stringResource(R.string.flight_mode_sun_shadows)
		Box(
			Modifier.size(target).semantics { contentDescription = shadowsLabel }
				.border(1.dp, if (shadowsEnabled) FlightOrange else FlightLine)
				.clickable { onSetShadowsEnabled(!shadowsEnabled) },
			contentAlignment = Alignment.Center
		) {
			Text("☀", color = if (shadowsEnabled) FlightOrange else FlightMuted, fontSize = 14.sp)
		}
		FlightDaylightButton(daylightOverride, onDaylightOverride, Modifier)
	}
}

internal fun photoColorFilter(adjustments: FlightPhotoImageAdjustments): ColorFilter? {
	val safe = adjustments.clamped()
	return if (safe.isNeutral()) null else {
		ColorFilter.colorMatrix(ColorMatrix(FlightPhotoColorMatrix.values(safe)))
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WindowPhotoOverlayControls(
	photo: FlightPhotoAttachment,
	overlay: FlightWindowPhotoOverlay,
	viewVerticalFovDegrees: Float,
	onSetOpacity: (Float) -> Unit,
	onSetGestureTarget: (FlightWindowGestureTarget) -> Unit,
	onResetTransform: () -> Unit,
	onClose: () -> Unit,
) {
	val targetSize = dimensionResource(R.dimen.ui_touch_target)
	Column(
		Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)
			.padding(horizontal = 6.dp, vertical = 3.dp)
	) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Column(Modifier.weight(1f)) {
				Text(photo.fileName, color = FlightText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(
					text = photo.cameraVerticalFieldOfViewDegrees?.let { photoFov ->
						stringResource(R.string.flight_mode_photo_fov_pair, viewVerticalFovDegrees, photoFov)
					} ?: stringResource(R.string.flight_mode_photo_fov_view_only, viewVerticalFovDegrees),
					color = FlightBlue, fontSize = 11.sp
				)
			}
			TextButton(onClick = onClose) { Text(stringResource(R.string.flight_mode_photo_overlay_close)) }
		}
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			val opacity = stringResource(R.string.flight_mode_photo_opacity)
			Text(opacity, color = FlightBlue, fontSize = 11.sp)
			Slider(value = overlay.opacity, onValueChange = onSetOpacity,
				modifier = Modifier.weight(1f).semantics { contentDescription = opacity })
			Text("${(overlay.opacity * 100).roundToInt()} %", color = FlightText, fontSize = 12.sp)
		}
		FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
			listOf(
				FlightWindowGestureTarget.VIEW to stringResource(R.string.flight_mode_gesture_view),
				FlightWindowGestureTarget.PHOTO to stringResource(R.string.flight_mode_gesture_photo),
				FlightWindowGestureTarget.LINKED to stringResource(R.string.flight_mode_gesture_linked)
			).forEach { (target, label) ->
				val selected = overlay.gestureTarget == target
				Box(
					Modifier.heightIn(min = targetSize)
						.background(if (selected) FlightBlue.copy(alpha = 0.16f) else Color.Transparent)
						.border(1.dp, if (selected) FlightBlue else FlightLine)
						.clickable { onSetGestureTarget(target) }.padding(horizontal = 6.dp),
					contentAlignment = Alignment.Center
				) {
					Text(label.uppercase(), color = if (selected) FlightBlue else FlightMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
				}
			}
			Box(
				Modifier.heightIn(min = targetSize).border(1.dp, FlightLine).clickable(onClick = onResetTransform)
					.padding(horizontal = 7.dp),
				contentAlignment = Alignment.Center
			) {
				Text(stringResource(R.string.flight_mode_reset).uppercase(), color = FlightMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
			}
		}
	}
}

@Composable
internal fun FlightPhotoAdjustmentControls(
	photo: FlightPhotoAttachment,
	onSetImageAdjustments: (FlightPhotoImageAdjustments) -> Unit,
	modifier: Modifier = Modifier
) {
	Column(modifier.fillMaxWidth().background(FlightPanelStrong).padding(horizontal = 8.dp, vertical = 6.dp)) {
		val adjustments = photo.imageAdjustments.clamped()
		PhotoAdjustmentRow(
			firstLabel = stringResource(R.string.flight_photo_adjust_brightness),
			firstValue = adjustments.brightness,
			onFirstChange = { onSetImageAdjustments(adjustments.copy(brightness = it)) },
			secondLabel = stringResource(R.string.flight_photo_adjust_contrast),
			secondValue = adjustments.contrast,
			onSecondChange = { onSetImageAdjustments(adjustments.copy(contrast = it)) }
		)
		PhotoAdjustmentRow(
			firstLabel = stringResource(R.string.flight_photo_adjust_temperature),
			firstValue = adjustments.temperature,
			onFirstChange = { onSetImageAdjustments(adjustments.copy(temperature = it)) },
			secondLabel = stringResource(R.string.flight_photo_adjust_tint),
			secondValue = adjustments.tint,
			onSecondChange = { onSetImageAdjustments(adjustments.copy(tint = it)) }
		)
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
			CompactPhotoAdjustment(
				label = stringResource(R.string.flight_photo_adjust_saturation),
				value = adjustments.saturation,
				onChange = { onSetImageAdjustments(adjustments.copy(saturation = it)) },
				modifier = Modifier.weight(1f)
			)
			Box(
				Modifier.weight(1f).heightIn(min = dimensionResource(R.dimen.ui_touch_target)).border(1.dp, FlightLine)
					.clickable { onSetImageAdjustments(FlightPhotoImageAdjustments()) },
				contentAlignment = Alignment.Center
			) {
				Text(stringResource(R.string.flight_photo_adjust_reset), color = FlightMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
			}
		}
	}
}

@Composable
private fun PhotoAdjustmentRow(
	firstLabel: String,
	firstValue: Float,
	onFirstChange: (Float) -> Unit,
	secondLabel: String,
	secondValue: Float,
	onSecondChange: (Float) -> Unit
) {
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		CompactPhotoAdjustment(firstLabel, firstValue, onFirstChange, Modifier.weight(1f))
		CompactPhotoAdjustment(secondLabel, secondValue, onSecondChange, Modifier.weight(1f))
	}
}

@Composable
private fun CompactPhotoAdjustment(
	label: String,
	value: Float,
	onChange: (Float) -> Unit,
	modifier: Modifier = Modifier
) {
	Column(modifier) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text(label, color = FlightBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
			Text("%+d".format((value.coerceIn(-1f, 1f) * 100).roundToInt()),
				color = FlightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
		}
		Slider(
			value = value.coerceIn(-1f, 1f),
			onValueChange = onChange,
			valueRange = -1f..1f,
			modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }
		)
	}
}

@Composable
private fun FlightCabinWindowOverlay(
	placement: FlightWindowPlacement,
	look: FlightWindowLook,
	modifier: Modifier = Modifier
) {
	Canvas(modifier) {
		val aperture = FlightWindowAperture.project(placement, look, size.width / size.height.coerceAtLeast(1f))
		val center = Offset(aperture.centerX * size.height, aperture.centerY * size.height)
		val radiusX = aperture.radiusX * size.height
		val radiusY = aperture.radiusY * size.height
		val shear = aperture.shear * size.height
		val windowVisible = aperture.visible
		val windowPath = Path()
		if (windowVisible) {
			for (step in 0..48) {
				val angle = step / 48f * (Math.PI * 2.0)
				val cosine = cos(angle).toFloat()
				val sine = sin(angle).toFloat()
				val point = Offset(
					center.x + radiusX * cosine + shear * sine,
					center.y + radiusY * sine
				)
				if (step == 0) windowPath.moveTo(point.x, point.y) else windowPath.lineTo(point.x, point.y)
			}
			windowPath.close()
		}
		val cabinMask = Path().apply {
			fillType = PathFillType.EvenOdd
			addRect(Rect(0f, 0f, size.width, size.height))
			if (windowVisible) addPath(windowPath)
		}
		drawPath(
			path = cabinMask,
			color = Color(0xFF151C22).copy(alpha = if (placement.cabinTransparent) 0.50f else 0.97f)
		)
		if (windowVisible) {
			drawPath(windowPath, Color(0xFF505B63), style = Stroke(width = 15.dp.toPx(), cap = StrokeCap.Round))
			drawPath(windowPath, Color(0xFFAAB4BA), style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
			drawPath(windowPath, Color(0x66000000), style = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round))
		}
	}
}

@Composable
private fun FlightCompassOverlay(
	placement: FlightWindowPlacement,
	look: FlightWindowLook,
	sample: FlightSample?,
	altitudeOverrideMeters: Float?,
	modifier: Modifier = Modifier
) {
	val altitudeLabel = stringResource(R.string.flight_mode_altitude_short)
	val altitude = (altitudeOverrideMeters ?: sample?.altitudeMeters?.toFloat())?.takeIf(Float::isFinite)
	Canvas(modifier) {
		val radius = 39.dp.toPx()
		val center = Offset(50.dp.toPx(), 49.dp.toPx())
		val bearing = sample?.bearingDegrees
		val viewAzimuth = placement.viewAzimuthDegrees(bearing ?: 0f, look)
		drawCircle(Color.Black.copy(alpha = 0.25f), radius, center)
		drawCircle(Color.Black.copy(alpha = 0.30f), radius, center, style = Stroke(width = 1.dp.toPx()))
		val labels = listOf(
			0f to "N", 45f to "NE", 90f to "E", 135f to "SE",
			180f to "S", 225f to "SO", 270f to "O", 315f to "NO"
		)
		val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = android.graphics.Color.argb(77, 0, 0, 0)
			textSize = 8.dp.toPx()
			textAlign = Paint.Align.CENTER
			isFakeBoldText = true
		}
		drawIntoCanvas { composeCanvas ->
			labels.forEach { (azimuth, label) ->
				val relativeAzimuth = normalizeDegrees(azimuth - viewAzimuth)
				val angle = Math.toRadians((relativeAzimuth - 90f).toDouble())
				val x = center.x + cos(angle).toFloat() * radius * 0.72f
				val y = center.y + sin(angle).toFloat() * radius * 0.72f + labelPaint.textSize * 0.34f
				composeCanvas.nativeCanvas.drawText(label, x, y, labelPaint)
			}
		}
		fun relativeDirectionEnd(worldAzimuth: Float, length: Float): Offset {
			val relativeAzimuth = normalizeDegrees(worldAzimuth - viewAzimuth)
			val angle = Math.toRadians((relativeAzimuth - 90f).toDouble())
			return Offset(center.x + cos(angle).toFloat() * length, center.y + sin(angle).toFloat() * length)
		}
		drawLine(Color.Black.copy(alpha = 0.25f), center, Offset(center.x, center.y - radius * 0.58f), 2.dp.toPx())
		bearing?.let {
			drawLine(Color.Black.copy(alpha = 0.30f), center, relativeDirectionEnd(it, radius * 0.88f), 3.dp.toPx())
		}
		drawIntoCanvas { composeCanvas ->
			labelPaint.textSize = 14.dp.toPx()
			labelPaint.color = android.graphics.Color.BLACK
			composeCanvas.nativeCanvas.drawText(
				bearing?.let { "CAP %03d°".format(Math.floorMod(it.roundToInt(), 360)) } ?: "CAP —",
				center.x,
				center.y + radius + 18.dp.toPx(),
				labelPaint
			)
			composeCanvas.nativeCanvas.drawText(
				"$altitudeLabel ${altitude?.let { formatFlightAltitude(it.toDouble()) } ?: "—"}",
				center.x, center.y + radius + 37.dp.toPx(), labelPaint
			)
		}
	}
}

/** Projects the aircraft's forward axis into the same perspective as the terrain view. */
@Composable
private fun FlightAircraftForwardOverlay(
	placement: FlightWindowPlacement,
	look: FlightWindowLook,
	sample: FlightSample?,
	modifier: Modifier = Modifier
) {
	val bearing = sample?.bearingDegrees ?: return
	Canvas(modifier) {
		val verticalHalfFov = Math.toRadians((placement.verticalFieldOfViewDegrees() / 2f).toDouble()).toFloat()
		val aspect = size.width / size.height.coerceAtLeast(1f)
		val horizontalHalfFov = atan(tan(verticalHalfFov) * aspect)
		val viewAzimuth = placement.viewAzimuthDegrees(bearing, look)
		val relativeYaw = FlightWindowLook.normalizeYaw(bearing - viewAzimuth)
		val relativeYawRadians = Math.toRadians(relativeYaw.toDouble()).toFloat()
		val viewElevation = placement.geometry().elevationRadians + Math.toRadians(look.pitchDegrees.toDouble()).toFloat()
		val relativeElevation = -viewElevation
		val pointsForward = abs(relativeYaw) < 89.5f
		val projectedX = if (pointsForward) {
			size.width * 0.5f + tan(relativeYawRadians) / tan(horizontalHalfFov).coerceAtLeast(0.001f) * size.width * 0.5f
		} else if (relativeYaw >= 0f) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
		val projectedY = size.height * 0.5f -
			tan(relativeElevation) / tan(verticalHalfFov).coerceAtLeast(0.001f) * size.height * 0.5f
		val margin = 18.dp.toPx()
		val visible = pointsForward && projectedX in margin..(size.width - margin) &&
			projectedY in margin..(size.height - margin)
		val markerX = if (visible) projectedX else if (relativeYaw >= 0f) size.width - margin else margin
		val markerY = if (visible) projectedY else projectedY.coerceIn(size.height * 0.28f, size.height * 0.72f)
		val cue = Color(0xB8DDF7FF)
		val halo = Color.Black.copy(alpha = 0.34f)
		val radius = 9.dp.toPx()
		drawCircle(halo, radius + 3.dp.toPx(), Offset(markerX, markerY))
		if (visible) {
			drawCircle(cue, radius, Offset(markerX, markerY), style = Stroke(width = 1.4.dp.toPx()))
			drawLine(cue, Offset(markerX - radius * 0.70f, markerY + radius * 0.35f), Offset(markerX, markerY - radius * 0.55f), 1.8.dp.toPx())
			drawLine(cue, Offset(markerX, markerY - radius * 0.55f), Offset(markerX + radius * 0.70f, markerY + radius * 0.35f), 1.8.dp.toPx())
		} else {
			val direction = if (relativeYaw >= 0f) 1f else -1f
			drawPath(
				Path().apply {
					moveTo(markerX + direction * radius * 0.70f, markerY)
					lineTo(markerX - direction * radius * 0.45f, markerY - radius * 0.65f)
					lineTo(markerX - direction * radius * 0.45f, markerY + radius * 0.65f)
					close()
				},
				cue
			)
		}
		val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
			color = android.graphics.Color.argb(190, 221, 247, 255)
			textSize = 8.dp.toPx()
			textAlign = Paint.Align.CENTER
			isFakeBoldText = true
			setShadowLayer(2.dp.toPx(), 0f, 1.dp.toPx(), android.graphics.Color.BLACK)
		}
		drawIntoCanvas { canvas ->
			canvas.nativeCanvas.drawText(
				"AVANT · %03d°".format(Math.floorMod(bearing.roundToInt(), 360)),
				markerX.coerceIn(42.dp.toPx(), size.width - 42.dp.toPx()),
				(markerY - radius - 4.dp.toPx()).coerceAtLeast(labelPaint.textSize),
				labelPaint
			)
		}
	}
}

@Composable
private fun TerrainStatusOverlay(
	status: FlightTerrainStatus,
	scene: FlightTerrainScene?,
	sample: FlightSample?,
	renderStats: FlightTerrainRenderStats,
	onRetry: () -> Unit,
	modifier: Modifier = Modifier
) {
	var expanded by remember { mutableStateOf(false) }
	val working = status.phase == FlightTerrainPhase.PLANNING ||
		status.phase == FlightTerrainPhase.DOWNLOADING ||
		status.phase == FlightTerrainPhase.BUILDING
	if (!working && status.phase != FlightTerrainPhase.ERROR && scene == null) return
	val tileWarning = terrainCurrentTileHasWarning(scene, sample)
	val showDetails = status.phase == FlightTerrainPhase.ERROR || expanded
	Row(
		modifier = modifier
			.background(Color(0xD911181E))
			.border(
				1.dp,
				if (status.phase == FlightTerrainPhase.ERROR || tileWarning) FlightWarning else FlightLine
			)
			.clickable {
				if (status.phase == FlightTerrainPhase.ERROR) onRetry() else expanded = !expanded
			}
			.widthIn(max = 620.dp)
			.padding(horizontal = 8.dp, vertical = if (showDetails) 6.dp else 3.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(6.dp)
	) {
		if (working) CircularProgressIndicator(color = FlightOrange, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
		Text(
			text = when {
				status.phase == FlightTerrainPhase.ERROR -> "${terrainStatusText(status)} · toucher pour réessayer"
				expanded -> terrainCurrentTileDetails(scene, sample) + "\n" +
					terrainRuntimeStatusText(status, renderStats) + "\nTOUCHER POUR REFERMER"
				working -> terrainStatusText(status) + "\n" + terrainCurrentTileSummary(scene, sample)
				scene != null && scene.meshes.none { it.terrainAvailable } -> stringResource(R.string.flight_window_no_terrain)
				else -> terrainCurrentTileSummary(scene, sample)
			},
			color = if (status.phase == FlightTerrainPhase.ERROR || tileWarning) FlightWarning else FlightText,
			fontSize = if (showDetails) 9.sp else 8.sp,
			fontFamily = FontFamily.Monospace,
			lineHeight = 11.sp
		)
	}
}

@Composable
private fun AltitudeOverrideControls(
	reportedAltitudeMeters: Float?,
	overrideAltitudeMeters: Float?,
	onSetOverride: (Float?) -> Unit
) {
	val manual = overrideAltitudeMeters != null
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)) {
		Row(
			Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Column(Modifier.weight(1f)) {
				Text(
					stringResource(R.string.flight_mode_window_altitude).uppercase(),
					color = FlightOrange,
					fontSize = 12.sp,
					fontWeight = FontWeight.Bold
				)
				Text(
					text = if (manual) {
						stringResource(R.string.flight_altitude_manual_value, formatFlightAltitude((overrideAltitudeMeters ?: 0f).toDouble()))
					} else if (reportedAltitudeMeters != null) {
						stringResource(R.string.flight_altitude_gps_value, formatFlightAltitude(reportedAltitudeMeters.toDouble()))
					} else {
						stringResource(R.string.flight_mode_altitude_gps_missing)
					},
					color = if (manual) FlightBlue else FlightText,
					fontSize = 10.sp,
					fontFamily = FontFamily.Monospace
				)
			}
			Switch(
				checked = manual,
				onCheckedChange = { enabled ->
					if (enabled) {
						val initial = ((reportedAltitudeMeters ?: 10_000f) / 100f).roundToInt() * 100f
						onSetOverride(initial.coerceIn(-500f, 15_000f))
					} else {
						onSetOverride(null)
					}
				}
			)
		}
		if (overrideAltitudeMeters != null) {
			Row(
				Modifier.fillMaxWidth().padding(horizontal = 10.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				Text("−500 m", color = FlightMuted, fontSize = 12.sp)
				Slider(
					value = overrideAltitudeMeters,
					onValueChange = onSetOverride,
					valueRange = -500f..15_000f,
					steps = 154,
					modifier = Modifier.weight(1f)
				)
				Text("15 km", color = FlightMuted, fontSize = 12.sp)
			}
		}
	}
}

@Composable
private fun WindowSunControls(
	enabled: Boolean,
	intensity: Float,
	onSetEnabled: (Boolean) -> Unit,
	onSetIntensity: (Float) -> Unit
) {
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)) {
		Row(
			Modifier.fillMaxWidth().padding(horizontal = 10.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Text(
				stringResource(R.string.flight_mode_sun_shadows),
				color = if (enabled) FlightOrange else FlightMuted,
				fontSize = 12.sp,
				fontWeight = FontWeight.Bold,
				modifier = Modifier.weight(1f)
			)
			Switch(checked = enabled, onCheckedChange = onSetEnabled)
		}
		if (enabled) {
			Row(
				Modifier.fillMaxWidth().padding(horizontal = 10.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				Text(stringResource(R.string.flight_mode_shadow_intensity), color = FlightMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
				Slider(value = intensity.coerceIn(0f, 1f), onValueChange = onSetIntensity, modifier = Modifier.weight(2f))
				Text("${(intensity * 100).roundToInt()} %", color = FlightText, fontSize = 12.sp)
			}
		}
	}
}

@Composable
private fun WindowViewControls(
	placement: FlightWindowPlacement,
	onOpenSetup: () -> Unit,
	onSetZoom: (Float) -> Unit,
	onSetCabinTransparent: (Boolean) -> Unit,
	onSetCabinHidden: (Boolean) -> Unit
) {
	Column(Modifier.fillMaxWidth().background(FlightPanelStrong).border(1.dp, FlightLine)) {
		Row(
			Modifier.fillMaxWidth().clickable(onClick = onOpenSetup).padding(horizontal = 10.dp, vertical = 6.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Column(Modifier.weight(1f)) {
				Text(stringResource(R.string.flight_mode_window_position).uppercase(), color = FlightOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
				Text(windowPlacementText(placement), color = FlightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
			}
			Text(stringResource(R.string.flight_mode_adjust).uppercase(), color = FlightBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
		}
		Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 12.dp).background(FlightLine))
		Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
			Text(stringResource(R.string.flight_mode_zoom).uppercase(), color = FlightMuted, fontSize = 12.sp)
			Slider(
				value = kotlin.math.ln(placement.zoom),
				onValueChange = { onSetZoom(kotlin.math.exp(it)) },
				valueRange = kotlin.math.ln(FlightWindowPlacement.MIN_ZOOM)..kotlin.math.ln(FlightWindowPlacement.MAX_ZOOM),
				modifier = Modifier.weight(1f)
			)
			Text("×%.1f".format(placement.zoom), color = FlightText, fontSize = 11.sp)
		}
		Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
			Text(stringResource(R.string.flight_mode_transparent_cabin), color = FlightText, fontSize = 10.sp, modifier = Modifier.weight(1f))
			Switch(checked = placement.cabinTransparent, onCheckedChange = onSetCabinTransparent)
		}
		Row(
			Modifier.fillMaxWidth().padding(horizontal = 10.dp),
			verticalAlignment = Alignment.CenterVertically
		) {
			Text(stringResource(R.string.flight_mode_hide_cabin), color = FlightText, fontSize = 11.sp, modifier = Modifier.weight(1f))
			Switch(checked = placement.cabinHidden, onCheckedChange = onSetCabinHidden)
		}
	}
}

@Composable
private fun FlightBackTopBar(title: String, onBack: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().height(54.dp).background(FlightPanelStrong).border(1.dp, FlightLine),
		verticalAlignment = Alignment.CenterVertically
	) {
		Box(Modifier.size(54.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
			androidx.compose.material3.Icon(
				painter = painterResource(R.drawable.ic_arrow_back),
				contentDescription = stringResource(R.string.flight_mode_back),
				tint = FlightText,
				modifier = Modifier.size(22.dp)
			)
		}
		Text(title, color = FlightText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
	}
}

@Composable
private fun CabinSideSelector(side: FlightCabinSide, onSetSide: (FlightCabinSide) -> Unit) {
	Row(
		Modifier.fillMaxWidth().height(50.dp).background(FlightPanelStrong).border(1.dp, FlightLine).padding(6.dp),
		horizontalArrangement = Arrangement.spacedBy(6.dp)
	) {
		CabinSideOption(
			label = stringResource(R.string.flight_mode_left_side),
			selected = side == FlightCabinSide.LEFT,
			modifier = Modifier.weight(1f),
			onClick = { onSetSide(FlightCabinSide.LEFT) }
		)
		CabinSideOption(
			label = stringResource(R.string.flight_mode_right_side),
			selected = side == FlightCabinSide.RIGHT,
			modifier = Modifier.weight(1f),
			onClick = { onSetSide(FlightCabinSide.RIGHT) }
		)
	}
}

@Composable
private fun CabinSideOption(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
	Box(
		modifier.fillMaxHeight().background(if (selected) FlightOrange else Color.Transparent)
			.border(1.dp, if (selected) FlightOrange else FlightLine).clickable(onClick = onClick),
		contentAlignment = Alignment.Center
	) {
		Text(label, color = if (selected) Color.Black else FlightText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
	}
}

@Composable
private fun WindowPlacementDiagram(
	placement: FlightWindowPlacement,
	onMoveWindow: (Float, Float) -> Unit,
	onDragFinished: () -> Unit,
	modifier: Modifier = Modifier
) {
	val currentPlacement by rememberUpdatedState(placement)
	val density = LocalDensity.current
	val windowTouchRadius = with(density) { 44.dp.toPx() }
	Box(
		modifier.background(Color(0xFF10171C)).pointerInput(placement.side) {
			var draggingWindow = false
			detectDragGestures(
				onDragStart = { start ->
					val center = windowPlacementDiagramCenter(size.width.toFloat(), size.height.toFloat(), currentPlacement)
					draggingWindow = (start - center).getDistance() <= windowTouchRadius
				},
				onDragEnd = {
					if (draggingWindow) onDragFinished()
					draggingWindow = false
				},
				onDragCancel = {
					if (draggingWindow) onDragFinished()
					draggingWindow = false
				}
			) { change, dragAmount ->
				if (draggingWindow) {
					change.consume()
					val direction = if (currentPlacement.side == FlightCabinSide.LEFT) 1f else -1f
					onMoveWindow(
						dragAmount.x / size.width.coerceAtLeast(1) * 2f * direction,
						-dragAmount.y / size.height.coerceAtLeast(1) * 1.1f
					)
				}
			}
		}
	) {
		Canvas(Modifier.fillMaxSize()) {
			val direction = if (placement.side == FlightCabinSide.LEFT) 1f else -1f
			val eye = Offset(size.width * 0.47f, size.height * 0.42f)
			val windowCenter = windowPlacementDiagramCenter(size.width, size.height, placement)
			val floorY = size.height * 0.82f
			drawRoundRect(
				color = Color(0xFF1A252C),
				topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
				size = Size(size.width - 4.dp.toPx(), floorY - 2.dp.toPx()),
				cornerRadius = CornerRadius(44.dp.toPx(), 44.dp.toPx())
			)
			for (index in 1 until 6) {
				val x = size.width * index / 6f
				drawLine(FlightLine.copy(alpha = 0.45f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
			}
			for (index in 1 until 6) {
				val y = size.height * index / 6f
				drawLine(FlightLine.copy(alpha = 0.45f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
			}
			drawCircle(Color(0xFF4C5962), 29.dp.toPx(), windowCenter)
			drawCircle(Color(0xFFB5C1C7), 24.dp.toPx(), windowCenter)
			drawCircle(Color(0xFF4B8FAB), 19.dp.toPx(), windowCenter)
			drawLine(Color(0xFF74828B), Offset(0f, floorY), Offset(size.width, floorY), 2.dp.toPx())
			val seatBackX = eye.x - direction * 48.dp.toPx()
			drawLine(Color(0xFF66737C), Offset(seatBackX, eye.y + 22.dp.toPx()), Offset(seatBackX, floorY - 22.dp.toPx()), 12.dp.toPx(), StrokeCap.Round)
			drawLine(Color(0xFF66737C), Offset(seatBackX, floorY - 26.dp.toPx()), Offset(eye.x + direction * 30.dp.toPx(), floorY - 26.dp.toPx()), 12.dp.toPx(), StrokeCap.Round)
			val nose = Path().apply {
				moveTo(eye.x + direction * 14.dp.toPx(), eye.y - 7.dp.toPx())
				lineTo(eye.x + direction * 29.dp.toPx(), eye.y + 1.dp.toPx())
				lineTo(eye.x + direction * 14.dp.toPx(), eye.y + 8.dp.toPx())
				close()
			}
			drawPath(nose, Color(0xFFD8C1A5))
			drawCircle(Color(0xFFD8C1A5), 22.dp.toPx(), Offset(eye.x - direction * 5.dp.toPx(), eye.y))
			drawLine(Color(0xFFD8C1A5), Offset(eye.x - direction * 6.dp.toPx(), eye.y + 24.dp.toPx()), Offset(eye.x - direction * 12.dp.toPx(), floorY - 38.dp.toPx()), 13.dp.toPx(), StrokeCap.Round)
			drawLine(FlightBlue.copy(alpha = 0.8f), eye, windowCenter, 1.5.dp.toPx())
			drawCircle(FlightBlue, 3.5.dp.toPx(), eye)
			drawCircle(FlightOrange, 30.dp.toPx(), windowCenter, style = Stroke(3.dp.toPx()))
		}
		Text(
			if (placement.side == FlightCabinSide.LEFT) stringResource(R.string.flight_mode_forward_right)
			else stringResource(R.string.flight_mode_forward_left),
			color = FlightOrange,
			fontSize = 10.sp,
			fontWeight = FontWeight.Bold,
			modifier = Modifier.align(if (placement.side == FlightCabinSide.LEFT) Alignment.TopEnd else Alignment.TopStart)
				.padding(12.dp)
		)
		Text(
			stringResource(R.string.flight_mode_fixed_eye),
			color = FlightBlue,
			fontSize = 12.sp,
			modifier = Modifier.align(Alignment.Center).padding(top = 70.dp)
		)
		Text(
			stringResource(R.string.flight_mode_fixed_window_size),
			color = FlightMuted,
			fontSize = 12.sp,
			modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
		)
	}
}

private fun windowPlacementDiagramCenter(width: Float, height: Float, placement: FlightWindowPlacement): Offset {
	val direction = if (placement.side == FlightCabinSide.LEFT) 1f else -1f
	val eye = Offset(width * 0.47f, height * 0.42f)
	val forwardScale = width * 0.36f / FlightWindowPlacement.MAX_FORWARD_OFFSET_METERS
	val verticalScale = height * 0.31f / FlightWindowPlacement.MAX_VERTICAL_OFFSET_METERS
	return Offset(
		eye.x + placement.forwardOffsetMeters * forwardScale * direction,
		eye.y - placement.verticalOffsetMeters * verticalScale
	)
}

@Composable
private fun SensorReadout(sample: FlightSample?) {
	Column {
		DenseSensorLine(
			stringResource(R.string.flight_mode_satellites_short),
			if (sample?.satellitesUsed != null) "${sample.satellitesUsed}/${sample.satellitesFound ?: 0}" else "—"
		)
		DenseSensorLine(stringResource(R.string.flight_mode_accuracy), sample?.horizontalAccuracyMeters?.let { "±%.0f m".format(it) } ?: "—")
		DenseSensorLine("HDOP", sample?.hdop?.let { "%.1f".format(it) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_latitude), sample?.let { "%.6f°".format(it.latitude) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_longitude), sample?.let { "%.6f°".format(it.longitude) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_altitude), sample?.altitudeMeters?.let { formatFlightAltitude(it) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_speed), sample?.speedMetersPerSecond?.let { "%.0f km/h".format(it * 3.6f) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_heading), sample?.bearingDegrees?.let { "%03.0f°".format(it) } ?: "—")
		DenseSensorLine(stringResource(R.string.flight_mode_timestamp), sample?.timestampMillis?.takeIf { it > 0L }?.let(::formatClock) ?: "—")
	}
}

@Composable
private fun DenseSensorLine(label: String, value: String) {
	Row(
		Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(label.uppercase(), color = FlightMuted, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
		Text(
			text = value,
			color = if (value == "—") FlightMuted else FlightText,
			fontSize = 11.sp,
			fontFamily = FontFamily.Monospace,
			maxLines = 1,
			textAlign = TextAlign.End
		)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 10.dp).background(FlightLine.copy(alpha = 0.55f)))
}

@Composable
private fun EnvironmentSensorRow(title: String, value: String?) {
	Row(
		Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Box(Modifier.size(7.dp).background(if (value == null) FlightLine else FlightGreen, RoundedCornerShape(50)))
		Text(title, color = FlightText, fontSize = 10.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
		Text(value ?: stringResource(R.string.flight_mode_missing), color = if (value == null) FlightMuted else FlightText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
	}
	Box(Modifier.fillMaxWidth().height(1.dp).padding(start = 10.dp).background(FlightLine))
}

@Composable
private fun SpectrumStrip(levels: List<Float>?) {
	if (levels.isNullOrEmpty()) {
		Box(
			Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
			contentAlignment = Alignment.CenterStart
		) {
			Text(
				stringResource(R.string.flight_mode_spectrum_missing),
				color = FlightMuted,
				fontSize = 12.sp
			)
		}
		return
	}
	Canvas(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp, vertical = 5.dp)) {
		levels.forEachIndexed { index, rawLevel ->
			val barWidth = size.width / levels.size
			val level = rawLevel.coerceIn(0f, 1f)
			drawRect(
				color = if (index < levels.size * 0.68f) FlightBlue else FlightOrange,
				topLeft = Offset(index * barWidth + 1f, size.height * (1f - level)),
				size = Size((barWidth - 2f).coerceAtLeast(1f), size.height * level)
			)
		}
	}
}

@Composable
private fun CompactToggleRow(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
	Row(
		Modifier.fillMaxWidth().clickable { onChecked(!checked) }.padding(horizontal = 10.dp, vertical = 5.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(title, color = FlightText, fontSize = 10.sp, modifier = Modifier.weight(1f))
		Box(
			Modifier.height(25.dp).width(42.dp).background(if (checked) FlightGreen else Color.Transparent)
				.border(1.dp, if (checked) FlightGreen else FlightLine),
			contentAlignment = Alignment.Center
		) {
			Text(
				if (checked) stringResource(R.string.flight_mode_yes_short).uppercase()
				else stringResource(R.string.flight_mode_no_short).uppercase(),
				color = if (checked) Color.Black else FlightMuted,
				fontSize = 12.sp,
				fontWeight = FontWeight.Bold
			)
		}
	}
}

@Composable
private fun SourceToggle(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
	SwitchSettingRow(title, checked, onChecked)
}

private fun routeTitle(state: FlightUiState): String {
	return FlightJourneyNaming.updated(state.journeyName, state.plan, state.plan).takeIf { it.isNotBlank() }
		?: state.trip?.name
		?: state.plan.stops.joinToString(" → ") { it.name }
}

@Composable
private fun windowPlacementText(placement: FlightWindowPlacement): String {
	val side = if (placement.side == FlightCabinSide.LEFT) {
		stringResource(R.string.flight_mode_side_left_short)
	} else {
		stringResource(R.string.flight_mode_side_right_short)
	}
	val longitudinal = when {
		abs(placement.forwardOffsetMeters) < 0.005f -> stringResource(R.string.flight_mode_window_aligned)
		placement.forwardOffsetMeters > 0f -> stringResource(R.string.flight_mode_window_ahead, placement.forwardOffsetMeters * 100f)
		else -> stringResource(R.string.flight_mode_window_behind, -placement.forwardOffsetMeters * 100f)
	}
	val vertical = when {
		abs(placement.verticalOffsetMeters) < 0.005f -> stringResource(R.string.flight_mode_window_eye_level)
		placement.verticalOffsetMeters > 0f -> stringResource(R.string.flight_mode_window_above, placement.verticalOffsetMeters * 100f)
		else -> stringResource(R.string.flight_mode_window_below, -placement.verticalOffsetMeters * 100f)
	}
	return "$side · $longitudinal · $vertical"
}

private fun terrainStatusText(status: FlightTerrainStatus): String = when (status.phase) {
	FlightTerrainPhase.IDLE -> "Pas encore préchargé"
	FlightTerrainPhase.PLANNING -> "Calcul des tuiles nécessaires…"
	FlightTerrainPhase.DOWNLOADING -> buildString {
		status.message?.takeIf { it.isNotBlank() }?.let { append("$it · ") }
		if (status.coarseRequestedTiles > 0) {
			append("base ${status.coarseAvailableTiles}/${status.coarseRequestedTiles}")
			val refinedRequested = (status.requestedTiles - status.coarseRequestedTiles).coerceAtLeast(0)
			if (refinedRequested > 0) {
				val refinedAvailable = (status.availableTiles - status.coarseAvailableTiles).coerceAtLeast(0)
				append(" · fin $refinedAvailable/$refinedRequested")
			}
		} else {
			append("${status.availableTiles}/${status.requestedTiles} tuiles")
		}
		if (status.satelliteTiles > 0) append(" · satellite ${status.satelliteTiles}")
		if (status.satelliteFailedTiles > 0) append(" · ${status.satelliteFailedTiles} satellite manquantes")
		status.zoom?.let { append(" · z$it") }
		if (status.bytesDownloaded > 0L) append(" · ${formatDataSize(status.bytesDownloaded)}")
	}
	FlightTerrainPhase.BUILDING -> status.message ?: "Construction du maillage GPU…"
	FlightTerrainPhase.PAUSED -> status.message ?: "En pause"
	FlightTerrainPhase.READY -> status.message ?: "Relief disponible hors ligne"
	FlightTerrainPhase.ERROR -> status.message ?: "Relief indisponible"
}

private data class FlightTerrainTileAtPosition(
	val label: String,
	val tileId: TerrainTileId,
	val widthKm: Double,
	val heightKm: Double,
	val mesh: FlightTerrainMesh?
)

/**
 * Reports the exact terrain squares that cover the aircraft. This deliberately uses the
 * meshes present in the scene rather than the requested settings: it exposes a failed or
 * still-missing refinement instead of claiming that z12 is visible merely because z12 was
 * selected in the UI.
 */
private fun terrainTilesAtPosition(
	scene: FlightTerrainScene?,
	sample: FlightSample?
): List<FlightTerrainTileAtPosition> {
	if (scene == null) return emptyList()
	val latitude = sample?.latitude ?: scene.centerLatitude
	val longitude = sample?.longitude ?: scene.centerLongitude
	val zooms = listOf(scene.terrainFineZoom, scene.terrainMiddleZoom, scene.zoom)
		.distinct()
		.sortedDescending()
	return zooms.map { zoom ->
		val tileCount = 1 shl zoom
		val tileId = TerrainTileId(
			zoom = zoom,
			x = Math.floorMod(floor(FlightTerrainTilePlanner.longitudeToTileX(longitude, zoom)).toInt(), tileCount),
			y = floor(FlightTerrainTilePlanner.latitudeToTileY(latitude, zoom)).toInt().coerceIn(0, tileCount - 1)
		)
		val north = FlightTerrainTilePlanner.tileYToLatitude(tileId.y.toDouble(), zoom)
		val south = FlightTerrainTilePlanner.tileYToLatitude(tileId.y + 1.0, zoom)
		val west = FlightTerrainTilePlanner.tileXToLongitude(tileId.x.toDouble(), zoom)
		val east = FlightTerrainTilePlanner.tileXToLongitude(tileId.x + 1.0, zoom)
		val middleLatitude = (north + south) * 0.5
		val middleLongitude = (west + east) * 0.5
		val widthKm = FlightTerrainTilePlanner.distanceKm(middleLatitude, west, middleLatitude, east)
		val heightKm = FlightTerrainTilePlanner.distanceKm(north, middleLongitude, south, middleLongitude)
		val label = buildString {
			if (zoom == scene.terrainFineZoom) append("FIN")
			if (zoom == scene.terrainMiddleZoom) {
				if (isNotEmpty()) append('+')
				append("MOYEN")
			}
			if (zoom == scene.zoom) {
				if (isNotEmpty()) append('+')
				append("BASE")
			}
		}
		FlightTerrainTileAtPosition(
			label = label.ifEmpty { "z$zoom" },
			tileId = tileId,
			widthKm = widthKm,
			heightKm = heightKm,
			mesh = scene.meshes
				.filter { it.tileId == tileId }
				.maxByOrNull { it.refinementLevel }
		)
	}
}

private fun terrainCurrentTileSummary(scene: FlightTerrainScene?, sample: FlightSample?): String {
	if (scene == null) return "TUILE SOUS AVION · scène absente"
	val layers = terrainTilesAtPosition(scene, sample)
	val visible = layers.firstOrNull { it.mesh != null }
		?: return "TUILE SOUS AVION · aucune couche rendue · toucher pour détails"
	val mesh = visible.mesh ?: return "TUILE SOUS AVION · aucune couche rendue"
	val terrain = when {
		!mesh.terrainAvailable -> "MNT MANQUANT → PLAN 0 m"
		mesh.maximumElevationMeters - mesh.minimumElevationMeters < 1f -> "MNT CHARGÉ, QUASI PLAT"
		else -> "MNT CHARGÉ"
	}
	return "TUILE SOUS AVION · ${visible.label} z${visible.tileId.zoom} " +
		"${"%.1f".format(Locale.US, visible.widthKm)}×${"%.1f".format(Locale.US, visible.heightKm)} km · " +
		"$terrain · grille ${mesh.gridQuads}×${mesh.gridQuads} · toucher pour détails"
}

private fun terrainCurrentTileDetails(scene: FlightTerrainScene?, sample: FlightSample?): String {
	if (scene == null) return "DIAGNOSTIC TUILE\nScène absente"
	val latitude = sample?.latitude ?: scene.centerLatitude
	val longitude = sample?.longitude ?: scene.centerLongitude
	val layers = terrainTilesAtPosition(scene, sample)
	return buildString {
		append("DIAGNOSTIC SOUS L’AVION · ")
		append("%.5f, %.5f".format(Locale.US, latitude, longitude))
		layers.forEach { layer ->
			append('\n').append(layer.label).append(" z").append(layer.tileId.zoom)
			append('/').append(layer.tileId.x).append('/').append(layer.tileId.y)
			append(" · ")
			append("%.1f×%.1f km".format(Locale.US, layer.widthKm, layer.heightKm))
			val mesh = layer.mesh
			if (mesh == null) {
				append(" · ABSENTE DE LA SCÈNE")
				return@forEach
			}
			if (!mesh.terrainAvailable) {
				append(" · MNT MANQUANT → CARRÉ DE SECOURS PLAT À 0 m")
			} else {
				val sourceSpacing = layer.widthKm * 1_000.0 / mesh.sourceWidthPixels.coerceAtLeast(1)
				val meshSpacing = layer.widthKm * 1_000.0 / mesh.gridQuads.coerceAtLeast(1)
				append(" · MNT ").append(mesh.sourceWidthPixels).append('×').append(mesh.sourceHeightPixels)
				append(" ≈").append(sourceSpacing.roundToInt()).append(" m/mesure")
				append(" · grille ").append(mesh.gridQuads).append('×').append(mesh.gridQuads)
				append(" ≈").append(meshSpacing.roundToInt()).append(" m/sommet")
				append(" · alt ").append(mesh.minimumElevationMeters.roundToInt())
				append("…").append(mesh.maximumElevationMeters.roundToInt()).append(" m")
				if (mesh.maximumElevationMeters - mesh.minimumElevationMeters < 1f) append(" (PLAT)")
				if (mesh.edgeMorphMask != 0) {
					append(" · raccord ").append(Integer.bitCount(mesh.edgeMorphMask))
					append(" bord(s) vers z").append(mesh.boundarySourceZoom)
				}
			}
			append(" · satellite ").append(terrainTextureTierLabel(mesh.satelliteTextureTier))
			val texturePixels = terrainTextureTierPixels(mesh.satelliteTextureTier)
			if (texturePixels > 0) {
				append(' ').append(texturePixels).append('×').append(texturePixels)
				append(" px (source z").append(scene.zoom + terrainTextureTierZoomDelta(mesh.satelliteTextureTier)).append(')')
			}
			append(if (mesh.satelliteTexturePath != null || mesh.standardSatelliteTexturePath != null) " prêt" else " absent")
		}
		append("\nSCÈNE base z").append(scene.zoom)
		append(" · rayon ").append(scene.radiusKm).append(" km")
		append(" · relief ").append(scene.loadedTiles).append(" chargé(s), ")
		append(scene.missingTiles).append(" manquant(s)")
	}
}

private fun terrainCurrentTileHasWarning(scene: FlightTerrainScene?, sample: FlightSample?): Boolean {
	if (scene == null) return false
	val layers = terrainTilesAtPosition(scene, sample)
	val finestExpected = layers.firstOrNull()
	return finestExpected?.mesh == null || layers.any { it.mesh?.terrainAvailable == false }
}

private fun terrainTextureTierLabel(tier: FlightTerrainTextureTier): String = when (tier) {
	FlightTerrainTextureTier.OVERVIEW -> "Aperçu"
	FlightTerrainTextureTier.STANDARD -> "Standard"
	FlightTerrainTextureTier.HIGH -> "Haute"
	FlightTerrainTextureTier.ULTRA -> "Ultra"
	FlightTerrainTextureTier.ULTRA_PLUS -> "Ultra+"
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS -> "Ultra++"
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS_PLUS -> "Ultra+++"
}

private fun terrainTextureTierPixels(tier: FlightTerrainTextureTier): Int = when (tier) {
	FlightTerrainTextureTier.OVERVIEW -> 0
	FlightTerrainTextureTier.STANDARD -> 256
	FlightTerrainTextureTier.HIGH -> 512
	FlightTerrainTextureTier.ULTRA -> 1_024
	FlightTerrainTextureTier.ULTRA_PLUS -> 2_048
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS -> 4_096
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS_PLUS -> 8_192
}

private fun terrainTextureTierZoomDelta(tier: FlightTerrainTextureTier): Int = when (tier) {
	FlightTerrainTextureTier.OVERVIEW,
	FlightTerrainTextureTier.STANDARD -> 0
	FlightTerrainTextureTier.HIGH -> 1
	FlightTerrainTextureTier.ULTRA -> 2
	FlightTerrainTextureTier.ULTRA_PLUS -> 3
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS -> 4
	FlightTerrainTextureTier.ULTRA_PLUS_PLUS_PLUS -> 5
}

private fun terrainRuntimeStatusText(
	status: FlightTerrainStatus,
	renderStats: FlightTerrainRenderStats
): String = buildString {
	status.message?.takeIf { it.isNotBlank() }?.let { append(it).append('\n') }
	val refinedAvailable = (status.availableTiles - status.coarseAvailableTiles).coerceAtLeast(0)
	val refinedRequested = (status.requestedTiles - status.coarseRequestedTiles).coerceAtLeast(0)
	append("z${status.zoom ?: "?"} · MNT grossier ${status.coarseAvailableTiles}/${status.coarseRequestedTiles}")
	append(" · MNT fin $refinedAvailable/$refinedRequested")
	if (status.failedTiles > 0) append(" · ÉCHECS MNT ${status.failedTiles}")
	if (status.satelliteFailedTiles > 0) append(" · échecs satellite ${status.satelliteFailedTiles}")
	append(" · ").append(terrainTierDetails(status)).append('\n')
	append("relief RAM ${status.decodedTerrainCacheTiles}/${formatDataSize(status.decodedTerrainCacheBytes)}")
	append(" (hits ${status.memoryCacheHits})")
	append(" · géométrie CPU ${status.geometryCacheTiles}/${formatDataSize(status.geometryCacheBytes)}")
	append(" · hits disque ${status.diskCacheHits}")
	append(" · réseau ${status.networkRequests}")
	if (status.bytesPerSecond > 0L) append(" · ${formatDataSize(status.bytesPerSecond)}/s")
	if (status.bytesDownloaded > 0L) append(" · Σ${formatDataSize(status.bytesDownloaded)}")
	append('\n')
	append("maillage GPU visible ${renderStats.visibleMeshes} · gardé ${renderStats.cachedGeometryTiles}")
	append(" · textures GPU ${renderStats.cachedTextures}")
	append(" · attente ${renderStats.queuedTextureUploads + status.textureQueue}")
	if (renderStats.geometryBytes > 0L) append(" · géométrie ${formatDataSize(renderStats.geometryBytes)}")
	if (renderStats.textureBytes > 0L) append(" · textures ${formatDataSize(renderStats.textureBytes)}")
	val actualGpuBytes = renderStats.geometryBytes + renderStats.textureBytes
	if (status.estimatedVisibleGpuBytes > actualGpuBytes) {
		append(" · cible ${formatDataSize(status.estimatedVisibleGpuBytes)}")
	}
}

private fun terrainTierDetails(status: FlightTerrainStatus): String =
	"Aperçu ${status.overviewTextureTiles} · Standard ${status.standardTextureTiles} · " +
		"Haute ${status.highTextureTiles} · Ultra ${status.ultraTextureTiles} · Ultra+ ${status.ultraPlusTextureTiles} · " +
		"Ultra++ ${status.ultraPlusPlusTextureTiles} · Ultra+++ ${status.ultraPlusPlusPlusTextureTiles}"

private fun formatDataSize(bytes: Long): String = when {
	bytes >= 1_048_576L -> "%.1f Mio".format(bytes / 1_048_576.0)
	bytes >= 1_024L -> "%.0f Kio".format(bytes / 1_024.0)
	else -> "$bytes o"
}

private fun formatClock(timestampMillis: Long): String =
	SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

private fun formatDateTime(timestampMillis: Long): String =
	SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date(timestampMillis))

private fun formatVirtualPoint(zeroBasedPosition: Double): String =
	String.format(Locale.US, "%.2f", zeroBasedPosition + 1.0)

private fun formatDuration(durationMillis: Long): String {
	val totalSeconds = durationMillis / 1_000L
	val hours = totalSeconds / 3_600L
	val minutes = totalSeconds % 3_600L / 60L
	val seconds = totalSeconds % 60L
	return when {
		hours > 0L -> "%d h %02d min".format(hours, minutes)
		minutes > 0L -> "%d min %02d s".format(minutes, seconds)
		else -> "$seconds s"
	}
}

private fun normalizeDegrees(value: Float): Float {
	val normalized = value % 360f
	return if (normalized < 0f) normalized + 360f else normalized
}

@Preview(name = "Flight prepare Pixel 8", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun PreviewPrepare() {
	FlightModePreview(FlightUiState())
}

@Preview(name = "Flight cockpit Pixel 8", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun PreviewCockpit() {
	FlightModePreview(
		FlightUiState(
			page = FlightPage.MAP,
			sessionMode = FlightSessionMode.LIVE,
			snapshot = FlightSnapshot(
				FlightSample(0, 0, System.currentTimeMillis(), 47.2, 12.1, 10_650.0, 248f, 128f, 7f, satellitesUsed = 18, satellitesFound = 31),
				0.38f
			)
		)
	)
}

@Preview(name = "Flight window Pixel 8", widthDp = 412, heightDp = 915, showBackground = true)
@Composable
private fun PreviewWindow() {
	FlightModePreview(
		FlightUiState(
			page = FlightPage.WINDOW,
			sessionMode = FlightSessionMode.LIVE,
			windowPlacement = FlightWindowPlacement(forwardOffsetMeters = 0.45f, verticalOffsetMeters = 0.12f)
		)
	)
}

@Composable
private fun FlightModePreview(state: FlightUiState) {
	FlightModeScreen(
		state = state,
		onClose = {}, onPageChange = {}, onImportTrip = {}, onSelectInternalTrack = {}, onStartLive = {},
		onUpdateStop = { _, _ -> }, onSelectCity = { _, _ -> }, onDismissCitySuggestions = {},
		onAddStop = {}, onRemoveStop = {}, onUpdatePlan = {},
		onSeekReplay = {}, onSetReplayTimelineWindowFraction = {}, onToggleReplay = {}, onAdvanceReplay = {}, onMapState = { _, _, _, _ -> },
		onSetWindowAltitudeOverride = {}, onMoveWindow = { _, _ -> }, onSaveWindowPlacement = {}, onSetWindowSide = {},
		onMoveWindowLook = { _, _ -> }, onRecenterWindowLook = {}, onSetWindowZoom = {}, onChangeWindowZoom = {}, onSetCabinTransparent = {}, onSetCabinHidden = {},
		onRetryTerrain = {}, onTerrainRendererError = {}, onTerrainRenderStats = {}, onSetMapFollowing = {}, onShowTrackPoints = {},
		onMarkFlightStart = {}, onMarkFlightEnd = {}, onCancelFlightStart = {}, onRemoveFlightSpan = {},
		onSetSatelliteQuality = {},
		onSetTerrainFineZoom = {},
		onSetTerrainMiddleZoom = {},
		onSetSatelliteQualityOverlay = {},
		onSetRecordingPolicy = {}, onSetPhotoSources = { _, _, _, _ -> },
		onPhotoAction = {}, onValidatePhotos = {}, onDiscardPhotos = {}, onSelectPhoto = {},
		onAssociatePhotoAutomatically = {}, onAssociatePhotoAtCurrentReplay = {},
		onClearPhotoAssociation = {}, onRotatePhoto = { _, _ -> },
	onSetPhotoImageAdjustments = { _, _ -> }, onSetPhotoCalibration = { _, _ -> }, onPreparePhotoCalibration = {}, onRequestPointingTerrain = { _, _ -> }, onOpenPhotoOnMap = {}, onOpenPhotoInWindow = {},
		onSetWindowPhotoOpacity = {}, onSetWindowGestureTarget = {},
		onTransformWindowPhoto = { _, _, _ -> }, onTransformLinkedWindowView = { _, _, _, _ -> },
		onInitializeWindowPhotoViewport = { _, _ -> },
		onResetWindowPhotoTransform = {}, onClearWindowPhotoOverlay = {},
		onUpdateJourneyName = {}, onSaveJourney = {}, onExportJourney = {}, onOpenJourney = {},
		onOpenDuplicateJourney = {}, onContinueDuplicateImport = {}, onDismissDuplicateImport = {}
	)
}
