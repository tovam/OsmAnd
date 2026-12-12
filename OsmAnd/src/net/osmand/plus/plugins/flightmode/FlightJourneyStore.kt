package net.osmand.plus.plugins.flightmode

import androidx.exifinterface.media.ExifInterface
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import net.osmand.IndexConstants
import net.osmand.plus.OsmandApplication
import net.osmand.plus.media.MediaMetadataUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Persists one editable flight log and exports a portable archive. */
class FlightJourneyStore(private val context: Context) {
	private data class DetectedPhotoTimestamp(
		val timestampMillis: Long,
		val source: FlightPhotoTimestampSource,
        val utcOffsetMinutes: Int? = null, val localTimestampMillis: Long? = null
	)

	private val journeysDirectory = File(context.filesDir, JOURNEYS_DIRECTORY).also { it.mkdirs() }
	private val mediaDirectory = File(context.filesDir, MEDIA_DIRECTORY).also { it.mkdirs() }

    internal fun storageProtectionSnapshot(): Pair<String, List<FlightJourney>> = synchronized(STORE_LOCK) {
        val retained = journeyFiles().map { file ->
            val parsed = journeyFromJson(JSONObject(android.util.AtomicFile(file).openRead().bufferedReader().use { it.readText() })) {
                name -> File(mediaDirectory, name).absolutePath
            }
            FlightRecordingStore(context, parsed.id).merge(parsed)
        }
        storageLibrarySignature() to retained
    }

    private fun storageLibrarySignature(): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        journeyFiles().sortedBy { it.name }.forEach { file ->
            digest.update(file.name.toByteArray(Charsets.UTF_8))
            digest.update(java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
            FlightRecordingStore(context, file.nameWithoutExtension).updateStorageSignature(digest)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    internal fun <T> withUnchangedStorageLibrary(signature: String, block: () -> T): T = synchronized(STORE_LOCK) {
        if (storageLibrarySignature() != signature) throw IOException(context.getString(net.osmand.plus.R.string.flight_storage_scan_changed))
        block()
    }

	fun storageUsage(
		currentJourneyId: String?,
		currentPhotos: List<FlightPhotoAttachment>,
		currentOfflineAssets: FlightOfflineAssets
	): FlightStorageUsage {
		val currentJournalBytes = currentJourneyId?.let { id ->
			runCatching {
				File(journeysDirectory, "${validatedId(id)}.$JOURNEY_FILE_EXTENSION")
					.takeIf(File::isFile)?.length()?.plus(FlightRecordingStore(context,id).sizeBytes()) ?: 0L
			}.getOrDefault(0L)
		} ?: 0L
		val mediaRoot = runCatching { mediaDirectory.canonicalFile }.getOrNull()
		val currentPhotosBytes = currentPhotos.mapNotNull { photo ->
			runCatching { File(photo.localPath).canonicalFile }.getOrNull()
		}.filter { file ->
			file.isFile && mediaRoot != null && file.parentFile == mediaRoot
		}.distinctBy(File::getAbsolutePath).sumOf(File::length)
		val currentTerrainBytes = currentOfflineAssets.terrainTiles
			.map(::terrainFile)
			.filter { it.isFile && it.length() > 0L }
			.distinctBy(File::getAbsolutePath)
			.sumOf(File::length)
		val currentSatelliteStandardBytes = currentOfflineAssets.standardSatelliteTiles
			.map(::standardSatelliteFile)
			.filter { it.isFile && it.length() > 0L }
			.distinctBy(File::getAbsolutePath)
			.sumOf(File::length)

		val terrainRoot = File(context.filesDir, FLIGHT_TERRAIN_DIRECTORY)
		val terrainBytes = treeSize(File(context.filesDir, TERRARIUM_DIRECTORY))
		val satelliteSourceBytes = treeSize(File(context.filesDir, FlightSatelliteSource.CACHE_DIRECTORY))
		val satelliteRenderBytes = treeSize(File(context.filesDir, FlightSatelliteSource.RENDER_CACHE_DIRECTORY))
		val nativeMapRenderBytes = treeSize(File(context.filesDir, FlightNativeMapTextureRepository.CACHE_DIRECTORY))
		val categorizedTerrainBytes = terrainBytes + satelliteSourceBytes + satelliteRenderBytes + nativeMapRenderBytes
		val otherTerrainBytes = (treeSize(terrainRoot) - categorizedTerrainBytes).coerceAtLeast(0L)
		val allJournalBytes = treeSize(journeysDirectory)
		val allPhotosBytes = treeSize(mediaDirectory)
		val allFlightFilesBytes = context.filesDir.listFiles().orEmpty()
			.filter { it.name.startsWith("flight-") }
			.sumOf(::treeSize)
		val knownPrivateBytes = allJournalBytes + allPhotosBytes + treeSize(terrainRoot)

		val installedGraphicsBytes = (context.applicationContext as? OsmandApplication)?.let { app ->
			treeSize(File(app.getAppPath(IndexConstants.MODEL_3D_DIR), FlightAircraftModelProvider.MODEL_DIRECTORY_NAME))
		} ?: 0L
		return FlightStorageUsage(
			currentJournalBytes = currentJournalBytes,
			currentPhotosBytes = currentPhotosBytes,
			currentTerrainBytes = currentTerrainBytes,
			currentSatelliteStandardBytes = currentSatelliteStandardBytes,
			allJournalBytes = allJournalBytes,
			allPhotosBytes = allPhotosBytes,
			terrainBytes = terrainBytes,
			satelliteSourceBytes = satelliteSourceBytes,
			satelliteRenderBytes = satelliteRenderBytes,
			nativeMapRenderBytes = nativeMapRenderBytes,
			graphicsBytes = assetTreeSize(FLIGHT_GRAPHICS_ASSET_DIRECTORY) + installedGraphicsBytes,
			otherBytes = otherTerrainBytes + (allFlightFilesBytes - knownPrivateBytes).coerceAtLeast(0L)
		)
	}

	/**
	 * Finds immutable Standard imagery and Terrarium tiles already present for this journey.
	 * The manifest gives a journal logical ownership while files remain physically shared once.
	 */
	fun discoverOfflineAssets(
		plan: FlightPlan,
		trip: FlightTrip,
		previous: FlightOfflineAssets = FlightOfflineAssets()
	): FlightOfflineAssets {
		val planned = FlightTerrainTilePlanner.trackCorridorPlan(trip.samples, plan.terrainCorridorKm)
			?: FlightTerrainTilePlanner.corridorPlan(plan.stops, plan.terrainCorridorKm)
		val plannedTiles = planned?.tiles.orEmpty()
		return FlightOfflineAssets(
			terrainTiles = normalizedTiles(previous.terrainTiles + plannedTiles)
				.filter { terrainFile(it).isUsableFile() },
			standardSatelliteTiles = normalizedTiles(previous.standardSatelliteTiles + plannedTiles)
				.filter { standardSatelliteFile(it).isUsableFile() }
		)
	}

	private fun treeSize(root: File): Long {
		if (!root.exists()) return 0L
		val pending = java.util.ArrayDeque<File>()
		pending.add(root)
		var bytes = 0L
		while (pending.isNotEmpty()) {
			val file = pending.removeLast()
			when {
				file.isFile -> bytes += file.length()
				file.isDirectory -> file.listFiles().orEmpty().forEach(pending::add)
			}
		}
		return bytes
	}

	private fun assetTreeSize(path: String): Long {
		val children = context.assets.list(path).orEmpty()
		if (children.isEmpty()) {
			return runCatching { context.assets.open(path).use { input ->
				var total = 0L
				val buffer = ByteArray(16 * 1_024)
				while (true) {
					val count = input.read(buffer)
					if (count < 0) break
					total += count
				}
				total
			} }.getOrDefault(0L)
		}
		return children.sumOf { child -> assetTreeSize("$path/$child") }
	}

	fun list(onPartial: (List<FlightJourneySummary>) -> Unit = {}): List<FlightJourneySummary> {
		val summaries = mutableListOf<FlightJourneySummary>()
		// No STORE_LOCK: a metadata list must not wait behind photo serialization or a recorder.
		for (file in journeyFiles().sortedByDescending(File::lastModified)) {
			if (Thread.currentThread().isInterrupted) throw InterruptedException()
			runCatching { FlightJournalSummaries.read(file) }.getOrNull()?.let { summaries += it }
			onPartial(summaries.sortedByDescending { it.updatedAtMillis })
		}
		return summaries.sortedByDescending { it.updatedAtMillis }
	}

	/** Returns the newest journal containing the exact same ordered GPX trace, if one exists. */
	fun findMatchingJourney(trip: FlightTrip): FlightJourneySummary? {
		val expectedFingerprint = FlightTripFingerprint.create(trip)
		return journeyFiles().mapNotNull { file ->
			runCatching {
				val root = JSONObject(file.readText())
				val storedFingerprint = root.optString("tripFingerprint").ifBlank {
					FlightTripFingerprint.create(tripFromJson(root.getJSONObject("trip")))
				}
				if (storedFingerprint == expectedFingerprint) summaryFromJson(root, file) else null
			}.getOrNull()
		}.maxByOrNull { it.updatedAtMillis }
	}

	private fun journeyFiles(): List<File> = journeysDirectory.listFiles()
		.orEmpty()
		.filter { it.isFile && it.extension == JOURNEY_FILE_EXTENSION }

	private fun summaryFromJson(root: JSONObject, file: File): FlightJourneySummary {
		val planJson = root.optJSONObject("plan")
		val plan = planFromJson(planJson)
		val assets = root.optJSONObject("offlineAssets")
		return FlightJourneySummary(
			id = root.getString("id"),
			name = FlightJourneyNaming.updated(root.optString("name").ifBlank { "Journal de vol" }, plan, plan),
			updatedAtMillis = root.optLong("updatedAtMillis", file.lastModified()),
			sampleCount = root.optJSONObject("trip")?.optJSONArray("samples")?.length() ?: 0,
			photoCount = root.optJSONArray("photos")?.length() ?: 0,
			simulation = root.optBoolean("simulation", false),
			departureMillis = planJson?.optJSONObject("preparation")?.optNullableLong("departure")
				?.takeIf { it > 0L },
			terrainTileCount = assets?.optJSONArray("terrainTiles")?.length() ?: 0,
			satelliteTileCount = assets?.optJSONArray("standardSatelliteTiles")?.length() ?: 0,
		)
	}

	fun save(journey: FlightJourney): FlightJourney =
		save(journey, mergeRecording = true)

	/**
	 * Writes editable journal metadata while this exact real flight is still being recorded.
	 *
	 * The recorder owns the append-only measurement log until it stops. Reading that log here would
	 * serialize an arbitrary-length replay behind GPS fsyncs and make a UI-only save wait for every
	 * recorded event. Use the recorder's last durable snapshot, even if the UI is hidden, filtered
	 * or behind on updates. If the recorder stopped meanwhile, use the ordinary merged save.
	 */
	fun saveActiveRecordingMetadata(journey: FlightJourney): FlightJourney = synchronized(STORE_LOCK) {
		val live = FlightRecordingService.state.value
		val trip = live.trip
		if (trip != null && canSaveActiveRecordingMetadata(live, journey.id)) {
			save(journey.copy(trip = trip, batteryHistory = live.battery), mergeRecording = false)
		} else save(journey)
	}

	private fun save(
		journey: FlightJourney,
		mergeRecording: Boolean
	): FlightJourney = synchronized(STORE_LOCK) {
		val target=File(journeysDirectory,"${validatedId(journey.id)}.$JOURNEY_FILE_EXTENSION")
		val (previousAssets, previousRequest) = if (target.isFile || File(target.path + ".bak").isFile)
			FlightJournalSummaries.readManifests(android.util.AtomicFile(target).openRead().bufferedReader())
		else FlightOfflineAssets() to FlightOfflineAssets()
		val recorded=if (mergeRecording) FlightRecordingStore(context,journey.id).merge(journey) else journey
		// A new download replaces the request, not the verified files. A metadata-only edit
		// has no request and must leave the worker's existing manifest intact.
		val request = recorded.offlineRequest.takeIf {
			it.terrainTiles.isNotEmpty() || it.standardSatelliteTiles.isNotEmpty()
		} ?: previousRequest
		// Requests are not completed assets. Verification belongs to the explicit offline worker.
		val combined=FlightOfflineAssets((recorded.offlineAssets.terrainTiles+previousAssets.terrainTiles).distinct(),
			(recorded.offlineAssets.standardSatelliteTiles+previousAssets.standardSatelliteTiles).distinct())
		val storedJourney = recorded.copy(
			offlineRequest=request,
			offlineAssets = combined
		)
		writeSnapshot(storedJourney)
	}

	/** Caller holds STORE_LOCK and has already reconciled measurements and offline assets. */
	private fun writeSnapshot(storedJourney: FlightJourney): FlightJourney {
		val destination = File(journeysDirectory, "${validatedId(storedJourney.id)}.$JOURNEY_FILE_EXTENSION")
		val atomic = android.util.AtomicFile(destination)
		val stream = atomic.startWrite()
		try { stream.write(journeyToJson(storedJourney).toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
		catch (error: Exception) { atomic.failWrite(stream); throw error }
		// A disposable index failure must not turn a successful journal write into data loss.
		runCatching { FlightJournalSummaries.write(destination, storedJourney.toLibrarySummary()) }
		return storedJourney
	}

	/** Remove only a fully published private copy; never remove an active or scheduled flight. */
	internal fun removeVerifiedCloudCopy(id: String, updatedAt: Long, remotePhotos: Set<String>) = synchronized(STORE_LOCK) {
		val safeId = validatedId(id)
		val live = FlightRecordingService.state.value
		val journey = load(id)
		if (!canRemovePublishedFlight(journey, updatedAt, remotePhotos,
				recording = live.running && live.journeyId == id,
				scheduledOnDevice = FlightScheduleManager.scheduled(context, id) != null)) {
			throw IOException("removal_unverified")
		}
		val journal = File(journeysDirectory, "$safeId.$JOURNEY_FILE_EXTENSION")
		// Never touch gallery originals, shared media or the shared terrain/satellite stores.
		val referenced = journeyFiles().filter { it != journal }.flatMap { other ->
			val photos = JSONObject(other.readText()).optJSONArray("photos") ?: JSONArray()
			(0 until photos.length()).map { photos.getJSONObject(it).getString("storageName") }
		}.toSet()
		val photoFiles = journey.photos.map { File(it.localPath) }.distinct().filter {
			it.parentFile?.canonicalFile == mediaDirectory.canonicalFile && it.name !in referenced && it.isFile
		}
		val recordingRoot = File(context.filesDir, "flight-recordings")
		val targets = listOf(journal, File(journal.path + ".bak"), File(journal.path + ".new"),
			FlightJournalSummaries.sidecar(journal)) + photoFiles +
			listOf(".jsonl", ".state", ".state.bak", ".state.new").map { File(recordingRoot, safeId + it) }
		if (targets.any { it.exists() && (!it.isFile || android.system.OsConstants.S_ISLNK(android.system.Os.lstat(it.path).st_mode)) }) throw IOException("removal_unverified")
		FlightScheduleManager.cancel(context, id)
		// The server archive was checksum-verified by the caller; stop at the first filesystem error.
		for (target in targets) if (target.exists() && !target.delete()) throw IOException("removal_unverified")
	}

	/** Stop has flushed the final fix. Read the latest metadata and merge the log exactly once. */
	internal fun finishRecording(id: String): FlightJourney = synchronized(STORE_LOCK) {
		val latest = load(id)
		writeSnapshot(latest.copy(
			updatedAtMillis = System.currentTimeMillis(),
			plan = latest.plan.copy(preparation = latest.plan.preparation?.copy(automatic = false)),
		))
	}

	/** A completed check replaces only its own inventory, without losing unrelated assets or edits. */
	fun updateVerifiedOfflineAssets(id: String, requested: FlightOfflineAssets, verified: FlightOfflineAssets): FlightJourney = synchronized(STORE_LOCK) {
		val latest = load(id)
		val terrain = requested.terrainTiles.toHashSet()
		val satellite = requested.standardSatelliteTiles.toHashSet()
		val assets = FlightOfflineAssets(
			(latest.offlineAssets.terrainTiles.filterNot { it in terrain } + verified.terrainTiles).distinct(),
			(latest.offlineAssets.standardSatelliteTiles.filterNot { it in satellite } + verified.standardSatelliteTiles).distinct()
		)
		writeSnapshot(latest.copy(offlineAssets = assets))
	}

	fun load(id: String): FlightJourney = load(id, startingRecorder = false)

	internal fun load(id: String, startingRecorder: Boolean): FlightJourney = synchronized(STORE_LOCK) {
		val file = File(journeysDirectory, "${validatedId(id)}.$JOURNEY_FILE_EXTENSION")
		if (!file.isFile && !File(file.path + ".bak").isFile) throw IOException("Journal de vol introuvable")
		val loaded = journeyFromJson(JSONObject(android.util.AtomicFile(file).openRead().bufferedReader().use { it.readText() })) { storageName ->
			File(mediaDirectory, flightPhotoStorageName(storageName)).absolutePath
		}
		if (loaded.id != id || (startingRecorder && loaded.simulation))
			throw IOException(context.getString(net.osmand.plus.R.string.flight_recording_inconsistent))
		FlightRecordingStore(context, id).merge(loaded, startingRecorder)
	}

	fun isJourneyArchive(uri: Uri): Boolean = context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
		val first = input.read()
		val second = input.read()
		first == 'P'.code && second == 'K'.code
	} ?: false

	fun importArchive(uri: Uri): FlightJourney = FlightTileStorageGate.read { importArchiveLocked(uri) }

    private fun importArchiveLocked(uri: Uri): FlightJourney {
		val importedMedia = linkedMapOf<String, String>()
		val createdPhotos = mutableListOf<File>()
		val inventory = FlightArchiveInventory()
		var saved = false
		try {
			val importedTerrainTiles = linkedSetOf<TerrainTileId>()
			val importedSatelliteTiles = linkedSetOf<TerrainTileId>()
			var journeyJson: String? = null
			var totalBytes = 0L
			context.contentResolver.openInputStream(uri)?.buffered()?.use { raw ->
				ZipInputStream(raw).use { zip ->
					while (true) {
						val entry = zip.nextEntry ?: break
						val terrainTile = archiveTileId(entry.name, OFFLINE_TERRAIN_ENTRY_PREFIX, "png")
						val satelliteTile = archiveTileId(entry.name, OFFLINE_SATELLITE_ENTRY_PREFIX, "jpg")
						inventory.accept(entry.name, entry.isDirectory, terrainTile != null || satelliteTile != null)
						when {
							entry.isDirectory || entry.name == TRACK_GPX_ENTRY -> {
								// Even ignored GPX/directory bytes count toward the decompression limit.
								totalBytes += drainLimited(zip, MAXIMUM_ARCHIVE_BYTES - totalBytes)
							}
							entry.name == JOURNEY_JSON_ENTRY -> {
								val bytes = readLimited(zip, minOf(MAXIMUM_JSON_BYTES, MAXIMUM_ARCHIVE_BYTES - totalBytes))
								totalBytes += bytes.size
								journeyJson = bytes.toString(Charsets.UTF_8)
							}
							entry.name.startsWith("photos/") -> {
								val archiveName = entry.name.substringAfter('/')
								val destination = File(mediaDirectory, "${UUID.randomUUID()}_${safeFileName(archiveName)}")
								createdPhotos += destination
								destination.outputStream().buffered().use { output ->
									totalBytes += copyLimited(zip, output, MAXIMUM_ARCHIVE_BYTES - totalBytes)
								}
								importedMedia[archiveName] = destination.absolutePath
							}
							terrainTile != null -> {
								totalBytes += importOfflineTile(
									zip,
									terrainFile(terrainTile),
									MAXIMUM_ARCHIVE_BYTES - totalBytes
								)
								importedTerrainTiles += terrainTile
								publishImportedTile(terrainTile, false, terrainFile(terrainTile))
							}
							satelliteTile != null -> {
								totalBytes += importOfflineTile(
									zip,
									standardSatelliteFile(satelliteTile),
									MAXIMUM_ARCHIVE_BYTES - totalBytes
								)
								importedSatelliteTiles += satelliteTile
								publishImportedTile(satelliteTile, true, standardSatelliteFile(satelliteTile))
							}
						}
						zip.closeEntry()
					}
				}
			} ?: throw IOException("Impossible d’ouvrir cette archive")
			val root = JSONObject(journeyJson ?: throw IOException("Archive sans journey.json"))
			val photoManifest = root.optJSONArray("photos") ?: JSONArray()
			inventory.requirePhotoManifest((0 until photoManifest.length()).map {
				photoManifest.getJSONObject(it).getString("storageName")
			})
			val parsed = journeyFromJson(root) { storageName ->
				importedMedia[storageName] ?: throw IOException("invalid_archive")
			}
			val importedAssets = FlightOfflineAssets(
				terrainTiles = normalizedTiles(parsed.offlineAssets.terrainTiles + importedTerrainTiles)
					.filter { terrainFile(it).isUsableFile() },
				standardSatelliteTiles = normalizedTiles(parsed.offlineAssets.standardSatelliteTiles + importedSatelliteTiles)
					.filter { standardSatelliteFile(it).isUsableFile() }
			)
			val now = System.currentTimeMillis()
			return save(
				parsed.copy(
					id = UUID.randomUUID().toString(),
					updatedAtMillis = now,
					plan = parsed.plan.copy(preparation = parsed.plan.preparation?.copy(automatic = false)),
					offlineAssets = importedAssets
				)
			).also { saved = true }
		} catch (error: IOException) {
			if (error.message == "invalid_archive") throw IOException(context.getString(net.osmand.plus.R.string.flight_archive_invalid), error)
			throw error
		} finally {
			// These UUID-named copies were created by this import, never gallery originals.
			if (!saved) createdPhotos.forEach { it.delete() }
		}
	}

	fun exportArchive(journey: FlightJourney, uri: Uri) {
		val portableJourney = journey.copy(
			offlineAssets = discoverOfflineAssets(journey.plan, journey.trip, journey.offlineAssets)
		)
		val archiveNames = portableJourney.photos.associate { photo ->
			photo.id to "${safeFileName(photo.id)}_${safeFileName(photo.fileName)}"
		}
		if (portableJourney.photos.any { !File(it.localPath).isFile }) {
			throw IOException(context.getString(net.osmand.plus.R.string.flight_archive_photo_missing))
		}
		context.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { raw ->
			ZipOutputStream(raw).use { zip ->
				zip.putNextEntry(ZipEntry(JOURNEY_JSON_ENTRY))
				zip.write(journeyToJson(portableJourney, archiveNames).toString(2).toByteArray())
				zip.closeEntry()
				zip.putNextEntry(ZipEntry(TRACK_GPX_ENTRY))
				zip.write(buildGpx(portableJourney).toByteArray())
				zip.closeEntry()
				portableJourney.photos.forEach { photo ->
					val file = File(photo.localPath)
					zip.putNextEntry(ZipEntry("photos/${archiveNames.getValue(photo.id)}"))
					file.inputStream().buffered().use { it.copyTo(zip) }
					zip.closeEntry()
				}
				portableJourney.offlineAssets.terrainTiles.forEach { tile ->
					writeFileEntry(zip, terrainFile(tile), offlineEntryName(OFFLINE_TERRAIN_ENTRY_PREFIX, tile, "png"))
				}
				portableJourney.offlineAssets.standardSatelliteTiles.forEach { tile ->
					writeFileEntry(zip, standardSatelliteFile(tile), offlineEntryName(OFFLINE_SATELLITE_ENTRY_PREFIX, tile, "jpg"))
				}
			}
		} ?: throw IOException("Impossible de créer l’archive")
	}

	fun importPhotos(uris: List<Uri>, trip: FlightTrip?, confirmedUtcOffsetMinutes: Int): List<FlightPhotoAttachment> = uris.mapNotNull { uri ->
		var ownedCopy: File? = null
		runCatching {
			val originalName = displayName(uri) ?: "photo.jpg"
			val extension = originalName.substringAfterLast('.', "jpg")
				.lowercase(Locale.ROOT)
				.replace(Regex("[^a-z0-9]"), "")
				.take(8)
				.ifBlank { "jpg" }
			val destination = File(mediaDirectory, "${UUID.randomUUID()}.$extension")
			ownedCopy = destination
			context.contentResolver.openInputStream(uri)?.buffered()?.use { input ->
				destination.outputStream().buffered().use { output -> input.copyTo(output) }
			} ?: throw IOException("Photo inaccessible")
			val detectedTimestamp = photoTimestamp(uri, destination, originalName, confirmedUtcOffsetMinutes)
			val timestamp = detectedTimestamp?.timestampMillis
			FlightPhotoAttachment(
				id = UUID.randomUUID().toString(),
				fileName = originalName,
				localPath = destination.absolutePath,
				timestampMillis = timestamp,
				matchedSamplePosition = matchPhotoPosition(trip, timestamp),
				timestampSource = detectedTimestamp?.source,
                captureUtcOffsetMinutes = detectedTimestamp?.utcOffsetMinutes,
                captureLocalTimestampMillis = detectedTimestamp?.localTimestampMillis,
				cameraVerticalFieldOfViewDegrees = FlightPhotoPerspective.detectVerticalFieldOfViewDegrees(destination)
			)
		}.onFailure { ownedCopy?.delete() }.getOrNull()
	}

	/**
	 * Re-runs the metadata checks for legacy attachments saved before date recovery was added.
	 * The copied file modification time is a weak fallback (it can be the import time), so it is
	 * accepted only when it overlaps the recorded trip.
	 */
	fun redetectMissingPhotoTimestamp(
		photo: FlightPhotoAttachment,
		trip: FlightTrip?
	): FlightPhotoAttachment {
		if (photo.timestampMillis != null) return photo
		val file = File(photo.localPath)
		if (!file.isFile) return photo
		val detectedTimestamp = storedPhotoTimestamp(file, photo.fileName, trip) ?: return photo
		return photo.copy(
			timestampMillis = detectedTimestamp.timestampMillis,
			timestampSource = detectedTimestamp.source,
            captureUtcOffsetMinutes = detectedTimestamp.utcOffsetMinutes,
            captureLocalTimestampMillis = detectedTimestamp.localTimestampMillis
		)
	}

	fun matchPhotoSample(trip: FlightTrip?, timestamp: Long?): FlightSample? {
		return FlightSampleInterpolator.sampleAt(trip, matchPhotoPosition(trip, timestamp))
	}

	fun matchPhotoPosition(trip: FlightTrip?, timestamp: Long?): Double? =
		FlightSampleInterpolator.positionAtTimestamp(trip, timestamp, PHOTO_MATCH_TOLERANCE_MILLIS)
			?.let(FlightSampleInterpolator::quantizePosition)

	fun detectPhotoVerticalFieldOfViewDegrees(photo: FlightPhotoAttachment): Float? =
		FlightPhotoPerspective.detectVerticalFieldOfViewDegrees(File(photo.localPath))

	fun createCaptureFile(): File = File(mediaDirectory, "${UUID.randomUUID()}.jpg")
	internal fun createCloudPhotoFile(extension: String): File =
		File(mediaDirectory, "${UUID.randomUUID()}.$extension")

	fun capturedPhoto(
		file: File,
		fallbackTimestampMillis: Long,
		trip: FlightTrip?,
		includeMainCamera: Boolean,
		includeSelfie: Boolean,
		includeMap: Boolean,
		includeScene3d: Boolean
	): FlightPhotoAttachment {
		val exifTimestamp = runCatching { MediaMetadataUtils.getPhotoCreationTime(file) }
			.getOrNull()?.takeIf { it > 0L }
		val timestamp = exifTimestamp ?: fallbackTimestampMillis
		return FlightPhotoAttachment(
			id = UUID.randomUUID().toString(),
			fileName = file.name,
			localPath = file.absolutePath,
			timestampMillis = timestamp,
			matchedSamplePosition = matchPhotoPosition(trip, timestamp),
			timestampSource = if (exifTimestamp != null) {
				FlightPhotoTimestampSource.EXIF
			} else FlightPhotoTimestampSource.LIVE_CAPTURE,
			cameraVerticalFieldOfViewDegrees = FlightPhotoPerspective.detectVerticalFieldOfViewDegrees(file),
			includeMainCamera = includeMainCamera,
			includeSelfie = includeSelfie,
			includeMap = includeMap,
			includeScene3d = includeScene3d
		)
	}

	fun discardPhotos(photos: List<FlightPhotoAttachment>) {
		val mediaRoot = mediaDirectory.canonicalFile
		photos.forEach { photo ->
			runCatching {
				val file = File(photo.localPath).canonicalFile
				if (file.parentFile == mediaRoot && file.isFile) file.delete()
			}
		}
	}

	internal fun journeyToJson(
		journey: FlightJourney,
		photoStorageNames: Map<String, String> = emptyMap()
	): JSONObject = JSONObject().apply {
		put("schemaVersion", SCHEMA_VERSION)
		put("id", journey.id)
		put("name", journey.name)
		put("simulation", journey.simulation)
		put("createdAtMillis", journey.createdAtMillis)
		put("updatedAtMillis", journey.updatedAtMillis)
		put("tripFingerprint", FlightTripFingerprint.create(journey.trip.recording()))
		put("plan", planToJson(journey.plan))
		put("battery", JSONArray().apply { journey.batteryHistory.forEach { put(JSONArray(listOf(it.timeMillis, it.percent, it.charging))) } })
		put("trip", tripToJson(journey.trip.recording()))
		put("offlineAssets", offlineAssetsToJson(journey.offlineAssets))
		put("offlineRequest", offlineAssetsToJson(journey.offlineRequest))
		put("flightSpans", JSONArray().apply {
			journey.flightSpans.forEach { span ->
				put(JSONObject().put("start", span.startProgress).put("end", span.endProgress))
			}
		})
		put("ignoredTimeRanges", flightTimeRangesToJson(journey.ignoredTimeRanges))
		put("automaticFlightTimes", journey.automaticFlightTimes)
		put("restoredTimeRanges", flightTimeRangesToJson(journey.restoredTimeRanges))
		put("photos", JSONArray().apply {
			journey.photos.forEach { photo ->
				put(JSONObject().apply {
					put("id", photo.id)
					put("fileName", photo.fileName)
					put("storageName", photoStorageNames[photo.id] ?: File(photo.localPath).name)
					putOptional("timestampMillis", photo.timestampMillis)
					putOptional("timestampSource", photo.timestampSource?.name)
                    putOptional("captureUtcOffsetMinutes", photo.captureUtcOffsetMinutes)
                    putOptional("captureLocalTimestampMillis", photo.captureLocalTimestampMillis)
					putOptional("matchedSamplePosition", photo.matchedSamplePosition)
					putOptional("cameraVerticalFieldOfViewDegrees", photo.cameraVerticalFieldOfViewDegrees)
					put("rotationDegrees", normalizePhotoRotation(photo.rotationDegrees))
					put("imageAdjustments", photoImageAdjustmentsToJson(photo.imageAdjustments))
					put("includeMainCamera", photo.includeMainCamera)
					put("includeSelfie", photo.includeSelfie)
					put("includeMap", photo.includeMap)
					put("includeScene3d", photo.includeScene3d)
					putOptional("windowAlignment", photo.windowAlignment?.let(::photoWindowAlignmentToJson))
					put("calibration", photo.calibration.toJson())
					putOptional("capture", photo.capture?.toJson(::sampleToJson))
				})
			}
		})
	}

	internal fun journeyFromJson(root: JSONObject, photoPath: (String) -> String): FlightJourney {
		if (root.optInt("schemaVersion") !in 1..SCHEMA_VERSION) throw IOException("Version de voyage incompatible")
		val trip = tripFromJson(root.getJSONObject("trip"))
		val photosJson = root.optJSONArray("photos") ?: JSONArray()
		val photos = (0 until photosJson.length()).mapNotNull { index ->
			photosJson.optJSONObject(index)?.let { json ->
				val storageName = flightPhotoStorageName(json.optString("storageName"))
				val storedPosition = json.optNullableDouble("matchedSamplePosition")
					?: json.optNullableDouble("matchedSampleIndex")
				FlightPhotoAttachment(
					id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
					fileName = json.optString("fileName").ifBlank { storageName },
					localPath = photoPath(storageName),
					timestampMillis = json.optNullableLong("timestampMillis"),
					matchedSamplePosition = storedPosition
						?.takeIf { it.isFinite() && trip.samples.isNotEmpty() }
						?.let { position ->
							FlightSampleInterpolator.quantizePosition(
								position.coerceIn(0.0, trip.samples.lastIndex.toDouble())
							)
						},
					timestampSource = json.optString("timestampSource").takeIf(String::isNotBlank)?.let { value ->
						runCatching { FlightPhotoTimestampSource.valueOf(value) }.getOrNull()
					},
					captureUtcOffsetMinutes = json.optNullableLong("captureUtcOffsetMinutes")?.takeIf { it in -720L..840L }?.toInt(),
                    captureLocalTimestampMillis = json.optNullableLong("captureLocalTimestampMillis"),
                    cameraVerticalFieldOfViewDegrees = json.optNullableDouble("cameraVerticalFieldOfViewDegrees")
						?.toFloat()
						?.takeIf { it.isFinite() }
						?.coerceIn(
							FlightPhotoSpatialPose.MIN_FIELD_OF_VIEW_DEGREES,
							FlightPhotoSpatialPose.MAX_FIELD_OF_VIEW_DEGREES
						),
					rotationDegrees = normalizePhotoRotation(json.optDouble("rotationDegrees", 0.0).toFloat()),
					imageAdjustments = photoImageAdjustmentsFromJson(json.optJSONObject("imageAdjustments")),
					includeMainCamera = json.optBoolean("includeMainCamera", true),
					includeSelfie = json.optBoolean("includeSelfie", false),
					includeMap = json.optBoolean("includeMap", true),
					includeScene3d = json.optBoolean("includeScene3d", true),
					windowAlignment = photoWindowAlignmentFromJson(json.optJSONObject("windowAlignment")),
					calibration = FlightPhotoCalibration.fromJson(json.optJSONObject("calibration")),
					capture = photoCaptureFromJson(json.optJSONObject("capture"), ::sampleFromJson)
				)
			}
		}
		val spansJson = root.optJSONArray("flightSpans") ?: JSONArray()
		val spans = (0 until spansJson.length()).mapNotNull { index ->
			spansJson.optJSONObject(index)?.let {
				FlightSpan(it.optDouble("start").toFloat(), it.optDouble("end").toFloat()).normalized()
			}
		}
		return FlightJourney(
			id = validatedId(root.optString("id").ifBlank { UUID.randomUUID().toString() }),
			name = root.optString("name").ifBlank { trip.name },
			simulation = root.optBoolean("simulation", false),
			createdAtMillis = root.optLong("createdAtMillis", System.currentTimeMillis()),
			updatedAtMillis = root.optLong("updatedAtMillis", System.currentTimeMillis()),
			plan = planFromJson(root.optJSONObject("plan")),
			trip = trip,
			flightSpans = spans,
			ignoredTimeRanges = flightTimeRangesFromJson(root.optJSONArray("ignoredTimeRanges")),
			automaticFlightTimes = root.optBoolean("automaticFlightTimes", true),
			restoredTimeRanges = flightTimeRangesFromJson(root.optJSONArray("restoredTimeRanges")),
			photos = photos,
			offlineAssets = offlineAssetsFromJson(root.optJSONObject("offlineAssets")),
			offlineRequest = offlineAssetsFromJson(root.optJSONObject("offlineRequest")),
			batteryHistory = root.optJSONArray("battery")?.let { a -> List(a.length()) { i ->
				val b=a.getJSONArray(i); FlightBatteryPoint(b.getLong(0),b.getDouble(1).toFloat(),b.getBoolean(2))
			} } ?: emptyList()
		)
	}

	private fun offlineAssetsToJson(assets: FlightOfflineAssets): JSONObject = JSONObject().apply {
		put("terrainTiles", tilesToJson(assets.terrainTiles))
		put("standardSatelliteTiles", tilesToJson(assets.standardSatelliteTiles))
	}

	private fun photoWindowAlignmentToJson(alignment: FlightPhotoWindowAlignment): JSONObject {
		val safe = alignment.clamped()
		return JSONObject().apply {
			put("opacity", safe.opacity)
			put("scale", safe.scale)
			put("offsetXFraction", safe.offsetXFraction)
			put("offsetYFraction", safe.offsetYFraction)
			putOptional("altitudeOverrideMeters", safe.altitudeOverrideMeters)
			put("windowPlacement", JSONObject().apply {
				put("side", safe.windowPlacement.side.name)
				put("forwardOffsetMeters", safe.windowPlacement.forwardOffsetMeters)
				put("verticalOffsetMeters", safe.windowPlacement.verticalOffsetMeters)
				put("zoom", safe.windowPlacement.zoom)
				put("cabinTransparent", safe.windowPlacement.cabinTransparent)
				put("cabinHidden", safe.windowPlacement.cabinHidden)
			})
			put("windowLook", JSONObject().apply {
				put("yawDegrees", safe.windowLook.yawDegrees)
				put("pitchDegrees", safe.windowLook.pitchDegrees)
			})
			putOptional("spatialPose", safe.spatialPose?.let(::photoSpatialPoseToJson))
		}
	}

	private fun photoImageAdjustmentsToJson(adjustments: FlightPhotoImageAdjustments) =
		FlightPhotoTreatmentJson.write(adjustments)

	private fun photoImageAdjustmentsFromJson(json: JSONObject?) = FlightPhotoTreatmentJson.read(json)

	private fun photoSpatialPoseToJson(pose: FlightPhotoSpatialPose): JSONObject = JSONObject().apply {
		put("samplePosition", pose.samplePosition)
		putOptional("timestampMillis", pose.timestampMillis)
		put("eyeLatitude", pose.eyeLatitude)
		put("eyeLongitude", pose.eyeLongitude)
		putOptional("eyeAltitudeMeters", pose.eyeAltitudeMeters)
		put("aircraftBearingDegrees", pose.aircraftBearingDegrees)
		put("viewAzimuthDegrees", pose.viewAzimuthDegrees)
		put("viewElevationDegrees", pose.viewElevationDegrees)
		put("verticalFieldOfViewDegrees", pose.verticalFieldOfViewDegrees)
		putOptional("referenceAspectRatio", pose.referenceAspectRatio)
	}

	private fun photoSpatialPoseFromJson(json: JSONObject?): FlightPhotoSpatialPose? {
		if (json == null) return null
		val samplePosition = json.optNullableDouble("samplePosition") ?: return null
		val eyeLatitude = json.optNullableDouble("eyeLatitude") ?: return null
		val eyeLongitude = json.optNullableDouble("eyeLongitude") ?: return null
		return FlightPhotoSpatialPose(
			samplePosition = samplePosition,
			timestampMillis = json.optNullableLong("timestampMillis"),
			eyeLatitude = eyeLatitude,
			eyeLongitude = eyeLongitude,
			eyeAltitudeMeters = json.optNullableDouble("eyeAltitudeMeters")?.toFloat(),
			aircraftBearingDegrees = json.optDouble("aircraftBearingDegrees", Double.NaN).toFloat(),
			viewAzimuthDegrees = json.optDouble("viewAzimuthDegrees", Double.NaN).toFloat(),
			viewElevationDegrees = json.optDouble("viewElevationDegrees", Double.NaN).toFloat(),
			verticalFieldOfViewDegrees = json.optDouble("verticalFieldOfViewDegrees", Double.NaN).toFloat(),
			referenceAspectRatio = json.optNullableDouble("referenceAspectRatio")?.toFloat()
		).clampedOrNull()
	}

	private fun photoWindowAlignmentFromJson(json: JSONObject?): FlightPhotoWindowAlignment? {
		if (json == null) return null
		val placementJson = json.optJSONObject("windowPlacement") ?: JSONObject()
		val lookJson = json.optJSONObject("windowLook") ?: JSONObject()
		val side = placementJson.optString("side")
			.takeIf(String::isNotBlank)
			?.let { saved -> FlightCabinSide.entries.firstOrNull { it.name == saved } }
			?: FlightCabinSide.LEFT
		return FlightPhotoWindowAlignment(
			opacity = json.optDouble("opacity", 0.55).toFloat(),
			scale = json.optDouble("scale", 1.0).toFloat(),
			offsetXFraction = json.optDouble("offsetXFraction", 0.0).toFloat(),
			offsetYFraction = json.optDouble("offsetYFraction", 0.0).toFloat(),
			windowPlacement = FlightWindowPlacement(
				side = side,
				forwardOffsetMeters = placementJson.optDouble("forwardOffsetMeters", 0.0).toFloat(),
				verticalOffsetMeters = placementJson.optDouble("verticalOffsetMeters", 0.0).toFloat(),
				zoom = placementJson.optDouble("zoom", 1.0).toFloat(),
				cabinTransparent = placementJson.optBoolean("cabinTransparent", false),
				cabinHidden = placementJson.optBoolean("cabinHidden", false)
			),
			windowLook = FlightWindowLook(
				yawDegrees = lookJson.optDouble("yawDegrees", 0.0).toFloat(),
				pitchDegrees = lookJson.optDouble("pitchDegrees", 0.0).toFloat()
			),
			altitudeOverrideMeters = json.optNullableDouble("altitudeOverrideMeters")?.toFloat(),
			spatialPose = photoSpatialPoseFromJson(json.optJSONObject("spatialPose"))
		).clamped()
	}

	private fun tilesToJson(tiles: List<TerrainTileId>): JSONArray = JSONArray().apply {
		normalizedTiles(tiles).forEach { tile ->
			put(JSONObject().put("z", tile.zoom).put("x", tile.x).put("y", tile.y))
		}
	}

	private fun offlineAssetsFromJson(json: JSONObject?): FlightOfflineAssets {
		if (json == null) return FlightOfflineAssets()
		return FlightOfflineAssets(
			terrainTiles = tilesFromJson(json.optJSONArray("terrainTiles")),
			standardSatelliteTiles = tilesFromJson(json.optJSONArray("standardSatelliteTiles"))
		)
	}

	private fun tilesFromJson(array: JSONArray?): List<TerrainTileId> {
		if (array == null) return emptyList()
		return normalizedTiles((0 until array.length()).mapNotNull { index ->
			array.optJSONObject(index)?.let { value ->
				TerrainTileId(value.optInt("z", -1), value.optInt("x", -1), value.optInt("y", -1))
			}
		})
	}

	private fun planToJson(plan: FlightPlan): JSONObject = JSONObject().apply {
		put("terrainCorridorKm", plan.terrainCorridorKm)
		put("detailedSatelliteRadiusKm", plan.detailedSatelliteRadiusKm)
		put("terrainFineZoom", plan.terrainFineZoom)
		put("terrainMiddleZoom", plan.terrainMiddleZoom)
		put("satelliteQuality", plan.satelliteQuality.name)
		put("shadowsEnabled", plan.shadowsEnabled)
		put("shadowIntensity", plan.shadowIntensity.coerceIn(0f, 1f).toDouble())
		put("resumeAfterRestart", plan.resumeAfterRestart)
		put("preparation", plan.preparation?.toJson())
		put("stops", JSONArray().apply {
			plan.stops.forEach { stop ->
				put(JSONObject().apply {
					put("name", stop.name)
					putOptional("latitude", stop.latitude)
					putOptional("longitude", stop.longitude)
					put("type", stop.type.name)
				})
			}
		})
	}

	private fun planFromJson(json: JSONObject?): FlightPlan {
		if (json == null) return FlightPlan.preview()
		val stopsJson = json.optJSONArray("stops") ?: JSONArray()
		val stops = (0 until stopsJson.length()).mapNotNull { index ->
			stopsJson.optJSONObject(index)?.let {
				FlightStop(
					name = it.optString("name"),
					latitude = it.optNullableDouble("latitude"),
					longitude = it.optNullableDouble("longitude"),
					type = runCatching {
						FlightStopType.valueOf(it.optString("type", FlightStopType.STOPOVER.name))
					}.getOrDefault(FlightStopType.STOPOVER),
				)
			}
		}.takeIf { it.size >= 2 } ?: FlightPlan.preview().stops
		val terrainFineZoom = json.optInt(
			"terrainFineZoom",
			FlightPlan.DEFAULT_TERRAIN_FINE_ZOOM
		).coerceIn(FlightPlan.MIN_TERRAIN_DETAIL_ZOOM, FlightPlan.MAX_TERRAIN_DETAIL_ZOOM)
		val terrainMiddleZoom = json.optInt(
			"terrainMiddleZoom",
			FlightPlan.DEFAULT_TERRAIN_MIDDLE_ZOOM
		).coerceIn(FlightPlan.MIN_TERRAIN_DETAIL_ZOOM, terrainFineZoom)
		return FlightPlan(
			stops = stops,
			terrainCorridorKm = json.optInt("terrainCorridorKm", 300),
			detailedSatelliteRadiusKm = json.optInt("detailedSatelliteRadiusKm", 300),
			terrainFineZoom = terrainFineZoom,
			terrainMiddleZoom = terrainMiddleZoom,
			satelliteQuality = runCatching {
				FlightSatelliteQuality.valueOf(json.optString("satelliteQuality", FlightSatelliteQuality.HIGH.name))
			}.getOrDefault(FlightSatelliteQuality.HIGH),
			shadowsEnabled = json.optBoolean("shadowsEnabled", true),
			shadowIntensity = json.optDouble("shadowIntensity", 1.0).toFloat().coerceIn(0f, 1f),
			resumeAfterRestart = json.optBoolean("resumeAfterRestart", true),
			preparation = FlightPreparation.fromJson(json.optJSONObject("preparation"))
		)
	}

	private fun tripToJson(trip: FlightTrip): JSONObject = JSONObject().apply {
		put("name", trip.name)
		put("hasUsableTimestamps", trip.hasUsableTimestamps)
		put("totalDistanceMeters", trip.totalDistanceMeters)
		put("sourceDescription", trip.sourceDescription)
		put("samples", JSONArray().apply { trip.samples.forEach { put(sampleToJson(it)) } })
		put("legs", JSONArray().apply {
			trip.legs.forEach { leg ->
				put(JSONObject().apply {
					put("index", leg.index)
					put("name", leg.name)
					put("startSampleIndex", leg.startSampleIndex)
					put("endSampleIndex", leg.endSampleIndex)
					put("distanceMeters", leg.distanceMeters)
					putOptional("startTimeMillis", leg.startTimeMillis)
					putOptional("endTimeMillis", leg.endTimeMillis)
				})
			}
		})
	}

	private fun tripFromJson(json: JSONObject): FlightTrip {
		val samplesJson = json.getJSONArray("samples")
		val samples = FlightTrackMath.fillMissingBearings((0 until samplesJson.length()).map { index ->
			sampleFromJson(samplesJson.getJSONObject(index))
		})
		if (samples.isEmpty()) return recordedFlightTrip(json.optString("name"), emptyList())
		val legsJson = json.optJSONArray("legs") ?: JSONArray()
		val legs = (0 until legsJson.length()).mapNotNull { index ->
			legsJson.optJSONObject(index)?.let { leg ->
				FlightLeg(
					index = leg.optInt("index", index),
					name = leg.optString("name"),
					startSampleIndex = leg.optInt("startSampleIndex"),
					endSampleIndex = leg.optInt("endSampleIndex"),
					distanceMeters = leg.optDouble("distanceMeters"),
					startTimeMillis = leg.optNullableLong("startTimeMillis"),
					endTimeMillis = leg.optNullableLong("endTimeMillis")
				)
			}
		}.ifEmpty {
			listOf(FlightLeg(0, "", 0, samples.lastIndex, json.optDouble("totalDistanceMeters"),
				samples.first().timestampMillis, samples.last().timestampMillis))
		}
		return FlightTrip(
			name = json.optString("name").ifBlank { "Journal de vol" },
			samples = samples,
			legs = legs,
			hasUsableTimestamps = json.optBoolean("hasUsableTimestamps"),
			totalDistanceMeters = json.optDouble("totalDistanceMeters"),
			sourceDescription = json.optString("sourceDescription")
		)
	}

	internal fun sampleToJson(sample: FlightSample): JSONObject = JSONObject().apply {
		put("index", sample.index)
		put("legIndex", sample.legIndex)
		put("timestampMillis", sample.timestampMillis)
		put("latitude", sample.latitude)
		put("longitude", sample.longitude)
		putOptional("altitudeMeters", sample.altitudeMeters)
		putOptional("speedMetersPerSecond", sample.speedMetersPerSecond)
		putOptional("bearingDegrees", sample.bearingDegrees)
		putOptional("horizontalAccuracyMeters", sample.horizontalAccuracyMeters)
		putOptional("hdop", sample.hdop)
		putOptional("satellitesUsed", sample.satellitesUsed)
		putOptional("satellitesFound", sample.satellitesFound)
		putOptional("soundDb", sample.soundDb)
		putOptional("vibrationHz", sample.vibrationHz)
		sample.soundSpectrum?.let { spectrum ->
			put("soundSpectrum", JSONArray().apply { spectrum.forEach { value -> put(value) } })
		}
	}

	internal fun sampleFromJson(json: JSONObject): FlightSample {
		val spectrumJson = json.optJSONArray("soundSpectrum")
		return FlightSample(
			index = json.optInt("index"),
			legIndex = json.optInt("legIndex"),
			timestampMillis = json.optLong("timestampMillis"),
			latitude = json.getDouble("latitude"),
			longitude = json.getDouble("longitude"),
			altitudeMeters = json.optNullableDouble("altitudeMeters"),
			speedMetersPerSecond = json.optNullableDouble("speedMetersPerSecond")?.toFloat(),
			bearingDegrees = json.optNullableDouble("bearingDegrees")?.toFloat(),
			horizontalAccuracyMeters = json.optNullableDouble("horizontalAccuracyMeters")?.toFloat(),
			hdop = json.optNullableDouble("hdop")?.toFloat(),
			satellitesUsed = json.optNullableInt("satellitesUsed"),
			satellitesFound = json.optNullableInt("satellitesFound"),
			soundDb = json.optNullableDouble("soundDb")?.toFloat(),
			soundSpectrum = spectrumJson?.let { array ->
				(0 until array.length()).map { index -> array.optDouble(index).toFloat() }
			},
			vibrationHz = json.optNullableDouble("vibrationHz")?.toFloat()
		)
	}

	internal fun buildGpx(journey: FlightJourney): String {
		val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
			timeZone = TimeZone.getTimeZone("UTC")
		}
		return buildString {
			append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
			append("<gpx version=\"1.1\" creator=\"OsmAnd Smart Flight\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:osmandflight=\"https://osmand.net/xmlschemas/flight/1\">\n")
			append("  <trk><name>").append(xmlEscape(journey.name)).append("</name>\n")
			journey.trip.recording().samples.groupBy { it.legIndex }.values.forEach { samples ->
				append("    <trkseg>\n")
				samples.forEach { sample ->
					append("      <trkpt lat=\"").append(sample.latitude).append("\" lon=\"").append(sample.longitude).append("\">\n")
					sample.altitudeMeters?.let { append("        <ele>").append(it).append("</ele>\n") }
					if (sample.timestampMillis > 0L) append("        <time>").append(dateFormat.format(Date(sample.timestampMillis))).append("</time>\n")
					append("        <extensions>\n")
					appendGpxExtension("accuracy", sample.horizontalAccuracyMeters)
					appendGpxExtension("hdop", sample.hdop)
					appendGpxExtension("satellitesUsed", sample.satellitesUsed)
					appendGpxExtension("satellitesFound", sample.satellitesFound)
					appendGpxExtension("bearing", sample.bearingDegrees)
					appendGpxExtension("speed", sample.speedMetersPerSecond)
					appendGpxExtension("soundDb", sample.soundDb)
					appendGpxExtension("vibrationHz", sample.vibrationHz)
					sample.soundSpectrum?.let { appendGpxExtension("soundSpectrum", it.joinToString(",")) }
					append("        </extensions>\n")
					append("      </trkpt>\n")
				}
				append("    </trkseg>\n")
			}
			append("  </trk>\n</gpx>\n")
		}
	}

	private fun StringBuilder.appendGpxExtension(name: String, value: Any?) {
		if (value != null) append("          <osmandflight:").append(name).append(">")
			.append(xmlEscape(value.toString())).append("</osmandflight:").append(name).append(">\n")
	}

	private fun displayName(uri: Uri): String? {
		val providerName = runCatching {
			context.contentResolver.query(
				uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
			)?.use { cursor ->
				val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
				if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
			}
		}.getOrNull()?.takeIf(String::isNotBlank)
		if (providerName != null) return providerName
		return uri.lastPathSegment
			?.let(Uri::decode)
			?.substringAfterLast('/')
			?.substringAfterLast(':')
			?.takeIf(String::isNotBlank)
	}

    private fun photoExifTimestamp(file: File, confirmedOffset: Int?): DetectedPhotoTimestamp? = runCatching {
        val exif = ExifInterface(file.absolutePath)
        for ((dateTag, offsetTag) in listOf("DateTimeOriginal" to "OffsetTimeOriginal", "DateTimeDigitized" to "OffsetTimeDigitized", "DateTime" to "OffsetTime")) {
            val raw = exif.getAttribute(dateTag) ?: continue
            val wall = FlightPhotoTimestampParser.parseLocal(raw.replaceFirst(Regex("^(\\d{4}):(\\d{2}):(\\d{2})"), "$1-$2-$3")) ?: continue
            val offset = exif.getAttribute(offsetTag)?.let(FlightPhotoTime::parseOffset) ?: confirmedOffset ?: continue
            return@runCatching DetectedPhotoTimestamp(wall - offset * 60_000L, FlightPhotoTimestampSource.EXIF, offset, wall)
        }
        null
    }.getOrNull()

	private fun photoTimestamp(uri: Uri, copiedFile: File, originalName: String, confirmedUtcOffsetMinutes: Int): DetectedPhotoTimestamp? {
        photoExifTimestamp(copiedFile, confirmedUtcOffsetMinutes)?.let { return it }
		val mediaDates = runCatching {
			context.contentResolver.query(
				uri,
				arrayOf(
					MediaStore.Images.Media.DATE_TAKEN,
					MediaStore.MediaColumns.DATE_MODIFIED,
					MediaStore.MediaColumns.DATE_ADDED
				),
				null,
				null,
				null
			)?.use { cursor ->
				if (!cursor.moveToFirst()) return@use null
				val takenColumn = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
				val modifiedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
				val addedColumn = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
				val taken = if (takenColumn >= 0 && !cursor.isNull(takenColumn)) cursor.getLong(takenColumn) else 0L
				val modifiedSeconds = if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) cursor.getLong(modifiedColumn) else 0L
				val addedSeconds = if (addedColumn >= 0 && !cursor.isNull(addedColumn)) cursor.getLong(addedColumn) else 0L
				Triple(taken, modifiedSeconds * 1_000L, addedSeconds * 1_000L)
			}
		}.getOrNull()
		mediaDates?.first?.takeIf { it > 0L }?.let {
			return DetectedPhotoTimestamp(it, FlightPhotoTimestampSource.MEDIA_CAPTURE)
		}
		FlightPhotoTimestampParser.parse(originalName, confirmedUtcOffsetMinutes)?.let {
			return DetectedPhotoTimestamp(it, FlightPhotoTimestampSource.FILE_NAME, confirmedUtcOffsetMinutes, FlightPhotoTimestampParser.parseLocal(originalName))
		}
		val documentModified = runCatching {
			context.contentResolver.query(
				uri,
				arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
				null,
				null,
				null
			)?.use { cursor ->
				val column = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
				if (column >= 0 && cursor.moveToFirst() && !cursor.isNull(column)) cursor.getLong(column) else 0L
			}
		}.getOrNull()?.takeIf { it > 0L }
		(documentModified ?: mediaDates?.second)?.takeIf { it > 0L }?.let {
			return DetectedPhotoTimestamp(it, FlightPhotoTimestampSource.FILE_MODIFIED)
		}
		return mediaDates?.third?.takeIf { it > 0L }?.let {
			DetectedPhotoTimestamp(it, FlightPhotoTimestampSource.FILE_ADDED)
		}
	}

	private fun storedPhotoTimestamp(
		file: File,
		originalName: String,
		trip: FlightTrip?
	): DetectedPhotoTimestamp? {
        photoExifTimestamp(file, null)?.let { return it }
		FlightPhotoTimestampParser.parse(originalName)?.let {
			return DetectedPhotoTimestamp(it, FlightPhotoTimestampSource.FILE_NAME)
		}
		val modified = file.lastModified().takeIf { it > 0L } ?: return null
		return if (matchPhotoSample(trip, modified) != null) {
			DetectedPhotoTimestamp(modified, FlightPhotoTimestampSource.FILE_MODIFIED)
		} else null
	}

	private fun validatedId(value: String): String {
		if (!value.matches(Regex("[A-Za-z0-9_-]{1,80}"))) throw IOException("Identifiant de voyage invalide")
		return value
	}

	private fun safeFileName(value: String): String = value
		.replace(Regex("[^A-Za-z0-9._-]"), "_")
		.trim('_')
		.take(140)
		.ifBlank { "file" }

	private fun terrainFile(tile: TerrainTileId): File = tileFile(TERRARIUM_DIRECTORY, tile, "png")

	private fun standardSatelliteFile(tile: TerrainTileId): File =
		tileFile(FlightSatelliteSource.CACHE_DIRECTORY, tile, "jpg")

	private fun tileFile(directory: String, tile: TerrainTileId, extension: String): File = File(
		File(File(File(context.filesDir, directory), tile.zoom.toString()), tile.x.toString()),
		"${tile.y}.$extension"
	)

	private fun File.isUsableFile(): Boolean = isFile && length() > 0L

	private fun normalizedTiles(tiles: Iterable<TerrainTileId>): List<TerrainTileId> = tiles
		.filter(::validJournalTile)
		.distinct()
		.sortedWith(compareBy<TerrainTileId>({ it.zoom }, { it.y }, { it.x }))

	private fun offlineEntryName(prefix: String, tile: TerrainTileId, extension: String): String =
		"$prefix${tile.zoom}/${tile.x}/${tile.y}.$extension"

	private fun archiveTileId(entryName: String, prefix: String, extension: String): TerrainTileId? {
		if (!entryName.startsWith(prefix)) return null
		val parts = entryName.removePrefix(prefix).split('/')
		if (parts.size != 3 || !parts[2].endsWith(".$extension")) return null
		val tile = TerrainTileId(
			zoom = parts[0].toIntOrNull() ?: return null,
			x = parts[1].toIntOrNull() ?: return null,
			y = parts[2].removeSuffix(".$extension").toIntOrNull() ?: return null
		)
		return tile.takeIf(::validJournalTile)
	}

	private fun writeFileEntry(zip: ZipOutputStream, file: File, entryName: String) {
		if (!file.isUsableFile()) return
		zip.putNextEntry(ZipEntry(entryName))
		file.inputStream().buffered().use { input -> input.copyTo(zip) }
		zip.closeEntry()
	}

	private fun publishImportedTile(tile: TerrainTileId, satellite: Boolean, file: File) {
		val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
		android.graphics.BitmapFactory.decodeFile(file.path, options)
		FlightOfflineTileChanges.publish(tile, satellite,
			if (options.outWidth == 256 && options.outHeight == 256) file.length() else 0L)
	}

	private fun importOfflineTile(input: ZipInputStream, destination: File, remainingArchiveBytes: Long): Long {
		val maximumBytes = minOf(MAXIMUM_OFFLINE_TILE_BYTES, remainingArchiveBytes)
		if (maximumBytes <= 0L) throw IOException("Archive trop volumineuse")
		if (destination.isUsableFile()) return drainLimited(input, maximumBytes)
		val parent = destination.parentFile ?: throw IOException("Dossier de tuile invalide")
		if (!parent.exists() && !parent.mkdirs()) throw IOException("Impossible de créer le dossier hors ligne")
		val partial = File(parent, ".${destination.name}.${UUID.randomUUID()}.import")
		try {
			val copied = partial.outputStream().buffered().use { output -> copyLimited(input, output, maximumBytes) }
			if (copied <= 0L) throw IOException("Tuile hors ligne vide")
			if (destination.exists() && !destination.delete()) throw IOException("Tuile hors ligne verrouillée")
			if (!partial.renameTo(destination)) throw IOException("Impossible d’importer une tuile hors ligne")
			return copied
		} finally {
			if (partial.exists()) partial.delete()
		}
	}

	private fun drainLimited(input: ZipInputStream, maximumBytes: Long): Long {
		if (maximumBytes <= 0L) throw IOException("Archive trop volumineuse")
		val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
		var total = 0L
		while (true) {
			val read = input.read(buffer)
			if (read < 0) break
			total += read
			if (total > maximumBytes) throw IOException("Archive trop volumineuse")
		}
		return total
	}

	private fun readLimited(input: ZipInputStream, maximumBytes: Long): ByteArray {
		val output = ByteArrayOutputStream()
		copyLimited(input, output, maximumBytes)
		return output.toByteArray()
	}

	private fun copyLimited(input: ZipInputStream, output: java.io.OutputStream, maximumBytes: Long): Long {
		if (maximumBytes <= 0L) throw IOException("Archive trop volumineuse")
		val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
		var total = 0L
		while (true) {
			val read = input.read(buffer)
			if (read < 0) break
			total += read
			if (total > maximumBytes) throw IOException("Archive trop volumineuse")
			output.write(buffer, 0, read)
		}
		return total
	}

	private fun JSONObject.putOptional(key: String, value: Any?) {
		if (value != null) put(key, value)
	}

	private fun JSONObject.optNullableDouble(key: String): Double? =
		if (has(key) && !isNull(key)) optDouble(key) else null

	private fun JSONObject.optNullableLong(key: String): Long? =
		if (has(key) && !isNull(key)) optLong(key) else null

	private fun JSONObject.optNullableInt(key: String): Int? =
		if (has(key) && !isNull(key)) optInt(key) else null

	private fun normalizePhotoRotation(value: Float): Float {
		if (!value.isFinite()) return 0f
		val normalized = value % 360f
		return if (normalized < 0f) normalized + 360f else normalized
	}

	private fun xmlEscape(value: String): String = value
		.replace("&", "&amp;")
		.replace("<", "&lt;")
		.replace(">", "&gt;")
		.replace("\"", "&quot;")
		.replace("'", "&apos;")

	companion object {
		private val STORE_LOCK=Any()
		const val ARCHIVE_EXTENSION = "osmandflight"
		private const val SCHEMA_VERSION = 9
		private const val JOURNEYS_DIRECTORY = "flight-journeys"
		private const val MEDIA_DIRECTORY = "flight-journey-media"
		private const val FLIGHT_TERRAIN_DIRECTORY = "flight-terrain"
		private const val TERRARIUM_DIRECTORY = "flight-terrain/terrarium"
		private const val FLIGHT_GRAPHICS_ASSET_DIRECTORY = "flightmode"
		private const val JOURNEY_FILE_EXTENSION = "json"
		private const val JOURNEY_JSON_ENTRY = "journey.json"
		private const val TRACK_GPX_ENTRY = "track.gpx"
		private const val OFFLINE_TERRAIN_ENTRY_PREFIX = "offline/terrain/"
		private const val OFFLINE_SATELLITE_ENTRY_PREFIX = "offline/satellite-standard/"
		private const val MAXIMUM_JSON_BYTES = 32L * 1024L * 1024L
		private const val MAXIMUM_ARCHIVE_BYTES = 512L * 1024L * 1024L
		private const val MAXIMUM_OFFLINE_TILE_BYTES = 4L * 1024L * 1024L
		private const val PHOTO_MATCH_TOLERANCE_MILLIS = 15L * 60L * 1_000L
	}
}
