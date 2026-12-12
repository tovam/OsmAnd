package net.osmand.plus.plugins.flightmode

import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** A short queue can finish before the three-consecutive-failures circuit breaker trips. */
internal class FlightDownloadRetry {
    private var transientFailure = false

    fun failed(error: Throwable) {
        transientFailure = transientFailure || generateSequence(error) { it.cause }.take(8).any {
            it is java.net.UnknownHostException || it is java.net.SocketException ||
                it is java.net.SocketTimeoutException || it is FlightTileHttpFailure && it.statusCode >= 500
        }
    }

    fun shouldRetry(blocked: FlightTransferBlockReason?): Boolean = when (blocked) {
        FlightTransferBlockReason.LOW_STORAGE, FlightTransferBlockReason.OFFLINE -> false
        FlightTransferBlockReason.SERVER_BUSY, FlightTransferBlockReason.CONNECTION -> true
        null -> transientFailure
    }
}

/** Owns only one preparation's sockets; pausing must not disconnect a visible scene's downloads. */
internal class FlightDownloadCancellation {
    private val cancelled = AtomicBoolean(false)
    private val connections = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    fun attach(connection: HttpURLConnection) {
        connections.add(connection)
        if (cancelled.get()) {
            connections.remove(connection)
            connection.disconnect()
            throw InterruptedIOException("Preparation paused")
        }
    }

    fun detach(connection: HttpURLConnection) {
        connections.remove(connection)
    }

    fun cancel() {
        if (!cancelled.compareAndSet(false, true)) return
        connections.forEach { runCatching { it.disconnect() } }
        connections.clear()
    }
}
