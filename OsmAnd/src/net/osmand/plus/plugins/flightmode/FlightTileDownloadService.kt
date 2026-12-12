package net.osmand.plus.plugins.flightmode

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.osmand.plus.OsmandApplication
import net.osmand.plus.R

/** User-requested downloads belong to a foreground service, not a visible tab or ViewModel. */
class FlightTileDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val queue = linkedSetOf<String>()
    private var task: Job? = null
    private var activeId: String? = null
    private val wakeLock by lazy {
        requireNotNull(getSystemService(PowerManager::class.java)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OsmAnd:FlightTileDownload").apply {
            setReferenceCounted(false)
        }
    }
    private val preferences by lazy { getSharedPreferences("flight-tile-downloads", MODE_PRIVATE) }
    private val store by lazy { FlightJourneyStore(this) }
    private val repository = lazy { FlightTerrainRepository(application as OsmandApplication) }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        queue.addAll(preferences.getStringSet("pending", emptySet()).orEmpty())
        if (Build.VERSION.SDK_INT >= 26) {
            requireNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.flight_download_background), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(ID)
        if (intent?.action == PAUSE) {
            if (id != null) {
                queue.remove(id)
                publish(id, (updates.value[id] ?: FlightTerrainStatus()).copy(phase = FlightTerrainPhase.PAUSED, bytesPerSecond = 0))
                persist()
                if (activeId == id) task?.cancel()
            }
            if (queue.isNotEmpty()) {
                val notification = notification(queue.first(), updates.value[queue.first()] ?: FlightTerrainStatus())
                if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                else startForeground(NOTIFICATION, notification)
            }
            if (activeId == null) startNext()
        } else {
            if (id != null) {
                queue.add(id)
                mutableUpdates.value = mutableUpdates.value + (id to FlightTerrainStatus(phase = FlightTerrainPhase.DOWNLOADING,
                    message = if (activeId != null && activeId != id) getString(R.string.flight_download_queued) else null))
                if (activeId == id) task?.cancel()
            }
            persist()
            val shownId = activeId ?: queue.firstOrNull()
            val notification = notification(shownId, updates.value[shownId] ?: FlightTerrainStatus(phase = FlightTerrainPhase.DOWNLOADING))
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIFICATION, notification)
            startNext()
        }
        return START_REDELIVER_INTENT
    }

    private fun persist() {
        preferences.edit().putStringSet("pending", queue.toSet()).apply()
    }

    private fun startNext() {
        if (activeId != null || task?.isActive == true) return
        val id = queue.firstOrNull() ?: run { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        activeId = id
        task = scope.launch {
            try {
                // Sorting/grouping an entire corridor and processing every completion are worker
                // tasks. Only the throttled UI/notification updates need the main dispatcher.
                val quote = withContext(Dispatchers.IO) {
                    val journey = store.load(id)
                    val assets = journey.offlineRequest
                    val requests = ArrayList<FlightOfflineRequest>(assets.terrainTiles.size + assets.standardSatelliteTiles.size)
                    assets.terrainTiles.forEach { requests.add(FlightOfflineRequest(it, false, 0)) }
                    assets.standardSatelliteTiles.forEach { requests.add(FlightOfflineRequest(it, true, 0)) }
                    require(requests.isNotEmpty()) { "No saved tile request" }
                    requests.sortBy { it.tile.zoom }
                    FlightOfflineQuote(requests,
                        journey.plan.stops.mapNotNull { s -> s.latitude?.let { lat -> s.longitude?.let { lat to it } } },
                        journey.plan.preparation?.bands.orEmpty())
                }
                publish(id, FlightTerrainStatus(phase = FlightTerrainPhase.DOWNLOADING,
                    requestedTiles = quote.terrainCount, requestedSatelliteTiles = quote.satelliteCount))
                // An offline verification of already cached files must still be allowed.
                var firstPass = true
                while (isActive) {
                    if (!firstPass && !connected()) {
                        publish(id, (updates.value[id] ?: FlightTerrainStatus()).copy(
                            phase = FlightTerrainPhase.DOWNLOADING, bytesPerSecond = 0,
                            message = getString(R.string.flight_download_waiting_network)))
                        delay(30_000)
                        continue
                    }
                    firstPass = false
                    val result = try {
                        wakeLock.acquire(10 * 60 * 1000L)
                        withContext(Dispatchers.Default) {
                            repository.value.preloadPrepared(quote) { status ->
                                withContext(Dispatchers.Main.immediate) {
                                    if (!wakeLock.isHeld) wakeLock.acquire(10 * 60 * 1000L)
                                    publish(id, status)
                                }
                            }
                        }
                    } finally {
                        if (wakeLock.isHeld) wakeLock.release()
                    }
                    withContext(Dispatchers.IO) { store.updateVerifiedOfflineAssets(id, result.inspected, result.assets) }
                    if (!result.retryable) {
                        // A permanent missing/corrupt tile must not starve the next journey.
                        publish(id, result.status)
                        break
                    }
                    // Only server throttling and transport failures keep the request queued.
                    publish(id, result.status.copy(phase = FlightTerrainPhase.DOWNLOADING, bytesPerSecond = 0))
                    delay(30_000)
                }
                queue.remove(id)
                persist()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                publish(id, (updates.value[id] ?: FlightTerrainStatus()).copy(phase = FlightTerrainPhase.ERROR,
                    bytesPerSecond = 0, message = e.message))
                queue.remove(id)
                persist()
            } finally {
                activeId = null
                task = null
                if (scope.isActive) startNext()
            }
        }
    }

    private fun connected(): Boolean {
        val manager = requireNotNull(getSystemService(ConnectivityManager::class.java))
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun publish(id: String, status: FlightTerrainStatus) {
        mutableUpdates.value = mutableUpdates.value + (id to status)
        if (activeId == id) requireNotNull(getSystemService(NotificationManager::class.java)).notify(NOTIFICATION, notification(id, status))
    }

    private fun notification(id: String?, status: FlightTerrainStatus): android.app.Notification {
        val pause = Intent(this, FlightTileDownloadService::class.java).setAction(PAUSE).putExtra(ID, id)
        val action = PendingIntent.getService(this, 0, pause, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_action_import)
            .setContentTitle(getString(R.string.flight_download_background))
            .setContentText(status.message ?: getString(R.string.flight_download_background))
            .setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(status.requestedTiles + status.requestedSatelliteTiles,
                status.availableTiles + status.satelliteTiles, status.requestedTiles + status.requestedSatelliteTiles == 0)
            .addAction(0, getString(R.string.flight_plan_pause_label), action).build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        activeId?.let { publish(it, (updates.value[it] ?: FlightTerrainStatus()).copy(
            phase = FlightTerrainPhase.PAUSED, bytesPerSecond = 0, message = getString(R.string.flight_download_system_paused))) }
        scope.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (repository.isInitialized()) repository.value.close()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "flight-tile-downloads"
        private const val NOTIFICATION = 7834
        private const val ID = "journey_id"
        private const val PAUSE = "pause"
        private val mutableUpdates = MutableStateFlow<Map<String, FlightTerrainStatus>>(emptyMap())
        internal val updates = mutableUpdates.asStateFlow()

        internal fun start(context: Context, id: String) {
            ContextCompat.startForegroundService(context, Intent(context, FlightTileDownloadService::class.java).putExtra(ID, id))
        }

        internal fun pause(context: Context, id: String) {
            if (updates.value[id]?.phase == FlightTerrainPhase.DOWNLOADING)
                context.startService(Intent(context, FlightTileDownloadService::class.java).setAction(PAUSE).putExtra(ID, id))
        }
    }
}
