package net.osmand.plus.plugins.flightmode

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import net.osmand.plus.R
import org.json.JSONObject

/** Append-only measurements; photo edits and metadata saves cannot overwrite a running recorder. */
internal class FlightRecordingStore(private val context: Context, id: String) {
    private val root = File(context.filesDir, "flight-recordings").apply { mkdirs() }
    private val safeId = id.also { require(it.matches(Regex("[A-Za-z0-9_-]{1,80}"))) }
    private val events = File(root, "$safeId.jsonl")
    private val stateFile = AtomicFile(File(root, "$safeId.state"))
    private val codec = FlightJourneyStore(context)

    fun sizeBytes(): Long = events.length() + stateFile.baseFile.length()

    /** Include durable measurements when validating a storage cleanup snapshot. */
    fun updateStorageSignature(digest: java.security.MessageDigest) = synchronized(EVENT_LOCK) {
        digest.update(safeId.toByteArray(Charsets.UTF_8))
        if (events.exists()) {
            if (!events.isFile) throw IOException("Invalid flight recording")
            val content = java.security.MessageDigest.getInstance("SHA-256")
            events.inputStream().buffered().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val count = input.read(buffer)
                    if (count < 0) break
                    content.update(buffer, 0, count)
                }
            }
            digest.update(content.digest())
        }
    }

    fun append(sample: FlightSample) =
        appendObject(JSONObject().put("sample", codec.sampleToJson(sample)))

    fun append(battery: FlightBatteryPoint) =
        appendObject(
            JSONObject()
                .put(
                    "battery",
                    JSONObject()
                        .put("time", battery.timeMillis)
                        .put("percent", battery.percent)
                        .put("charging", battery.charging),
                )
        )

    private fun appendObject(json: JSONObject) =
        synchronized(EVENT_LOCK) {
            FlightRecordingLines.recoverTail(events)
            FileOutputStream(events, true).use { out ->
                out.write((json.toString() + "\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
        }

    private fun inconsistent(cause: Exception? = null) =
        IOException(context.getString(R.string.flight_recording_inconsistent), cause)

    private fun samplesAndBattery(): Pair<List<FlightSample>, List<FlightBatteryPoint>> =
        synchronized(EVENT_LOCK) {
            FlightRecordingLines.recoverTail(events)
            val samples = mutableListOf<FlightSample>()
            val battery = mutableListOf<FlightBatteryPoint>()
            if (events.isFile)
                events.useLines { rows ->
                    rows.forEach { line ->
                        if (line.isBlank()) return@forEach
                        try {
                            val j = JSONObject(line)
                            require(j.has("sample") != j.has("battery"))
                            if (j.has("sample")) {
                                val sample = codec.sampleFromJson(j.getJSONObject("sample"))
                                require(sample.index == samples.size)
                                samples += sample
                            } else {
                                val point = j.getJSONObject("battery")
                                battery += FlightBatteryPoint(
                                    point.getLong("time"), point.getDouble("percent").toFloat(),
                                    point.getBoolean("charging"),
                                )
                            }
                        } catch (e: Exception) {
                            throw inconsistent(e)
                        }
                    }
                }
            samples to battery
        }

    fun readState(): FlightTrackingState = synchronized(STATE_LOCK) {
        // AtomicFile.openRead restores legacy .bak files after an interrupted write. A missing
        // base alone does not mean this is a fresh recording.
        if (!stateFile.baseFile.exists() && !File(stateFile.baseFile.path + ".bak").exists())
            return@synchronized FlightTrackingState()
        val j = JSONObject(stateFile.openRead().bufferedReader().use { it.readText() })
        FlightTrackingState(
            FlightTrackingPhase.valueOf(j.getString("phase")),
            j.optDouble("baseline").takeIf(Double::isFinite),
            j.optLong("slow").takeIf { it > 0 },
            j.optLong("fix").takeIf { it > 0 },
            completedFlights = j.optInt("completedFlights").coerceAtLeast(0),
            resumeAtMillis = j.optLong("resumeAt").takeIf { it > 0 },
        )
    }

    fun writeState(state: FlightTrackingState) = synchronized(STATE_LOCK) {
        val j =
            JSONObject()
                .put("phase", state.phase.name)
                .put("baseline", state.baselineAltitude)
                .put("slow", state.slowSinceMillis)
                .put("fix", state.lastFixMillis)
                .put("completedFlights", state.completedFlights)
                .put("resumeAt", state.resumeAtMillis)
        val stream = stateFile.startWrite()
        try {
            stream.write(j.toString().toByteArray())
            stateFile.finishWrite(stream)
        } catch (e: Exception) {
            stateFile.failWrite(stream)
            throw e
        }
    }

    fun merge(journey: FlightJourney, startingRecorder: Boolean = false): FlightJourney {
        // A saved GPX, connected flight or downloaded journal need not have a recorder file.
        // Opening it is fine; starting a new log at index zero over its measurements is not.
        if (!events.exists() && !startingRecorder) return journey
        if (events.exists() && !events.isFile) throw inconsistent()
        val (samples, battery) = samplesAndBattery()
        return mergeFlightRecording(journey, samples, battery) ?: throw inconsistent()
    }

    companion object {
        private val EVENT_LOCK = Any()
        private val STATE_LOCK = Any()
    }
}
