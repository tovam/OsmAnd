package net.osmand.plus.plugins.flightmode

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*
import kotlinx.coroutines.delay
import net.osmand.plus.R

/** Visible in both Map and Window: a stopped fix is not an apparently healthy live flight. */
@Composable
internal fun FlightLiveFixNotice(live: FlightLiveState) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val displayFixTracker = remember(live.journeyId, live.running) { FlightLiveDisplayFixTracker() }
    FlightResumedEffect(live.running) {
        while (live.running) { now = SystemClock.elapsedRealtime(); delay(1000) }
    }
    if (!live.running) return
    val health = displayFixTracker.health(
        live,
        flightDisplayElapsed(now, SystemClock.elapsedRealtime()),
    )
    val accuracy = live.latest?.horizontalAccuracyMeters
    val message = when {
        live.error != null -> live.error
        live.simulation -> null
        live.tracking.phase == FlightTrackingPhase.LAYOVER -> stringResource(R.string.flight_layover_gps)
        health == FlightFixHealth.WAITING -> stringResource(R.string.flight_live_waiting_fix_notice)
        health == FlightFixHealth.STALE -> stringResource(R.string.flight_live_stale_fix_notice)
        accuracy != null && accuracy > 100f -> stringResource(R.string.flight_live_inaccurate_fix_notice, accuracy)
        live.latest?.altitudeMeters == null -> stringResource(R.string.flight_live_altitude_missing_notice)
        else -> null
    }
    if (message != null) Text(message,
        color = if (live.tracking.phase == FlightTrackingPhase.LAYOVER || (health == FlightFixHealth.FRESH && live.error == null && accuracy != null && accuracy <= 100f && live.latest?.altitudeMeters != null))
            Color.LightGray else Color(0xFFFFBD39), fontSize = 11.sp,
        modifier = Modifier.heightIn(min = 18.dp).padding(horizontal = 6.dp, vertical = 2.dp))
}

/** A compact cockpit observes the recorder; disposing this page never stops the service. */
@Composable
internal fun FlightLiveScreen(
    state: FlightUiState,
    onStop: () -> Unit,
    onMicrophone: () -> Unit,
    onPhoto: () -> Unit,
    onPolicy: (FlightRecordingPolicy) -> Unit,
    onWebSharing: (Boolean) -> Unit,
    onRoute: (Boolean) -> Unit,
) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var confirmStop by remember { mutableStateOf(false) }
    var confirmAirborne by remember { mutableStateOf(false) }
    val context = LocalContext.current
    FlightResumedEffect(Unit) {
        while (true) {
            delay(1000)
            now = SystemClock.elapsedRealtime()
        }
    }
    val live = state.recordingForSelectedFlight()
    val manualStop = !live.simulation && state.plan.requiresManualRecordingStop()
    val fix = if (live.running) live.latest else state.snapshot?.sample
    val age =
        live.fixAgeSeconds(flightDisplayElapsed(now, SystemClock.elapsedRealtime()))
    val phase =
        when (live.tracking.phase) {
            FlightTrackingPhase.WAITING -> R.string.flight_live_takeoff_undetected
            FlightTrackingPhase.AIRBORNE -> R.string.flight_live_airborne
            FlightTrackingPhase.LAYOVER -> R.string.flight_layover
                            FlightTrackingPhase.LANDED -> R.string.flight_live_landed
            FlightTrackingPhase.STOPPED -> R.string.flight_live_stopped
        }
    Column(Modifier.fillMaxSize().background(Color(0xFF0A0F13)).padding(horizontal = 8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            val savedPoints = live.trip?.samples?.size ?: 0
            val status = when {
                live.error != null -> R.string.flight_gps_not_recording
                live.tracking.phase == FlightTrackingPhase.STOPPED -> R.string.flight_live_stopped
                live.tracking.phase == FlightTrackingPhase.LANDED -> R.string.flight_live_landed
                !live.running -> R.string.flight_gps_starting
                live.simulation -> R.string.flight_detail_simulated
                live.tracking.phase == FlightTrackingPhase.LAYOVER -> R.string.flight_layover
                savedPoints == 0 -> R.string.flight_gps_waiting_for_points
                else -> R.string.flight_gps_recording
            }
            Text(stringResource(status), style = MaterialTheme.typography.titleMedium)
            if (live.running && !live.simulation) {
                Text(stringResource(R.string.flight_gps_saved_points, savedPoints), color = Color.LightGray)
                FlightLiveFixNotice(live)
                if (manualStop) {
                    Text(stringResource(R.string.flight_gps_manual_stop_hint), color = Color.LightGray, fontSize = 12.sp)
                }
            }
            FlightRouteActions(state.plan, onRoute)
            PlanAction(stringResource(R.string.flight_live_camera), onPhoto, enabled = live.running)
            if(live.simulation) Text(stringResource(R.string.flight_immersion_sources),color=Color(0xFFFFBD39),fontSize=11.sp)
            Text(
                if (live.journeyId != null && live.journeyId == state.journeyId)
                    stringResource(phase)
                else stringResource(R.string.flight_live_not_running),
                color = if (live.running) Color(0xFF2CDBBE) else Color.LightGray,
                fontSize = 13.sp,
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.flight_web_title), color = Color.White, modifier = Modifier.weight(1f))
                Switch(checked = state.webSharing, onCheckedChange = onWebSharing)
            }
            if (state.webSharing) {
                Text(stringResource(R.string.flight_web_hint), color = Color.LightGray, fontSize = 11.sp)
                if (state.webUrls.isEmpty()) Text(stringResource(R.string.flight_web_starting), color = Color.LightGray)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Column { state.webUrls.forEach { Text(it, color = Color(0xFF2CDBBE), fontSize = 12.sp) } }
                }
            }
            state.webError?.let { Text(it, color = Color(0xFFFFBD39), fontSize = 12.sp) }
            if (live.running && live.tracking.phase == FlightTrackingPhase.WAITING &&
                fix?.speedMetersPerSecond?.let { it * 3.6 > (state.plan.preparation ?: FlightPreparation()).airborneSpeedKmh } == true) {
                PlanAction(stringResource(R.string.flight_live_confirm_airborne), { confirmAirborne = true },
                    enabled = age != null && age <= 15 && fix?.horizontalAccuracyMeters?.let { it in 0f..100f } == true)
            }
            LiveRow(
                stringResource(R.string.flight_live_speed),
                fix?.speedMetersPerSecond?.let { "%.0f km/h".format(it * 3.6) } ?: "—",
            )
            LiveRow(
                stringResource(R.string.flight_live_altitude),
                fix?.altitudeMeters?.let { "%.0f m".format(it) } ?: "—",
            )
            LiveRow(
                stringResource(R.string.flight_live_bearing),
                fix?.bearingDegrees?.let { "%.0f°".format(it) } ?: "—",
            )
            LiveRow(
                stringResource(R.string.flight_live_accuracy),
                fix?.horizontalAccuracyMeters?.let { "±%.0f m".format(it) } ?: "—",
            )
            LiveRow(
                stringResource(R.string.flight_live_fix_age),
                age?.let { "$it s" } ?: "—",
                live.tracking.phase != FlightTrackingPhase.LAYOVER && (age == null || age > 15),
            )
            LiveRow(
                stringResource(R.string.flight_live_satellites),
                "${fix?.satellitesUsed?:"—"} / ${fix?.satellitesFound?:"—"}",
            )
            LiveRow(stringResource(R.string.flight_live_points), "${live.trip?.samples?.size?:0}")
            FlightRecordingCadenceInfo(live, details = true)
            FlightRecordedPoints(live)
            FlightOfflineProgressPanel(state)
            if (live.running) FlightRecordingPolicyControls(live.policy, onPolicy, live)
            Text(
                stringResource(R.string.flight_live_prediction_hint),
                color = Color.LightGray,
                fontSize = 10.sp,
            )
            val base = live.tracking.baselineAltitude
            base?.let {
                LiveRow(
                    stringResource(R.string.flight_live_gain),
                    "%+.0f m".format((fix?.altitudeMeters ?: it) - it),
                )
            }
            live.tracking.slowSinceMillis?.takeUnless { manualStop }?.let { since ->
                val remaining =
                    ((state.plan.preparation ?: FlightPreparation()).stopMinutes * 60L -
                            ((fix?.timestampMillis ?: since) - since) / 1000)
                        .coerceAtLeast(0)
                LiveRow(
                    stringResource(R.string.flight_live_stop_countdown),
                    "${remaining/60}:${(remaining%60).toString().padStart(2,'0')}",
                )
            }
            if (fix != null) {
                val radius =
                    state.plan.preparation?.bands?.maxOfOrNull { it.radiusKm }
                        ?: state.plan.terrainCorridorKm
                val remaining =
                    remember(state.plan, fix) {
                        FlightRouteHypothesis.distanceToPlanKm(state.plan, fix)
                    }
                LiveRow(
                    stringResource(R.string.flight_live_corridor),
                    remaining?.let { "%.1f / %d km".format(it, radius) } ?: "—",
                    remaining?.let { it > radius } == true,
                )
                Text(
                    stringResource(R.string.flight_live_coverage_hint),
                    color = Color.LightGray,
                    fontSize = 10.sp,
                )
                if (fix.altitudeMeters != null && fix.altitudeMeters >= 1000)
                    LiveRow(
                        stringResource(R.string.flight_live_horizon),
                        "%.0f km".format(sqrt(2 * 6371.0 * fix.altitudeMeters / 1000)),
                    )
            }
            live.error?.let { Text(it, color = Color(0xFFFFBD39), fontSize = 12.sp) }
            FlightBatteryChart(state.batteryHistory)
            Row {
                PlanAction(
                    stringResource(
                        if (live.microphone) R.string.flight_live_mic_off
                        else R.string.flight_live_mic_on
                    ),
                    onMicrophone,
                    enabled = live.running,
                )
            }
            if (live.running)
                Text(
                    stringResource(R.string.flight_live_background),
                    color = Color.LightGray,
                    fontSize = 11.sp,
                )
        }
        if (live.running)
            PlanAction(stringResource(R.string.flight_live_stop), { confirmStop = true })
    }
    if (confirmAirborne) AlertDialog(
        onDismissRequest = { confirmAirborne = false },
        title = { Text(stringResource(R.string.flight_live_confirm_airborne)) },
        text = { Text(stringResource(R.string.flight_live_confirm_airborne_hint)) },
        confirmButton = { PlanAction(stringResource(R.string.shared_string_ok), {
            confirmAirborne = false
            FlightRecordingService.confirmAirborne(context, state.journeyId)
        }) },
        dismissButton = { PlanAction(stringResource(R.string.shared_string_cancel), { confirmAirborne = false }) },
    )
    if (confirmStop)
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.flight_live_stop)) },
            text = { Text(stringResource(R.string.flight_live_stop_confirm)) },
            confirmButton = {
                PlanAction(
                    stringResource(R.string.flight_live_stop),
                    {
                        confirmStop = false
                        onStop()
                    },
                )
            },
            dismissButton = {
                PlanAction(stringResource(R.string.shared_string_cancel), { confirmStop = false })
            },
        )
}

@Composable
private fun LiveRow(label: String, value: String, warning: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = Color.LightGray, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(value, color = if (warning) Color(0xFFFFBD39) else Color.White, fontSize = 13.sp)
    }
}

@Composable
internal fun FlightBatteryChart(history: List<FlightBatteryPoint>) {
    val last = history.lastOrNull()
    val drain = remember(history) { flightBatteryDrainPerHour(history) }
    LiveRow(
        stringResource(R.string.flight_live_battery),
        last?.let { "%.0f%%".format(it.percent) } ?: "—",
    )
    LiveRow(
        stringResource(R.string.flight_live_drain),
        drain?.let { "−%.1f %%/h".format(it) } ?: "—",
    )
    if (last?.charging == true)
        Text(
            stringResource(R.string.flight_live_charging),
            color = Color.LightGray,
            fontSize = 11.sp,
        )
    if (history.size < 2)
        Text(
            stringResource(R.string.flight_live_battery_wait),
            color = Color.LightGray,
            fontSize = 10.sp,
        )
    else {
        Text(
            stringResource(R.string.flight_live_battery_graph),
            color = Color.LightGray,
            fontSize = 10.sp,
        )
        Canvas(Modifier.fillMaxWidth().height(85.dp)) {
            val first = history.first().timeMillis
            val duration = (history.last().timeMillis - first).coerceAtLeast(1)
            fun xy(p: FlightBatteryPoint) =
                Offset(
                    (p.timeMillis - first).toFloat() / duration * size.width,
                    size.height * (1 - p.percent / 100),
                )
            for (percent in listOf(0, 25, 50, 75, 100)) {
                val y = size.height * (1 - percent / 100f)
                drawLine(Color.White.copy(alpha = 0.12f), Offset(0f, y), Offset(size.width, y), 1f)
            }
            history.zipWithNext().forEach { (a, b) ->
                drawLine(
                    if (b.charging) Color(0xFF88CFFF) else Color(0xFF2CDBBE),
                    xy(a),
                    xy(b),
                    2.dp.toPx(),
                )
            }
        }
        Text(
            stringResource(
                R.string.flight_live_battery_duration,
                (history.last().timeMillis - history.first().timeMillis) / 60_000,
            ),
            color = Color.LightGray,
            fontSize = 10.sp,
        )
    }
}
