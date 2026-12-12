package net.osmand.plus.plugins.flightmode

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.osmand.plus.R

/**
 * One library, filtered by purpose. Opening a local row never performs a transfer or starts GPS.
 */
@Composable
internal fun FlightWorkspaceHome(
    state: FlightUiState,
    onPage: (FlightPage) -> Unit,
    onOpen: (String) -> Unit,
    onDetails: (String) -> Unit,
    onPlanNew: () -> Unit,
    onRecordNew: () -> Unit,
    onImport: () -> Unit,
    onInternalTrack: () -> Unit,
    onClose: () -> Unit,
    onCloud: (String?) -> Unit,
    onConnect: (String, String, String) -> Unit,
) {
    val cloud = LocalFlightCloudUi.current?.controller
    val favorites = LocalFlightFavorites.current
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var locationFilter by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    var create by rememberSaveable { mutableStateOf(false) }
    var merge by rememberSaveable { mutableStateOf(false) }
    val mergeCandidates = remember(state.savedJourneys, state.activeRecording.journeyId, state.activeRecording.running) {
        state.savedJourneys.filter { !it.simulation && it.sampleCount > 0 &&
            (!state.activeRecording.running || it.id != state.activeRecording.journeyId) }
            .sortedWith(flightDepartureOrder)
    }
    val planned =
        when (state.page) {
            FlightPage.PLANS -> true
            FlightPage.JOURNEYS -> false
            else -> null
        }
    val rows =
        flightLibraryRows(state.savedJourneys, cloud, planned).filter {
            it.matchesLocation(locationFilter) &&
                (!favoritesOnly || favorites.favorites.contains(it)) &&
                !it.isActiveRecording(state.activeRecording, cloud?.bindings.orEmpty())
        }
    val libraryHeader: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.flight_library_title),
                color = Color.White,
                fontSize = 18.sp,
                modifier = Modifier.weight(1f),
            )
            Box {
                TextButton(onClick = { menu = true }) {
                    Text(stringResource(R.string.shared_string_more), fontSize = 12.sp)
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flight_mode_load_osmand_track)) },
                        onClick = {
                            menu = false
                            onInternalTrack()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flight_mode_import_journey_or_gpx)) },
                        onClick = {
                            menu = false
                            onImport()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flight_cloud_connection)) },
                        onClick = {
                            menu = false
                            onCloud(null)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flight_cloud_refresh)) },
                        onClick = {
                            menu = false
                            cloud?.refresh()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.flight_mode_close)) },
                        onClick = {
                            menu = false
                            onClose()
                        },
                    )
                }
            }
        }
        Button(
            onClick = { create = true },
            enabled = !state.loadingTrip,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Text(stringResource(R.string.flight_create_tracking))
        }
        FlightActiveRecordingStrip(state, onOpen, onDetails)
        if (state.page != FlightPage.PLANS && mergeCandidates.size >= 2) {
            TextButton(onClick = { merge = true }, enabled = !state.loadingTrip) {
                Text(stringResource(R.string.flight_merge_title))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            listOf(
                    FlightPage.HOME to R.string.flight_cloud_all,
                    FlightPage.PLANS to R.string.flight_library_planned,
                    FlightPage.JOURNEYS to R.string.flight_library_past,
                )
                .forEach { (page, label) ->
                    TextButton(onClick = { onPage(page) }, modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(label),
                            fontSize = 12.sp,
                            color = if (page == state.page) Color(0xFFFF8B38) else Color.LightGray,
                        )
                    }
                }
            FlightFavoriteButton(
                favoritesOnly,
                favorites.ready,
                { favoritesOnly = !favoritesOnly },
                filter = true,
            )
            Box {
                IconButton(onClick = { filterMenu = true }) {
                    Icon(
                        painterResource(R.drawable.ic_action_filter),
                        contentDescription =
                            stringResource(
                                when (locationFilter) {
                                    1 -> R.string.flight_cloud_phone
                                    2 -> R.string.flight_cloud_server
                                    else -> R.string.flight_library_location
                                }
                            ),
                        tint = if (locationFilter == 0) Color.LightGray else Color(0xFFFF8B38),
                    )
                }
                DropdownMenu(filterMenu, { filterMenu = false }) {
                    listOf(
                            R.string.flight_cloud_all,
                            R.string.flight_cloud_phone,
                            R.string.flight_cloud_server,
                        )
                        .forEachIndexed { i, label ->
                            DropdownMenuItem(
                                text = { Text(stringResource(label)) },
                                onClick = {
                                    locationFilter = i
                                    filterMenu = false
                                },
                            )
                        }
                }
            }
        }
        FlightLibraryServerNotice()
        if (state.savedJourneysLoading || state.loadingTrip || !favorites.ready)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        (state.tripLoadError ?: state.journeySaveError ?: state.journeyMessage)?.let {
            Text(it, color = Color(0xFFFFCC66), fontSize = 12.sp, modifier = Modifier.padding(8.dp))
        }
    }
    LazyColumn(Modifier.fillMaxSize().background(Color(0xFF0A0F13))) {
        item { libraryHeader() }
        if (rows.isEmpty() && !state.savedJourneysLoading && (!favoritesOnly || favorites.ready)) {
            item {
                Text(
                    stringResource(if (favoritesOnly) R.string.flight_favorites_empty else R.string.flight_library_empty),
                    color = Color.LightGray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        items(rows, key = { it.key }) { row ->
            FlightCloudListRow(row, state, onOpen, onCloud, onDetails)
        }
    }
    if (create) {
        AlertDialog(
            onDismissRequest = { create = false },
            title = { Text(stringResource(R.string.flight_create_tracking)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.flight_create_tracking_hint))
                    if (state.activeRecording.running) {
                        Text(stringResource(R.string.flight_detail_other_recording))
                    }
                    Button(
                        onClick = { create = false; onRecordNew() },
                        enabled = !state.activeRecording.running && !state.loadingTrip,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    ) { Text(stringResource(R.string.flight_start_gps_now)) }
                    OutlinedButton(
                        onClick = { create = false; onPlanNew() },
                        enabled = !state.loadingTrip,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.flight_plan_for_later)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { create = false }) { Text(stringResource(R.string.shared_string_cancel)) }
            },
        )
    }
    if (merge) FlightConnectionDialog(mergeCandidates, { merge = false }) { first, second, city ->
        merge = false
        onConnect(first, second, city)
    }
}

@Composable
private fun FlightConnectionDialog(
    candidates: List<FlightJourneySummary>,
    onClose: () -> Unit,
    onConnect: (String, String, String) -> Unit,
) {
    var firstId by rememberSaveable { mutableStateOf<String?>(null) }
    var secondId by rememberSaveable { mutableStateOf<String?>(null) }
    var city by rememberSaveable { mutableStateOf("") }
    var selecting by rememberSaveable { mutableIntStateOf(0) }
    val selectedId = if (selecting == 1) firstId else secondId
    val first = candidates.firstOrNull { it.id == firstId }
    val second = candidates.firstOrNull { it.id == secondId }
    AlertDialog(
        onDismissRequest = { if (selecting != 0) selecting = 0 else onClose() },
        title = { Text(stringResource(when (selecting) {
            1 -> R.string.flight_merge_first
            2 -> R.string.flight_merge_second
            else -> R.string.flight_merge_title
        })) },
        text = {
            if (selecting == 0) Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.flight_merge_hint))
                TextButton(onClick = { selecting = 1 }) {
                    Text(stringResource(R.string.flight_merge_first) + (first?.let { " · ${it.name}" } ?: ""))
                }
                TextButton(onClick = { selecting = 2 }) {
                    Text(stringResource(R.string.flight_merge_second) + (second?.let { " · ${it.name}" } ?: ""))
                }
                OutlinedTextField(city, { city = it.take(256) }, singleLine = true,
                    label = { Text(stringResource(R.string.flight_merge_city)) })
            } else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(candidates.filterNot { it.id == (if (selecting == 1) secondId else firstId) }, key = { it.id }) { row ->
                    TextButton(onClick = {
                        if (selecting == 1) firstId = row.id else secondId = row.id
                        selecting = 0
                    }) {
                        val date = row.departureMillis?.let { formatFlightLibraryDate(it, row.departureOffsetMinutes) }
                        Text(listOfNotNull(row.name, date).joinToString(" · "),
                            color = if (row.id == selectedId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        },
        confirmButton = {
            if (selecting == 0) TextButton(enabled = first != null && second != null, onClick = {
                if (first != null && second != null) onConnect(first.id, second.id, city)
            }) { Text(stringResource(R.string.flight_merge_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { if (selecting != 0) selecting = 0 else onClose() }) {
                Text(stringResource(R.string.shared_string_cancel))
            }
        },
    )
}

@Composable
private fun FlightActiveRecordingStrip(
    state: FlightUiState,
    onOpen: (String) -> Unit,
    onDetails: (String) -> Unit,
) {
    val live = state.activeRecording
    val id = live.journeyId ?: return
    if (!live.running && live.error == null) return
    val name =
        state.savedJourneys.firstOrNull { it.id == id }?.name
            ?: live.trip?.name
            ?: stringResource(R.string.flight_workspace_current)
    val cloudUi = LocalFlightCloudUi.current
    val cloud = cloudUi?.controller
    val binding = cloud?.bindings?.firstOrNull { it.localId == id }
    val onServer = cloud?.remote?.any { it.id == (binding?.remoteId ?: id) } == true
    val favorites = LocalFlightFavorites.current
    val summary =
        state.savedJourneys.firstOrNull { it.id == id }
            ?: FlightJourneySummary(id, name, 0L, live.trip?.samples?.size ?: 0, 0)
    val row =
        FlightLibraryRow(
            summary,
            cloud?.remote?.firstOrNull { it.id == (binding?.remoteId ?: id) },
            binding,
        )
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF15302F)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlightFavoriteButton(
            favorites.favorites.contains(row),
            favorites.ready,
            { favorites.toggleJourney(row) },
        )
        Column(Modifier.weight(1f).clickable { onOpen(id) }.padding(vertical = 6.dp)) {
            Text(
                name,
                color = Color.White,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlightLibraryGpsLabel(id, state, compact = true)
            Text(
                stringResource(
                    if (onServer && cloud?.serverVerified == true) R.string.flight_library_both
                    else if (onServer) R.string.flight_library_both_unverified
                    else R.string.flight_cloud_phone
                ) +
                    stringResource(
                        R.string.flight_library_active_points,
                        live.trip?.samples?.size ?: 0,
                    ),
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = Color.LightGray,
            )
        }
        FlightLibraryRowActions(
            row,
            state,
            onOpen,
            { key -> cloudUi?.open?.invoke(key) },
            onDetails,
        )
    }
}
