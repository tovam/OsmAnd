package net.osmand.plus.plugins.flightmode

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.osmand.plus.R

/** One row per resolution. Download precision is an action, never an inventory filter. */
@Composable
internal fun FlightTileFilesDialog(
    state: FlightUiState,
    onDismiss: () -> Unit,
    onDownload: (FlightOfflineQuote) -> Unit,
    onPause: () -> Unit,
    onPrecision: (Boolean, Int) -> Unit,
) {
    val context = LocalContext.current
    val coverage = state.offlineCoverage
    val rows = coverage?.levels ?: state.offlineQuote?.levelRequirements.orEmpty()
    var scope by rememberSaveable { mutableIntStateOf(0) }
    var source by rememberSaveable { mutableIntStateOf(0) }
    var precisionMenu by remember(scope, source) { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var free by remember { mutableStateOf<Long?>(null) }
    var shared by remember { mutableStateOf<FlightTileCatalog.Summary?>(null) }
    var indexFailed by remember { mutableStateOf(false) }
    // The library can open Files without a route, in which case there is no corridor observer.
    FlightResumedEffect(scope, coverage == null) {
        if (scope != 1 || coverage != null) return@FlightResumedEffect
        indexFailed = false
        try {
            val store = FlightSharedTileStore.get(context)
            store.ensureIndexed()
            while (true) {
                shared = withContext(Dispatchers.IO) { store.catalog.summary() }
                delay(500)
            }
        } catch (_: java.io.IOException) {
            indexFailed = true
        }
    }
    val sharedLevels = coverage?.sharedLevels ?: shared?.levels.orEmpty()
    val sharedReady = coverage?.sharedInventoryComplete ?: (shared?.complete == true)
    val gap = dimensionResource(R.dimen.content_padding_half)
    val padding = dimensionResource(R.dimen.content_padding_small)
    FlightResumedEffect(state.offlinePreloadStatus.phase) {
        free = withContext(Dispatchers.IO) { context.filesDir.usableSpace }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize()
                .background(FlightTileColors.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.flight_tiles_manage),
                    color = Color.White,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { help = true },
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text(stringResource(R.string.flight_tiles_help), fontSize = 11.sp)
                }
                TextButton(onClick = onDismiss, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(R.string.shared_string_close), fontSize = 11.sp)
                }
            }
            val scopes = listOf(stringResource(R.string.flight_files_this_flight), stringResource(R.string.flight_files_shared))
            val sources = listOf(stringResource(R.string.flight_offline_size_satellite), stringResource(R.string.flight_offline_size_terrain))
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = padding)) {
                if (maxWidth >= dimensionResource(R.dimen.landscape_bottom_sheet_dialog_fragment_width) * 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(padding)) {
                        FlightTileChoices(scopes, scope, { scope = it }, Modifier.weight(1f))
                        FlightTileChoices(sources, source, { source = it }, Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        FlightTileChoices(scopes, scope, { scope = it }, Modifier.fillMaxWidth())
                        FlightTileChoices(sources, source, { source = it }, Modifier.fillMaxWidth())
                    }
                }
            }
            val failed = if (scope == 0) state.offlineCoverageError != null
                else !sharedReady && (indexFailed || state.offlineCoverageError != null)
            val checking = if (scope == 0) state.offlineCoverageRefreshing else !sharedReady
            if (checking && !failed) LinearProgressIndicator(Modifier.fillMaxWidth(), color = FlightTileColors.accent)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = key(scope, source) { rememberLazyListState() },
                contentPadding = PaddingValues(padding),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                if (failed) item {
                    Text(stringResource(R.string.flight_offline_count_failed), color = FlightTileColors.missing)
                }
                if (scope == 0) {
                    val levels = rows.filter { it.satellite == (source == 0) }.sortedBy { it.zoom }
                    if (FlightOfflinePreparation.canSimulate(state.plan)) item {
                        val target = (state.plan.preparation ?: FlightPreparation()).bands.maxOfOrNull {
                            if (source == 0) it.satelliteZoom else it.terrainZoom
                        }
                        val enabled = flightTileAction(state) != FlightTileAction.PAUSE
                        Box {
                            TextButton(onClick = { precisionMenu = true }, enabled = enabled) {
                                Text(stringResource(R.string.flight_files_download_resolution, target?.toString() ?: "—"))
                            }
                            DropdownMenu(
                                expanded = precisionMenu && enabled,
                                onDismissRequest = { precisionMenu = false },
                            ) {
                                (3..14).forEach { zoom ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.flight_tiles_source_level, zoom)) },
                                        onClick = {
                                            precisionMenu = false
                                            onPrecision(source == 0, zoom)
                                        },
                                    )
                                }
                            }
                        }
                        Text(stringResource(R.string.flight_files_target_precision), color = FlightTileColors.muted, fontSize = 12.sp)
                    }
                    if (levels.isEmpty() && !failed)
                        item {
                            Text(
                                stringResource(
                                    if (state.offlineCoverageRefreshing)
                                        R.string.flight_tiles_inventory_pending
                                    else R.string.flight_tiles_no_requirements
                                ),
                                color = FlightTileColors.muted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    items(levels, key = { it.zoom }) { level ->
                        FlightTileInventoryRow(
                            level.zoom, level.present, level.storedBytes, level,
                        )
                    }
                } else {
                    val levels = sharedLevels.filter { it.satellite == (source == 0) }.sortedBy { it.zoom }
                    if (sharedReady) item {
                        Text(
                            stringResource(R.string.flight_files_shared_total, sharedLevels.sumOf { it.files },
                                flightTileSize(sharedLevels.sumOf { it.bytes })),
                            color = Color.White, fontSize = 14.sp,
                        )
                        Text(stringResource(R.string.flight_tiles_shared_note), color = FlightTileColors.muted, fontSize = 12.sp)
                    }
                    if (levels.isEmpty() && !failed)
                        item {
                            Text(
                                stringResource(
                                    if (sharedReady)
                                        R.string.flight_tiles_no_source_files
                                    else R.string.flight_tiles_inventory_pending
                                ),
                                color = FlightTileColors.muted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(8.dp),
                            )
                        }
                    items(levels, key = { it.zoom }) { level ->
                        FlightTileInventoryRow(level.zoom, level.files, level.bytes)
                    }
                }
            }
            free?.let {
                Text(
                    stringResource(R.string.flight_tiles_free_size, flightTileSize(it)),
                    color = FlightTileColors.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = padding, vertical = gap),
                )
            }
            if (scope == 0) FlightTileDownloadBar(state, onDownload, onPause, Modifier.padding(horizontal = padding))
        }
        if (help)
            AlertDialog(
                onDismissRequest = { help = false },
                title = { Text(stringResource(R.string.flight_tiles_manage)) },
                text = {
                    Text(
                        stringResource(R.string.flight_tiles_files_help),
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { help = false }) {
                        Text(stringResource(R.string.shared_string_ok))
                    }
                },
            )
    }
}

@Composable
private fun FlightTileInventoryRow(
    zoom: Int,
    present: Int,
    stored: Long,
    required: FlightOfflineLevelCoverage? = null,
) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(stringResource(R.string.flight_tiles_source_level, zoom), color = Color.White,
            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.content_padding_half))) {
            Text(
                stringResource(R.string.flight_files_saved_count, present),
                color = if (present > 0) FlightTileColors.complete else FlightTileColors.muted,
                fontSize = 13.sp, modifier = Modifier.weight(1f),
            )
            Text(flightTileSize(stored), color = Color.White, fontSize = 13.sp)
        }
        if (required != null) {
            if (required.unknown > 0) {
                Text(stringResource(R.string.flight_tiles_unchecked_label) + " · ${required.unknown}",
                    color = FlightTileColors.checking, fontSize = 13.sp)
            }
            if (required.missing > 0) {
                Text(stringResource(R.string.flight_files_missing_count, required.missing),
                    color = FlightTileColors.missing, fontSize = 13.sp)
            }
            if (required.estimatedRemainingBytes > 0) {
                Text(stringResource(R.string.flight_tiles_remaining_short, flightTileSize(required.estimatedRemainingBytes)),
                    color = FlightTileColors.muted, fontSize = 13.sp)
            }
        }
    }
    HorizontalDivider(color = FlightTileColors.muted.copy(alpha = 0.12f))
}
