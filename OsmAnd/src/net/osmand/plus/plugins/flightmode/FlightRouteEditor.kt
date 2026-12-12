package net.osmand.plus.plugins.flightmode

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import net.osmand.plus.OsmandApplication
import net.osmand.plus.R

@Composable
internal fun FlightRouteActions(plan: FlightPlan, onRoute: (Boolean) -> Unit) {
    val departure = stringResource(R.string.flight_plan_departure)
    val arrival = stringResource(R.string.flight_plan_arrival)
    val itinerary = FlightJourneyNaming.route(plan)
    Column(Modifier.fillMaxWidth()) {
        if (itinerary.isNotBlank() && itinerary != "$departure → $arrival") {
            Text(itinerary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        FilledTonalButton(onClick = { onRoute(true) }, enabled = plan.stops.size < 100, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.flight_add_stopover))
        }
        TextButton(onClick = { onRoute(false) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.flight_edit_itinerary))
        }
    }
}

/** Editing the route is independent from receiving and saving GPS fixes. */
@Composable
internal fun FlightRouteEditor(
    plan: FlightPlan,
    addStopoverOnOpen: Boolean,
    onSave: (List<FlightStop>) -> Unit,
    onClose: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as OsmandApplication
    val search = remember(app) { FlightCitySearch(app) }
    val initialStops = remember {
        when (plan.stops.size) {
            0 -> listOf(FlightStop(""), FlightStop(""))
            1 -> listOf(FlightStop(""), plan.stops.single())
            else -> plan.stops
        }
    }
    var stops by remember {
        mutableStateOf(
            if (addStopoverOnOpen && initialStops.size < 100)
                initialStops.toMutableList().apply { add(lastIndex, FlightStop("")) }
            else initialStops,
        )
    }
    var selected by remember { mutableIntStateOf(if (stops != initialStops) stops.lastIndex - 1 else 0) }
    var showMap by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FlightCitySuggestion>?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(query) {
        val requested = query.trim()
        if (requested.length < 2) return@LaunchedEffect
        delay(250)
        results = try {
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                search.search(requested) { !context.isActive }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }
    fun select(index: Int) {
        selected = index
        query = ""
        results = null
    }
    fun replace(index: Int, stop: FlightStop) {
        stops = stops.toMutableList().apply { set(index, stop) }
    }
    fun add(type: FlightStopType) {
        if (stops.size >= 100) return
        val index = stops.lastIndex
        stops = stops.toMutableList().apply { add(index, FlightStop("", type = type)) }
        select(index)
    }
    fun move(from: Int, to: Int) {
        stops = stops.toMutableList().apply { add(to, removeAt(from)) }
        select(to)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        LaunchedEffect(selected, stops.size, showMap, typing) {
            // Index zero is the instructions and Add button, not the departure input.
            if (!showMap) listState.animateScrollToItem(if (selected == 0 && !typing) 0 else selected + 1)
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal = 12.dp)) {
                if (showMap) {
                    Text(stringResource(R.string.flight_route_edit_hint), modifier = Modifier
                        .heightIn(max = dimensionResource(R.dimen.ui_touch_target) * 2)
                        .verticalScroll(rememberScrollState()))
                    FlightPlanMap(plan.copy(stops = stops), selected, emptyList(), true, Modifier.weight(1f),
                        { lat, lon -> replace(selected, stops[selected].copy(latitude = lat, longitude = lon)) }, {})
                    Button(onClick = { showMap = false }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.shared_string_done))
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
                        item {
                            Text(stringResource(R.string.flight_edit_itinerary), style = MaterialTheme.typography.titleLarge)
                            Text(stringResource(R.string.flight_route_optional_hint), style = MaterialTheme.typography.bodySmall)
                            FilledTonalButton(onClick = { add(FlightStopType.STOPOVER) }, enabled = stops.size < 100,
                                modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.flight_add_stopover))
                            }
                        }
                        itemsIndexed(stops) { index, stop ->
                            val label = when (index) {
                                0 -> stringResource(R.string.flight_plan_departure)
                                stops.lastIndex -> stringResource(R.string.flight_plan_arrival)
                                else -> stringResource(
                                    if (stop.type == FlightStopType.STOPOVER) R.string.flight_route_stopover
                                    else R.string.flight_route_waypoint,
                                )
                            }
                            if (index != selected) {
                                TextButton(onClick = { select(index) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (stop.name.isBlank() || stop.name == label) label else "$label · ${stop.name}")
                                }
                            } else {
                                val name = stop.name.takeUnless { it == label && stop.latitude == null }.orEmpty()
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { text ->
                                        if (text.length <= 256) {
                                            replace(index, stop.copy(name = text, latitude = null, longitude = null))
                                            results = null
                                            query = text
                                        }
                                    },
                                    label = { Text(label) },
                                    supportingText = {
                                        Text(stringResource(if (stop.latitude != null) R.string.flight_route_city_located
                                            else R.string.flight_route_city_not_located))
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (query.trim().length >= 2 && results == null) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                                results?.forEach { city ->
                                    TextButton(onClick = {
                                        replace(index, stop.copy(name = city.name, latitude = city.latitude, longitude = city.longitude))
                                        select(index)
                                    }) { Text(listOfNotNull(city.name, city.regionName).joinToString(" · ")) }
                                }
                                TextButton(onClick = { showMap = true; select(index) }) {
                                    Text(stringResource(R.string.flight_route_place_city))
                                }
                                if (index in 1 until stops.lastIndex) {
                                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                                        TextButton(onClick = { move(index, index - 1) }, enabled = index > 1) {
                                            Text(stringResource(R.string.shared_string_move_up))
                                        }
                                        TextButton(onClick = { move(index, index + 1) }, enabled = index < stops.lastIndex - 1) {
                                            Text(stringResource(R.string.shared_string_move_down))
                                        }
                                    }
                                    TextButton(onClick = {
                                        val type = if (stop.type == FlightStopType.STOPOVER) FlightStopType.WAYPOINT else FlightStopType.STOPOVER
                                        replace(index, stop.copy(type = type))
                                    }) {
                                        Text(stringResource(if (stop.type == FlightStopType.STOPOVER)
                                            R.string.flight_route_make_waypoint else R.string.flight_route_make_stopover))
                                    }
                                    TextButton(onClick = {
                                        stops = stops.toMutableList().apply { removeAt(index) }
                                        select(index.coerceAtMost(stops.lastIndex))
                                    }) { Text(stringResource(R.string.shared_string_delete)) }
                                }
                            }
                        }
                        item {
                            TextButton(onClick = { add(FlightStopType.WAYPOINT) }, enabled = stops.size < 100) {
                                Text(stringResource(R.string.flight_plan_add_via))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onClose, modifier = Modifier.weight(1f, fill = false)) {
                            Text(stringResource(R.string.shared_string_cancel))
                        }
                        Button(onClick = { onSave(stops) }, enabled = stops != initialStops && validEditableFlightStops(stops),
                            modifier = Modifier.weight(1f, fill = false)) {
                            Text(stringResource(R.string.shared_string_save))
                        }
                    }
                }
            }
        }
    }
}
