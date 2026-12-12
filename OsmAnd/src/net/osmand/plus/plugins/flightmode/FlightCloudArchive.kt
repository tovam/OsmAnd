package net.osmand.plus.plugins.flightmode

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

internal const val FLIGHT_CLOUD_MAX_BYTES = 512L * 1024 * 1024
private const val CLOUD_JSON_MAX_BYTES = 32L * 1024 * 1024

/** The cloud payload is separate from the full offline export. Tile files cannot enter it. */
internal fun FlightJourneyStore.writeCloudArchive(
    journey: FlightJourney,
    photoIds: Set<String>,
    target: File,
) {
    require(photoIds.all { id -> journey.photos.any { it.id == id } })
    val selected = journey.photos.filter { it.id in photoIds }
    if (selected.size > 1000) throw IOException("archive_too_large")
    val portable =
        journey.copy(
            name = FlightJourneyNaming.updated(journey.name, journey.plan, journey.plan),
            photos = selected,
            offlineAssets = FlightOfflineAssets(),
            offlineRequest = FlightOfflineAssets(),
            plan =
                journey.plan.copy(preparation = journey.plan.preparation?.copy(automatic = false)),
        )
    // Opaque names avoid local path leakage and collisions between identical original filenames.
    val names =
        selected
            .mapIndexed { index, p -> p.id to "image-$index.${cloudImageExtension(p.fileName)}" }
            .toMap()
    val json = journeyToJson(portable, names).toString().toByteArray(Charsets.UTF_8)
    if (json.size > CLOUD_JSON_MAX_BYTES) throw IOException("archive_too_large")
    var uncompressed = json.size.toLong()
    ZipOutputStream(target.outputStream().buffered()).use { zip ->
        fun write(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name).apply { time = 0L })
            zip.write(bytes)
            zip.closeEntry()
        }
        write("journey.json", json)
        val gpx =
            if (portable.trip.samples.isEmpty()) null
            else buildGpx(portable).toByteArray(Charsets.UTF_8)
        if (gpx != null) {
            uncompressed += gpx.size
            if (uncompressed > FLIGHT_CLOUD_MAX_BYTES) throw IOException("archive_too_large")
            write("track.gpx", gpx)
        }
        selected.forEach { photo ->
            val file = File(photo.localPath)
            val length = file.length()
            if (!file.isFile || length == 0L) throw IOException("cloud_photo_missing")
            val before = uncompressed
            zip.putNextEntry(ZipEntry("photos/${names.getValue(photo.id)}").apply { time = 0L })
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count = input.read(buffer)
                    if (count < 0) break
                    uncompressed += count
                    if (uncompressed > FLIGHT_CLOUD_MAX_BYTES)
                        throw IOException("archive_too_large")
                    zip.write(buffer, 0, count)
                }
            }
            if (uncompressed - before != length) throw IOException("cloud_photo_missing")
            zip.closeEntry()
        }
    }
    if (target.length() > FLIGHT_CLOUD_MAX_BYTES) throw IOException("archive_too_large")
}

/** Use the same validation for opening a download and proving it is a recoverable backup. */
private fun ZipFile.cloudManifest(): JSONObject {
    require(size() in 1..1002)
    val inventory = FlightArchiveInventory()
    var total = 0L
    entries().asSequence().forEach { entry ->
        require(!entry.isDirectory && entry.size in 0..FLIGHT_CLOUD_MAX_BYTES - total)
        total += entry.size
        require(entry.name.length < 240)
        inventory.accept(entry.name, directory = false, knownTile = false)
    }
    val manifest = requireNotNull(getEntry("journey.json"))
    require(manifest.size in 1..CLOUD_JSON_MAX_BYTES)
    val bytes = getInputStream(manifest).use { it.readBytesBounded(manifest.size) }
    require(bytes.size.toLong() == manifest.size)
    val root = JSONObject(bytes.toString(Charsets.UTF_8))
    require(root.getJSONObject("trip").getJSONArray("samples").length() == 0 ||
        (getEntry("track.gpx")?.size ?: 0L) > 0L)
    val photos = root.optJSONArray("photos") ?: org.json.JSONArray()
    require(photos.length() <= 1000)
    val ids = mutableSetOf<String>()
    inventory.requirePhotoManifest(List(photos.length()) { index ->
        val photo = photos.getJSONObject(index)
        val id = photo.getString("id")
        require(id.isNotBlank() && ids.add(id))
        photo.getString("storageName")
    })
    return root
}

/** Always import a new local journal. Existing edits and recordings are never overwritten. */
internal fun FlightJourneyStore.importCloudArchive(archive: File): FlightJourney {
    val created = mutableListOf<File>()
    var saved = false
    try {
        ZipFile(archive).use { zip ->
            val root = zip.cloudManifest()
            val photos = root.optJSONArray("photos") ?: org.json.JSONArray()
            val names =
                (0 until photos.length()).map { photos.getJSONObject(it).getString("storageName") }
            val paths =
                names.associateWith { name ->
                    // Never construct a destination path from an archive name.
                    val destination = createCloudPhotoFile(cloudImageExtension(name))
                    created += destination
                    val entry = requireNotNull(zip.getEntry("photos/$name"))
                    zip.getInputStream(entry).use { input ->
                        destination.outputStream().buffered().use { output ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            while (true) {
                                if (Thread.currentThread().isInterrupted)
                                    throw InterruptedException()
                                val n = input.read(buffer)
                                if (n < 0) break
                                total += n
                                require(total <= entry.size)
                                output.write(buffer, 0, n)
                            }
                            require(total == entry.size)
                        }
                    }
                    destination.absolutePath
                }
            val parsed = journeyFromJson(root) { requireNotNull(paths[it]) }
            val imported =
                save(
                    parsed.copy(
                        id = UUID.randomUUID().toString(),
                        updatedAtMillis = System.currentTimeMillis(),
                        offlineAssets = FlightOfflineAssets(),
                        offlineRequest = FlightOfflineAssets(),
                        plan =
                            parsed.plan.copy(
                                preparation = parsed.plan.preparation?.copy(automatic = false)
                            ),
                    )
                )
            saved = true
            return imported
        }
    } finally {
        if (!saved) created.forEach { it.delete() }
    }
}

/**
 * A matching revision proves which ZIP arrived, not that it still contains this phone's work.
 * In particular, the recorder's append-only log can advance without a journal timestamp change.
 * Parse without importing and compare originals in bounded chunks, outside the journal lock.
 */
internal fun FlightJourneyStore.verifyCloudBackup(archive: File, local: FlightJourney) {
    ZipFile(archive).use { zip ->
        val root = zip.cloudManifest()
        val backup = journeyFromJson(root) { it }
        val byId = backup.photos.associateBy { it.id }
        val photos = local.photos.map { photo ->
            val stored = requireNotNull(byId[photo.id])
            stored.copy(localPath = photo.localPath)
        }
        // Imports have a new local ID. Server merges retain extra photos and rename ZIP entries.
        val restored = backup.copy(id = local.id, photos = photos)
        val expected = local.copy(
            name = FlightJourneyNaming.updated(local.name, local.plan, local.plan),
            trip = local.trip.copy(samples = FlightTrackMath.fillMissingBearings(local.trip.samples)),
        )
        require(expected.hasSameCloudContentAs(restored))
        val originalBytes = ByteArray(65536)
        val storedBytes = ByteArray(originalBytes.size)
        for (photo in local.photos) {
            val original = File(photo.localPath)
            val entry = requireNotNull(zip.getEntry("photos/${byId.getValue(photo.id).localPath}"))
            require(original.isFile && original.length() == entry.size && entry.size > 0)
            DataInputStream(original.inputStream()).use { input ->
                DataInputStream(zip.getInputStream(entry)).use { saved ->
                    var remaining = entry.size
                    while (remaining > 0) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val count = minOf(remaining, originalBytes.size.toLong()).toInt()
                        input.readFully(originalBytes, 0, count)
                        saved.readFully(storedBytes, 0, count)
                        require(originalBytes.contentEquals(storedBytes))
                        remaining -= count
                    }
                    require(input.read() == -1 && saved.read() == -1)
                }
            }
        }
    }
}

private fun cloudImageExtension(name: String): String =
    name.substringAfterLast('.', "bin").lowercase(java.util.Locale.ROOT).takeIf {
        it in setOf("jpg", "jpeg", "png", "webp", "heic", "heif")
    } ?: "bin"

internal fun java.io.InputStream.readBytesBounded(limit: Long): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(65536)
    while (true) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val count = read(buffer)
        if (count < 0) break
        require(output.size().toLong() + count <= limit)
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
