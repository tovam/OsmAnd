package net.osmand.plus.plugins.flightmode

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import net.osmand.plus.R

/** GPS, persistence and stop detection outlive every map/photo screen. All disk work is serial. */
class FlightRecordingService : Service(), LocationListener {
    private val thread = HandlerThread("FlightRecorder")
    private lateinit var worker: Handler
    private lateinit var manager: LocationManager
    private var store: FlightRecordingStore? = null
    private var journey: FlightJourney? = null
    private var samples = FlightRecordedHistory()
    private var battery = mutableListOf<FlightBatteryPoint>()
    private var tracking = FlightTrackingState()
    private var gpsActive = false
    private var nextLayoverProbeMillis = 0L
    private var environment = FlightEnvironmentReading()
    private var recorder: FlightEnvironmentRecorder? = null
    private var used: Int? = null
    private var found: Int? = null
    @Volatile private var stopping = false
    private val ownerToken = Any()
    private var recordingPolicy = FlightRecordingPolicy()
    private var lastStateSave = 0L
    private var simulation: FlightLiveSimulation? = null
    private var simulationClock: FlightSimulationClock? = null
    private var nextSimulatedFix = 0L
    @Volatile private var simulatedStart = false
    private var startRequested = false
    @Volatile private var realHandoffPending = false
    private var simulationActive = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val satellites =
        object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                found = status.satelliteCount
                used = (0 until status.satelliteCount).count { status.usedInFix(it) }
            }
        }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        currentOwner = ownerToken
        thread.start()
        worker = Handler(thread.looper)
        manager = getSystemService(LOCATION_SERVICE) as LocationManager
        serviceScope.launch {
            FlightUiActivity.journeys.collect { worker.post { updateSimulationActivity() } }
        }
        if (Build.VERSION.SDK_INT >= 26)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        getString(R.string.flight_live_recording),
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (
            intent?.action in
                listOf(STOP, MICROPHONE, SIMULATION_CONTROL, CONFIRM_AIRBORNE, POLICY, ROUTE) &&
                (realHandoffPending || !targetsCurrentJourney(intent))
        ) {
            if (!startRequested && !updates.value.running) stopSelf()
            return restartMode()
        }
        if (intent?.action == WAKE && updates.value.running) {
            startForeground(NOTIFICATION, notification())
            worker.post { if (targetsCurrentJourney(intent)) manageLayover() }
            return restartMode()
        }
        if (intent?.action == CONFIRM_AIRBORNE) {
            if (!startRequested && !updates.value.running) stopSelf()
            worker.post {
                if (!updates.value.running || stopping || !targetsCurrentJourney(intent))
                    return@post
                val sample = updates.value.latest ?: return@post
                val next =
                    tracking.confirmAirborne(
                        sample,
                        if (simulatedStart) sample.timestampMillis else System.currentTimeMillis(),
                        journey?.plan?.preparation ?: FlightPreparation(),
                    )
                if (next != tracking)
                    try {
                        store!!.writeState(next)
                        tracking = next
                        updates.value = updates.value.copy(tracking = next)
                    } catch (e: Exception) {
                        fail(e)
                    }
            }
            return restartMode()
        }
        if (intent?.action == SIMULATION_CONTROL) {
            if (!updates.value.running) {
                if (!startRequested) stopSelf()
                return restartMode()
            }
            worker.post {
                if (!targetsCurrentJourney(intent)) return@post
                simulationClock?.let { clock ->
                    clock.advance(SystemClock.elapsedRealtime())
                    clock.rate = intent.getIntExtra("rate", clock.rate).coerceIn(1, 300)
                    clock.paused = intent.getBooleanExtra("paused", clock.paused)
                    updateSimulationActivity()
                }
            }
            return restartMode()
        }
        if (intent?.action == MICROPHONE) {
            val enabled = intent.getBooleanExtra("enabled", false)
            if (!state.value.running) {
                if (!startRequested) stopSelf()
                return restartMode()
            }
            try {
                if (enabled)
                    check(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                if (Build.VERSION.SDK_INT >= 29)
                    startForeground(
                        NOTIFICATION,
                        notification(),
                        (if (simulatedStart) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        else ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) or
                            if (enabled && Build.VERSION.SDK_INT >= 30)
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                            else 0,
                    )
                worker.post {
                    if (!targetsCurrentJourney(intent)) return@post
                    recorder?.stop()
                    if (
                        tracking.phase != FlightTrackingPhase.LAYOVER &&
                            (!simulatedStart || simulationActive)
                    )
                        recorder?.start(enabled)
                    updates.value = updates.value.copy(microphone = enabled)
                }
            } catch (e: Exception) {
                updates.value = updates.value.copy(error = e.message)
            }
            return restartMode()
        }
        if (intent?.action == STOP) {
            worker.post {
                if (targetsCurrentJourney(intent)) stopRecording(FlightTrackingPhase.STOPPED)
            }
            return if (realHandoffPending) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == ROUTE) {
            worker.post {
                if (!targetsCurrentJourney(intent) || !updates.value.running || stopping)
                    return@post
                val current = journey ?: return@post
                val names = intent.getStringArrayExtra("routeNames") ?: return@post
                val latitudes = intent.getDoubleArrayExtra("routeLatitudes") ?: return@post
                val longitudes = intent.getDoubleArrayExtra("routeLongitudes") ?: return@post
                val types = intent.getStringArrayExtra("routeTypes") ?: return@post
                if (
                    names.size > 100 ||
                        latitudes.size != names.size ||
                        longitudes.size != names.size ||
                        types.size != names.size
                )
                    return@post
                val stops =
                    names.indices.map { i ->
                        FlightStop(
                            names[i].take(256),
                            latitudes[i].takeUnless(Double::isNaN),
                            longitudes[i].takeUnless(Double::isNaN),
                            runCatching { FlightStopType.valueOf(types[i]) }
                                .getOrDefault(FlightStopType.STOPOVER),
                        )
                    }
                val preparation =
                    intent.getStringExtra("preparation")?.let {
                        FlightPreparation.fromJson(org.json.JSONObject(it))
                    } ?: current.plan.preparation
                val plan = current.plan.copy(stops = stops, preparation = preparation)
                if (validEditableFlightStops(stops)) {
                    journey = current.copy(plan = plan)
                    if (updates.value.simulation)
                        updates.value = updates.value.copy(simulationPlan = plan)
                    manageLayover()
                }
                // Persistence is the UI metadata save. Never rewrite measured samples or detector
                // state.
            }
            return restartMode()
        }
        if (intent?.action == POLICY) {
            worker.post {
                if (!targetsCurrentJourney(intent)) return@post
                val current = recordingPolicy
                recordingPolicy =
                    FlightRecordingPolicy(
                            cruisePointDistanceMeters =
                                intent.getFloatExtra(
                                    POLICY_DISTANCE,
                                    current.cruisePointDistanceMeters,
                                ),
                            maximumStraightIntervalSeconds =
                                intent.getFloatExtra(
                                    POLICY_INTERVAL,
                                    current.maximumStraightIntervalSeconds,
                                ),
                            turnAcceleration =
                                intent.getFloatExtra(POLICY_TURN, current.turnAcceleration),
                            routeDeviationAcceleration =
                                intent.getFloatExtra(
                                    POLICY_DEVIATION,
                                    current.routeDeviationAcceleration,
                                ),
                            mode =
                                intent.getStringExtra(POLICY_MODE)?.let { raw ->
                                    runCatching { FlightRecordingMode.valueOf(raw) }.getOrNull()
                                } ?: current.mode,
                            fixedIntervalSeconds =
                                intent.getFloatExtra(
                                    POLICY_FIXED_INTERVAL,
                                    current.fixedIntervalSeconds,
                                ),
                        )
                        .clamped()
                saveRecordingPolicy(recordingPolicy)
                updates.value = updates.value.copy(policy = recordingPolicy)
                if (!updates.value.running) stopSelf()
            }
            return restartMode()
        }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val id = intent?.getStringExtra("journey") ?: prefs.getString("active", null)
        if (id == null) {
            if (!startRequested) stopSelf()
            return if (simulatedStart || !startRequested) START_NOT_STICKY else START_STICKY
        }
        val requestedSimulation = intent?.getBooleanExtra("simulation", false) == true
        val activeSimulation =
            when {
                realHandoffPending -> false
                startRequested || updates.value.running -> simulatedStart
                else -> null
            }
        val disposition = FlightWorkPolicy.startDisposition(activeSimulation, requestedSimulation)
        if (disposition == FlightStartDisposition.KEEP_CURRENT)
            return if (activeSimulation == true) START_NOT_STICKY else START_STICKY
        val replaceSimulation = disposition == FlightStartDisposition.REPLACE_SIMULATION
        if (replaceSimulation) realHandoffPending = true else simulatedStart = requestedSimulation
        startRequested = true
        try {
            val notification = notification(requestedSimulation)
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(
                    NOTIFICATION,
                    notification,
                    if (requestedSimulation) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    else ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
            else startForeground(NOTIFICATION, notification)
        } catch (e: Exception) {
            val message = e.message ?: e.javaClass.simpleName
            // Never label the previous simulation's measurements with the new real journal ID.
            updates.value =
                FlightLiveState(journeyId = id, error = message, simulation = requestedSimulation)
            prefs.edit().putString("error", message).remove("active").apply()
            stopSelf()
            return START_NOT_STICKY
        }
        worker.post {
            if (replaceSimulation) {
                // Serialized handoff: save the test journal before opening the real recording.
                // Keep this foreground service alive, retaining the alarm's start exemption.
                stopRecording(FlightTrackingPhase.STOPPED, endService = false)
                runCatching { recorder?.stop() }
                recorder = null
                worker.removeCallbacks(batteryTick)
                worker.removeCallbacks(simulationTick)
                FlightNetworkAccess.release(ownerToken)
                simulation = null
                simulationClock = null
                simulationActive = false
                journey = null
                store = null
                environment = FlightEnvironmentReading()
                used = null
                found = null
                lastStateSave = 0L
                simulatedStart = false
                stopping = false
                realHandoffPending = false
            }
            if (journey?.id == id) return@post
            if (journey != null) {
                updates.value =
                    updates.value.copy(error = getString(R.string.flight_live_already_running))
                return@post
            }
            try {
                val journals = FlightJourneyStore(this)
                store = FlightRecordingStore(this, id)
                tracking = store!!.readState().copy(slowSinceMillis = null)
                if (tracking.phase == FlightTrackingPhase.LANDED || tracking.phase == FlightTrackingPhase.STOPPED) {
                    // A process death between writing terminal state and publishing the journal
                    // leaves the sticky restart pointing at a completed recorder. Finish it once.
                    if (prefs.getString("active", null) == id) {
                        val finished = journals.finishRecording(id)
                        FlightScheduleManager.cancel(this, id)
                        prefs.edit().remove("active").apply()
                        updates.value = FlightLiveState(id, finished.trip, finished.trip.samples.lastOrNull(),
                            tracking, finished.batteryHistory, simulation = finished.simulation)
                    }
                    stopSelf()
                    return@post
                }
                journey = journals.load(id, startingRecorder = !simulatedStart)
                if (simulatedStart) {
                    check(journey!!.simulation) { "Simulation requires a separate test journal" }
                    simulation =
                        FlightLiveSimulation(
                            journey!!.plan,
                            journey!!.trip,
                            System.currentTimeMillis(),
                        )
                    simulationClock = FlightSimulationClock(simulation!!.beginning)
                    nextSimulatedFix = simulation!!.beginning
                    journey =
                        journals
                            .save(
                                journey!!.copy(
                                    plan = simulation!!.activePlan,
                                    trip = recordedFlightTrip(journey!!.name, emptyList()),
                                )
                            )
                    FlightNetworkAccess.block(ownerToken).forEach { runCatching { it() } }
                }
                // load already validated and merged the append-only log. Never reopen it here.
                val recorded = requireNotNull(journey)
                samples = FlightRecordedHistory(recorded.trip.samples)
                battery = recorded.batteryHistory.toMutableList()
                if (tracking.baselineAltitude == null)
                    tracking =
                        tracking.copy(
                            baselineAltitude = samples.firstOrNull { sample ->
                                sample.horizontalAccuracyMeters?.let { it in 0f..100f } == true &&
                                    sample.speedMetersPerSecond?.let { it.isFinite() && it >= 0f && it * 3.6 <= (journey!!.plan.preparation ?: FlightPreparation()).stopSpeedKmh } == true &&
                                    sample.altitudeMeters != null
                            }?.altitudeMeters
                        )
                if (!simulatedStart) prefs.edit().putString("active", id).apply()
                recordingPolicy = readRecordingPolicy(prefs)
                updates.value =
                    FlightLiveState(
                        id,
                        recordedFlightTrip(
                            journey!!.name,
                            samples.snapshot(),
                            samples.distanceMeters,
                        ),
                        samples.lastOrNull(),
                        tracking,
                        battery.toList(),
                        running = true,
                        policy = recordingPolicy,
                        simulation = simulatedStart,
                        simulationPlan = simulation?.activePlan,
                    )
                if (!simulatedStart && tracking.phase != FlightTrackingPhase.LAYOVER) requestGps()
                recorder =
                    FlightEnvironmentRecorder(this, worker) { reading ->
                        worker.post { environment = reading }
                    }
                if (simulatedStart) updateSimulationActivity()
                else {
                    if (tracking.phase != FlightTrackingPhase.LAYOVER) recorder?.start(false)
                    else manageLayover()
                    worker.post(batteryTick)
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
                        NOTIFICATION,
                        notification(),
                    )
                }
            } catch (e: Exception) {
                fail(e, id)
            }
        }
        return if (requestedSimulation) START_NOT_STICKY else START_STICKY
    }

    private fun restartMode() =
        if (realHandoffPending || (startRequested && !simulatedStart)) START_STICKY
        else START_NOT_STICKY

    private fun readRecordingPolicy(prefs: SharedPreferences): FlightRecordingPolicy =
        Companion.readPolicyFromPrefs(prefs)

    private fun saveRecordingPolicy(policy: FlightRecordingPolicy) {
        savePolicy(this, policy)
    }

    private fun targetsCurrentJourney(intent: Intent?) =
        FlightWorkPolicy.acceptsControl(intent?.getStringExtra("journey"), updates.value.journeyId)

    @SuppressLint("MissingPermission")
    private fun requestGps() {
        if (gpsActive) return
        check(
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            getString(R.string.flight_live_need_location)
        }
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            updates.value = updates.value.copy(error = getString(R.string.flight_live_gps_disabled))
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, thread.looper)
        manager.registerGnssStatusCallback(satellites, worker)
        gpsActive = true
    }

    override fun onLocationChanged(location: android.location.Location) {
        if (stopping || journey == null || simulatedStart) return
        try {
            val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1_000_000
            if (age !in 0..15_000) return
            val prior = updates.value.latest
            if (prior != null && location.time <= prior.timestampMillis) return
            // Use the same MSL/geoid correction as the rest of OsmAnd, rather than mixing an
            // ellipsoidal Android altitude with sea-level terrain and imported GPX altitudes.
            val corrected =
                net.osmand.plus.OsmAndLocationProvider.convertLocation(
                    location,
                    applicationContext as net.osmand.plus.OsmandApplication,
                )
            val sample =
                FlightSample(
                    samples.size,
                    0,
                    location.time,
                    location.latitude,
                    location.longitude,
                    corrected.altitude.takeIf { corrected.hasAltitude() },
                    location.speed.takeIf { location.hasSpeed() },
                    location.bearing.takeIf { location.hasBearing() }
                        ?: prior?.let {
                            FlightTrackMath.bearingBetween(
                                it.latitude,
                                it.longitude,
                                location.latitude,
                                location.longitude,
                            )
                        },
                    location.accuracy.takeIf { location.hasAccuracy() },
                    satellitesUsed = used,
                    satellitesFound = found,
                    soundDb = environment.soundDb.takeIf { updates.value.microphone },
                    soundSpectrum = environment.soundSpectrum.takeIf { updates.value.microphone },
                    vibrationHz = environment.vibrationHz,
                )
            acceptSample(
                sample,
                System.currentTimeMillis(),
                location.elapsedRealtimeNanos / 1_000_000,
            )
        } catch (e: Exception) {
            fail(e)
        }
    }

    /** Both GPS and the simulator use this exact persistence, sampling and phase-detection path. */
    private fun acceptSample(
        sample: FlightSample,
        nowMillis: Long,
        fixReceivedAt: Long = SystemClock.elapsedRealtime(),
    ) {
        if (stopping) return
        try {
            val previousState = tracking
            val plan = journey!!.plan
            tracking =
                tracking.accept(
                    sample,
                    nowMillis,
                    plan.preparation ?: FlightPreparation(),
                    keepRecordingAfterLanding = !simulatedStart && plan.requiresManualRecordingStop(),
                )
            val elapsed = SystemClock.elapsedRealtime()
            val previous = samples.lastOrNull()
            val normalDecision =
                FlightRecordingDecisions.decide(
                    recordingPolicy,
                    previous,
                    sample,
                    landed =
                        tracking.phase == FlightTrackingPhase.LANDED ||
                            tracking.completedFlights > previousState.completedFlights ||
                            (tracking.phase == FlightTrackingPhase.LAYOVER &&
                                previousState.phase != tracking.phase),
                    previousRouteDeviationMeters =
                        previous?.let {
                            FlightRouteHypothesis.distanceToPlanKm(plan, it)?.times(1000)?.toFloat()
                        },
                    routeDeviationMeters =
                        FlightRouteHypothesis.distanceToPlanKm(plan, sample)?.times(1000)?.toFloat(),
                )
            val layover = tracking.phase == FlightTrackingPhase.LAYOVER
            val moved =
                previous == null ||
                    FlightTerrainTilePlanner.distanceKm(
                        previous.latitude,
                        previous.longitude,
                        sample.latitude,
                        sample.longitude,
                    ) > .1
            val decision =
                if (layover)
                    normalDecision.copy(
                        shouldRecord = moved || previousState.phase != tracking.phase,
                        intervalSeconds = 900f,
                        reason =
                            if (moved || previousState.phase != tracking.phase)
                                FlightRecordingSaveReason.CADENCE_DUE
                            else FlightRecordingSaveReason.WAITING_FOR_CADENCE,
                    )
                else normalDecision
            val record = decision.shouldRecord
            if (record) {
                store!!.append(sample)
                samples.append(sample)
            }
            // A crash must never leave a terminal phase ahead of its durable landing fix.
            // stopRecording writes the terminal state after flushing the last measurement.
            if (tracking.phase != FlightTrackingPhase.LANDED &&
                (previousState.phase != tracking.phase ||
                    previousState.baselineAltitude != tracking.baselineAltitude ||
                    previousState.slowSinceMillis != tracking.slowSinceMillis ||
                    elapsed - lastStateSave >= 30_000)
            ) {
                store!!.writeState(tracking)
                lastStateSave = elapsed
            }
            updates.value =
                updates.value.copy(
                    trip =
                        if (record)
                            recordedFlightTrip(
                                journey!!.name,
                                samples.snapshot(),
                                samples.distanceMeters,
                            )
                        else updates.value.trip,
                    latest = sample,
                    receivedFixesThisSession = updates.value.receivedFixesThisSession + 1L,
                    recordingDecision = decision,
                    lastSavedReason =
                        if (record) decision.reason else updates.value.lastSavedReason,
                    tracking = tracking,
                    lastFixElapsed = fixReceivedAt,
                    error = null,
                )
            if (tracking.phase == FlightTrackingPhase.LANDED)
                stopRecording(FlightTrackingPhase.LANDED)
            else if (tracking.phase == FlightTrackingPhase.LAYOVER && !simulatedStart) {
                releaseGps()
                recorder?.stop()
                environment = FlightEnvironmentReading()
                manageLayover()
            }
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun releaseGps() {
        if (!gpsActive) return
        manager.removeUpdates(this)
        manager.unregisterGnssStatusCallback(satellites)
        gpsActive = false
        used = null
        found = null
    }

    private val endLayoverProbe = Runnable {
        if (tracking.phase == FlightTrackingPhase.LAYOVER) releaseGps()
    }
    private val layoverTick = Runnable { manageLayover() }

    private fun layoverAlarm(): PendingIntent {
        val intent =
            Intent(this, FlightRecordingService::class.java)
                .setAction(WAKE)
                .putExtra("journey", journey?.id)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= 26)
            PendingIntent.getForegroundService(this, 1, intent, flags)
        else PendingIntent.getService(this, 1, intent, flags)
    }

    /**
     * Stop GPS hardware between bounded probes; a slow stored-point cadence alone saves no GPS
     * power.
     */
    private fun manageLayover() {
        try {
            updateLayover()
        } catch (error: Exception) {
            fail(error)
        }
    }

    private fun updateLayover() {
        if (simulatedStart || stopping || !updates.value.running) return
        worker.removeCallbacks(layoverTick)
        val alarm = getSystemService(ALARM_SERVICE) as AlarmManager
        alarm.cancel(layoverAlarm())
        if (tracking.phase != FlightTrackingPhase.LAYOVER) return
        val now = System.currentTimeMillis()
        val next = tracking.resumeIfDue(now, journey?.plan?.preparation ?: FlightPreparation())
        if (next != tracking) {
            tracking = next
            store?.writeState(next)
            updates.value = updates.value.copy(tracking = next)
        }
        if (tracking.phase != FlightTrackingPhase.LAYOVER) {
            worker.removeCallbacks(endLayoverProbe)
            requestGps()
            recorder?.start(updates.value.microphone)
            nextLayoverProbeMillis = 0L
            return
        }
        if (tracking.resumeAtMillis == null) {
            stopRecording(FlightTrackingPhase.LANDED)
            return
        }
        if (nextLayoverProbeMillis == 0L) nextLayoverProbeMillis = now + 15 * 60_000L
        if (now >= nextLayoverProbeMillis) {
            nextLayoverProbeMillis = now + 15 * 60_000L
            requestGps()
            worker.removeCallbacks(endLayoverProbe)
            worker.postDelayed(endLayoverProbe, 30_000)
        }
        val wake =
            minOf(nextLayoverProbeMillis, tracking.resumeAtMillis!!).coerceAtLeast(now + 1000)
        worker.postDelayed(layoverTick, wake - now)
        if (Build.VERSION.SDK_INT < 31 || alarm.canScheduleExactAlarms())
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, layoverAlarm())
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, layoverAlarm())
    }

    /** Real recording outlives the UI; a rehearsal runs only while its flight is being viewed. */
    private fun updateSimulationActivity() {
        if (!simulatedStart || stopping) return
        val clock = simulationClock ?: return
        val visible = journey?.id in FlightUiActivity.journeys.value
        val active = FlightWorkPolicy.recordingActive(true, visible, clock.paused)
        clock.backgroundPaused = !visible
        clock.rebase(SystemClock.elapsedRealtime())
        worker.removeCallbacks(simulationTick)
        worker.removeCallbacks(batteryTick)
        if (active != simulationActive) {
            simulationActive = active
            recorder?.stop()
            environment = FlightEnvironmentReading()
            if (active) recorder?.start(updates.value.microphone)
        }
        updates.value =
            updates.value.copy(
                simulationPaused = !active,
                simulationRate = clock.rate,
                simulationBackgroundPaused = !visible,
            )
        if (active) {
            worker.post(simulationTick)
            worker.post(batteryTick)
        }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
            NOTIFICATION,
            notification(),
        )
    }

    private val simulationTick =
        object : Runnable {
            override fun run() {
                if (stopping || !simulationActive) return
                val scenario = simulation ?: return
                val clock = simulationClock ?: return
                try {
                    val target =
                        clock.advance(SystemClock.elapsedRealtime()).coerceAtMost(scenario.end)
                    // Feed every virtual second: accelerated playback must still test the real
                    // 30-minute rule.
                    while (nextSimulatedFix <= target && !stopping) {
                        val sample =
                            scenario
                                .sampleAt(nextSimulatedFix)
                                .copy(
                                    index = samples.size,
                                    soundDb =
                                        environment.soundDb.takeIf { updates.value.microphone },
                                    soundSpectrum =
                                        environment.soundSpectrum.takeIf {
                                            updates.value.microphone
                                        },
                                    vibrationHz = environment.vibrationHz,
                                )
                        acceptSample(sample, nextSimulatedFix)
                        nextSimulatedFix += 1000
                    }
                    updates.value =
                        updates.value.copy(simulationProgress = scenario.progress(target))
                    if (target >= scenario.end && !stopping)
                        stopRecording(FlightTrackingPhase.STOPPED)
                    if (!stopping && simulationActive) worker.postDelayed(this, 100)
                } catch (e: Exception) {
                    fail(e)
                }
            }
        }

    private val batteryTick =
        object : Runnable {
            override fun run() {
                if (stopping) return
                try {
                    registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
                        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        if (level >= 0 && scale > 0) {
                            val item =
                                FlightBatteryPoint(
                                    System.currentTimeMillis(),
                                    level * 100f / scale,
                                    b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                                )
                            store?.append(item)
                            battery += item
                            updates.value = updates.value.copy(battery = battery.toList())
                        }
                    }
                } catch (e: Exception) {
                    fail(e)
                    return
                }
                worker.postDelayed(this, 60_000)
            }
        }

    private fun stopRecording(phase: FlightTrackingPhase, endService: Boolean = true) {
        if (stopping) return
        stopping = true
        worker.removeCallbacks(layoverTick)
        worker.removeCallbacks(endLayoverProbe)
        runCatching { (getSystemService(ALARM_SERVICE) as AlarmManager).cancel(layoverAlarm()) }
        runCatching { releaseGps() }
        runCatching { recorder?.stop() }
        runCatching {
                FlightLiveSafety.finalFix(samples.lastOrNull(), updates.value.latest)?.let { sample
                    ->
                    store?.append(sample)
                    samples.append(sample)
                    journey?.let { j ->
                        updates.value =
                            updates.value.copy(
                                trip =
                                    recordedFlightTrip(
                                        j.name,
                                        samples.snapshot(),
                                        samples.distanceMeters,
                                    )
                            )
                    }
                }
            }
            .onFailure { updates.value = updates.value.copy(error = it.message) }
        tracking = tracking.copy(phase = phase, slowSinceMillis = null)
        runCatching { store?.writeState(tracking) }
            .onFailure { updates.value = updates.value.copy(error = it.message) }
        // Merge the append-only recording into the current metadata, retaining photo edits made by
        // the UI.
        journey?.let { j ->
            runCatching { FlightJourneyStore(this).finishRecording(j.id) }
                .onFailure { updates.value = updates.value.copy(error = it.message) }
        }
        updates.value = updates.value.copy(running = false, tracking = tracking)
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("active").apply()
        journey?.let { j ->
            runCatching { FlightScheduleManager.cancel(this, j.id) }
                .onFailure { updates.value = updates.value.copy(error = it.message) }
        }
        if (endService && !realHandoffPending) stopSelf()
    }

    private fun fail(e: Exception, journeyId: String? = updates.value.journeyId) {
        val failed =
            updates.value.takeIf { it.journeyId == journeyId }
                ?: FlightLiveState(journeyId = journeyId, simulation = simulatedStart)
        updates.value = failed.copy(error = e.message ?: e.javaClass.simpleName, running = false)
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString("error", e.message ?: e.javaClass.simpleName)
            .remove("active")
            .apply()
        stopping = true
        worker.removeCallbacks(layoverTick)
        worker.removeCallbacks(endLayoverProbe)
        runCatching { (getSystemService(ALARM_SERVICE) as AlarmManager).cancel(layoverAlarm()) }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 limits background data-sync sessions; persist the rehearsal before stopping.
        worker.post { if (simulatedStart && !stopping) stopRecording(FlightTrackingPhase.STOPPED) }
    }

    override fun onDestroy() {
        stopping = true
        serviceScope.cancel()
        worker.post {
            if (!simulatedStart) {
                // Permission revocation must not skip the remaining sensor/network cleanup.
                runCatching { manager.removeUpdates(this) }
                runCatching { manager.unregisterGnssStatusCallback(satellites) }
            }
            runCatching { recorder?.stop() }
            worker.removeCallbacks(batteryTick)
            worker.removeCallbacks(simulationTick)
            FlightNetworkAccess.release(ownerToken)
            thread.quitSafely()
            if (currentOwner === ownerToken) updates.value = updates.value.copy(running = false)
        }
        super.onDestroy()
    }

    override fun onProviderDisabled(provider: String) {
        updates.value = updates.value.copy(error = getString(R.string.flight_live_gps_disabled))
    }

    override fun onProviderEnabled(provider: String) {
        updates.value = updates.value.copy(error = null)
    }

    @Deprecated("Legacy callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun notification(simulationNotice: Boolean = simulatedStart): Notification {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val open =
            launch?.let {
                PendingIntent.getActivity(
                    this,
                    0,
                    it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
        // Stop is intentionally in the app behind confirmation, not an accidental notification tap.
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_action_gps_info)
            .setContentTitle(
                getString(
                    if (simulationNotice) R.string.flight_immersion_title
                    else R.string.flight_live_recording
                )
            )
            .setContentText(
                getString(
                    if (simulationNotice) {
                        if (simulationActive) R.string.flight_simulation_running_notice
                        else R.string.flight_simulation_paused_notice
                    } else R.string.flight_live_background
                )
            )
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        @Volatile private var currentOwner: Any? = null
        const val PREFS = "flight-recording-service"
        const val STOP = "flight.stop"
        const val POLICY = "flight.policy"
        private const val WAKE = "flight.layover.wake"
        const val ROUTE = "flight.route"
        const val MICROPHONE = "flight.microphone"
        const val CONFIRM_AIRBORNE = "flight.confirm.airborne"
        const val SIMULATION_CONTROL = "flight.simulation.control"
        private const val POLICY_DISTANCE = "distance"
        private const val POLICY_INTERVAL = "interval"
        private const val POLICY_TURN = "turn"
        private const val POLICY_DEVIATION = "deviation"
        private const val POLICY_MODE = "mode"
        private const val POLICY_FIXED_INTERVAL = "fixedInterval"
        private const val CHANNEL = "flight-recording"
        private const val NOTIFICATION = 19472
        private val updates = MutableStateFlow(FlightLiveState())
        val state = updates.asStateFlow()

        /** Reads the global next-flight policy without starting or touching the recorder. */
        internal fun readPolicy(context: Context): FlightRecordingPolicy =
            readPolicyFromPrefs(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

        /** Stores the global next-flight policy without starting or touching the recorder. */
        internal fun savePolicy(context: Context, policy: FlightRecordingPolicy) {
            val safe = policy.clamped()
            context
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putFloat(POLICY_DISTANCE, safe.cruisePointDistanceMeters)
                .putFloat(POLICY_INTERVAL, safe.maximumStraightIntervalSeconds)
                .putFloat(POLICY_TURN, safe.turnAcceleration)
                .putFloat(POLICY_DEVIATION, safe.routeDeviationAcceleration)
                .putString(POLICY_MODE, safe.mode.name)
                .putFloat(POLICY_FIXED_INTERVAL, safe.fixedIntervalSeconds)
                .apply()
        }

        private fun readPolicyFromPrefs(prefs: SharedPreferences): FlightRecordingPolicy {
            val mode =
                prefs.getString(POLICY_MODE, FlightRecordingMode.ADAPTIVE.name)?.let { raw ->
                    runCatching { FlightRecordingMode.valueOf(raw) }.getOrNull()
                } ?: FlightRecordingMode.ADAPTIVE
            return FlightRecordingPolicy(
                    cruisePointDistanceMeters =
                        prefs.getFloat(
                            POLICY_DISTANCE,
                            FlightRecordingPolicy.DEFAULT_CRUISE_DISTANCE_METERS,
                        ),
                    maximumStraightIntervalSeconds =
                        prefs.getFloat(
                            POLICY_INTERVAL,
                            FlightRecordingPolicy.DEFAULT_MAXIMUM_INTERVAL_SECONDS,
                        ),
                    turnAcceleration =
                        prefs.getFloat(
                            POLICY_TURN,
                            FlightRecordingPolicy.DEFAULT_TURN_ACCELERATION,
                        ),
                    routeDeviationAcceleration =
                        prefs.getFloat(
                            POLICY_DEVIATION,
                            FlightRecordingPolicy.DEFAULT_ROUTE_DEVIATION_ACCELERATION,
                        ),
                    mode = mode,
                    fixedIntervalSeconds =
                        prefs.getFloat(
                            POLICY_FIXED_INTERVAL,
                            FlightRecordingPolicy.DEFAULT_FIXED_INTERVAL_SECONDS,
                        ),
                )
                .clamped()
        }

        fun start(context: Context, id: String) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, FlightRecordingService::class.java).putExtra("journey", id),
            )

        fun simulate(context: Context, id: String) =
            ContextCompat.startForegroundService(
                context,
                Intent(context, FlightRecordingService::class.java)
                    .putExtra("journey", id)
                    .putExtra("simulation", true),
            )

        fun simulationControl(context: Context, rate: Int, paused: Boolean, journeyId: String?) =
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(SIMULATION_CONTROL)
                    .putExtra("journey", journeyId)
                    .putExtra("rate", rate)
                    .putExtra("paused", paused)
            )

        fun stop(context: Context, journeyId: String?) =
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(STOP)
                    .putExtra("journey", journeyId)
            )

        fun confirmAirborne(context: Context, journeyId: String?) =
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(CONFIRM_AIRBORNE)
                    .putExtra("journey", journeyId)
            )

        fun microphone(context: Context, enabled: Boolean, journeyId: String?) =
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(MICROPHONE)
                    .putExtra("journey", journeyId)
                    .putExtra("enabled", enabled)
            )

        fun policy(context: Context, policy: FlightRecordingPolicy, journeyId: String?) {
            val safe = policy.clamped()
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(POLICY)
                    .putExtra("journey", journeyId)
                    .putExtra(POLICY_DISTANCE, safe.cruisePointDistanceMeters)
                    .putExtra(POLICY_INTERVAL, safe.maximumStraightIntervalSeconds)
                    .putExtra(POLICY_TURN, safe.turnAcceleration)
                    .putExtra(POLICY_DEVIATION, safe.routeDeviationAcceleration)
                    .putExtra(POLICY_MODE, safe.mode.name)
                    .putExtra(POLICY_FIXED_INTERVAL, safe.fixedIntervalSeconds)
            )
        }

        fun route(
            context: Context,
            journeyId: String?,
            stops: List<FlightStop>,
            preparation: FlightPreparation? = null,
        ) {
            require(validEditableFlightStops(stops))
            context.startService(
                Intent(context, FlightRecordingService::class.java)
                    .setAction(ROUTE)
                    .putExtra("journey", journeyId)
                    .putExtra("preparation", preparation?.toJson()?.toString())
                    .putExtra("routeNames", stops.map { it.name.take(256) }.toTypedArray())
                    .putExtra(
                        "routeLatitudes",
                        stops.map { it.latitude ?: Double.NaN }.toDoubleArray(),
                    )
                    .putExtra(
                        "routeLongitudes",
                        stops.map { it.longitude ?: Double.NaN }.toDoubleArray(),
                    )
                    .putExtra("routeTypes", stops.map { it.type.name }.toTypedArray())
            )
        }
    }
}
