package net.osmand.plus.plugins.flightmode

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlin.math.*
import kotlinx.coroutines.*
import net.osmand.plus.OsmandApplication
import net.osmand.plus.R
import net.osmand.util.PhotoCalibrationInput
import net.osmand.util.PhotoCalibrationInput.Action

private enum class PhotoAssociationAction {
    AUTOMATIC,
    HERE,
    REMOVE,
}

/** All calibration exploration is local to this modal; the journal replay cursor is untouched. */
@Composable
internal fun FlightPhotoEditor(
    photo: FlightPhotoAttachment,
    state: FlightUiState,
    onClose: () -> Unit,
    onSave: (FlightPhotoCalibration) -> Unit,
    onAutoAssociate: () -> Unit,
    onAssociateHere: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenWindow: () -> Unit,
    onOpenMap: () -> Unit,
    onClearAssociation: () -> Unit,
    onSetImageAdjustments: (FlightPhotoImageAdjustments) -> Unit,
    startInPointingMode: Boolean = false,
    onRequestPointingTerrain: (Double, Double) -> Unit = { _, _ -> },
    onRetryTerrain: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember {
        FlightTerrainRepository(context.applicationContext as OsmandApplication)
    }
    DisposableEffect(repository) { onDispose { repository.close() } }
    var data by remember(photo.id) { mutableStateOf(photo.calibration) }
    var selected by remember(photo.id) { mutableStateOf(-1) }
    val pointListState = key(photo.id) { rememberLazyListState() }
    var action by remember(photo.id) { mutableStateOf(Action.EXPLORE) }
    var clearAllConfirmation by remember(photo.id) { mutableStateOf(false) }
    var associationAction by remember(photo.id) { mutableStateOf<PhotoAssociationAction?>(null) }
    var tab by remember(photo.id) { mutableStateOf(if (startInPointingMode) 6 else 0) }
    val pointing = remember(photo.id) { FlightPointingState() }
    SideEffect { pointing.selection.onGroundNeeded = onRequestPointingTerrain }
    var pointingRotation by remember(photo.id) { mutableFloatStateOf(0f) }
    DisposableEffect(pointing) { onDispose { pointing.resetFrame() } }
    var status by remember(photo.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var solveJob by remember { mutableStateOf<Job?>(null) }
    var guidanceEnabled by rememberSaveable(photo.id) { mutableStateOf(false) }
    var guidance by remember(photo.id) { mutableStateOf<FlightPhotoFitGuidance?>(null) }
    var guidanceBusy by remember(photo.id) { mutableStateOf(false) }
    var guidanceError by remember(photo.id) { mutableStateOf(false) }
    var guidanceRevision by remember(photo.id) { mutableLongStateOf(0L) }
    var editorVisible by remember { mutableStateOf(true) }
    FlightVisibilityEffect(repository) { visible ->
        repository.setSceneWorkEnabled(visible)
        editorVisible = visible
        if (!visible) solveJob?.cancel()
    }
    var solveProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showDiagnostics by remember(photo.id) { mutableStateOf(false) }
    var showCalculationInfo by remember(photo.id) { mutableStateOf(false) }
    var satellite by remember { mutableStateOf(true) }
    var opacity by remember { mutableStateOf(data.editorView.opacity) }
    var cameraMode by remember { mutableStateOf(data.editorView.mode) }
    var yaw by remember { mutableStateOf(data.editorView.yaw) }
    var pitch by remember { mutableStateOf(data.editorView.pitch) }
    var zoom by remember { mutableStateOf(data.editorView.zoom) }
    var showOriginal by remember(photo.id) { mutableStateOf(false) }
    var depthRetry by remember(photo.id) { mutableStateOf(0) }
    LaunchedEffect(photo.id, selected) {
        if (selected in data.points.indices) pointListState.animateScrollToItem(selected)
    }
    // A confirmation must not silently apply to a different replay position.
    LaunchedEffect(state.replayProgress, photo.matchedSamplePosition) {
        if (associationAction != null) {
            associationAction = null
            status = context.getString(R.string.flight_cal_association_target_changed)
        }
    }
    // Separate, stable viewports: editing a pair never replaces either canvas or its camera.
    val photoView = remember(context, photo.id) { FlightPhotoLandmarkView(context) }
    val mapView = remember(context, photo.id) { FlightPhotoLandmarkView(context) }
    val comparisonView = remember(context, photo.id) { FlightPhotoLandmarkView(context) }
    DisposableEffect(photoView, mapView, comparisonView) {
        onDispose {
            photoView.release()
            mapView.release()
            comparisonView.release()
        }
    }
    var imageLoading by remember(photo.localPath) { mutableStateOf(true) }
    val bitmap by
        produceState<android.graphics.Bitmap?>(null, photo.localPath) {
            value =
                withContext(Dispatchers.IO) {
                    runCatching { decodePhotoPreview(File(photo.localPath)) }.getOrNull()
                }
            imageLoading = false
        }
    val processingPhoto = photo.copy(calibration = data)
    val effectiveAdjustments = processingPhoto.effectiveImageAdjustments()
    val corrected = rememberDehazedPhoto(bitmap, effectiveAdjustments)
    val depthBusy =
        rememberPhotoDepthGuidance(
            processingPhoto,
            state.terrainScene,
            depthRetry,
            onSetImageAdjustments,
        )
    fun save(next: FlightPhotoCalibration) {
        solveJob?.cancel()
        busy = false
        data = next
        onSave(next)
    }
    fun placePoint(mode: Int, update: (FlightPhotoControlPoint) -> FlightPhotoControlPoint) {
        if (tab != 0 || mode !in 0..1) return
        val edited = PhotoCalibrationInput.placementIndex(action, selected, data.points.size)
        if (edited < 0) return
        val next =
            data.copy(
                points =
                    data.points.mapIndexed { i, point ->
                        if (i == edited) update(point) else point
                    },
                fit = null,
            )
        save(next)
        selected = edited
    }
    fun changeTab(next: Int) {
        action = Action.EXPLORE
        tab = next
    }
    LaunchedEffect(bitmap) {
        bitmap?.let { b ->
            if (data.imageWidth != b.width || data.imageHeight != b.height)
                save(
                    data.copy(
                        imageWidth = b.width,
                        imageHeight = b.height,
                        fit = null,
                        verticalFov =
                            if (data.imageWidth == 0)
                                photo.cameraVerticalFieldOfViewDegrees?.toDouble()
                                    ?: data.verticalFov
                            else data.verticalFov,
                    )
                )
        }
    }
    val sample = FlightSampleInterpolator.sampleAt(state.trip, photo.matchedSamplePosition)
    val associationHerePosition =
        state.recordedPhotoPositionAtCursor()?.let(FlightSampleInterpolator::quantizePosition)
    val reference =
        sample?.let { s ->
            val existing = photo.windowAlignment?.spatialPose
            (existing
                    ?: FlightPhotoSpatialPose(
                        photo.matchedSamplePosition ?: 0.0,
                        s.timestampMillis,
                        s.latitude,
                        s.longitude,
                        s.altitudeMeters?.toFloat(),
                        s.bearingDegrees ?: 0f,
                        (s.bearingDegrees ?: 0f) - 90f,
                        -20f,
                        photo.cameraVerticalFieldOfViewDegrees ?: 60f,
                    ))
                .copy(
                    // The recorded position remains the track association, never a previous fit.
                    eyeLatitude = s.latitude,
                    eyeLongitude = s.longitude,
                    eyeAltitudeMeters = s.altitudeMeters?.toFloat(),
                    referenceAspectRatio =
                        if (data.imageHeight > 0) data.imageWidth.toFloat() / data.imageHeight
                        else 1f,
                )
        }
    val estimate =
        data.fit?.let { f ->
            reference?.let {
                f.pose(it, data.imageWidth.toFloat() / data.imageHeight.coerceAtLeast(1))
            }
        }
    val fittedGuidance =
        remember(
            data.fit,
            reference,
            data.imageWidth,
            data.imageHeight,
            data.fitFocal,
            data.verticalFov,
        ) {
            data.fit?.let { fit -> reference?.let { FlightPhotoFitGuidance(data, it, fit) } }
        }
    val activeGuidance = fittedGuidance ?: guidance?.takeIf { it.compatible(data, reference) }
    LaunchedEffect(
        guidanceEnabled,
        tab,
        editorVisible,
        busy,
        data.points,
        data.fit,
        data.imageWidth,
        data.imageHeight,
        data.fitFocal,
        data.verticalFov,
        reference,
    ) {
        val revision = ++guidanceRevision
        guidanceBusy = false
        guidanceError = false
        if (fittedGuidance != null) guidance = fittedGuidance
        if (!guidanceEnabled || tab != 0 || !editorVisible || busy || data.fit != null)
            return@LaunchedEffect
        val previous = activeGuidance ?: return@LaunchedEffect
        val submitted = data
        delay(160)
        guidanceBusy = true
        try {
            val next = previous.refine(submitted, repository::calibrationElevation)
            ensureActive()
            if (revision == guidanceRevision) guidance = next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (revision == guidanceRevision) guidanceError = true
        } finally {
            if (revision == guidanceRevision) guidanceBusy = false
        }
    }
    val guidanceArrows =
        remember(guidanceEnabled, tab, data.points, activeGuidance, guidanceError) {
            if (guidanceEnabled && tab == 0 && !guidanceError)
                activeGuidance?.arrows(data).orEmpty()
            else emptyList()
        }
    val currentOnSave by rememberUpdatedState(onSave)
    val currentData by rememberUpdatedState(data)
    val currentReference by rememberUpdatedState(reference)
    val pointingChoice = processingPhoto.photoProjection()
    val pointingProjection = pointingChoice?.projection
    val pointingTerrain = rememberTerrainPicker(state.terrainScene.takeIf { tab == 6 })
    val photoPicker =
        remember(pointingProjection, pointingTerrain) {
            if (pointingProjection != null && pointingTerrain != null)
                FlightPhotoPicker(pointingProjection, pointingTerrain)
            else null
        }
    val selection by pointing.selection.state.collectAsState()
    LaunchedEffect(tab, pointingTerrain, pointingProjection) {
        if (tab != 6) pointing.selection.reset()
        else
            pointing.selection.update(
                scope,
                pointingTerrain?.let { terrain ->
                    pointingProjection?.let { FlightPointingContext(terrain, photo = it) }
                },
                preparing = state.terrainScene?.meshes?.any { it.terrainAvailable } == true,
            )
    }
    val pointingPoints = listOfNotNull(selection.point)
    val pointingMarkers by
        produceState<List<FlightPhotoPickedMarker>>(emptyList(), photoPicker, pointingPoints) {
            value = emptyList()
            if (photoPicker != null)
                value =
                    runInterruptible(Dispatchers.Default) {
                        pointingPoints.map(photoPicker::project)
                    }
        }
    LaunchedEffect(cameraMode, yaw, pitch, zoom, opacity) {
        val settings = FlightPhotoEditorView(cameraMode, yaw, pitch, zoom, opacity)
        if (data.editorView != settings) {
            data = data.copy(editorView = settings)
            currentOnSave(data)
        }
    }
    val ready =
        data.points.count {
            it.x != null && it.y != null && it.latitude != null && it.longitude != null
        }
    val readiness =
        PhotoCalibrationInput.readiness(
            bitmap != null && data.imageWidth > 0 && data.imageHeight > 0,
            reference != null,
            reference?.eyeAltitudeMeters?.isFinite() == true,
            ready,
        )
    val canCalculate = readiness == PhotoCalibrationInput.Readiness.READY
    if (clearAllConfirmation)
        AlertDialog(
            onDismissRequest = { clearAllConfirmation = false },
            title = { Text(stringResource(R.string.flight_cal_delete_all)) },
            text = { Text(stringResource(R.string.flight_cal_delete_all_confirmation)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        save(data.copy(points = emptyList(), fit = null))
                        selected = -1
                        action = Action.EXPLORE
                        clearAllConfirmation = false
                    }
                ) {
                    Text(stringResource(R.string.flight_cal_confirm_change))
                }
            },
            dismissButton = {
                TextButton(onClick = { clearAllConfirmation = false }) {
                    Text(stringResource(R.string.shared_string_cancel))
                }
            },
        )
    @Composable
    fun CalculationActions(compact: Boolean = false) {
        Row(
            if (compact) Modifier else Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!compact) {
                Checkbox(
                    data.fitFocal,
                    { save(data.copy(fitFocal = it, fit = null)) },
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    stringResource(R.string.flight_cal_fit_focal),
                    fontSize = 10.sp,
                    color = Color.LightGray,
                    modifier = Modifier.weight(1f),
                )
            }
            EditorAction(
                if (busy) stringResource(R.string.flight_cal_cancel)
                else if (compact) stringResource(R.string.flight_cal_solve_compact, ready)
                else stringResource(R.string.flight_cal_solve, ready),
                {
                    if (busy) {
                        solveJob?.cancel()
                        busy = false
                    } else if (canCalculate && reference != null) {
                        val submitted = data
                        busy = true
                        status = ""
                        solveProgress = null
                        solveJob =
                            scope.launch {
                                try {
                                    val result =
                                        solveFlightPhotoCalibration(
                                            submitted,
                                            reference,
                                            repository,
                                            onProgress = { completed, total ->
                                                solveProgress = completed to total
                                            },
                                        )
                                    if (
                                        currentData.points == submitted.points &&
                                            currentReference == reference &&
                                            currentData.fitFocal == submitted.fitFocal &&
                                            currentData.verticalFov == submitted.verticalFov
                                    ) {
                                        data =
                                            result.copy(
                                                editorView = currentData.editorView,
                                                pickerRotation = currentData.pickerRotation,
                                            )
                                        currentOnSave(data)
                                        changeTab(2)
                                        showDiagnostics = true
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    status =
                                        context.getString(
                                            R.string.flight_cal_failed,
                                            e.message ?: e.javaClass.simpleName,
                                        )
                                } finally {
                                    if (solveJob == currentCoroutineContext()[Job]) busy = false
                                }
                            }
                    }
                },
                enabled = busy || canCalculate,
            )
            if (compact && (status.isNotBlank() || !canCalculate))
                EditorAction(
                    stringResource(R.string.flight_cal_info_compact),
                    { showCalculationInfo = true },
                )
        }
        if (busy && !compact) {
            Text(
                solveProgress?.let { (completed, total) ->
                    stringResource(R.string.flight_cal_diagnostics_progress, completed, total)
                } ?: stringResource(R.string.flight_cal_diagnostics_altitudes),
                color = Color.LightGray,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
    Dialog(
        onDismissRequest = {
            val previous = PhotoCalibrationInput.backTab(tab)
            if (previous < 0) onClose() else changeTab(previous)
        },
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize()
                .background(Color(0xFF0A0F13))
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    photo.fileName,
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                EditorAction(
                    stringResource(R.string.flight_photo_pointing_tab),
                    { changeTab(6) },
                    selected = tab == 6,
                )
                EditorAction(stringResource(R.string.flight_mode_close), onClose)
            }
            if (tab == 4) FlightStorageStatusStrip(state, compact = true)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                listOf(
                        0 to R.string.flight_cal_landmarks,
                        5 to R.string.flight_photo_adjust_tab,
                        2 to R.string.flight_cal_compare,
                        3 to R.string.flight_cal_window,
                        4 to R.string.flight_mode_photo_details,
                    )
                    .forEach { (i, res) ->
                        EditorAction(stringResource(res), { changeTab(i) }, tab == i)
                    }
            }
            if (tab == 0) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    EditorAction(
                        stringResource(R.string.flight_cal_explore),
                        { action = Action.EXPLORE },
                        action == Action.EXPLORE,
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_add_pair),
                        {
                            selected = data.points.size
                            save(
                                data.copy(
                                    points = data.points + FlightPhotoControlPoint(),
                                    fit = null,
                                )
                            )
                            action = Action.ADD
                        },
                        selected = action == Action.ADD,
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_place_or_move),
                        { action = Action.MOVE },
                        selected = action == Action.MOVE,
                        enabled = selected in data.points.indices,
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_delete),
                        {
                            save(
                                data.copy(
                                    points = data.points.filterIndexed { i, _ -> i != selected },
                                    fit = null,
                                )
                            )
                            selected = -1
                            action = Action.EXPLORE
                        },
                        enabled = selected in data.points.indices,
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_delete_all),
                        { clearAllConfirmation = true },
                        enabled = data.points.isNotEmpty(),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LazyRow(Modifier.weight(1f), state = pointListState) {
                        itemsIndexed(data.points) { i, p ->
                            EditorAction(
                                stringResource(
                                    R.string.flight_cal_pair_state,
                                    i + 1,
                                    if (p.x != null && p.y != null) "✓" else "·",
                                    if (p.latitude != null && p.longitude != null) "✓" else "·",
                                ),
                                {
                                    selected = i
                                    action = Action.MOVE
                                },
                                selected == i,
                            )
                        }
                    }
                    CalculationActions(compact = true)
                }
            }
            if (tab == 2) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EditorAction(
                        stringResource(R.string.flight_cal_satellite),
                        { satellite = true },
                        satellite,
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_osmand),
                        { satellite = false },
                        !satellite,
                    )
                    EditorAction(stringResource(R.string.flight_cal_fit), { comparisonView.fit() })
                    EditorAction(
                        stringResource(R.string.flight_cal_north),
                        { comparisonView.resetMapNorth() },
                    )
                }
            }
            if (tab == 3) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    listOf(
                            R.string.flight_cal_original,
                            R.string.flight_cal_estimated,
                            R.string.flight_cal_overview,
                        )
                        .forEachIndexed { i, res ->
                            EditorAction(
                                stringResource(res),
                                {
                                    if (i != 0 && estimate == null) return@EditorAction
                                    cameraMode = i
                                    yaw = 0f
                                    pitch = 0f
                                    zoom = 1f
                                },
                                cameraMode == i,
                            )
                        }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                // Keep both panes mounted behind the other tabs to preserve framing and tile work.
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        AndroidView(
                            factory = { photoView },
                            modifier = Modifier.fillMaxSize().clipToBounds(),
                            update = { v ->
                                v.visibility =
                                    if (tab == 0 || tab == 6) android.view.View.VISIBLE
                                    else android.view.View.INVISIBLE
                                v.dragToPlace =
                                    false // A drag always explores; placing is an explicit toolbar
                                // mode + tap.
                                v.pointingMarkers =
                                    if (tab == 6)
                                        pointingMarkers.filter { it.point in pointingPoints }
                                    else emptyList()
                                v.onImagePoint = { x, y ->
                                    if (tab == 6)
                                        pointing.selection.select(
                                            scope,
                                            FlightPointingClick.Photo(x, y, pointingProjection),
                                        )
                                    else placePoint(0) { it.copy(x = x, y = y) }
                                }
                                v.onRotation = {
                                    if (tab == 6) pointingRotation = it
                                    else {
                                        data = data.copy(pickerRotation = it)
                                        currentOnSave(data)
                                    }
                                }
                                v.fitGuidanceArrows = guidanceArrows
                                v.fitGuidanceProvisional = data.fit == null || activeGuidance?.camera?.weak == true
                                v.imageAdjustments = effectiveAdjustments
                                v.update(
                                    corrected.bitmap,
                                    if (tab == 6)
                                        data.copy(
                                            points = emptyList(),
                                            pickerRotation = pointingRotation,
                                        )
                                    else data,
                                    selected,
                                    0,
                                    reference,
                                    estimate,
                                    state.trip,
                                    true,
                                )
                            },
                        )
                        if (tab == 0) {
                            if (guidanceEnabled)
                                Text(
                                    stringResource(
                                        when {
                                            activeGuidance == null ->
                                                R.string.flight_cal_guidance_need_fit
                                            guidanceError ->
                                                R.string.flight_cal_guidance_unavailable
                                            guidanceBusy -> R.string.flight_cal_guidance_updating
                                            data.fit == null -> R.string.flight_cal_guidance_preview
                                            activeGuidance.camera.weak ->
                                                R.string.flight_cal_guidance_weak
                                            else -> R.string.flight_cal_guidance_active
                                        }
                                    ),
                                    color = Color.LightGray,
                                    fontSize = 11.sp,
                                    modifier =
                                        Modifier.align(Alignment.BottomStart)
                                            .padding(start = 8.dp, bottom = 40.dp)
                                            .background(Color(0xBB101820))
                                            .padding(4.dp),
                                )
                        }
                        if (tab == 6) {
                            if (pointingProjection == null) {
                                Column(
                                    Modifier.align(Alignment.BottomStart)
                                        .padding(8.dp)
                                        .widthIn(max = 260.dp)
                                        .background(Color(0xD018252D))
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.flight_photo_pointing_needs_alignment
                                        ),
                                        color = Color.LightGray,
                                        fontSize = 11.sp,
                                    )
                                    EditorAction(
                                        stringResource(R.string.flight_cal_landmarks),
                                        { changeTab(0) },
                                    )
                                }
                            } else {
                                FlightPointingStatus(
                                    selection,
                                    Modifier.align(Alignment.BottomStart).padding(8.dp),
                                    state.terrainStatus,
                                    { onRetryTerrain(); pointing.selection.retry(scope) },
                                )
                            }
                        }
                        if (tab == 0 || tab == 6) {
                            LandmarkPaneBar(
                                R.string.flight_cal_photo_pane,
                                onFit = { photoView.fit() },
                                alignmentLabel =
                                    when {
                                        tab != 6 || pointingChoice == null -> null
                                        pointingChoice.quality == FlightPhotoProjectionQuality.MANUAL ->
                                            R.string.flight_photo_alignment_approximate
                                        else -> R.string.flight_photo_alignment_checked
                                    },
                            ) {
                                if (tab == 0) {
                                    val description = stringResource(R.string.flight_cal_guidance_toggle)
                                    IconToggleButton(
                                        guidanceEnabled,
                                        { guidanceEnabled = it },
                                        modifier = Modifier.size(48.dp)
                                            .background(Color(0xBB101820), CircleShape)
                                            .semantics { contentDescription = description },
                                    ) {
                                        Text(
                                            "↗",
                                            fontSize = 20.sp,
                                            color = if (guidanceEnabled) Color(0xFFFFD54F) else Color.LightGray,
                                        )
                                    }
                                }
                            }
                            if (bitmap == null)
                                Text(
                                    stringResource(
                                        if (imageLoading) R.string.flight_mode_photo_preview_loading
                                        else R.string.flight_mode_photo_preview_unavailable
                                    ),
                                    color = Color.LightGray,
                                    fontSize = 12.sp,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                        AndroidView(
                            factory = { mapView },
                            modifier = Modifier.fillMaxSize().clipToBounds(),
                            update = { v ->
                                v.visibility =
                                    if (tab == 0 || tab == 6) android.view.View.VISIBLE
                                    else android.view.View.INVISIBLE
                                v.mapRotationEnabled = true
                                v.dragToPlace = false
                                v.onMapPoint = { lat, lon ->
                                    if (tab == 6)
                                        pointing.selection.select(
                                            scope,
                                            FlightPointingClick.Map(lat, lon),
                                        )
                                    else
                                        placePoint(1) {
                                            it.copy(
                                                latitude = lat,
                                                longitude = lon,
                                                altitude = null,
                                            )
                                        }
                                }
                                v.onStatus = { status = it }
                                v.pointingMarkers =
                                    if (tab == 6)
                                        pointingPoints.map {
                                            FlightPhotoPickedMarker(it, null, null, 1f)
                                        }
                                    else emptyList()
                                if (tab == 0 || tab == 6)
                                    v.update(
                                        null,
                                        if (tab == 6) data.copy(points = emptyList()) else data,
                                        selected,
                                        1,
                                        reference,
                                        estimate,
                                        state.trip,
                                        true,
                                    )
                            },
                        )
                        if (tab == 0 || tab == 6)
                            LandmarkPaneBar(
                                R.string.flight_cal_map_pane,
                                onFit = { mapView.fit() },
                                onNorth = { mapView.resetMapNorth() },
                            )
                    }
                }
                AndroidView(
                    factory = { comparisonView },
                    modifier = Modifier.fillMaxSize().clipToBounds(),
                    update = { v ->
                        v.visibility =
                            if (tab == 2) android.view.View.VISIBLE else android.view.View.INVISIBLE
                        if (tab == 2) {
                            v.mapRotationEnabled = true
                            v.onStatus = { status = it }
                            v.update(
                                null,
                                data,
                                selected,
                                2,
                                reference,
                                estimate,
                                state.trip,
                                satellite,
                            )
                        }
                    },
                )
                if (tab == 5) {
                    (if (showOriginal) bitmap else corrected.bitmap)?.let { preview ->
                        Image(
                            preview.asImageBitmap(),
                            photo.fileName,
                            modifier =
                                Modifier.fillMaxSize().graphicsLayer {
                                    rotationZ = photo.rotationDegrees
                                },
                            contentScale = ContentScale.Fit,
                            colorFilter =
                                if (showOriginal) null else photoColorFilter(effectiveAdjustments),
                        )
                    }
                        ?: Text(
                            stringResource(
                                if (imageLoading) R.string.flight_mode_photo_preview_loading
                                else R.string.flight_mode_photo_preview_unavailable
                            ),
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.Center),
                        )
                } else if (tab == 4) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        FlightPhotoMetadata(photo, sample, state.trip)
                    }
                } else if (tab == 3 && reference != null && state.terrainScene != null) {
                    val target = if (cameraMode == 1) estimate ?: reference else reference
                    val base =
                        if (cameraMode == 2) overviewPhotoCamera(reference, estimate) else target
                    val camera =
                        base.copy(
                            viewAzimuthDegrees = base.viewAzimuthDegrees + yaw,
                            viewElevationDegrees =
                                (base.viewElevationDegrees + pitch).coerceIn(-89f, 89f),
                            verticalFieldOfViewDegrees =
                                (base.verticalFieldOfViewDegrees / zoom).coerceIn(1f, 170f),
                        )
                    val latestCamera by rememberUpdatedState(camera)
                    val latestBase by rememberUpdatedState(base)
                    val overlayPose = estimate ?: reference
                    val overlayProjection =
                        FlightPhotoProjection(
                            overlayPose,
                            data.imageWidth.toFloat() / data.imageHeight.coerceAtLeast(1),
                            rotation = data.fit?.imageRotationDegrees() ?: photo.rotationDegrees,
                        )
                    val overlayAdjustments =
                        effectiveAdjustments.copy(
                            depthProfile =
                                effectiveAdjustments.depthProfile?.takeIf {
                                    it.signature == overlayProjection.signature()
                                }
                        )
                    FlightTerrainSurface(
                        state.terrainScene,
                        sample,
                        FlightWindowPlacement(),
                        FlightWindowLook(),
                        null,
                        state.plan.shadowsEnabled,
                        state.plan.shadowIntensity,
                        1f,
                        false,
                        0f,
                        0f,
                        FlightSpatialPhotoOverlay(
                            photo.id,
                            photo.localPath,
                            overlayPose,
                            opacity,
                            1f,
                            0f,
                            0f,
                            data.fit?.imageRotationDegrees() ?: photo.rotationDegrees,
                            overlayAdjustments,
                        ),
                        { status = it },
                        {},
                        Modifier.fillMaxSize().pointerInput(Unit) {
                            detectFineFlightTransforms { _, pan, factor, _ ->
                                yaw -=
                                    pan.x / size.width.coerceAtLeast(1) *
                                        latestCamera.verticalFieldOfViewDegrees *
                                        size.width / size.height.coerceAtLeast(1)
                                pitch +=
                                    pan.y / size.height.coerceAtLeast(1) *
                                        latestCamera.verticalFieldOfViewDegrees
                                yaw = ((yaw + 180f) % 360f + 360f) % 360f - 180f
                                pitch =
                                    pitch.coerceIn(
                                        -89f - latestBase.viewElevationDegrees,
                                        89f - latestBase.viewElevationDegrees,
                                    )
                                zoom = (zoom * sqrt(factor)).coerceIn(0.3f, 8f)
                            }
                        },
                        FlightPhotoInspection(camera, reference, estimate, state.trip),
                    )
                } else if (tab == 3)
                    Text(
                        stringResource(R.string.flight_cal_need_scene),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.Center),
                    )
            }
            if (tab == 3) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.flight_cal_opacity),
                        color = Color.LightGray,
                        fontSize = 10.sp,
                    )
                    Slider(
                        value = opacity,
                        onValueChange = { opacity = it },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (tab == 5) {
                // Keep the result visible while adjusting on short screens or with large text.
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    Column(Modifier.heightIn(max = maxHeight / 2).verticalScroll(rememberScrollState())) {
                        FlightPhotoTreatmentControls(
                            processingPhoto,
                            corrected,
                            depthBusy,
                            showOriginal,
                            { showOriginal = it },
                            { depthRetry++ },
                            onOpenWindow,
                            onSetImageAdjustments,
                        )
                        FlightPhotoAdjustmentControls(photo, onSetImageAdjustments)
                    }
                }
            }
            if (tab in 2..4) {
                Text(
                    stringResource(R.string.flight_cal_legend),
                    color = Color.LightGray,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            if (tab in 2..4)
                data.fit?.let { fit ->
                    val horizontal =
                        if (reference != null && estimate != null)
                            FlightTerrainTilePlanner.distanceKm(
                                reference.eyeLatitude,
                                reference.eyeLongitude,
                                estimate.eyeLatitude,
                                estimate.eyeLongitude,
                            ) * 1000
                        else 0.0
                    val vertical =
                        (estimate?.eyeAltitudeMeters ?: 0f) - (reference?.eyeAltitudeMeters ?: 0f)
                    Text(
                        stringResource(R.string.flight_cal_result, horizontal, vertical, fit.rms),
                        color = Color.White,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(
                        stringResource(
                            if (!fit.isReliable()) R.string.flight_cal_weak
                            else R.string.flight_cal_uncertainty
                        ),
                        color = if (!fit.isReliable()) Color(0xFFFFCC66) else Color.LightGray,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    val completeIndices =
                        fit.pointIndices.ifEmpty {
                            data.points.indices.filter {
                                val p = data.points[it]
                                p.x != null &&
                                    p.y != null &&
                                    p.latitude != null &&
                                    p.longitude != null
                            }
                        }
                    Text(
                        fit.errors
                            .mapIndexed { i, e ->
                                "${(completeIndices.getOrNull(i)?:i)+1}: %.1f px".format(e)
                            }
                            .joinToString(" · "),
                        color = Color.LightGray,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp)
                            .heightIn(max = 72.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                    EditorAction(
                        stringResource(R.string.flight_cal_diagnostics_title),
                        { showDiagnostics = true },
                    )
                }
            if (status.isNotBlank() && tab in 2..4)
                Text(
                    status,
                    color = Color(0xFFFFCC66),
                    fontSize = 12.sp,
                    maxLines = 3,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            if (reference == null && tab in 2..4)
                Text(
                    stringResource(R.string.flight_cal_need_association),
                    color = Color(0xFFFFCC66),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            if (tab in 2..4) CalculationActions()
            if (!busy && !canCalculate && tab in 2..4)
                Text(
                    stringResource(
                        when (readiness) {
                            PhotoCalibrationInput.Readiness.IMAGE_MISSING ->
                                R.string.flight_cal_need_image
                            PhotoCalibrationInput.Readiness.ASSOCIATION_MISSING ->
                                R.string.flight_cal_need_association
                            PhotoCalibrationInput.Readiness.ALTITUDE_MISSING ->
                                R.string.flight_cal_need_altitude
                            else -> R.string.flight_cal_need_pairs
                        }
                    ),
                    color = Color.LightGray,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            if (tab in 2..4 && !data.fitFocal) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.flight_cal_fov, data.verticalFov),
                        color = Color.LightGray,
                        fontSize = 10.sp,
                    )
                    Slider(
                        kotlin.math.ln(data.verticalFov.toFloat()),
                        {
                            save(
                                data.copy(verticalFov = kotlin.math.exp(it).toDouble(), fit = null)
                            )
                        },
                        valueRange = 0f..kotlin.math.ln(170f),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (tab == 4)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    EditorAction(
                        photo.timestampMillis?.let {
                            stringResource(
                                R.string.flight_mode_photo_match_at,
                                android.text.format.DateFormat.getTimeFormat(context)
                                    .format(java.util.Date(it)),
                            )
                        } ?: stringResource(R.string.flight_mode_photo_match_automatically),
                        { associationAction = PhotoAssociationAction.AUTOMATIC },
                        enabled = state.trip?.samples?.isNotEmpty() == true,
                    )
                    EditorAction(
                        stringResource(R.string.flight_mode_photo_match_here),
                        { associationAction = PhotoAssociationAction.HERE },
                        enabled = associationHerePosition != null,
                    )
                    EditorAction(
                        stringResource(R.string.flight_mode_photo_open_fullscreen),
                        onOpenPhoto,
                    )
                    EditorAction(
                        stringResource(R.string.flight_mode_photo_open_window),
                        onOpenWindow,
                    )
                    EditorAction(stringResource(R.string.flight_mode_photo_open_map), onOpenMap)
                    EditorAction(
                        stringResource(R.string.flight_mode_photo_unmatch),
                        { associationAction = PhotoAssociationAction.REMOVE },
                        enabled = photo.matchedSamplePosition != null,
                    )
                }
        }
        if (showCalculationInfo)
            AlertDialog(
                onDismissRequest = { showCalculationInfo = false },
                title = { Text(stringResource(R.string.flight_cal_solve_compact, ready)) },
                text = {
                    Column {
                        if (status.isNotBlank()) Text(status)
                        if (!canCalculate)
                            Text(
                                stringResource(
                                    when (readiness) {
                                        PhotoCalibrationInput.Readiness.IMAGE_MISSING ->
                                            R.string.flight_cal_need_image
                                        PhotoCalibrationInput.Readiness.ASSOCIATION_MISSING ->
                                            R.string.flight_cal_need_association
                                        PhotoCalibrationInput.Readiness.ALTITUDE_MISSING ->
                                            R.string.flight_cal_need_altitude
                                        else -> R.string.flight_cal_need_pairs
                                    }
                                )
                            )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCalculationInfo = false }) {
                        Text(stringResource(R.string.flight_mode_close))
                    }
                },
            )
        if (showDiagnostics)
            data.fit?.let { fit ->
                FlightPhotoFitDiagnosticsScreen(
                    fit,
                    data.points.indices.filter { i ->
                        val p = data.points[i]
                        p.x != null && p.y != null && p.latitude != null && p.longitude != null
                    },
                    data.imageWidth,
                    data.imageHeight,
                    onClose = { showDiagnostics = false },
                )
            }
        associationAction?.let { action ->
            AlertDialog(
                onDismissRequest = { associationAction = null },
                title = { Text(stringResource(R.string.flight_cal_confirm_association)) },
                text = {
                    Text(
                        stringResource(
                            when (action) {
                                PhotoAssociationAction.AUTOMATIC -> R.string.flight_cal_confirm_auto
                                PhotoAssociationAction.HERE -> R.string.flight_cal_confirm_here
                                PhotoAssociationAction.REMOVE -> R.string.flight_cal_confirm_remove
                            },
                            photo.fileName,
                            associationHerePosition?.let { "%.2f".format(it + 1) } ?: "—",
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            associationAction = null
                            when (action) {
                                PhotoAssociationAction.AUTOMATIC -> onAutoAssociate()
                                PhotoAssociationAction.HERE -> onAssociateHere()
                                PhotoAssociationAction.REMOVE -> onClearAssociation()
                            }
                        }
                    ) {
                        Text(stringResource(R.string.flight_cal_confirm_change))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { associationAction = null }) {
                        Text(stringResource(R.string.flight_mode_cancel))
                    }
                },
            )
        }
    }
}

/** Small overlaid controls don't consume either pane's half of the available canvas. */
@Composable
private fun BoxScope.LandmarkPaneBar(
    labelResource: Int,
    onFit: () -> Unit,
    onNorth: (() -> Unit)? = null,
    alignmentLabel: Int? = null,
    extraAction: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().align(Alignment.TopStart),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(labelResource),
            color = Color.White,
            fontSize = 10.sp,
            modifier =
                Modifier.background(Color(0xCC0A0F13)).padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Box(Modifier.weight(1f)) {
            if (alignmentLabel != null)
                Text(
                    stringResource(alignmentLabel),
                    color = Color.LightGray,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.background(Color(0xCC0A0F13)).padding(4.dp),
                )
        }
        extraAction()
        Row(Modifier.background(Color(0xCC0A0F13))) {
            if (onNorth != null) EditorAction(stringResource(R.string.flight_cal_north), onNorth)
            EditorAction(stringResource(R.string.flight_cal_fit), onFit)
        }
    }
}

@Composable
private fun EditorAction(
    label: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    Box(
        Modifier.heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .background(if (selected) Color(0xFF234656) else Color.Transparent)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            color =
                if (!enabled) Color(0xFF6D7379)
                else if (selected) Color.White else Color(0xFF74D8FF),
            maxLines = 1,
        )
    }
}

private fun overviewPhotoCamera(
    a: FlightPhotoSpatialPose,
    b: FlightPhotoSpatialPose?,
): FlightPhotoSpatialPose {
    if (b == null) return a
    val coordinates = FlightTerrainCoordinates(a.eyeLatitude, a.eyeLongitude)
    val x =
        coordinates.toLocal(a.eyeLatitude, a.eyeLongitude, (a.eyeAltitudeMeters ?: 0f).toDouble())
    val y =
        coordinates.toLocal(b.eyeLatitude, b.eyeLongitude, (b.eyeAltitudeMeters ?: 0f).toDouble())
    val distance = sqrt(x.indices.sumOf { ((x[it] - y[it]) * (x[it] - y[it])).toDouble() })
    val middle = DoubleArray(3) { (x[it] + y[it]) / 2.0 }
    val radius = max(50.0, distance * 2.5)
    val eye = doubleArrayOf(middle[0], middle[1] + radius * 0.7, middle[2] + radius)
    val geo = coordinates.toGeographic(eye)
    val direction =
        coordinates.vectorFromLocal(
            geo[0],
            geo[1],
            FloatArray(3) { (middle[it] - eye[it]).toFloat() },
        )
    return a.copy(
        eyeLatitude = geo[0],
        eyeLongitude = geo[1],
        eyeAltitudeMeters = geo[2].toFloat(),
        viewAzimuthDegrees =
            Math.toDegrees(atan2(direction[0].toDouble(), -direction[2].toDouble())).toFloat(),
        viewElevationDegrees =
            Math.toDegrees(
                    atan2(
                        direction[1].toDouble(),
                        hypot(direction[0].toDouble(), direction[2].toDouble()),
                    )
                )
                .toFloat(),
        verticalFieldOfViewDegrees = 55f,
    )
}
